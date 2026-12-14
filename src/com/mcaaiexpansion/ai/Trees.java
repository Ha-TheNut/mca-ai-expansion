package com.mcaaiexpansion.ai;

import net.conczin.mca.entity.VillagerEntityMCA;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * What a woodcutter counts as a tree, and what it fells. A tree is the logs connected to a bottom log that stands on
 * dirt-like ground, following bends and branches (acacia, big oak, modded trees), with natural leaves touching its
 * highest logs. Player-placed leaves don't count, so log walls, posts and houses are never felled.
 */
public final class Trees {
    private static final int MAX_LOGS = 96, MAX_REACH = 7;

    /** The bottom log of a tree? */
    public static boolean isTreeStart(ServerLevel level, BlockPos base) {
        if (!level.getBlockState(base).is(BlockTags.LOGS)) {
            return false;
        }
        BlockState below = level.getBlockState(base.below());
        if (below.is(BlockTags.LOGS) || !ground(below)) {
            return false;
        }
        List<BlockPos> logs = logs(level, base);
        if (logs.isEmpty() || logs.size() >= MAX_LOGS) {
            return false; // too big to be one tree: a log building
        }
        int top = logs.stream().mapToInt(BlockPos::getY).max().orElse(base.getY());
        for (BlockPos log : logs) {
            if (log.getY() < top - 1) {
                continue; // leaves have to be at the crown, not beside the trunk
            }
            for (BlockPos n : BlockPos.betweenClosed(log.offset(-1, -1, -1), log.offset(1, 1, 1))) {
                if (naturalLeaves(level.getBlockState(n))) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Every log of the tree standing on this bottom log, lowest first (empty if base isn't a log). */
    public static List<BlockPos> logs(ServerLevel level, BlockPos base) {
        List<BlockPos> out = new ArrayList<>();
        if (!level.getBlockState(base).is(BlockTags.LOGS)) {
            return out;
        }
        Set<BlockPos> seen = new HashSet<>();
        ArrayDeque<BlockPos> queue = new ArrayDeque<>();
        queue.add(base.immutable());
        seen.add(base.immutable());
        while (!queue.isEmpty() && out.size() < MAX_LOGS) {
            BlockPos p = queue.poll();
            out.add(p);
            for (BlockPos n : BlockPos.betweenClosed(p.offset(-1, 0, -1), p.offset(1, 1, 1))) {
                // only sideways and upwards from each log, and near the trunk: never down into a neighbouring tree's roots
                if (Math.abs(n.getX() - base.getX()) > MAX_REACH || Math.abs(n.getZ() - base.getZ()) > MAX_REACH) {
                    continue;
                }
                BlockPos k = n.immutable();
                if (!seen.contains(k) && level.isLoaded(k) && level.getBlockState(k).is(BlockTags.LOGS)) {
                    seen.add(k);
                    queue.add(k);
                }
            }
        }
        out.sort(Comparator.comparingInt(BlockPos::getY));
        return out;
    }

    /** Where a woodcutter goes to stand for the tree it is on. */
    private record Stand(BlockPos tree, BlockPos spot, boolean reachable, long at, long since) {
    }

    private static final java.util.Map<java.util.UUID, Stand> STANDS = new java.util.concurrent.ConcurrentHashMap<>();
    private static final long LOOK_AGAIN = 60, NO_WAY = 200;
    private static java.lang.reflect.Method markFailed;
    private static boolean looked;

    /**
     * MCA 7.8 walks to the bottom log itself. The game takes a solid target to mean the first free block above it, which for
     * a tree is on top of its leaves: never reachable, so MCA crosses the tree off at once and nothing gets chopped. This
     * gives it a place beside the trunk that can really be walked to. With none for 10 seconds the tree is crossed off.
     */
    public static BlockPos beside(VillagerEntityMCA v, BlockPos tree) {
        ServerLevel level = (ServerLevel) v.level();
        long now = level.getGameTime();
        Stand s = STANDS.get(v.getUUID());
        boolean same = s != null && s.tree().equals(tree) && now - s.at() < 1200;
        if (!same || !s.reachable() && now - s.at() > LOOK_AGAIN || !Roam.standable(level, s.spot())) {
            s = look(v, level, tree, now, same && !s.reachable() ? s.since() : now);
            if (s == null) {
                STANDS.remove(v.getUUID());
                return tree; // nowhere to stand: MCA's own way, which crosses it off
            }
            STANDS.put(v.getUUID(), s);
        }
        if (!s.reachable() && now - s.since() > NO_WAY) {
            STANDS.remove(v.getUUID());
            crossOff(v, tree, now);
        }
        return s.spot();
    }

    private static Stand look(VillagerEntityMCA v, ServerLevel level, BlockPos tree, long now, long since) {
        for (int r = 1; r <= 2; r++) { // right beside it, else a step away (MCA's axe reaches just over two blocks)
            List<BlockPos> spots = new ArrayList<>();
            for (BlockPos b : BlockPos.betweenClosed(tree.offset(-r, -1, -r), tree.offset(r, 1, r))) {
                if (b.distSqr(tree) <= (r == 1 ? 3 : 5) && Roam.standable(level, b)) {
                    spots.add(b.immutable());
                }
            }
            if (spots.isEmpty()) {
                continue;
            }
            Travel.widen(v, Math.sqrt(v.blockPosition().distSqr(tree)));
            net.minecraft.world.level.pathfinder.Path path = v.getNavigation().createPath(new HashSet<>(spots), 0);
            if (path != null && path.canReach()) {
                return new Stand(tree.immutable(), path.getTarget(), true, now, now);
            }
            spots.sort(Comparator.comparingDouble(b -> b.distSqr(v.blockPosition())));
            return new Stand(tree.immutable(), spots.get(0), false, now, since);
        }
        return null;
    }

    /** Tell MCA 7.8 this tree can't be got to, the way it notes that itself: it takes the next one. */
    private static void crossOff(VillagerEntityMCA v, BlockPos tree, long now) {
        try {
            if (!looked) {
                looked = true;
                markFailed = Class.forName(VillagerEntityMCA.class.getPackageName() + ".ai.brain.WalkTargetFailureMemory")
                        .getMethod("record", VillagerEntityMCA.class, BlockPos.class, long.class);
            }
            if (markFailed != null) {
                markFailed.invoke(null, v, tree, now);
            }
        } catch (Throwable t) {
            com.mcaaiexpansion.McaAiExpansion.warnOnce("tree:failed", "Could not cross a tree off", t);
        }
    }

    public static void forgetVillager(java.util.UUID id) {
        STANDS.remove(id);
    }

    public static void reset() {
        STANDS.clear();
    }

    static boolean ground(BlockState s) {
        return s.is(BlockTags.DIRT) || s.is(BlockTags.SAND) || s.is(Blocks.GRASS_BLOCK) || s.is(Blocks.MOSS_BLOCK)
                || s.is(Blocks.SNOW_BLOCK) || s.is(BlockTags.NYLIUM);
    }

    private static boolean naturalLeaves(BlockState s) {
        return s.is(BlockTags.LEAVES) && !(s.hasProperty(LeavesBlock.PERSISTENT) && s.getValue(LeavesBlock.PERSISTENT));
    }

    private Trees() {
    }
}
