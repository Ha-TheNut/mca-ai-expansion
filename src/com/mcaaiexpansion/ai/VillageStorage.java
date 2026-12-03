package com.mcaaiexpansion.ai;

import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.server.world.data.Building;
import net.conczin.mca.server.world.data.Village;
import net.conczin.mca.server.world.data.VillageManager;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BrewingStandBlockEntity;
import net.minecraft.world.level.block.entity.DispenserBlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The village storage: every chest, barrel and the like inside the rooms MCA's city planner marks as Storage, seen as
 * one store. Villagers can look in it (check_storage), builders can take their materials from it and paid workers can
 * put their goods into it (set_material_chest / set_work_chest with village_storage): any container in a storage room
 * stands for the whole room. Only loaded storage rooms count; a village without one has no village storage.
 */
public final class VillageStorage {
    public record Store(int village, String villageName, List<BlockPos> containers, BlockPos anchor, long at) {
    }

    private static final Map<Integer, Store> CACHE = new ConcurrentHashMap<>();
    private static final Map<Long, Integer> AT = new ConcurrentHashMap<>(); // container pos -> village id, from the last scans
    private static final Map<Long, Long> NOT = new ConcurrentHashMap<>(); // container pos -> game time it was found not to be in one
    private static final long FRESH = 100;

    /** The storage of the villager's own village (or the one it is in), if there is one. */
    public static Optional<Store> forVillager(VillagerEntityMCA v) {
        if (!(v.level() instanceof ServerLevel level)) {
            return Optional.empty();
        }
        Optional<Village> village = Relations.home(v).or(() -> Village.findNearest(v));
        return village.flatMap(vi -> of(level, vi));
    }

    /** The village storage this container belongs to, if it stands in a storage room. */
    public static Optional<Store> at(ServerLevel level, BlockPos pos) {
        Long no = NOT.get(pos.asLong());
        if (no != null && level.getGameTime() - no < FRESH) {
            return Optional.empty();
        }
        Integer id = AT.get(pos.asLong());
        if (id != null) {
            Optional<Village> vi = VillageManager.get(level).getOrEmpty(id);
            Optional<Store> s = vi.flatMap(v -> of(level, v));
            if (s.isPresent() && s.get().containers().contains(pos)) {
                return s;
            }
        }
        for (Village v : VillageManager.get(level)) {
            if (v.isWithinBorder(pos, 16)) {
                Optional<Store> s = of(level, v);
                if (s.isPresent() && s.get().containers().contains(pos)) {
                    return s;
                }
            }
        }
        if (NOT.size() > 4096) {
            NOT.clear();
        }
        NOT.put(pos.asLong(), level.getGameTime());
        return Optional.empty();
    }

    /** The village's storage rooms and the containers in them (looked at again every 5 seconds at most). */
    public static Optional<Store> of(ServerLevel level, Village village) {
        long now = level.getGameTime();
        Store c = CACHE.get(village.getId());
        if (c != null && now - c.at() < FRESH) {
            return c.containers().isEmpty() ? Optional.empty() : Optional.of(c);
        }
        List<BlockPos> found = new ArrayList<>();
        BlockPos centre = null;
        for (Building b : village.getBuildingsOfType("storage").toList()) {
            BlockPos a = b.getPos0(), z = b.getPos1();
            if (!level.hasChunksAt(a, z)) {
                continue;
            }
            if (centre == null) {
                centre = b.getCenter();
            }
            for (int cx = Math.min(a.getX(), z.getX()) >> 4; cx <= Math.max(a.getX(), z.getX()) >> 4; cx++) {
                for (int cz = Math.min(a.getZ(), z.getZ()) >> 4; cz <= Math.max(a.getZ(), z.getZ()) >> 4; cz++) {
                    LevelChunk chunk = level.getChunk(cx, cz);
                    for (Map.Entry<BlockPos, BlockEntity> e : chunk.getBlockEntities().entrySet()) {
                        BlockPos p = e.getKey();
                        if (b.containsPos(p) && storable(e.getValue()) && !found.contains(p)) {
                            found.add(p.immutable());
                        }
                    }
                }
            }
        }
        BlockPos anchor = null;
        if (!found.isEmpty()) {
            BlockPos ctr = centre;
            anchor = found.stream().min((p, q) -> Double.compare(p.distSqr(ctr), q.distSqr(ctr))).orElse(found.get(0));
            for (BlockPos p : found) {
                AT.put(p.asLong(), village.getId());
            }
        }
        Store s = new Store(village.getId(), village.getName(), found, anchor, now);
        CACHE.put(village.getId(), s);
        return found.isEmpty() ? Optional.empty() : Optional.of(s);
    }

    /** Chests, barrels, shulker boxes and modded storage; not furnaces, brewing stands, hoppers or dispensers. */
    private static boolean storable(BlockEntity be) {
        return be instanceof Container c && c.getContainerSize() >= 9 && !(be instanceof AbstractFurnaceBlockEntity)
                && !(be instanceof BrewingStandBlockEntity) && !(be instanceof HopperBlockEntity) && !(be instanceof DispenserBlockEntity);
    }

    /** All the store's containers as one (slots one after another). */
    public static Container container(ServerLevel level, Store s) {
        List<Container> parts = new ArrayList<>();
        for (BlockPos p : s.containers()) {
            if (level.isLoaded(p) && level.getBlockEntity(p) instanceof Container c) {
                parts.add(c);
            }
        }
        return new Many(parts);
    }

    /** These containers as one. */
    public static Container combine(List<Container> parts) {
        return new Many(parts);
    }

    /** Puts a stack into the store (onto matching stacks first, then empty slots); returns what did not fit. */
    public static ItemStack deposit(ServerLevel level, Store s, ItemStack stack) {
        Container c = container(level, s);
        ItemStack rest = stack.copy();
        for (int i = 0; i < c.getContainerSize() && !rest.isEmpty(); i++) {
            ItemStack here = c.getItem(i);
            if (!here.isEmpty() && ItemStack.isSameItemSameComponents(here, rest) && here.getCount() < here.getMaxStackSize()) {
                int move = Math.min(rest.getCount(), here.getMaxStackSize() - here.getCount());
                here.grow(move);
                rest.shrink(move);
            }
        }
        for (int i = 0; i < c.getContainerSize() && !rest.isEmpty(); i++) {
            if (c.getItem(i).isEmpty()) {
                c.setItem(i, rest.copy());
                rest.setCount(0);
            }
        }
        c.setChanged();
        return rest;
    }

    /** The storage of the villager's own home village, but only while it is inside that village (else empty). */
    public static Optional<Store> homeStoreHere(VillagerEntityMCA v) {
        if (!(v.level() instanceof ServerLevel level)) {
            return Optional.empty();
        }
        Optional<Village> home = Relations.home(v);
        return home.filter(h -> h.isWithinBorder(v)).flatMap(h -> of(level, h));
    }

    /** True if the villager's home village has a storage room (wherever the villager is now). */
    public static boolean homeHasStore(VillagerEntityMCA v) {
        return v.level() instanceof ServerLevel level && Relations.home(v).flatMap(h -> of(level, h)).isPresent();
    }

    /** item -> how many, everything in the store. */
    public static Map<Item, Integer> contents(ServerLevel level, Store s) {
        Map<Item, Integer> out = new HashMap<>();
        Container c = container(level, s);
        for (int i = 0; i < c.getContainerSize(); i++) {
            ItemStack st = c.getItem(i);
            if (!st.isEmpty()) {
                out.merge(st.getItem(), st.getCount(), Integer::sum);
            }
        }
        return out;
    }

    /** For check_storage: what is in it (filtered by name), most first. */
    public static String describe(ServerLevel level, Store s, String filter, int max) {
        Map<Item, Integer> all = contents(level, s);
        String f = ChatRouting.norm(filter == null ? "" : filter);
        Map<String, Integer> shown = new LinkedHashMap<>();
        all.entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue()).forEach(e -> {
            String n = new ItemStack(e.getKey()).getHoverName().getString();
            if (f.isEmpty() || ChatRouting.norm(n).contains(f) || ChatRouting.norm(n).contains(f.replaceAll("s$", ""))) {
                shown.put(n, e.getValue());
            }
        });
        int free = 0;
        Container c = container(level, s);
        for (int i = 0; i < c.getContainerSize(); i++) {
            if (c.getItem(i).isEmpty()) {
                free++;
            }
        }
        String head = "The village storage" + (s.villageName() == null || s.villageName().isBlank() ? "" : " of " + s.villageName()) + " (" + s.containers().size()
                + " containers, " + free + " free slots)";
        if (shown.isEmpty()) {
            return head + (f.isEmpty() ? " is empty." : " holds no " + filter + ".");
        }
        List<String> parts = new ArrayList<>();
        shown.forEach((n, k) -> parts.add(k + " " + n));
        return head + " holds" + (f.isEmpty() ? "" : " (" + filter + ")") + ": " + String.join(", ", parts.subList(0, Math.min(max, parts.size())))
                + (parts.size() > max ? " and " + (parts.size() - max) + " more kinds" : "") + ".";
    }

    /** A line for the villager's prompt, or "" when its village has no storage room. */
    public static String promptLine(VillagerEntityMCA v) {
        Optional<Store> s = forVillager(v);
        return s.map(st -> Prompts.t("self.storage", "Your village has a storage room ({n} containers): check_storage looks inside (do they have enough?). "
                + "A build near the village takes its materials from it by itself, as well as from any chest chosen (the owner can unlink it: set_material_chest village_storage=true mode=remove). "
                + "When you start paid work for someone, ask whether to put the goods in it (set_work_chest village_storage=true); it is added to any chest already chosen, both are used.", "n", st.containers().size())).orElse("");
    }

    public static void reset() {
        CACHE.clear();
        AT.clear();
        NOT.clear();
    }

    /** Several containers as one. */
    private static final class Many implements Container {
        private final List<Container> parts;
        private final int[] starts; // first slot of each part (sizes are fixed), so a slot is found by a quick search
        private final int size;

        Many(List<Container> parts) {
            this.parts = parts;
            this.starts = new int[parts.size()];
            int n = 0;
            for (int i = 0; i < parts.size(); i++) {
                starts[i] = n;
                n += parts.get(i).getContainerSize();
            }
            this.size = n;
        }

        List<Container> parts() {
            return parts;
        }

        private Container part(int[] slot) {
            if (slot[0] < 0 || slot[0] >= size) {
                return null;
            }
            int i = java.util.Arrays.binarySearch(starts, slot[0]);
            if (i < 0) {
                i = -i - 2;
            }
            // parts of size 0 share a start: step to the last one that starts here
            while (i + 1 < starts.length && starts[i + 1] == starts[i]) {
                i++;
            }
            slot[0] -= starts[i];
            return parts.get(i);
        }

        public int getContainerSize() {
            return size;
        }

        public boolean isEmpty() {
            for (Container c : parts) {
                if (!c.isEmpty()) {
                    return false;
                }
            }
            return true;
        }

        public ItemStack getItem(int i) {
            int[] s = {i};
            Container c = part(s);
            return c == null ? ItemStack.EMPTY : c.getItem(s[0]);
        }

        public ItemStack removeItem(int i, int n) {
            int[] s = {i};
            Container c = part(s);
            return c == null ? ItemStack.EMPTY : c.removeItem(s[0], n);
        }

        public ItemStack removeItemNoUpdate(int i) {
            int[] s = {i};
            Container c = part(s);
            return c == null ? ItemStack.EMPTY : c.removeItemNoUpdate(s[0]);
        }

        public void setItem(int i, ItemStack stack) {
            int[] s = {i};
            Container c = part(s);
            if (c != null) {
                c.setItem(s[0], stack);
            }
        }

        public void setChanged() {
            for (Container c : parts) {
                c.setChanged();
            }
        }

        public boolean stillValid(Player p) {
            return true;
        }

        public void clearContent() {
            // never wipe a whole storage room at once
        }
    }

    private VillageStorage() {
    }
}
