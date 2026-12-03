package com.mcaaiexpansion.ai;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Several chests for one job: a build's materials or the goods of paid work can come from / go to more than one chest,
 * and a chest in a village storage room stands for the whole room. Kept as a list of positions (the first is the main
 * one); no container is ever counted twice (a chest that is also in the chosen storage room, both halves of a double chest).
 */
public final class Chests {
    public static final int MAX = 6;

    /** One place to fetch from or bring to: where to walk, and what is there. */
    public record Source(BlockPos at, Container c, boolean room) {
    }

    /**
     * Change the list: mode "add" (default: this one as well), "only" (this one alone) or "remove". Returns null when
     * done, else why not.
     */
    public static String change(List<Long> list, BlockPos pos, String mode) {
        String m = mode == null ? "add" : mode.trim().toLowerCase(java.util.Locale.ROOT);
        long p = pos.asLong();
        switch (m) {
            case "remove" -> {
                if (!list.remove((Long) p)) {
                    return "refused: that chest was not one of them";
                }
            }
            case "only", "replace" -> {
                list.clear();
                list.add(p);
            }
            default -> {
                if (list.contains(p)) {
                    return null;
                }
                if (list.size() >= MAX) {
                    return "refused: there are already " + MAX + " chests for this; remove one first (mode=remove)";
                }
                list.add(p);
            }
        }
        return null;
    }

    /** The places, in list order, each with only containers not already counted. */
    public static List<Source> sources(ServerLevel level, List<Long> spots) {
        List<Source> out = new ArrayList<>();
        Set<Long> used = new LinkedHashSet<>();
        for (Long l : spots) {
            if (l == null) {
                continue;
            }
            BlockPos pos = BlockPos.of(l);
            if (!level.isLoaded(pos)) {
                continue;
            }
            Optional<VillageStorage.Store> store = VillageStorage.at(level, pos);
            List<BlockPos> leaves = new ArrayList<>();
            if (store.isPresent()) {
                leaves.addAll(store.get().containers());
            } else {
                leaves.add(pos);
                BlockState st = level.getBlockState(pos);
                if (st.getBlock() instanceof ChestBlock && st.getValue(ChestBlock.TYPE) != ChestType.SINGLE) {
                    leaves.add(pos.relative(ChestBlock.getConnectedDirection(st)));
                }
            }
            List<Container> parts = new ArrayList<>();
            for (BlockPos q : leaves) {
                if (used.add(q.asLong()) && level.isLoaded(q) && level.getBlockEntity(q) instanceof Container c) {
                    parts.add(c);
                }
            }
            if (!parts.isEmpty()) {
                out.add(new Source(store.map(VillageStorage.Store::anchor).orElse(pos), VillageStorage.combine(parts), store.isPresent()));
            }
        }
        return out;
    }

    /** Everything in all of them as one container, or null when there is none. */
    public static Container all(ServerLevel level, List<Long> spots) {
        List<Source> s = sources(level, spots);
        if (s.isEmpty()) {
            return null;
        }
        if (s.size() == 1) {
            return s.get(0).c();
        }
        List<Container> parts = new ArrayList<>();
        for (Source x : s) {
            parts.add(x.c());
        }
        return VillageStorage.combine(parts);
    }

    /** Nearest first, from where the villager stands. */
    public static List<Source> nearest(ServerLevel level, List<Long> spots, BlockPos from) {
        List<Source> s = new ArrayList<>(sources(level, spots));
        s.sort(java.util.Comparator.comparingDouble(x -> x.at().distSqr(from)));
        return s;
    }

    /** Can any of this stack go in (onto a matching stack or into an empty slot)? */
    public static boolean room(Container c, ItemStack stack) {
        for (int i = 0; i < c.getContainerSize(); i++) {
            ItemStack here = c.getItem(i);
            if (here.isEmpty() || (ItemStack.isSameItemSameComponents(here, stack) && here.getCount() < here.getMaxStackSize())) {
                return true;
            }
        }
        return false;
    }

    /** "the chest at 1, 2, 3 and the village storage room (at 4, 5, 6)" */
    public static String words(ServerLevel level, List<Long> spots) {
        List<String> parts = new ArrayList<>();
        for (Long l : spots) {
            if (l == null) {
                continue;
            }
            BlockPos p = BlockPos.of(l);
            boolean room = level.isLoaded(p) && VillageStorage.at(level, p).isPresent();
            parts.add(room ? "the village storage room (at " + p.toShortString() + ")" : "the chest at " + p.toShortString());
        }
        if (parts.isEmpty()) {
            return "no chest";
        }
        if (parts.size() == 1) {
            return parts.get(0);
        }
        return String.join(", ", parts.subList(0, parts.size() - 1)) + " and " + parts.get(parts.size() - 1);
    }

    private Chests() {
    }
}
