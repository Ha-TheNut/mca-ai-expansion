package com.mcaaiexpansion.ai;

import com.mcaaiexpansion.McaAiExpansion;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.Saddleable;
import net.minecraft.world.entity.ai.behavior.EntityTracker;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.WalkTarget;
import net.minecraft.world.entity.animal.camel.Camel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.item.ProjectileWeaponItem;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Villagers get on and off mounts when asked: any saddled animal that lets a rider steer it, vanilla or modded (horses,
 * donkeys, mules, camels and modded mounts built the same way), or a seat in the speaker's own boat or camel. Whether a
 * modded animal can be steered is tested on the spot: if it only obeys players, the villager gets off again and says so.
 * Riding, the villager's own walking (following, marching, going places) steers the mount. Bowmen shoot from the saddle;
 * melee fighters get off to fight unless told to stay mounted. Riders stay on as long as they like; a mount left behind is
 * kept near that spot; passengers get off when the player does.
 */
public final class Mounts {
    private static final double SEARCH = 40, REACH = 2.5;
    private static final long WALK_LIMIT = 600, PASSENGER_GRACE = 100;

    private static final class Ride {
        UUID mount;
        UUID asker;
        boolean stay;          // stays mounted in a fight
        boolean passenger;     // a seat in someone else's boat or camel
        long since, aloneSince, freeSince, offAfter;
        boolean walking;       // still on the way to the mount
    }

    private static final Map<UUID, Ride> RIDES = new ConcurrentHashMap<>();
    /** mount -> villager on its way to it, so a group order takes different mounts */
    private static final Map<UUID, UUID> RESERVED = new ConcurrentHashMap<>();

    public static boolean riding(VillagerEntityMCA v) {
        return v.isPassenger() && !Seats.sitting(v);
    }

    /** For the prompt: what it is riding, or "". */
    public static String describe(VillagerEntityMCA v) {
        Ride r = RIDES.get(v.getUUID());
        if (riding(v)) {
            Entity m = v.getVehicle();
            boolean steers = v.getControlledVehicle() == m;
            return "You are riding " + (steers ? "" : "along on ") + what(m) + (steers ? ": wherever you walk, it carries you" : "") + ".";
        }
        if (r != null && r.walking) {
            return "You are on your way to get on a mount.";
        }
        return "";
    }

    private static String what(Entity e) {
        String type = e.getType().getDescription().getString().toLowerCase(Locale.ROOT);
        return e.hasCustomName() ? e.getCustomName().getString() + " (a " + type + ")" : "a " + type;
    }

    /** Get on a mount: the nearest free one, or one whose name or kind matches. Server thread. */
    public static String mount(VillagerEntityMCA v, ServerPlayer asker, String which, boolean stay, boolean borrow) {
        if (!(v.level() instanceof ServerLevel level)) {
            return "refused: not here";
        }
        if (v.isBaby() || Ages.child(v)) {
            return "refused: you are too small to ride on your own";
        }
        if (riding(v)) {
            return "you are already riding " + what(v.getVehicle());
        }
        if (Seats.sitting(v)) {
            Seats.standUp(v);
        }
        String want = which == null ? "" : ChatRouting.norm(which).replaceAll("\\b(the|a|an|my|your|nearest|closest|one|horse of)\\b", " ").trim();
        // a seat with the speaker: their boat or camel
        Entity theirs = asker != null ? asker.getVehicle() : null;
        if (theirs != null && (theirs instanceof Boat || theirs instanceof Camel) && theirs.getPassengers().size() < 2
                && (want.isEmpty() || matches(theirs, want) || want.contains("with") || want.contains("boat") || want.contains("camel"))) {
            if (v.distanceTo(theirs) <= 4 && v.startRiding(theirs, false)) {
                start(v, theirs, asker, stay, true);
                return "you got on " + what(theirs) + " with " + asker.getScoreboardName() + ", as a passenger";
            }
            if (v.distanceTo(theirs) <= SEARCH) {
                Ride r = start(v, theirs, asker, stay, true);
                r.walking = true;
                v.getBrain().setMemory(MemoryModuleType.WALK_TARGET, new WalkTarget(new EntityTracker(theirs, false), 0.7F, 1));
                return "you are walking over to get on " + what(theirs) + " with " + asker.getScoreboardName();
            }
        }
        List<Entity> found = level.getEntities(v, v.getBoundingBox().inflate(SEARCH), e -> free(e, v, asker, borrow) && (want.isEmpty() || matches(e, want)));
        if (found.isEmpty() && !borrow) {
            List<Entity> others = level.getEntities(v, v.getBoundingBox().inflate(SEARCH), e -> free(e, v, asker, true) && (want.isEmpty() || matches(e, want)));
            if (!others.isEmpty()) {
                Entity o = others.stream().min(Comparator.comparingDouble(v::distanceToSqr)).get();
                return "not yet: the only free saddled mount here is " + what(o) + ", and it belongs to " + owner(v, o) + ", not to the one asking. "
                        + "Say so. Taking someone else's animal is your own choice: if they insist and you trust and respect them enough, call mount again with borrow=true";
            }
        }
        if (found.isEmpty()) {
            boolean any = !level.getEntities(v, v.getBoundingBox().inflate(SEARCH), e -> e instanceof Saddleable && e.isAlive()).isEmpty();
            return "refused: there is no " + (want.isEmpty() ? "free saddled mount" : "free saddled " + want) + " near you"
                    + (any ? " (the ones here are unsaddled, taken, or belong to someone else)" : "") + ". Tell them";
        }
        Entity m = found.stream().min(Comparator.<Entity>comparingInt(e -> others(e, v, asker) ? 1 : 0).thenComparingDouble(v::distanceToSqr)).get();
        if (others(m, v, asker)) {
            String whose = owner(v, m);
            McaAiExpansion.LOG.info("[mount] {} borrows {}'s {} at {}'s word", v.getName().getString(), whose, what(m), asker == null ? "nobody" : asker.getScoreboardName());
            Diary.add(v, "you took " + whose + "'s " + what(m).replaceFirst("^a ", "") + " because " + (asker == null ? "you were told to" : asker.getScoreboardName() + " asked you to"));
        }
        RESERVED.put(m.getUUID(), v.getUUID());
        if (v.distanceTo(m) <= REACH + m.getBbWidth()) {
            return getOn(v, m, asker, stay);
        }
        Ride r = start(v, m, asker, stay, false);
        r.walking = true;
        v.getBrain().setMemory(MemoryModuleType.WALK_TARGET, new WalkTarget(new EntityTracker(m, false), 0.7F, 1));
        return "you are walking over to " + what(m) + " (" + (int) v.distanceTo(m) + " blocks) and will get on it";
    }

    private static boolean matches(Entity e, String want) {
        String type = ChatRouting.norm(e.getType().getDescription().getString());
        String id = net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).getPath().replace('_', ' ');
        String name = e.hasCustomName() ? ChatRouting.norm(e.getCustomName().getString()) : "";
        String w = Tools.singular(want);
        return type.contains(w) || id.contains(w) || !name.isEmpty() && (name.contains(w) || w.contains(name))
                || w.equals("horse") && (type.contains("donkey") || type.contains("mule")) || w.equals("mount") || w.equals("steed");
    }

    /** Another player's own animal (not the asker's, not its own). */
    private static boolean others(Entity e, VillagerEntityMCA v, ServerPlayer asker) {
        if (!(e instanceof OwnableEntity o) || o.getOwnerUUID() == null) {
            return false;
        }
        UUID owner = o.getOwnerUUID();
        if (asker != null && owner.equals(asker.getUUID()) || owner.equals(v.getUUID())) {
            return false;
        }
        return knownPlayer(v, owner); // tamed by nobody who plays here (a structure mod's stable horses): free to ride
    }

    /** Someone who has played on this server: in its player list, name cache or saved player data. */
    private static boolean knownPlayer(VillagerEntityMCA v, UUID id) {
        var server = v.getServer();
        if (server == null) {
            return true;
        }
        if (server.getPlayerList().getPlayer(id) != null) {
            return true;
        }
        var cache = server.getProfileCache();
        if (cache != null && cache.get(id).isPresent()) {
            return true;
        }
        return java.nio.file.Files.exists(server.getWorldPath(net.minecraft.world.level.storage.LevelResource.PLAYER_DATA_DIR).resolve(id + ".dat"));
    }

    private static String owner(VillagerEntityMCA v, Entity e) {
        UUID id = e instanceof OwnableEntity o ? o.getOwnerUUID() : null;
        if (id == null || v.getServer() == null) {
            return "someone";
        }
        ServerPlayer p = v.getServer().getPlayerList().getPlayer(id);
        if (p != null) {
            return p.getScoreboardName();
        }
        var cache = v.getServer().getProfileCache();
        return cache == null ? "another player" : cache.get(id).map(com.mojang.authlib.GameProfile::getName).orElse("another player");
    }

    /** A saddled mount nobody rides or is about to; another player's own animal only when borrowing. */
    private static boolean free(Entity e, VillagerEntityMCA v, ServerPlayer asker, boolean borrow) {
        if (!(e instanceof Saddleable s) || !s.isSaddled() || !e.isAlive() || !e.getPassengers().isEmpty() || !(e instanceof LivingEntity)) {
            return false;
        }
        UUID taken = RESERVED.get(e.getUUID());
        if (taken != null && !taken.equals(v.getUUID())) {
            return false;
        }
        return borrow || !others(e, v, asker);
    }

    private static Ride start(VillagerEntityMCA v, Entity m, ServerPlayer asker, boolean stay, boolean passenger) {
        Ride r = new Ride();
        r.mount = m.getUUID();
        r.asker = asker == null ? null : asker.getUUID();
        r.stay = stay;
        r.passenger = passenger;
        r.since = v.level().getGameTime();
        RIDES.put(v.getUUID(), r);
        return r;
    }

    private static String getOn(VillagerEntityMCA v, Entity m, ServerPlayer asker, boolean stay) {
        RESERVED.remove(m.getUUID());
        if (!v.startRiding(m, true)) {
            RIDES.remove(v.getUUID());
            return "refused: you could not get on " + what(m);
        }
        if (v.getControlledVehicle() != m) {
            v.stopRiding();
            RIDES.remove(v.getUUID());
            McaAiExpansion.LOG.info("[mount] {} cannot steer {}", v.getName().getString(), m.getType().getDescription().getString());
            return "refused: " + what(m) + " lets you sit on it but will not go where you want (it only obeys players). Tell them";
        }
        Ride r = start(v, m, asker, stay, false);
        if (m instanceof PathfinderMob pm) {
            pm.clearRestriction();
        }
        McaAiExpansion.LOG.info("[mount] {} got on {}", v.getName().getString(), what(m));
        return "you got on " + what(m) + "; it carries you wherever you walk (following, marching, going places)";
    }

    /** Get off, leaving a mount kept near where it was left. */
    public static String dismount(VillagerEntityMCA v) {
        RIDES.remove(v.getUUID());
        if (!riding(v)) {
            return "you were not riding anything";
        }
        Entity m = v.getVehicle();
        off(v, m);
        return "you got off " + what(m);
    }

    private static void off(VillagerEntityMCA v, Entity m) {
        boolean steered = v.getControlledVehicle() == m;
        v.stopRiding();
        if (steered && m instanceof PathfinderMob pm && m.getPassengers().isEmpty()) {
            pm.restrictTo(m.blockPosition(), 6); // waits about here instead of wandering off
        }
        McaAiExpansion.LOG.info("[mount] {} got off {}", v.getName().getString(), what(m));
    }

    /** Every 20 ticks per villager (server thread). */
    public static void tick(VillagerEntityMCA v) {
        Ride r = RIDES.get(v.getUUID());
        if (r == null && !riding(v)) {
            return;
        }
        long now = v.level().getGameTime();
        if (r == null) { // riding after a restart: carry on with default rules
            r = start(v, v.getVehicle(), null, false, v.getControlledVehicle() != v.getVehicle());
        }
        if (r.walking) {
            Entity m = v.level() instanceof ServerLevel l ? l.getEntity(r.mount) : null;
            if (m == null || !m.isAlive() || now - r.since > WALK_LIMIT || !r.passenger && !m.getPassengers().isEmpty()) {
                RIDES.remove(v.getUUID());
                if (m != null) {
                    RESERVED.remove(m.getUUID());
                }
                return;
            }
            if (v.distanceTo(m) <= REACH + m.getBbWidth()) {
                if (r.passenger) {
                    r.walking = !v.startRiding(m, false);
                } else {
                    ServerPlayer asker = r.asker == null || v.getServer() == null ? null : v.getServer().getPlayerList().getPlayer(r.asker);
                    String said = getOn(v, m, asker, r.stay);
                    if (said.startsWith("refused") && asker != null) {
                        Brain.event(asker, v, "you went to get on " + what(m) + " but " + said.substring(9) + ".");
                    }
                }
            } else if (now % 60 < 20) {
                v.getBrain().setMemory(MemoryModuleType.WALK_TARGET, new WalkTarget(new EntityTracker(m, false), 0.7F, 1));
            }
            return;
        }
        if (!riding(v)) {
            RIDES.remove(v.getUUID());
            return;
        }
        Entity m = v.getVehicle();
        if (v.isSleeping() || !m.isAlive()) {
            dismount(v);
            return;
        }
        if (r.passenger) { // with someone in their boat or camel: off again when they are
            boolean player = m.getPassengers().stream().anyMatch(p -> p instanceof Player);
            if (!player) {
                if (r.aloneSince == 0) {
                    r.aloneSince = now;
                } else if (now - r.aloneSince > PASSENGER_GRACE) {
                    dismount(v);
                }
            } else {
                r.aloneSince = 0;
            }
            return;
        }
        LivingEntity target = v.getTarget(); // riders fight from the saddle: swords and bows alike
        // Under orders (following, waiting, marching, a plan, work, a fight): stays in the saddle for as long as that lasts.
        var ms = v.getVillagerBrain().getMoveState();
        if (ms == net.conczin.mca.entity.ai.MoveState.FOLLOW || ms == net.conczin.mca.entity.ai.MoveState.STAY || March.active(v) || Plans.active(v)
                || target != null || Contracts.has(v) || com.mcaaiexpansion.build.Builds.activeJobOf(v).isPresent()) {
            r.freeSince = 0;
            return;
        }
        // Left to itself: it rides on a while, and gets off when it feels like it, but only back in its own village,
        // so the horse is not abandoned out in the wilds.
        if (r.freeSince == 0) {
            r.freeSince = now;
            r.offAfter = 2400 + v.getRandom().nextInt(9600); // 2 to 10 minutes
        }
        var village = Relations.home(v);
        if (village.isEmpty()) {
            return; // no village to take it back to: keeps riding
        }
        if (!village.get().isWithinBorder(v)) {
            if (now % 100 < 20) {
                net.minecraft.core.Vec3i c = village.get().getCenter();
                v.getBrain().setMemory(MemoryModuleType.WALK_TARGET, new WalkTarget(new net.minecraft.core.BlockPos(c.getX(), c.getY(), c.getZ()), 0.6F, 6));
            }
            return;
        }
        if (now - r.freeSince > r.offAfter) {
            dismount(v);
        }
    }

    public static void forgetVillager(UUID id) {
        RIDES.remove(id);
        RESERVED.values().removeIf(id::equals);
    }

    public static void reset() {
        RIDES.clear();
        RESERVED.clear();
    }

    private Mounts() {
    }
}
