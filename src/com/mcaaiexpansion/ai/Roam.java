package com.mcaaiexpansion.ai;

import com.mcaaiexpansion.Config;
import com.mcaaiexpansion.McaAiExpansion;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.Chore;
import net.conczin.mca.entity.ai.MoveState;
import net.conczin.mca.server.world.data.Village;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.WalkTarget;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.pathfinder.Path;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Idle villagers explore their town now and then instead of all drifting to the same spot. Villagers with no work
 * (nitwits, jobless, or with a job site they cannot use) only stroll a few blocks at a time and slowly gather wherever
 * strolling leads, often up on towers and walls. Every 10 to 20 minutes in the day, an idle villager picks a spot 12 to 40
 * blocks away, at ground level if it can get there (the lowest open-air spot in that column, never a roof or wall top),
 * else indoors on the way down, that it can walk to (no teleporting), within 64 blocks of its village centre.
 * At dusk, a villager with no bed picks its own spot for the night, under a roof if it can, at least 5 blocks from the
 * spot of anyone else, and stays around it until dawn. Some of the day walks go to stand near the villager's crush
 * instead (no extra checks: only when a walk is due anyway). Anything else it is doing wins.
 */
public final class Roam {
    /** Where it spends tonight and how the walk there is going. Server thread only. */
    private static final class Spot {
        final ResourceKey<Level> dimension;
        final long chosen;
        BlockPos pos, last;
        boolean arrived, settled;
        double best;
        long progress, seen, walked;

        Spot(ResourceKey<Level> dimension, BlockPos pos, long now, BlockPos from) {
            this.dimension = dimension;
            this.pos = pos;
            this.chosen = now;
            this.last = from;
            this.best = Double.MAX_VALUE;
            this.progress = now;
            this.seen = now;
            this.walked = now - WALK_EVERY;
        }
    }

    /** What went wrong so far tonight. Gone at dawn. */
    private static final class Night {
        final List<BlockPos> bad = new ArrayList<>();
        int fails;
    }

    private static final Map<UUID, Long> NEXT = new ConcurrentHashMap<>();
    private static final Map<UUID, Spot> SPOTS = new ConcurrentHashMap<>();
    private static final Map<UUID, Long> RETRY = new ConcurrentHashMap<>();
    private static final Map<UUID, Night> NIGHTS = new ConcurrentHashMap<>();
    private static final int MIN_DIST = 12, MAX_DIST = 40, VILLAGE_RANGE = 64, GROUND_TRIES = 3, INDOOR_TRIES = 2;
    private static final int NIGHT_MIN_DIST = 6, NIGHT_MAX_DIST = 28, NIGHT_TRIES = 5, NIGHT_GAP = 5;
    private static final int CRUSH_TRIES = 3, FALLBACK_TRIES = 3, MIN_PARTIAL = 6;
    private static final long GIVE_UP = 3600, NO_ROUTE_RETRY = 1200; // 3 minutes to get there; a minute before trying again
    private static final long STALL = 900, WALK_EVERY = 200, STALE = 200; // 45 s without getting anywhere = stuck
    private static final int MAX_FAILS = 3, BAD_GAP = 4;
    private static long lastSearch = -1; // server thread: at most one villager looks for a route per tick

    /** Every 40 ticks per villager (server thread). */
    public static void tick(VillagerEntityMCA v) {
        if (!Config.get(Config.ROAM_ENABLED::get, true) || !(v.level() instanceof ServerLevel level)) {
            return;
        }
        long now = level.getGameTime();
        Long next = NEXT.get(v.getUUID());
        if (next == null) {
            NEXT.put(v.getUUID(), now + interval(v)); // spread out: nobody goes on the first tick after loading
            next = Long.MAX_VALUE;
        }
        if (Rest.night(level)) {
            if (now >= next) {
                NEXT.put(v.getUUID(), now + interval(v)); // so that not everyone sets off together at dawn
            }
            night(v, level, now);
            return;
        }
        SPOTS.remove(v.getUUID());
        RETRY.remove(v.getUUID());
        NIGHTS.remove(v.getUUID());
        if (now < next || lastSearch == now) {
            return;
        }
        NEXT.put(v.getUUID(), now + interval(v));
        Crushes.mayReturn(v, level); // at most once per in-game day
        Loyalty.daily(v, level); // the same
        Secrets.daily(v, level); // only does anything for villagers married to a player, once per in-game day
        if (busy(v) || v.getBrain().hasMemoryValue(MemoryModuleType.WALK_TARGET) || level.getNearestPlayer(v, 96) == null) {
            return; // nobody near to see it: not worth a path search
        }
        lastSearch = now;
        if (Dates.maybeVillagerDate(v, level)) {
            return; // two who fancy each other go off together
        }
        Secrets.Linger linger = Secrets.linger(v, level);
        if (linger != null) {
            if (v.distanceTo(linger.who()) <= linger.gap() + 2) {
                return;
            }
            BlockPos near = nearCrush(v, level, linger.who(), linger.gap());
            if (near != null) {
                v.getBrain().setMemory(MemoryModuleType.WALK_TARGET, new WalkTarget(near, 0.45F, 1));
                log("{} lingers near {} at {}", v, linger.who().getName().getString(), near.toShortString());
                return;
            }
        }
        VillagerEntityMCA crush = Crushes.drift(v, level);
        if (crush != null) {
            int gap = Crushes.driftGap(v);
            if (v.distanceTo(crush) <= gap + 2) {
                log("{} stays near {}{}", v, crush.getName().getString(), "");
                return; // already where it wants to be
            }
            BlockPos near = nearCrush(v, level, crush, gap);
            if (near != null) {
                v.getBrain().setMemory(MemoryModuleType.WALK_TARGET, new WalkTarget(near, 0.45F, 1));
                log("{} drifts over to {} at {}", v, crush.getName().getString(), near.toShortString());
                return;
            }
        }
        BlockPos target = pick(v, level, null);
        if (target != null) {
            v.getBrain().setMemory(MemoryModuleType.WALK_TARGET, new WalkTarget(target, 0.45F, 2));
            log("{} walks from {} to {}", v, v.blockPosition().toShortString(), target.toShortString());
        } else {
            Rescue.watch(v);
            log("{} found no route from {}", v, v.blockPosition().toShortString(), "");
        }
    }

    /** A villager with no bed keeps to a spot of its own until dawn. After a few failed walks it settles where it is. */
    private static void night(VillagerEntityMCA v, ServerLevel level, long now) {
        UUID id = v.getUUID();
        var bed = v.getResidency().getHome();
        if (bed.isPresent() && bed.get().dimension().equals(level.dimension())) {
            SPOTS.remove(id); // MCA's bedtime takes it from here
            RETRY.remove(id);
            NIGHTS.remove(id);
            return;
        }
        if (busy(v) || level.getNearestPlayer(v, 96) == null) {
            return;
        }
        Spot s = SPOTS.get(id);
        if (s != null && !s.dimension.equals(level.dimension())) {
            SPOTS.remove(id); // moved world: a fresh start
            NIGHTS.remove(id);
            s = null;
        }
        if (s == null) {
            if (now < RETRY.getOrDefault(id, 0L) || lastSearch == now) {
                return;
            }
            lastSearch = now;
            Night tried = NIGHTS.computeIfAbsent(id, k -> new Night());
            BlockPos spot = pick(v, level, tried);
            if (spot == null) {
                Rescue.watch(v);
                log("{} has no bed and found no route for the night from {}", v, v.blockPosition().toShortString(), "");
                failed(v, level, tried, null, now);
                return;
            }
            RETRY.remove(id);
            s = new Spot(level.dimension(), spot, now, v.blockPosition());
            s.best = Math.sqrt(v.blockPosition().distSqr(spot));
            SPOTS.put(id, s);
            log("{} has no bed and goes from {} to {} for the night", v, v.blockPosition().toShortString(), spot.toShortString());
        }
        double d = v.blockPosition().distSqr(s.pos);
        if (s.settled) {
            if (d > 64) {
                s.pos = v.blockPosition(); // something moved it: its claim moves too, with no path search
            }
            return;
        }
        if (now - s.seen > STALE) {
            s.progress = now; // it was busy with something else: that was not being stuck
        }
        s.seen = now;
        double dist = Math.sqrt(d);
        if (dist < s.best - 1 || v.blockPosition().distSqr(s.last) >= 2) {
            s.progress = now; // getting closer, or at least on the move (a route can lead away first)
        }
        s.best = Math.min(s.best, dist);
        s.last = v.blockPosition();
        if (!s.arrived && d <= 9) {
            s.arrived = true;
            NIGHTS.remove(id);
        }
        if (!s.arrived && (now - s.progress > STALL || now - s.chosen > GIVE_UP)) {
            if (d <= 25) { // close enough
                s.arrived = true;
                NIGHTS.remove(id);
            } else {
                BlockPos target = s.pos;
                v.getBrain().getMemory(MemoryModuleType.WALK_TARGET)
                        .filter(w -> w.getTarget().currentBlockPosition().equals(target))
                        .ifPresent(w -> v.getBrain().eraseMemory(MemoryModuleType.WALK_TARGET));
                SPOTS.remove(id);
                Rescue.watch(v);
                log("{} could not get to {} from {}", v, target.toShortString(), v.blockPosition().toShortString());
                failed(v, level, NIGHTS.computeIfAbsent(id, k -> new Night()), target, now);
                return;
            }
        }
        if (d > (s.arrived ? 64 : 9) && now - s.walked >= WALK_EVERY && !v.getBrain().hasMemoryValue(MemoryModuleType.WALK_TARGET)) {
            s.walked = now;
            v.getBrain().setMemory(MemoryModuleType.WALK_TARGET, new WalkTarget(s.pos, 0.5F, 1));
        }
    }

    /** One more failed walk tonight: try elsewhere after a while, or after a few of them stay put until dawn. */
    private static void failed(VillagerEntityMCA v, ServerLevel level, Night tried, BlockPos bad, long now) {
        UUID id = v.getUUID();
        if (bad != null) {
            tried.bad.add(bad);
        }
        if (++tried.fails < MAX_FAILS) {
            RETRY.put(id, now + NO_ROUTE_RETRY / 2 + v.getRandom().nextInt((int) NO_ROUTE_RETRY / 2));
            return;
        }
        if (Rescue.stuckLong(v, "no way to anywhere for the night")) {
            NIGHTS.remove(id);
            RETRY.remove(id);
            return; // it picks a spot from there
        }
        Spot here = new Spot(level.dimension(), v.blockPosition(), now, v.blockPosition());
        here.arrived = true;
        here.settled = true;
        SPOTS.put(id, here);
        RETRY.remove(id);
        NIGHTS.remove(id);
        log("{} looks boxed in at {} and settles there for the night ({})", v, v.blockPosition().toShortString(), MAX_FAILS + " failed walks");
    }

    private static void log(String format, VillagerEntityMCA v, String a, String b) {
        if (Config.get(Config.ROAM_LOG::get, false)) {
            McaAiExpansion.LOG.info("[roam] " + format, v.getName().getString(), a, b);
        }
    }

    private static long interval(VillagerEntityMCA v) {
        int min = Config.get(Config.ROAM_MINUTES::get, 10);
        return (long) (((long) min * 1200 + v.getRandom().nextInt(Math.max(1, min * 1200))) * Quirks.walkFactor(v)); // keeps fit: more walks
    }

    /** Somewhere in town for a walk by day, or null. */
    static BlockPos stroll(VillagerEntityMCA v, ServerLevel level) {
        return pick(v, level, null);
    }

    static boolean busy(VillagerEntityMCA v) {
        if (!v.isAlive() || v.isSleeping() || v.isPassenger() || v.isGuard()) {
            return true;
        }
        var brain = v.getVillagerBrain();
        if (brain.getMoveState() != MoveState.MOVE || brain.isPanicking()) {
            return true;
        }
        Chore job = brain.getCurrentJob();
        if (job != null && job != Chore.NONE) {
            return true;
        }
        return Infirmary.resting(v) || Leftovers.active(v) || Sickness.treating(v)
                || Lead.active(v) || Dates.active(v) || Plans.active(v) || Promises.walking(v) || Contracts.has(v) || com.mcaaiexpansion.build.Builds.activeJobOf(v).isPresent() || Duties.post(v) != null || Duties.fetching(v) || March.active(v)
                || Attention.get(v.getUUID()) != null || Combat.fighting(v) || Seats.sitting(v) || Rest.resting(v)
                || v.getBrain().hasMemoryValue(MemoryModuleType.ATTACK_TARGET);
    }

    /**
     * A spot to walk to; tonight's failures are passed in for a night spot, null for a day walk. Never somewhere it
     * could not leave again (down onto a castle wall, into a pit).
     */
    private static BlockPos pick(VillagerEntityMCA v, ServerLevel level, Night tonight) {
        boolean forNight = tonight != null;
        Optional<Village> home = Relations.home(v);
        BlockPos centre = null;
        if (home.isPresent()) {
            Vec3i c = home.get().getCenter();
            centre = new BlockPos(c.getX(), v.getBlockY(), c.getZ());
        }
        int near = forNight ? NIGHT_MIN_DIST : MIN_DIST, far = forNight ? NIGHT_MAX_DIST : MAX_DIST;
        int tries = forNight ? NIGHT_TRIES : GROUND_TRIES + INDOOR_TRIES;
        for (int i = 0; i < tries; i++) {
            double a = v.getRandom().nextDouble() * Math.PI * 2;
            int d = near + v.getRandom().nextInt(far - near + 1);
            int x = v.getBlockX() + (int) Math.round(Math.cos(a) * d);
            int z = v.getBlockZ() + (int) Math.round(Math.sin(a) * d);
            if (centre != null && Math.abs(x - centre.getX()) + Math.abs(z - centre.getZ()) > VILLAGE_RANGE * 1.4) {
                continue; // stays in town
            }
            boolean groundOnly = !forNight && (Quirks.indoorsy(v) ? i >= INDOOR_TRIES : i < GROUND_TRIES); // indoor types look indoors first
            BlockPos spot = column(v, level, x, z, v.getBlockY(), groundOnly);
            if (spot == null || forNight && !free(level, spot, tonight)) {
                continue;
            }
            BlockPos end = walkableTowards(v, spot);
            if (end != null && !(forNight && (!free(level, end, tonight) || !sheltered(level, end))) && !Pocket.closed(level, end)) {
                return end;
            }
        }
        for (int i = 0; i < FALLBACK_TRIES; i++) { // castles and towers: let the game pick somewhere it can actually walk to
            net.minecraft.world.phys.Vec3 r = net.minecraft.world.entity.ai.util.LandRandomPos.getPos(v, forNight ? 16 : 24, 8);
            if (r == null) {
                continue;
            }
            BlockPos end = walkableTowards(v, BlockPos.containing(r));
            if (end != null && !(forNight && (!free(level, end, tonight) || !sheltered(level, end))) && !Pocket.closed(level, end)) {
                return end;
            }
        }
        if (forNight && home.isPresent()) {
            // nothing roofed close by: into the nearest building of the village (seven villagers sleeping out in a castle
            // courtyard were killed by zombies in one night)
            List<net.conczin.mca.server.world.data.Building> bs = new ArrayList<>(home.get().getBuildings().values());
            bs.sort((p, q) -> Double.compare(p.getCenter().distSqr(v.blockPosition()), q.getCenter().distSqr(v.blockPosition())));
            for (int i = 0; i < Math.min(6, bs.size()); i++) {
                BlockPos end = walkableTowards(v, bs.get(i).getCenter());
                if (end != null && free(level, end, tonight) && sheltered(level, end) && !Pocket.closed(level, end)) {
                    return end;
                }
            }
        }
        return null;
    }

    /** Under a roof: no open sky above (rain and the night's monsters stay off). */
    private static boolean sheltered(ServerLevel level, BlockPos pos) {
        return !level.canSeeSky(pos.above());
    }

    /** The spot if it can be reached, else as far towards it as the villager can get, if that is a real walk. */
    private static BlockPos walkableTowards(VillagerEntityMCA v, BlockPos spot) {
        Travel.widen(v, Math.sqrt(v.blockPosition().distSqr(spot))); // the long way round a castle wall is still a way: search far enough to find it
        Path path = v.getNavigation().createPath(spot, 1);
        if (path == null) {
            return null;
        }
        if (path.canReach()) {
            return spot;
        }
        var last = path.getEndNode();
        if (last == null) {
            return null;
        }
        BlockPos end = last.asBlockPos();
        // a path that stops short usually stops at a wall, where the villager would stand facing it: only good enough
        // when it gets right up to the spot
        return end.distSqr(spot) <= 9 && end.distSqr(v.blockPosition()) >= MIN_PARTIAL * MIN_PARTIAL ? end : null;
    }

    /** A place to stand about gap blocks from the crush, on its level, that the villager can walk to. */
    private static BlockPos nearCrush(VillagerEntityMCA v, ServerLevel level, net.minecraft.world.entity.Entity crush, int gap) {
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (int i = 0; i < CRUSH_TRIES; i++) {
            double a = v.getRandom().nextDouble() * Math.PI * 2;
            double d = gap + v.getRandom().nextDouble();
            int x = crush.getBlockX() + (int) Math.round(Math.cos(a) * d);
            int z = crush.getBlockZ() + (int) Math.round(Math.sin(a) * d);
            if (!level.isLoaded(new BlockPos(x, crush.getBlockY(), z))) {
                continue;
            }
            for (int y = crush.getBlockY() + 2; y >= crush.getBlockY() - 3; y--) {
                p.set(x, y, z);
                if (standable(level, p)) {
                    BlockPos end = walkableTowards(v, p.immutable());
                    if (end != null) {
                        return end;
                    }
                    break;
                }
            }
        }
        return null;
    }

    /** Nobody else is there and this villager has not already failed to reach it tonight. */
    private static boolean free(ServerLevel level, BlockPos spot, Night tonight) {
        for (BlockPos b : tonight.bad) {
            if (b.distSqr(spot) < BAD_GAP * BAD_GAP) {
                return false;
            }
        }
        return !claimed(level, spot);
    }

    /** Someone else already spends the night right there? */
    private static boolean claimed(ServerLevel level, BlockPos spot) {
        for (Spot s : SPOTS.values()) {
            if (s.dimension.equals(level.dimension()) && s.pos.distSqr(spot) < NIGHT_GAP * NIGHT_GAP) {
                return true;
            }
        }
        return false;
    }

    /**
     * A place to stand in this column, from a little above the villager to 48 below: the lowest open-air one (streets, not
     * roofs or wall tops), or with groundOnly false a random one under a roof if there is any.
     */
    private static BlockPos column(VillagerEntityMCA v, ServerLevel level, int x, int z, int y, boolean groundOnly) {
        if (!level.isLoaded(new BlockPos(x, y, z))) {
            return null;
        }
        BlockPos lowest = null;
        List<BlockPos> roofed = new ArrayList<>();
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (int yy = y + 4; yy >= Math.max(level.getMinBuildHeight() + 1, y - 48); yy--) {
            p.set(x, yy, z);
            if (standable(level, p)) {
                if (level.canSeeSky(p)) {
                    lowest = p.immutable(); // keep going down: the lowest one is the street
                } else {
                    roofed.add(p.immutable());
                }
            }
        }
        return groundOnly || roofed.isEmpty() ? lowest : roofed.get(v.getRandom().nextInt(roofed.size()));
    }

    static boolean standable(ServerLevel level, BlockPos p) {
        BlockState below = level.getBlockState(p.below());
        return below.isFaceSturdy(level, p.below(), Direction.UP) && level.getBlockState(p).getCollisionShape(level, p).isEmpty()
                && level.getBlockState(p.above()).getCollisionShape(level, p.above()).isEmpty()
                && level.getFluidState(p).isEmpty() && level.getFluidState(p.below()).isEmpty();
    }

    public static void forgetVillager(UUID id) {
        NEXT.remove(id);
        SPOTS.remove(id);
        RETRY.remove(id);
        NIGHTS.remove(id);
    }

    public static void reset() {
        NEXT.clear();
        SPOTS.clear();
        RETRY.clear();
        NIGHTS.clear();
        lastSearch = -1;
    }

    private Roam() {
    }
}
