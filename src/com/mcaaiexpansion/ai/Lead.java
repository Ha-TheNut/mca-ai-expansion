package com.mcaaiexpansion.ai;

import com.mcaaiexpansion.McaAiExpansion;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.MoveState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.WalkTarget;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A villager leading the way: it walks ahead to a place and the player comes along. It waits when they fall behind, and
 * says something once they are there. On a date it goes back to walking with them afterwards. Not saved: it is over in
 * minutes, and a player who leaves mid-way is simply followed again when they were on a date.
 */
public final class Lead {
    private static final class Trip {
        UUID player;
        BlockPos dest;
        String label;
        double near;
        boolean followed;     // it was following them before: it does again afterwards
        boolean waiting;
        long started, waitingSince, lastCloser;
        double closest;
        WalkTarget target;
        java.util.ArrayDeque<BlockPos> route = new java.util.ArrayDeque<>(); // a roundabout way: the corners still to pass
    }

    /** Where to, as the villager would call it. */
    private record Goal(BlockPos pos, String label, double near, java.util.List<BlockPos> route) {
        Goal(BlockPos pos, String label, double near) {
            this(pos, label, near, java.util.List.of());
        }
    }

    private static final Map<UUID, Trip> TRIPS = new ConcurrentHashMap<>();
    private static final double BEHIND = 10, CAUGHT_UP = 5, MAX_DIST = 160;
    private static final long WAIT_LIMIT = 1200, NO_WAY = 300, LONGEST = 6000, SAME_REPLY = 200, SETTLED = 120;
    private static final int SPOTS = 4, SPOTS_INSIDE = 24, STRETCH = 7;
    private static final double FAR_SEARCH = 72;
    private static final Set<String> ANYWHERE = Set.of("", "somewhere", "somewhere nice", "anywhere", "nice spot", "a nice spot", "walk", "a walk", "stroll", "a stroll", "surprise", "a surprise");
    private static final Set<String> HOME = Set.of("home", "my home", "your home", "my house", "your house", "my place", "your place");

    public static boolean active(VillagerEntityMCA v) {
        return TRIPS.containsKey(v.getUUID());
    }

    /** It set off only a moment ago: a "follow" in the same reply means the two go together, not that the leading is off. */
    static boolean justStarted(VillagerEntityMCA v) {
        Trip t = TRIPS.get(v.getUUID());
        return t != null && v.level().getGameTime() - t.started < SAME_REPLY;
    }

    /** For its prompt: what it is doing, or null. */
    static String status(VillagerEntityMCA v) {
        Trip t = TRIPS.get(v.getUUID());
        return t == null ? null : "leading the way to " + t.label;
    }

    /** The lead_to tool (server thread). */
    static String start(VillagerEntityMCA v, ServerPlayer p, String place) {
        String no = Policy.check(Policy.Order.FOLLOW, v, p);
        if (no != null) {
            return "refused: " + no;
        }
        if (v.isPassenger() && !Seats.sitting(v)) {
            return "refused: you are riding something; get off first";
        }
        if (Contracts.has(v) || com.mcaaiexpansion.build.Builds.activeJobOf(v).isPresent() || Duties.post(v) != null || March.active(v)) {
            return "refused: you are in the middle of work (" + Tools.doing(v) + ") and can't wander off";
        }
        ServerLevel level = (ServerLevel) v.level();
        String name = place == null ? "" : place.trim();
        Optional<Goal> goal = goal(v, level, name);
        if (goal.isEmpty()) {
            String known = Places.describe(v, 12);
            return "refused: you know no such place here. " + (known.isEmpty() ? "" : "You can lead them to: " + known + ". ")
                    + "Or use \"somewhere nice\" for a pleasant spot nearby. Don't say you are going anywhere unless this works";
        }
        Goal g = goal.get();
        double dist = Math.sqrt(v.blockPosition().distSqr(g.pos()));
        if (dist > g.near() && dist <= FAR_SEARCH && g.route().isEmpty() && !canWalk(v, g.pos())) {
            net.minecraft.world.level.pathfinder.Path way = Travel.wholeWay(v, Set.of(g.pos()));
            if (way == null) {
                return "refused: you can't think of a way to walk to " + g.label() + " from here (walls, a drop, or a gate that is shut). Tell them so";
            }
            g = new Goal(g.pos(), g.label(), g.near(), corners(way));
        }
        if (dist <= g.near()) {
            return "refused: you are already there (" + g.label() + ")";
        }
        if (dist > MAX_DIST) {
            return "refused: " + g.label() + " is too far to walk there together (" + (int) dist + " blocks)";
        }
        if (Seats.sitting(v)) {
            Seats.standUp(v);
        }
        Trip t = new Trip();
        t.player = p.getUUID();
        t.dest = g.pos();
        t.label = g.label();
        t.near = g.near();
        t.route.addAll(g.route());
        Trip before = TRIPS.get(v.getUUID());
        t.followed = Follows.following(v, p) || before != null && before.followed;
        t.started = level.getGameTime();
        t.lastCloser = t.started;
        t.closest = dist;
        if (v.getVillagerBrain().getMoveState() != MoveState.MOVE) {
            v.getVillagerBrain().setMoveState(MoveState.MOVE, p); // MCA's following would pull it back to the player
        }
        TRIPS.put(v.getUUID(), t);
        Plans.label(v, "Leading the way");
        McaAiExpansion.LOG.info("[lead] {} leads {} to {} at {} ({} blocks)", v.getName().getString(), p.getScoreboardName(), t.label, t.dest.toShortString(), (int) dist);
        return "you set off and lead " + p.getScoreboardName() + " to " + t.label + " (" + (int) dist + "m " + Places.compass(v.blockPosition(), t.dest)
                + "); you wait if they fall behind, and you will say something once you are both there";
    }

    private static Optional<Goal> goal(VillagerEntityMCA v, ServerLevel level, String name) {
        String n = name.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z' ]", " ").replaceAll("\\s+", " ").trim();
        if (HOME.contains(n)) {
            Optional<GlobalPos> home = v.getResidency().getHome();
            return home.filter(h -> h.dimension().equals(level.dimension())).map(h -> new Goal(h.pos(), "your home", 4));
        }
        if (ANYWHERE.contains(n)) {
            return nice(v, level);
        }
        return Places.find(v, name).map(x -> inside(v, level, x));
    }

    /**
     * A place to stand in this building that it can walk to. The middle of the box may be a table, a wall or thin air, and
     * a path there is never found even with the door wide open. One search looks for the way to all the spots at once.
     */
    private static Goal inside(VillagerEntityMCA v, ServerLevel level, Places.Place place) {
        BlockPos c = place.center();
        String label = "the " + place.label();
        int half = Math.max(2, Math.min(8, place.radius() - 6));
        java.util.List<BlockPos> spots = new java.util.ArrayList<>();
        for (BlockPos b : BlockPos.betweenClosed(c.offset(-half, -3, -half), c.offset(half, 2, half))) {
            if (level.isLoaded(b) && !level.canSeeSky(b) && Roam.standable(level, b)) {
                spots.add(b.immutable());
            }
        }
        spots.sort(java.util.Comparator.comparingDouble(b -> b.distSqr(c)));
        if (!spots.isEmpty()) {
            Travel.widen(v, Math.sqrt(v.blockPosition().distSqr(c)));
            net.minecraft.world.level.pathfinder.Path path = v.getNavigation().createPath(new java.util.HashSet<>(spots.subList(0, Math.min(SPOTS_INSIDE, spots.size()))), 1);
            if (path != null && path.canReach()) {
                return new Goal(path.getTarget(), label, 2.5);
            }
            java.util.Set<BlockPos> all = new java.util.LinkedHashSet<>(spots.subList(0, Math.min(SPOTS_INSIDE, spots.size())));
            if (v.blockPosition().distSqr(c) <= FAR_SEARCH * FAR_SEARCH) {
                path = Travel.wholeWay(v, all);
                if (path != null) {
                    return new Goal(path.getTarget(), label, 2.5, corners(path));
                }
                return new Goal(spots.get(0), label, 2.5); // start() looks once more at this one spot, then says there is no way
            }
            return new Goal(spots.get(0), label, 4); // far off: closer by there may be a way
        }
        return new Goal(c, label, 6);
    }

    private static boolean canWalk(VillagerEntityMCA v, BlockPos to) {
        Travel.widen(v, Math.sqrt(v.blockPosition().distSqr(to)));
        net.minecraft.world.level.pathfinder.Path p = v.getNavigation().createPath(to, 1);
        return p != null && p.canReach();
    }

    /** Every few steps of a way, so each stretch is an easy walk. */
    private static java.util.List<BlockPos> corners(net.minecraft.world.level.pathfinder.Path way) {
        java.util.List<BlockPos> out = new java.util.ArrayList<>();
        for (int i = STRETCH; i < way.getNodeCount() - 2; i += STRETCH) {
            out.add(way.getNodePos(i));
        }
        return out;
    }

    /** The best of a few spots it can really walk to: by the water, among flowers, with a view. */
    private static Optional<Goal> nice(VillagerEntityMCA v, ServerLevel level) {
        Goal best = null;
        int bestScore = -1;
        for (int i = 0; i < SPOTS; i++) {
            BlockPos spot = Roam.stroll(v, level);
            if (spot == null || spot.distSqr(v.blockPosition()) < 100) {
                continue;
            }
            boolean water = false;
            int flowers = 0;
            for (BlockPos b : BlockPos.betweenClosed(spot.offset(-7, -3, -7), spot.offset(7, 2, 7))) {
                if (!water && level.getFluidState(b).is(FluidTags.WATER)) {
                    water = true;
                } else if (level.getBlockState(b).is(BlockTags.FLOWERS)) {
                    flowers++;
                }
            }
            boolean view = level.canSeeSky(spot) && level.isLoaded(spot.offset(14, 0, 0))
                    && spot.getY() - level.getHeight(Heightmap.Types.OCEAN_FLOOR, spot.getX() + 14, spot.getZ()) > 10;
            int score = (water ? 3 : 0) + Math.min(3, flowers) + (view ? 3 : 0) + (level.canSeeSky(spot) ? 1 : 0);
            if (score > bestScore) {
                bestScore = score;
                best = new Goal(spot, view ? "a spot with a view" : water ? "a spot by the water" : flowers >= 2 ? "a spot among the flowers" : "a quiet spot you like", 3);
            }
        }
        return Optional.ofNullable(best);
    }

    /**
     * Every tick, after its brain chose where to go (Attention.tick): the way there wins over whatever else the day had in
     * mind. Returns true while it leads, so it does not stop and stand for a chat.
     */
    static boolean steer(VillagerEntityMCA v) {
        Trip t = TRIPS.get(v.getUUID());
        if (t == null || v.isSleeping() || v.getVillagerBrain().isPanicking() || Combat.fighting(v)) {
            return t != null;
        }
        if (t.waiting) {
            v.getBrain().eraseMemory(MemoryModuleType.WALK_TARGET);
            v.getNavigation().stop();
            if (v.level().getPlayerByUUID(t.player) instanceof ServerPlayer p) {
                v.getLookControl().setLookAt(p, 30.0F, 30.0F);
            }
        } else if (t.target != null && v.getBrain().getMemory(MemoryModuleType.WALK_TARGET).orElse(null) != t.target) {
            v.getBrain().setMemory(MemoryModuleType.WALK_TARGET, t.target);
        }
        return true;
    }

    /** Every 20 ticks per villager (server thread); nothing to do for one that leads nobody. */
    public static void tick(VillagerEntityMCA v) {
        Trip t = TRIPS.get(v.getUUID());
        if (t == null || !(v.level() instanceof ServerLevel level)) {
            return;
        }
        long now = level.getGameTime();
        ServerPlayer p = level.getServer().getPlayerList().getPlayer(t.player);
        if (p == null || p.level() != level || !p.isAlive()) {
            end(v, t, p, "they are gone");
            return;
        }
        if (v.getVillagerBrain().getMoveState() != MoveState.MOVE) {
            TRIPS.remove(v.getUUID()); // told to follow or to wait instead
            relabel(v);
            return;
        }
        if (v.isSleeping()) {
            end(v, t, p, "fell asleep");
            return;
        }
        if (v.getVillagerBrain().isPanicking() || Combat.fighting(v)) {
            t.lastCloser = now; // back to it afterwards
            return;
        }
        double behind = v.distanceTo(p);
        if (t.waiting ? behind > CAUGHT_UP : behind > BEHIND) {
            if (!t.waiting) {
                t.waiting = true;
                t.waitingSince = now;
            } else if (now - t.waitingSince > WAIT_LIMIT) {
                end(v, t, p, "they did not come along");
                return;
            }
            t.lastCloser = now;
            // close to the end: the last few steps are theirs to take
            if (Math.sqrt(v.blockPosition().distSqr(t.dest)) > t.near) {
                return;
            }
        } else {
            t.waiting = false;
        }
        while (!t.route.isEmpty() && v.blockPosition().closerThan(t.route.peek(), 3)) {
            t.route.poll();
            t.closest = Double.MAX_VALUE; // the next stretch may lead away from the place itself
            t.lastCloser = now;
        }
        BlockPos next = t.route.isEmpty() ? t.dest : t.route.peek();
        if (Travel.walk(v, next, 0.5F, t.route.isEmpty() ? t.near : 2.5) && t.route.isEmpty()) {
            if (behind <= BEHIND) {
                arrived(v, t, p);
            } else if (!t.waiting) {
                t.waiting = true;
                t.waitingSince = now;
            }
            return;
        }
        t.target = v.getBrain().getMemory(MemoryModuleType.WALK_TARGET).orElse(null);
        double left = Math.sqrt(v.blockPosition().distSqr(next));
        if (left < t.closest - 1.5) {
            t.closest = left;
            t.lastCloser = now;
        }
        // as near as it gets: the spot itself can be a step off the path, or the middle of a building with no way in from here
        double aside = Math.hypot(v.getX() - t.dest.getX() - 0.5, v.getZ() - t.dest.getZ() - 0.5);
        if (!t.waiting && t.route.isEmpty() && now - t.lastCloser > SETTLED && aside <= t.near + 4 && left <= t.near + 8) {
            arrived(v, t, p);
            return;
        }
        if (now - t.lastCloser > NO_WAY || now - t.started > LONGEST) {
            end(v, t, p, "found no way there");
            say(v, p, t, "You were leading " + p.getScoreboardName() + " to " + t.label + " but something is in the way (a wall, a drop) and there is no way to walk there from here. Admit it in your own way.", "Hm. I can't seem to find the way.",
                    "(You were leading " + p.getScoreboardName() + " to " + t.label + " but found no way there.)");
        }
    }

    private static void arrived(VillagerEntityMCA v, Trip t, ServerPlayer p) {
        end(v, t, p, "arrived");
        Dates.ledTo(v, p, t.label);
        v.getLookControl().setLookAt(p, 30.0F, 30.0F);
        say(v, p, t, "You have just led " + p.getScoreboardName() + " to " + t.label + " and you are both there now. Show it to them or say why you brought them here.", "Here we are.",
                "(You led " + p.getScoreboardName() + " to " + t.label + ", and you are both there now.)");
    }

    private static void say(VillagerEntityMCA v, ServerPlayer p, Trip t, String task, String fallback, String memory) {
        Dates.say(v, p, task, fallback, memory);
        ChatRouting.talking(p, v);
    }

    /** Over, one way or another. On a date, or if it was following them before, it walks with them again. */
    private static void end(VillagerEntityMCA v, Trip t, ServerPlayer p, String why) {
        TRIPS.remove(v.getUUID());
        Travel.forget(v);
        v.getBrain().eraseMemory(MemoryModuleType.WALK_TARGET);
        if (p != null && v.getVillagerBrain().getMoveState() == MoveState.MOVE && (t.followed || Dates.with(v, p))) {
            v.getVillagerBrain().setMoveState(MoveState.FOLLOW, p);
        } else if (p != null && p.level() == v.level() && p.distanceTo(v) <= BEHIND) {
            Attention.start(v.getUUID(), p.getUUID(), v.level().getGameTime() + 600); // stays with them a moment
        }
        relabel(v);
        McaAiExpansion.LOG.info("[lead] {} stopped leading to {}: {}", v.getName().getString(), t.label, why);
    }

    private static void relabel(VillagerEntityMCA v) {
        Plans.label(v, Dates.active(v) ? Dates.LABEL : "");
    }

    /** "Stop, let's not go there": the walk is off, the two stay together as they were. */
    static boolean calledOff(VillagerEntityMCA v, ServerPlayer p) {
        Trip t = TRIPS.get(v.getUUID());
        if (t == null || !t.player.equals(p.getUUID())) {
            return false;
        }
        end(v, t, p, "told to stop");
        return true;
    }

    /** Told to stop, go home or go about its day. */
    static void stop(VillagerEntityMCA v) {
        if (TRIPS.remove(v.getUUID()) != null) {
            Travel.forget(v);
            relabel(v);
        }
    }

    /** The player left the game: a villager on a date with them is found following them when they come back. */
    public static void playerLeft(ServerPlayer p) {
        for (Map.Entry<UUID, Trip> e : TRIPS.entrySet()) {
            if (e.getValue().player.equals(p.getUUID())) {
                if (p.serverLevel().getEntity(e.getKey()) instanceof VillagerEntityMCA v) {
                    end(v, e.getValue(), p, "they left the game");
                } else {
                    TRIPS.remove(e.getKey());
                }
            }
        }
    }

    public static void forgetVillager(UUID id) {
        TRIPS.remove(id);
    }

    public static void reset() {
        TRIPS.clear();
    }

    private Lead() {
    }
}
