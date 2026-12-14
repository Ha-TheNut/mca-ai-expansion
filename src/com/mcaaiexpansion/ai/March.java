package com.mcaaiexpansion.ai;

import com.google.gson.JsonObject;
import com.mcaaiexpansion.McaAiExpansion;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.MoveState;
import net.conczin.mca.server.world.data.VillageManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.WalkTarget;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Marching orders: a villager (or a whole group, through the group order) draws its best weapon and walks to a place,
 * a long way if needed, in steps it can path. There it holds the spot (fights monsters that come close), or with stance
 * attack also goes for a target on sight: monsters, a named player (only if the server allows ordered attacks on players),
 * or the villagers of a rival village. Following, staying or being sent off ends it.
 * <p>
 * Homecoming, so nobody is left stranded whatever happened: every night, a villager far from its home village that no
 * player has asked to be there (following, staying, a post, a march, work, a date...) counts the night. On the second
 * such night it walks home the same way, and if it is not home within 10 minutes it is brought home.
 * <p>
 * Unsticking: once a day around noon each villager's spot is noted. One that has been within a few blocks of the same
 * spot for several days running (walled in, up a tower, in a hole), with no player keeping it there, is moved to an
 * open spot elsewhere in its village while no player is watching.
 */
public final class March {
    private static final class Order {
        BlockPos dest;
        ResourceKey<Level> dim;
        String stance, target, where;
        boolean home; boolean close; // close: near enough to have picked the exact spot
        int radius;
        UUID owner;
        long started, progress;
        double best = Double.MAX_VALUE;
    }

    private static final Map<UUID, Order> ORDERS = new ConcurrentHashMap<>();
    private static final Map<UUID, long[]> AWAY = new ConcurrentHashMap<>(); // {last night counted (day number), nights}
    private static final int HOME_RANGE = 112, HOME_ARRIVE = 8, STILL = 4, UNSTICK_TRIES = 12, UNSTICK_RANGE = 40, WATCHED = 32;
    private static final Map<UUID, Integer> HOME_FAILS = new ConcurrentHashMap<>(); // walks home that got nowhere, since it last got home
    private static final Set<UUID> MOVED_AWAY = ConcurrentHashMap.newKeySet(); // over homeMaxBlocks from home: logged once
    private static final Map<UUID, long[]> STILL_AT = new ConcurrentHashMap<>(); // {last day noted, x, y, z, days in the same spot}
    private static final int MAX_DIST = 600, ARRIVE = 4, STEP = 32, NEAR = 40, HOLD_MINUTES = 20;
    private static final long STUCK = 2400, GIVE_UP = 24000;
    private static final Pattern COORDS = Pattern.compile("(-?\\d+)\\s+(-?\\d+)(?:\\s+(-?\\d+))?");

    public static boolean active(VillagerEntityMCA v) {
        return ORDERS.containsKey(v.getUUID());
    }

    public static void stop(VillagerEntityMCA v) {
        ORDERS.remove(v.getUUID());
    }

    /** For its prompt: where it is marching, or "". */
    static String describe(VillagerEntityMCA v) {
        Order o = ORDERS.get(v.getUUID());
        if (o != null && o.home) {
            return "You are on your way home to " + o.where + " after being away.";
        }
        return o == null ? "" : "You are marching to " + o.where + ", weapon drawn, to " + (o.stance.equals("attack") ? "attack " + o.target + " there" : "hold that spot") + ".";
    }

    /** The march tool (server thread). */
    static String order(VillagerEntityMCA v, ServerPlayer asker, String to, String stance, String target, int radius) {
        String no = Policy.check(Policy.Order.WORK, v, asker);
        if (no != null) {
            return "refused: " + no;
        }
        if (v.isBaby()) {
            return "refused: you are a child";
        }
        String[] where = new String[1];
        BlockPos dest = destination(v, asker, to, where);
        if (dest == null) {
            return "refused: you do not know where " + (to == null || to.isBlank() ? "that" : to) + " is";
        }
        if (dest.distSqr(v.blockPosition()) > (double) MAX_DIST * MAX_DIST) {
            return "refused: " + where[0] + " is too far to march to";
        }
        String s = stance != null && stance.trim().equalsIgnoreCase("attack") ? "attack" : "hold";
        String t = target == null || target.isBlank() ? "hostile" : target.trim();
        if (s.equals("attack")) {
            ServerPlayer victim = onlinePlayer(v, t);
            if (victim != null) {
                String refuse = Policy.attack(v, asker, victim, false);
                if (refuse != null) {
                    return "refused: " + refuse;
                }
            }
        }
        Duties.stopAll(v);
        Order o = new Order();
        o.dest = dest;
        o.dim = v.level().dimension();
        o.stance = s;
        o.target = t;
        o.where = where[0];
        o.radius = Math.max(4, Math.min(24, radius <= 0 ? 10 : radius));
        o.owner = asker.getUUID();
        o.started = o.progress = v.level().getGameTime();
        ORDERS.put(v.getUUID(), o);
        v.getVillagerBrain().setMoveState(MoveState.MOVE, asker);
        Attention.stop(v.getUUID());
        ItemStack held = Combat.drawWeapon(v);
        McaAiExpansion.LOG.info("[march] {} marches to {} ({}) for {}: {}", v.getName().getString(), o.where, dest.toShortString(), asker.getScoreboardName(),
                s.equals("attack") ? "attack " + t : "hold");
        return "marching to " + o.where + " (" + Math.round(Math.sqrt(dest.distSqr(v.blockPosition()))) + " blocks)"
                + (held != null && !held.isEmpty() ? " with your " + held.getHoverName().getString() + " drawn" : ", but you have no weapon")
                + ", then " + (s.equals("attack") ? "attacking " + t + " there on sight" : "holding that spot");
    }

    /** Every 20 ticks per villager. */
    public static void tick(VillagerEntityMCA v) {
        if (!(v.level() instanceof ServerLevel lvl)) {
            return;
        }
        if (v.tickCount % 1200 == 9) {
            homecoming(v, lvl);
            unstick(v, lvl);
        }
        Order o = ORDERS.get(v.getUUID());
        if (o == null) {
            return;
        }
        ServerLevel level = lvl;
        if (!level.dimension().equals(o.dim) || !v.isAlive()) {
            ORDERS.remove(v.getUUID());
            return;
        }
        long now = level.getGameTime();
        if (Defence.called(v)) {
            o.progress = now; // defending the village: the march waits, and goes on from wherever that left it
            o.started += 20;
            o.best = Double.MAX_VALUE;
            return;
        }
        if (Combat.fighting(v)) {
            o.progress = now; // a fight on the way is not being stuck
            return;
        }
        double d = Math.sqrt(v.blockPosition().distSqr(o.dest));
        if (o.home && !o.close && d <= 64) {
            o.close = true; // home is loaded now: its bed or the village's safe place, instead of a guess from afar
            BlockPos h = homeSpot(v, level);
            if (h != null) {
                o.dest = h;
                d = Math.sqrt(v.blockPosition().distSqr(h));
                o.best = d;
                o.progress = now;
            }
        }
        if (o.home) {
            if (d <= HOME_ARRIVE) {
                ORDERS.remove(v.getUUID());
                Integer fails = HOME_FAILS.remove(v.getUUID());
                McaAiExpansion.LOG.info("[home] {} walked home to {}{}", v.getName().getString(), o.where, fails == null ? "" : " (after " + fails + " failed tries)");
                return;
            }
            if (now - o.started > com.mcaaiexpansion.Config.get(com.mcaaiexpansion.Config.LIFE_HOME_TELEPORT_MINUTES::get, 10) * 1200L && Rescue.home(v)) {
                ORDERS.remove(v.getUUID());
                return;
            }
        } else if (d <= ARRIVE) {
            arrive(v, o, o.dest, level);
            return;
        }
        if (d < o.best - 1) {
            o.best = d;
            o.progress = now;
        }
        if (o.home && (now - o.progress > STUCK || now - o.started > GIVE_UP)) {
            ORDERS.remove(v.getUUID()); // not brought home: back to its day here, and it tries again after its nights away
            if (HOME_FAILS.merge(v.getUUID(), 1, Integer::sum) == 1) {
                McaAiExpansion.LOG.info("[home] {} could not get any closer to {}: stops for now, and tries again on later nights (not logged again until it gets home)",
                        v.getName().getString(), o.where);
            }
            return;
        }
        if (!o.home && (now - o.progress > STUCK || now - o.started > GIVE_UP)) {
            McaAiExpansion.LOG.info("[march] {} could not get any closer to {}: holding where it is", v.getName().getString(), o.where);
            arrive(v, o, v.blockPosition(), level);
            return;
        }
        BlockPos step = o.dest;
        if (d > NEAR) {
            double f = STEP / d;
            int x = v.getBlockX() + (int) Math.round((o.dest.getX() - v.getBlockX()) * f);
            int z = v.getBlockZ() + (int) Math.round((o.dest.getZ() - v.getBlockZ()) * f);
            int y = level.isLoaded(new BlockPos(x, 0, z)) ? level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) : v.getBlockY();
            step = new BlockPos(x, y, z);
        }
        if (v.getVillagerBrain().getMoveState() != MoveState.MOVE) {
            ORDERS.remove(v.getUUID()); // told to follow or stay meanwhile
            return;
        }
        v.getBrain().setMemory(MemoryModuleType.WALK_TARGET, new WalkTarget(step, 0.6F, 2));
    }

    private static void arrive(VillagerEntityMCA v, Order o, BlockPos at, ServerLevel level) {
        ORDERS.remove(v.getUUID());
        Duties.guard(v, at, o.radius, HOLD_MINUTES, o.owner);
        ServerPlayer owner = level.getServer().getPlayerList().getPlayer(o.owner);
        String r = "";
        if (o.stance.equals("attack") && owner != null) {
            JsonObject a = new JsonObject();
            a.addProperty("when", "hostile_near_me");
            a.addProperty("do", "attack");
            a.addProperty("filter", o.target);
            a.addProperty("value", Math.min(32, Math.max(16, o.radius * 2)));
            a.addProperty("minutes", HOLD_MINUTES);
            a.addProperty("player", owner.getScoreboardName());
            Tool t = Tools.get("add_rule");
            r = t == null ? "" : t.run(new ToolContext(v, owner), a);
        }
        McaAiExpansion.LOG.info("[march] {} reached {} and holds it{}", v.getName().getString(), o.where, r.isEmpty() ? "" : " (" + r + ")");
    }

    // ---- homecoming ----

    /** Once a minute per villager: at night, away from home and not there for a player? Counted; on the second night it goes home. */
    private static void homecoming(VillagerEntityMCA v, ServerLevel level) {
        int nights = com.mcaaiexpansion.Config.get(com.mcaaiexpansion.Config.LIFE_HOME_NIGHTS::get, 2);
        if (nights <= 0 || !Rest.night(level) || ORDERS.containsKey(v.getUUID()) || !v.isAlive() || v.isSleeping() || v.isPassenger()) {
            return;
        }
        BlockPos home = homeSpot(v, level);
        if (home == null || home.distSqr(v.blockPosition()) <= (double) HOME_RANGE * HOME_RANGE) {
            AWAY.remove(v.getUUID());
            if (home != null) {
                HOME_FAILS.remove(v.getUUID()); // home again (walked, carried or given a bed here): log its next walk home
                MOVED_AWAY.remove(v.getUUID());
            }
            return; // at home, or nowhere to go
        }
        if (askedToBeHere(v)) {
            return; // a player wants it where it is
        }
        int max = Rescue.maxBlocks();
        if (max > 0 && home.distSqr(v.blockPosition()) > (double) max * max) {
            AWAY.remove(v.getUUID()); // taken far away by a player: it lives here now (a bed here makes it official)
            if (MOVED_AWAY.add(v.getUUID())) {
                McaAiExpansion.LOG.info("[home] {} is {} blocks from {}: over homeMaxBlocks ({}), so it stays where it is (a bed nearby makes this its home)",
                        v.getName().getString(), Math.round(Math.sqrt(home.distSqr(v.blockPosition()))), Relations.home(v).map(h -> h.getName()).orElse("home"), max);
            }
            return;
        }
        MOVED_AWAY.remove(v.getUUID());
        long day = level.getDayTime() / 24000L;
        long[] a = AWAY.computeIfAbsent(v.getUUID(), k -> new long[]{-1, 0});
        if (a[0] != day) {
            a[0] = day;
            a[1]++;
        }
        if (a[1] < nights) {
            return;
        }
        AWAY.remove(v.getUUID());
        Order o = new Order();
        o.home = true;
        o.dest = home;
        o.dim = level.dimension();
        o.stance = "home";
        o.target = "";
        o.where = Relations.home(v).map(h -> h.getName()).orElse("home");
        o.started = o.progress = level.getGameTime();
        ORDERS.put(v.getUUID(), o);
        v.getVillagerBrain().setMoveState(MoveState.MOVE, null);
        if (!HOME_FAILS.containsKey(v.getUUID())) {
            McaAiExpansion.LOG.info("[home] {} has been away from {} for {} nights ({} blocks): heading home", v.getName().getString(), o.where, nights,
                    Math.round(Math.sqrt(home.distSqr(v.blockPosition()))));
        }
    }

    /** Once a minute per villager: noted around noon each day; several days in the same few blocks and it is moved. */
    private static void unstick(VillagerEntityMCA v, ServerLevel level) {
        int days = com.mcaaiexpansion.Config.get(com.mcaaiexpansion.Config.LIFE_UNSTICK_DAYS::get, 3);
        long t = level.getDayTime() % 24000;
        if (!Rescue.enabled()) {
            STILL_AT.remove(v.getUUID());
            return;
        }
        if (days <= 0 || t < 5000 || t > 7000 || !v.isAlive() || v.isSleeping() || v.isPassenger() || ORDERS.containsKey(v.getUUID())) {
            return;
        }
        long day = level.getDayTime() / 24000L;
        BlockPos at = v.blockPosition();
        long[] s = STILL_AT.get(v.getUUID());
        if (s != null && s[0] == day) {
            if (s[4] >= days && Rescue.stuckLong(v, "in one place for " + s[4] + " days")) {
                STILL_AT.remove(v.getUUID()); // only if it really is closed in (looked at each minute until the window ends)
            }
            return;
        }
        if (askedToBeHere(v) || Seats.sitting(v) || !Patrols.route(v).isEmpty()) {
            STILL_AT.remove(v.getUUID()); // a player keeps it there, or it is on its patrol: not stuck
            return;
        }
        boolean same = s != null && s[0] == day - 1 && Math.abs(s[1] - at.getX()) <= STILL && Math.abs(s[2] - at.getY()) <= STILL && Math.abs(s[3] - at.getZ()) <= STILL;
        long count = same ? s[4] + 1 : 1;
        STILL_AT.put(v.getUUID(), new long[]{day, same ? s[1] : at.getX(), same ? s[2] : at.getY(), same ? s[3] : at.getZ(), count});
    }

    /** Its bed in this world, else the middle of its home village; null if it has neither here. */
    private static BlockPos homeSpot(VillagerEntityMCA v, ServerLevel level) {
        try {
            var bed = v.getResidency().getHome();
            if (bed.isPresent() && bed.get().dimension().equals(level.dimension())) {
                return bed.get().pos();
            }
            var village = Relations.home(v);
            if (village.isPresent()) { // looked up in this world's villages
                BlockPos square = SafeSpot.square(v, level); // not the top of whatever stands at the centre (a castle)
                if (square != null) {
                    return square;
                }
                Vec3i c = village.get().getCenter(); // far off, not loaded: the way there, the square is picked once near
                return new BlockPos(c.getX(), ground(level, c.getX(), c.getZ(), c.getY()), c.getZ());
            }
        } catch (Throwable ignored) {
            // MCA changed
        }
        return null;
    }

    /** Following, staying, posted, marching, working, building, on a date or an errand: a player wants it there. */
    private static boolean askedToBeHere(VillagerEntityMCA v) {
        MoveState ms = v.getVillagerBrain().getMoveState();
        Duties.Post post = Duties.post(v);
        return ms == MoveState.FOLLOW || ms == MoveState.STAY || post != null && post.owner() != null || Contracts.has(v)
                || com.mcaaiexpansion.build.Builds.activeJobOf(v).isPresent() || Lead.active(v) || Dates.active(v) || Plans.active(v) || Promises.walking(v);
    }

    // ---- where to ----

    private static BlockPos destination(VillagerEntityMCA v, ServerPlayer asker, String to, String[] where) {
        ServerLevel level = (ServerLevel) v.level();
        String t = ChatRouting.norm(to == null ? "" : to).replaceAll("^(to |the )+", "").trim();
        if (t.isEmpty() || t.equals("here") || t.equals("me") || t.equals("my position") || t.equals("where i am")) {
            where[0] = asker.getScoreboardName() + "'s position";
            return asker.blockPosition();
        }
        if (t.contains("look") || t.equals("there") || t.equals("that spot") || t.equals("over there")) {
            HitResult hit = asker.pick(160.0, 1.0F, false);
            if (hit instanceof BlockHitResult b && hit.getType() == HitResult.Type.BLOCK) {
                where[0] = "the spot " + asker.getScoreboardName() + " pointed at";
                return b.getBlockPos().above();
            }
            return null;
        }
        Matcher m = COORDS.matcher(t);
        if (m.find()) {
            int x = Integer.parseInt(m.group(1));
            if (m.group(3) != null) {
                where[0] = x + " " + m.group(2) + " " + m.group(3);
                return new BlockPos(x, Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)));
            }
            int z = Integer.parseInt(m.group(2));
            where[0] = x + " " + z;
            return new BlockPos(x, ground(level, x, z, v.getBlockY()), z);
        }
        ServerPlayer p = onlinePlayer(v, t);
        if (p != null) {
            where[0] = p.getScoreboardName();
            return p.blockPosition();
        }
        String name = t.replace(" village", "").replace("village of ", "").trim();
        Optional<net.conczin.mca.server.world.data.Village> village = VillageManager.get(level)
                .findVillages(vl -> vl.getName() != null && ChatRouting.norm(vl.getName()).equals(name)).findFirst();
        if (village.isEmpty()) {
            village = VillageManager.get(level).findVillages(vl -> vl.getName() != null && ChatRouting.norm(vl.getName()).contains(name) && name.length() >= 3).findFirst();
        }
        if (village.isPresent()) {
            where[0] = village.get().getName();
            BlockPos safe = SafeSpot.of(level, village.get()); // not the roof of whatever stands at its centre
            if (safe != null) {
                return safe;
            }
            Vec3i c = village.get().getCenter();
            return new BlockPos(c.getX(), ground(level, c.getX(), c.getZ(), c.getY()), c.getZ());
        }
        for (Rumours.Place pl : Rumours.placesFor(v)) {
            String pn = ChatRouting.norm(Rumours.name(pl.id));
            if (pn.contains(name) || name.contains(pn)) {
                where[0] = "the " + Rumours.name(pl.id);
                return new BlockPos(pl.x, ground(level, pl.x, pl.z, pl.y), pl.z);
            }
        }
        for (VillagerEntityMCA o : level.getEntitiesOfClass(VillagerEntityMCA.class, v.getBoundingBox().inflate(200))) {
            if (o != v && ChatRouting.norm(o.getName().getString()).startsWith(name)) {
                where[0] = o.getName().getString();
                return o.blockPosition();
            }
        }
        return null;
    }

    private static int ground(ServerLevel level, int x, int z, int fallback) {
        return level.isLoaded(new BlockPos(x, 0, z)) ? level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) : fallback;
    }

    private static ServerPlayer onlinePlayer(VillagerEntityMCA v, String name) {
        String n = ChatRouting.norm(name);
        if (n.isEmpty() || v.getServer() == null) {
            return null;
        }
        for (ServerPlayer p : v.getServer().getPlayerList().getPlayers()) {
            if (p.level() == v.level() && ChatRouting.norm(p.getScoreboardName()).equals(n)) {
                return p;
            }
        }
        return null;
    }

    public static void forgetVillager(UUID id) {
        ORDERS.remove(id);
        AWAY.remove(id);
        STILL_AT.remove(id);
    }

    public static void reset() {
        ORDERS.clear();
        AWAY.clear();
        STILL_AT.clear();
    }

    private March() {
    }
}
