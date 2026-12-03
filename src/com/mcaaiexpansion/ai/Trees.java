package com.mcaaiexpansion.ai;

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
