package com.mcaaiexpansion.ai;

import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.server.world.data.Building;
import net.conczin.mca.server.world.data.Village;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Safe places, found by themselves: the ground by the village bell (its square), beside the villager's own bed, or in a
 * village building. Each is checked block by block before use: a full floor, nothing harmful, no drop within two
 * blocks, and a way to walk off into the open. Never "the highest block at the village centre": with a castle in the
 * middle that is its roof, and villagers sent or teleported there fell to their deaths.
 */
public final class SafeSpot {
    private record Found(BlockPos at, long when) { // at = null: looked, found none
    }

    private static final Map<String, Found> VILLAGE = new ConcurrentHashMap<>();
    private static final long FRESH = 6000;
    private static final int OPEN_CHECKS = 3; // full checks per place (each may look at a few thousand blocks)

    /** Every check at once; chunks not loaded = no. */
    public static boolean good(ServerLevel level, BlockPos p) {
        return firm(level, p) && Pocket.open(level, p);
    }

    /** Room to stand on a full floor, nothing harmful around, no drop of four or more within two blocks. */
    static boolean firm(ServerLevel level, BlockPos p) {
        if (!level.isLoaded(p.offset(-2, 0, -2)) || !level.isLoaded(p.offset(2, 0, 2)) || !level.isLoaded(p.offset(-2, 0, 2))
                || !level.isLoaded(p.offset(2, 0, -2)) || !empty(level, p) || !empty(level, p.above())
                || !level.getBlockState(p.below()).isFaceSturdy(level, p.below(), Direction.UP)) {
            return false;
        }
        for (BlockPos q : BlockPos.betweenClosed(p.offset(-1, -1, -1), p.offset(1, 1, 1))) {
            BlockState st = level.getBlockState(q);
            if (!st.getFluidState().isEmpty() && (q.equals(p) || q.equals(p.above()) || st.getFluidState().is(net.minecraft.tags.FluidTags.LAVA))
                    || st.is(BlockTags.FIRE) || st.is(BlockTags.CAMPFIRES) || st.is(Blocks.MAGMA_BLOCK) || st.is(Blocks.CACTUS)
                    || st.is(Blocks.SWEET_BERRY_BUSH) || st.is(Blocks.WITHER_ROSE) || st.is(Blocks.POWDER_SNOW) || st.is(Blocks.SCAFFOLDING)) {
                return false;
            }
        }
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                BlockPos q = p.offset(dx, 0, dz);
                if (!empty(level, q)) {
                    continue; // a wall
                }
                int drop = 0;
                while (drop < 4 && empty(level, q.below(drop + 1)) && level.getFluidState(q.below(drop + 1)).isEmpty()) {
                    drop++;
                }
                if (drop >= 4) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean empty(ServerLevel level, BlockPos p) {
        return level.getBlockState(p).getCollisionShape(level, p).isEmpty();
    }

    /** The nearest good spot around a place, or null. */
    private static BlockPos beside(ServerLevel level, BlockPos at, int radius, int down, int up) {
        if (!level.isLoaded(at)) {
            return null;
        }
        List<BlockPos> spots = new ArrayList<>();
        for (BlockPos q : BlockPos.betweenClosed(at.offset(-radius, -down, -radius), at.offset(radius, up, radius))) {
            if ((q.getX() != at.getX() || q.getZ() != at.getZ()) && firm(level, q)) { // beside it, never on top of the bell or bed
                spots.add(q.immutable());
            }
        }
        spots.sort(Comparator.comparingDouble(q -> q.distSqr(at)));
        // neighbours share their way out: try spots spread over the list, not three side by side
        for (int i = 0; i < OPEN_CHECKS && i < spots.size(); i++) {
            BlockPos q = spots.get(i * Math.max(1, spots.size() / OPEN_CHECKS));
            if (Pocket.open(level, q)) {
                return q;
            }
        }
        return null;
    }

    /** The village's safe place, looked for again every five minutes; null when there is none (or it is not loaded). */
    private static BlockPos village(VillagerEntityMCA v, ServerLevel level) {
        return Relations.home(v).or(() -> Village.findNearest(v)).map(vi -> of(level, vi)).orElse(null);
    }

    /** As above, for any village of this world. */
    public static BlockPos of(ServerLevel level, Village vi) {
        String key = level.dimension().location() + "#" + vi.getId();
        long now = level.getGameTime();
        Found f = VILLAGE.get(key);
        if (f != null && now - f.when() < FRESH && (f.at() == null || firm(level, f.at()))) {
            return f.at();
        }
        return search(level, vi, key, now);
    }

    private static BlockPos search(ServerLevel level, Village vi, String key, long now) {
        BlockPos centre = new BlockPos(vi.getCenter());
        BlockPos found = null;
        if (level.isLoaded(centre)) {
            List<BlockPos> bells = level.getPoiManager().findAll(h -> h.is(PoiTypes.MEETING), b -> vi.isWithinBorder(b, 16), centre, 128, PoiManager.Occupancy.ANY)
                    .sorted(Comparator.comparingDouble(b -> b.distSqr(centre))).limit(4).toList();
            for (BlockPos bell : bells) {
                found = beside(level, bell, 6, 4, 1);
                if (found != null) {
                    break;
                }
            }
            if (found == null) {
                List<Building> bs = new ArrayList<>(vi.getBuildings().values());
                bs.sort(Comparator.comparingInt((Building b) -> Math.min(b.getPos0().getY(), b.getPos1().getY()))); // lowest first: ground floors
                for (Building b : bs.subList(0, Math.min(6, bs.size()))) {
                    BlockPos c = new BlockPos(b.getCenter());
                    found = beside(level, new BlockPos(c.getX(), Math.min(b.getPos0().getY(), b.getPos1().getY()), c.getZ()), 4, 1, 2);
                    if (found != null) {
                        break;
                    }
                }
            }
        }
        VILLAGE.put(key, new Found(found, now));
        if (found != null) {
            com.mcaaiexpansion.McaAiExpansion.LOG.debug("[safe] {}: safe place at {}", vi.getName(), found.toShortString());
        }
        return found;
    }

    /** Beside its own bed (if the bed is still there), or null. */
    private static BlockPos bed(VillagerEntityMCA v, ServerLevel level) {
        var home = v.getResidency().getHome();
        if (home.isEmpty() || !home.get().dimension().equals(level.dimension()) || !level.isLoaded(home.get().pos())
                || !level.getBlockState(home.get().pos()).is(BlockTags.BEDS)) {
            return null;
        }
        return beside(level, home.get().pos(), 2, 1, 1);
    }

    /** Where a rescue puts a villager: the village square, else beside its bed. Fully checked right now, or null. */
    public static BlockPos refuge(VillagerEntityMCA v, ServerLevel level) {
        BlockPos square = square(v, level);
        if (square != null && good(level, square)) {
            return square;
        }
        BlockPos at = village(v, level); // the safe place itself
        if (at != null && good(level, at)) {
            return at;
        }
        return bed(v, level);
    }

    /** A spot by the village's safe place that can be walked to from it (each villager its own, so they don't pile up), or null. */
    public static BlockPos square(VillagerEntityMCA v, ServerLevel level) {
        BlockPos at = village(v, level);
        if (at == null) {
            return null;
        }
        List<BlockPos> spots = new ArrayList<>(Pocket.around(level, at, 8));
        int open = 0;
        for (int i = 0; i < 24 && open < OPEN_CHECKS && !spots.isEmpty(); i++) {
            BlockPos p = spots.remove(v.getRandom().nextInt(spots.size()));
            if (Math.abs(p.getY() - at.getY()) <= 2 && firm(level, p)) {
                open++;
                if (Pocket.open(level, p)) { // not somewhere it can only drop down into (a basin, a pit)
                    return p;
                }
            }
        }
        return at;
    }

    public static void reset() {
        VILLAGE.clear();
    }

    private SafeSpot() {
    }
}
