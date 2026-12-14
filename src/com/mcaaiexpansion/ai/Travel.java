package com.mcaaiexpansion.ai;

import net.conczin.mca.entity.VillagerEntityMCA;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.WalkTarget;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Walking somewhere far. One long path usually fails, so far targets are walked in stretches of ~24 blocks. A villager
 * that gets nowhere for a minute is reported to Rescue, which decides (rarely) whether to help; nothing here teleports.
 */
public final class Travel {
    private record Progress(BlockPos dest, double dist, long since) {
    }

    /** fails: searches for this destination in a row that found no way; from: where the last one started. */
    private record Reach(BlockPos dest, long at, boolean ok, int fails, BlockPos from) {
    }

    private static final Map<UUID, Progress> PROGRESS = new ConcurrentHashMap<>();
    /** villager -> game time it was last sent somewhere (its path search is widened meanwhile) */
    private static final Map<UUID, Long> BOOSTED = new ConcurrentHashMap<>();
    private static final Map<UUID, Reach> REACH = new ConcurrentHashMap<>();
    private static final double WHOLE_WAY = 192;
    private static final float WHOLE_NODES = 8F;
    private static final String LONG_WALK = "long_walk";
    private static final double LONG_RANGE = 128;
    private static final float LONG_NODES = 4F; // most extra search steps, for the longest walks (10 made villager pathing a quarter of the server's time)

    /** Walk towards dest; returns true once within 'near' blocks. */
    public static boolean walk(VillagerEntityMCA v, BlockPos dest, float speed, double near) {
        ServerLevel level = (ServerLevel) v.level();
        double dist = Math.sqrt(v.blockPosition().distSqr(dest));
        if (dist <= near) {
            forget(v);
            return true;
        }
        long now = level.getGameTime();
        Progress pr = PROGRESS.get(v.getUUID());
        if (pr == null || !pr.dest().equals(dest) || dist < pr.dist() - 4) {
            PROGRESS.put(v.getUUID(), new Progress(dest, dist, now));
        } else if (now - pr.since() > 1200 && Rescue.stuck(v, "got nowhere on a walk to " + dest.toShortString())) {
            return false;
        }
        boost(v, now, dist);
        BlockPos target = dest;
        if (dist > 12 && !reachable(v, dest, now)) {
            Vec3 here = v.position();
            Vec3 step = here.add(Vec3.atBottomCenterOf(dest).subtract(here).normalize().scale(24));
            target = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, BlockPos.containing(step));
            if (target.getY() - v.getBlockY() > 10) {
                target = target.atY(v.getBlockY()); // a roof or tower on the way, not the ground: never sent up there
            }
        }
        v.getBrain().setMemory(MemoryModuleType.WALK_TARGET, new WalkTarget(target, speed, 2));
        return false;
    }

    /**
     * Vanilla only searches about the villager's follow range for a path, a few hundred steps at most, so from inside a
     * castle or a big house to a spot outside it usually finds nothing and the villager just stands at a wall. While it
     * walks somewhere for a task, its search reaches much further and tries many more steps, so it finds the way out
     * through doors, stairs and gates. Back to normal once it stops being sent anywhere.
     */
    /** A wider path search, as wide as the walk needs: short walks get none, the longest the most. */
    private static void boost(VillagerEntityMCA v, long now, double dist) {
        if (dist <= 16) {
            return; // vanilla's own search is plenty for a short walk
        }
        BOOSTED.put(v.getUUID(), now);
        double range = Math.min(LONG_RANGE, dist + 32);
        AttributeInstance a = v.getAttribute(Attributes.FOLLOW_RANGE);
        if (a != null) {
            double m = com.mcaaiexpansion.V.modifier(a, LONG_WALK);
            double base = a.getBaseValue();
            if (base < range && (Double.isNaN(m) || Math.abs(m - (range - base)) > 8)) {
                com.mcaaiexpansion.V.setModifier(a, LONG_WALK, range - base, false);
            }
        }
        v.getNavigation().setMaxVisitedNodesMultiplier(dist <= 48 ? 2F : LONG_NODES);
    }

    private static void unboost(VillagerEntityMCA v) {
        BOOSTED.remove(v.getUUID());
        REACH.remove(v.getUUID());
        AttributeInstance a = v.getAttribute(Attributes.FOLLOW_RANGE);
        if (a != null) {
            com.mcaaiexpansion.V.removeModifier(a, LONG_WALK);
        }
        v.getNavigation().resetMaxVisitedNodesMultiplier();
    }

    /** Whether one whole path to dest exists (checked again every 10 s, not every tick: a long search is not free). */
    private static boolean reachable(VillagerEntityMCA v, BlockPos dest, long now) {
        Reach r = REACH.get(v.getUUID());
        boolean same = r != null && r.dest().equals(dest);
        if (same) {
            // A search that finds no way is the dearest kind (it looks everywhere it may): after one, 10 s before the
            // next, then 20, 40 and at most 60 s. Back to 10 s once it has moved: from elsewhere there may be a way.
            long wait = r.ok() || !v.blockPosition().closerThan(r.from(), 16) ? 200 : Math.min(1200, 200L << Math.min(3, r.fails() - 1));
            if (now - r.at() < wait) {
                return r.ok();
            }
        }
        boolean ok;
        try {
            Path p = v.getNavigation().createPath(dest, 1);
            ok = p != null && p.canReach();
        } catch (Exception e) {
            ok = false;
        }
        REACH.put(v.getUUID(), new Reach(dest, now, ok, ok ? 0 : same ? r.fails() + 1 : 1, v.blockPosition()));
        return ok;
    }

    /**
     * The whole way to one of these spots, however roundabout, or null. A normal search only follows ways a little longer
     * than the straight line, so the gate on the far side of a castle is never found. This one looks much further, once,
     * for a walk someone is waiting on; never call it every tick.
     */
    static Path wholeWay(VillagerEntityMCA v, java.util.Set<BlockPos> spots) {
        AttributeInstance a = v.getAttribute(Attributes.FOLLOW_RANGE);
        if (a == null || spots.isEmpty()) {
            return null;
        }
        long t0 = System.nanoTime();
        Path p;
        try {
            com.mcaaiexpansion.V.setModifier(a, LONG_WALK, Math.max(0, WHOLE_WAY - a.getBaseValue()), false);
            v.getNavigation().setMaxVisitedNodesMultiplier(WHOLE_NODES);
            p = v.getNavigation().createPath(spots, 1);
        } finally {
            unboost(v);
        }
        boolean found = p != null && p.canReach();
        com.mcaaiexpansion.McaAiExpansion.LOG.info("[travel] {} looked for the whole way to {}: {} ({} ms)", v.getName().getString(), spots.iterator().next().toShortString(),
                found ? p.getNodeCount() + " steps" : "none", (System.nanoTime() - t0) / 1_000_000);
        return found ? p : null;
    }

    /** Our own walks that do not go through walk() (strolls, a spot for the night): the wide path search too. */
    public static void widen(VillagerEntityMCA v, double dist) {
        boost(v, v.level().getGameTime(), dist);
    }

    /**
     * Every second: a villager no longer sent anywhere gets its normal path search back, once its walk is over (the
     * widening lasts as long as the walk it was started for, a minute at most after the last order).
     */
    public static void tick(VillagerEntityMCA v) {
        Long last = BOOSTED.get(v.getUUID());
        if (last == null) {
            return;
        }
        long idle = v.level().getGameTime() - last;
        if (idle > 1200 || idle > 100 && !v.getBrain().hasMemoryValue(MemoryModuleType.WALK_TARGET)) {
            unboost(v);
        }
    }

    public static void forget(VillagerEntityMCA v) {
        PROGRESS.remove(v.getUUID());
        if (BOOSTED.containsKey(v.getUUID())) {
            unboost(v);
        }
    }

    /** World closed: forget per-villager state. */
    public static void reset() {
        PROGRESS.clear();
        BOOSTED.clear(); // the widening is a transient modifier: gone with the world
        REACH.clear();
    }

    /** A villager died or was removed: forget its state. */
    public static void forgetVillager(java.util.UUID id) {
        PROGRESS.remove(id);
        BOOSTED.remove(id);
        REACH.remove(id);
    }

    private Travel() {
    }
}
