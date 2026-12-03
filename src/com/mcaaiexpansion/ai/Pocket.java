package com.mcaaiexpansion.ai;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayDeque;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Can a villager walk away from a spot, or is it closed in (a cellar without stairs, a pit, a cave, a roof with no way
 * down)? Walks the floor outwards like a villager would: one step up, three down, through wooden doors and water. Only
 * loaded chunks are read.
 */
public final class Pocket {
    private static final int OPEN = 2500; // spots reached: big enough to be the outside
    private static final int FAR = 48;    // blocks away: out

    private enum Result { OUT, CLOSED, UNKNOWN }

    /**
     * Certainly closed in (for "is it trapped?"): also counts ladders, and reaching the edge of the loaded chunks, as a
     * way out, so nobody is moved on a guess.
     */
    public static boolean closed(ServerLevel level, BlockPos from) {
        return flood(level, from, FAR, true, new LinkedHashSet<>()) == Result.CLOSED;
    }

    /** Certainly open (for "may someone be put here?"): villagers don't climb ladders, and not knowing is a no. */
    public static boolean open(ServerLevel level, BlockPos from) {
        return flood(level, from, FAR, false, new LinkedHashSet<>()) == Result.OUT;
    }

    /** Spots a villager can walk to from here, at most 'radius' away, nearest first. */
    static Set<BlockPos> around(ServerLevel level, BlockPos from, int radius) {
        Set<BlockPos> seen = new LinkedHashSet<>();
        flood(level, from, -radius, false, seen);
        return seen;
    }

    /**
     * Would something standing at base block a way through (a doorway, a gap, a narrow path)? The spots beside it have to
     * stay connected to each other close around it.
     */
    public static boolean blocksWay(ServerLevel level, BlockPos base) {
        Set<BlockPos> cells = new LinkedHashSet<>();
        Set<BlockPos> sides = new LinkedHashSet<>();
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                for (int dy = -1; dy <= 1 && (dx != 0 || dz != 0); dy++) {
                    BlockPos q = base.offset(dx, dy, dz);
                    if (!level.isLoaded(q) || !stands(level, q, false) || level.getBlockState(q).is(net.minecraft.world.level.block.Blocks.SCAFFOLDING)) {
                        continue;
                    }
                    cells.add(q);
                    if (Math.abs(dx) + Math.abs(dz) == 1) {
                        sides.add(q);
                    }
                }
            }
        }
        if (sides.size() <= 1) {
            return false; // a dead end
        }
        ArrayDeque<BlockPos> todo = new ArrayDeque<>();
        Set<BlockPos> seen = new LinkedHashSet<>();
        BlockPos first = sides.iterator().next();
        seen.add(first);
        todo.add(first);
        while (!todo.isEmpty()) {
            BlockPos p = todo.poll();
            for (Direction d : Direction.Plane.HORIZONTAL) {
                for (int dy = -1; dy <= 1; dy++) {
                    BlockPos q = p.relative(d).above(dy);
                    if (cells.contains(q) && seen.add(q)) {
                        todo.add(q);
                    }
                }
            }
        }
        return !seen.containsAll(sides);
    }

    /** far > 0: that far away is out; far < 0: never look further than that. */
    private static Result flood(ServerLevel level, BlockPos from, int far, boolean ladders, Set<BlockPos> seen) {
        ArrayDeque<BlockPos> todo = new ArrayDeque<>();
        BlockPos start = from.immutable();
        if (!level.isLoaded(start)) {
            return Result.UNKNOWN;
        }
        seen.add(start);
        todo.add(start);
        while (!todo.isEmpty()) {
            BlockPos p = todo.poll();
            boolean away = Math.abs(p.getX() - start.getX()) > Math.abs(far) || Math.abs(p.getZ() - start.getZ()) > Math.abs(far);
            if (far > 0 && away || seen.size() > OPEN) {
                return Result.OUT;
            }
            if (away) {
                seen.remove(p);
                continue;
            }
            for (Direction d : Direction.Plane.HORIZONTAL) {
                BlockPos side = p.relative(d);
                if (!level.isLoaded(side)) {
                    return Result.UNKNOWN;
                }
                for (int dy = 1; dy >= -3; dy--) {
                    if (dy == 1 && !free(level, p.above(2))) {
                        continue; // no headroom to step up
                    }
                    if (dy < 0 && !free(level, side.above(dy + 2))) {
                        break; // a floor or ceiling in between
                    }
                    BlockPos q = side.above(dy);
                    if (stands(level, q, ladders) && seen.add(q)) {
                        todo.add(q);
                    }
                }
            }
            if (climbs(level, p, ladders)) {
                for (BlockPos q : new BlockPos[]{p.above(), p.below()}) {
                    if (free(level, q) && seen.add(q)) {
                        todo.add(q);
                    }
                }
            }
        }
        return Result.CLOSED;
    }

    private static boolean stands(ServerLevel level, BlockPos p, boolean ladders) {
        if (!free(level, p) || !free(level, p.above())) {
            return false;
        }
        if (climbs(level, p, ladders)) {
            return true;
        }
        BlockPos b = p.below();
        // a fence or wall is too high to step onto
        return !free(level, b) && (ladders || step(level, b, level.getBlockState(b)));
    }

    /** Low enough to step onto (with something there at all). */
    public static boolean step(ServerLevel level, BlockPos p, BlockState st) {
        var shape = st.getCollisionShape(level, p);
        return !shape.isEmpty() && shape.max(Direction.Axis.Y) <= 1.0;
    }

    /** Swimming (or a ladder, where that counts): no floor needed. */
    private static boolean climbs(ServerLevel level, BlockPos p, boolean ladders) {
        return !level.getFluidState(p).isEmpty() || ladders && level.getBlockState(p).is(BlockTags.CLIMBABLE);
    }

    /** Room for a body: nothing solid there (a carpet is fine), or a door a villager opens. */
    private static boolean free(ServerLevel level, BlockPos p) {
        return free(level, p, level.getBlockState(p));
    }

    /** As above, if this block were there. */
    public static boolean free(ServerLevel level, BlockPos p, BlockState st) {
        if (st.is(BlockTags.CLIMBABLE) || st.getBlock() instanceof DoorBlock && st.is(BlockTags.WOODEN_DOORS)) {
            return true;
        }
        var shape = st.getCollisionShape(level, p);
        return shape.isEmpty() || shape.max(Direction.Axis.Y) <= 0.2;
    }

    private Pocket() {
    }
}
