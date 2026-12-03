package com.mcaaiexpansion.ai;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import com.mcaaiexpansion.Config;
import com.mcaaiexpansion.McaAiExpansion;
import com.mcaaiexpansion.Persist;
import com.mcaaiexpansion.build.Builds;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemNameBlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.storage.LevelResource;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * When a build is over (finished, cancelled or left), each builder walks to the chests or village storage the build
 * used and puts its leftover blocks back: materials of the build, scaffolding, and cheap plain blocks (dug up, or made
 * along the way). What was given to it, what it owes or holds for someone, its tools, food, seeds and goods for sale stay
 * with it. Items are only ever moved: what does not fit stays in its pockets. With no chest chosen, the village storage
 * is used unless the owner unlinked it. Saved in world/data/mca_ai_expansion_leftovers.json. Server thread only.
 */
public final class Leftovers {
    /** One build's leftovers, for one builder. */
    private static final class Entry {
        String build;
        String dimension;
        List<Long> spots = new ArrayList<>();
        boolean storage;                // the village storage may be used when there is no chest
        Set<String> plan = new TreeSet<>();
        Map<String, Integer> items;     // what goes back, at most; null until its builder is next loaded
        long tried;                     // ticks spent on it while free
        long waited;                    // ticks waited for it to hand over what the owner lent it
    }

    private static final Map<String, List<Entry>> PENDING = new ConcurrentHashMap<>();
    private static final int EVERY = 20, MAX_DIST = 160, MAX_PER_VILLAGER = 5;
    private static final long GIVE_UP = 6000, HAND_OVER = 2400;
    private static Path file;
    private static volatile boolean dirty;

    private static String id(ItemStack s) {
        return BuiltInRegistries.ITEM.getKey(s.getItem()).toString();
    }

    /** The build is over for these builders (after the owner's own materials were set aside to go back). */
    public static void add(Builds.Job j, Collection<String> builders, List<Long> spots, Collection<net.minecraft.world.item.Item> plan) {
        if (!Config.get(Config.BUILD_RETURN_LEFTOVERS::get, true) || builders.isEmpty() || spots.isEmpty() && j.noStorage) {
            return;
        }
        for (String b : builders) {
            Entry e = new Entry();
            e.build = j.name;
            e.dimension = j.dimension;
            e.spots.addAll(spots);
            e.storage = !j.noStorage;
            for (net.minecraft.world.item.Item it : plan) {
                e.plan.add(BuiltInRegistries.ITEM.getKey(it).toString());
            }
            List<Entry> list = PENDING.computeIfAbsent(b, k -> new ArrayList<>());
            list.add(e);
            while (list.size() > MAX_PER_VILLAGER) {
                list.remove(0);
            }
        }
        dirty = true;
    }

    /** Something to put away (it may be waiting until it has time). */
    static boolean active(VillagerEntityMCA v) {
        return PENDING.containsKey(v.getUUID().toString());
    }

    /** Every 20 ticks per villager. */
    public static void tick(VillagerEntityMCA v) {
        String me = v.getUUID().toString();
        List<Entry> list = PENDING.get(me);
        if (list == null || !(v.level() instanceof ServerLevel level)) {
            return;
        }
        if (list.isEmpty()) {
            PENDING.remove(me);
            dirty = true;
            return;
        }
        for (Entry e : list) {
            if (e.items == null) {
                e.items = count(v, e, list); // what it has now; blocks it gets later are not part of it
                dirty = true;
            }
        }
        Entry e = list.get(0);
        if (!e.dimension.equals(level.dimension().location().toString()) || !Errands.free(v) || Infirmary.resting(v) || Sickness.treating(v)
                || Seats.sitting(v) || Builds.activeJobOf(v).isPresent() || Rest.night(level) && !Rest.mayWorkAtNight(v)) {
            return;
        }
        if (Contracts.has(v) && e.waited < HAND_OVER) {
            e.waited += EVERY; // first what the owner lent it
            return;
        }
        trim(v, e);
        if (e.items.isEmpty()) {
            done(v, list, e, null);
            return;
        }
        e.tried += EVERY;
        if (e.tried > GIVE_UP) {
            done(v, list, e, "could not get to the storage");
            return;
        }
        putAway(v, level, list, e);
    }

    private static void putAway(VillagerEntityMCA v, ServerLevel level, List<Entry> list, Entry e) {
        List<Long> spots = e.spots;
        List<Chests.Source> sources = Chests.nearest(level, spots, v.blockPosition());
        if (sources.isEmpty()) {
            for (Long l : spots) {
                BlockPos at = BlockPos.of(l);
                if (!level.isLoaded(at) && at.closerThan(v.blockPosition(), MAX_DIST)) {
                    Travel.walk(v, at, 0.6F, 2); // not loaded: it can only tell once it is closer
                    return;
                }
            }
            VillageStorage.Store st = e.storage ? VillageStorage.forVillager(v).orElse(null) : null;
            if (st == null || !st.anchor().closerThan(v.blockPosition(), MAX_DIST)) {
                done(v, list, e, "there is no chest or storage near");
                return;
            }
            sources = Chests.nearest(level, List.of(st.anchor().asLong()), v.blockPosition());
        }
        Chests.Source to = null;
        for (Chests.Source s : sources) {
            if (s.at().closerThan(v.blockPosition(), MAX_DIST) && fits(v, e, s.c())) {
                to = s;
                break;
            }
        }
        if (to == null) {
            Speech.say(v, Component.translatable("mca_ai_expansion.build.leftovers.full", e.build));
            done(v, list, e, "no room in the storage");
            return;
        }
        if (!v.blockPosition().closerThan(to.at(), 3) && !Builds.near(v, to)) {
            Travel.walk(v, to.at(), 0.6F, 2);
            return;
        }
        Travel.forget(v);
        int moved = deposit(v, e, to.c());
        if (moved > 0) {
            dirty = true;
            v.getLookControl().setLookAt(net.minecraft.world.phys.Vec3.atCenterOf(to.at()));
            v.swing(InteractionHand.MAIN_HAND);
            level.playSound(null, to.at(), SoundEvents.BARREL_CLOSE, SoundSource.BLOCKS, 0.5F, 1.0F);
            McaAiExpansion.LOG.info("[build] {}: {} put {} leftover blocks back at {}", e.build, v.getName().getString(), moved, to.at().toShortString());
        }
        if (e.items.isEmpty()) {
            Speech.say(v, Component.translatable("mca_ai_expansion.build.leftovers.done", e.build));
            done(v, list, e, null);
        }
    }

    private static void done(VillagerEntityMCA v, List<Entry> list, Entry e, String why) {
        list.remove(e);
        if (list.isEmpty()) {
            PENDING.remove(v.getUUID().toString());
        }
        Travel.forget(v);
        dirty = true;
        if (why != null) {
            McaAiExpansion.LOG.info("[build] {}: {} keeps its leftover blocks: {} ({})", e.build, v.getName().getString(), why, e.items);
        }
    }

    // ---- which items ----

    /** Could this be left over from the build? Nothing with anything special about it (a name, contents, enchantments...). */
    private static boolean leftover(VillagerEntityMCA v, ItemStack s, Entry e) {
        if (s.isEmpty() || !s.getComponentsPatch().isEmpty() || s.isDamageableItem() || s.has(DataComponents.FOOD)) {
            return false;
        }
        if (e.plan.contains(id(s)) || s.is(Items.SCAFFOLDING)) {
            return true;
        }
        return s.getItem() instanceof BlockItem && !(s.getItem() instanceof ItemNameBlockItem) && !Stock.ofTrade(v, s)
                && !s.is(net.minecraft.tags.ItemTags.FLOWERS) && !s.is(net.minecraft.tags.ItemTags.SAPLINGS) // perhaps promised to someone
                && Worth.each(v, s) <= Config.get(Config.TIDY_CHEAP_EACH::get, 0.2);
    }

    /** What is given to it, owed, or held for someone: it never goes into a chest. */
    private static int reserved(VillagerEntityMCA v, ItemStack s) {
        return Gifts.gifted(v, s) + Contracts.owed(v, s) + Deals.heldTotal(v, s);
    }

    private static Map<String, Integer> count(VillagerEntityMCA v, Entry e, List<Entry> all) {
        Map<String, Integer> out = new LinkedHashMap<>();
        Map<String, ItemStack> kinds = new LinkedHashMap<>();
        SimpleContainer inv = v.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (leftover(v, s, e)) {
                out.merge(id(s), s.getCount(), Integer::sum);
                kinds.putIfAbsent(id(s), s);
            }
        }
        for (Map.Entry<String, ItemStack> k : kinds.entrySet()) {
            int n = out.get(k.getKey()) - reserved(v, k.getValue());
            for (Entry o : all) {
                if (o != e && o.items != null) {
                    n -= o.items.getOrDefault(k.getKey(), 0); // an earlier build's, going back to its own chests
                }
            }
            if (n > 0) {
                out.put(k.getKey(), n);
            } else {
                out.remove(k.getKey());
            }
        }
        return out;
    }

    /** No more than it still has free: some may have been used, given away or set aside since. */
    private static void trim(VillagerEntityMCA v, Entry e) {
        Map<String, Integer> have = count(v, e, List.of(e));
        if (e.items.entrySet().removeIf(x -> have.getOrDefault(x.getKey(), 0) <= 0)) {
            dirty = true;
        }
        e.items.replaceAll((k, n) -> Math.min(n, have.get(k)));
    }

    // ---- moving them ----

    private static boolean fits(VillagerEntityMCA v, Entry e, Container c) {
        SimpleContainer inv = v.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (leftover(v, s, e) && e.items.getOrDefault(id(s), 0) > 0 && Chests.room(c, s)) {
                return true;
            }
        }
        return false;
    }

    private static int deposit(VillagerEntityMCA v, Entry e, Container c) {
        SimpleContainer inv = v.getInventory();
        int moved = 0;
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (!leftover(v, s, e)) {
                continue;
            }
            String key = id(s);
            int want = Math.min(s.getCount(), e.items.getOrDefault(key, 0));
            if (want <= 0) {
                continue;
            }
            int n = want - put(c, s.copyWithCount(want)); // only what really went in leaves its pockets
            if (n > 0) {
                inv.removeItem(i, n);
                moved += n;
                int left = e.items.get(key) - n;
                if (left > 0) {
                    e.items.put(key, left);
                } else {
                    e.items.remove(key);
                }
            }
        }
        if (moved > 0) {
            c.setChanged();
            inv.setChanged();
        }
        return moved;
    }

    /** Onto matching stacks first, then into empty slots; returns how many did not fit. */
    private static int put(Container c, ItemStack s) {
        int max = Math.min(s.getMaxStackSize(), c.getMaxStackSize());
        for (int pass = 0; pass < 2; pass++) {
            for (int i = 0; i < c.getContainerSize() && !s.isEmpty(); i++) {
                ItemStack here = c.getItem(i);
                if (!c.canPlaceItem(i, s)) {
                    continue;
                }
                if (pass == 0 && ItemStack.isSameItemSameComponents(here, s) && here.getCount() < max) {
                    int n = Math.min(s.getCount(), max - here.getCount());
                    here.grow(n);
                    s.shrink(n);
                } else if (pass == 1 && here.isEmpty()) {
                    c.setItem(i, s.split(max));
                }
            }
        }
        return s.getCount();
    }

    // ---- saving ----

    public static synchronized void load(MinecraftServer server) {
        if (file != null) {
            return;
        }
        file = server.getWorldPath(LevelResource.ROOT).resolve("data").resolve("mca_ai_expansion_leftovers.json");
        if (!Files.exists(file)) {
            return;
        }
        try {
            Map<String, List<Entry>> data = new Gson().fromJson(Files.readString(file, StandardCharsets.UTF_8),
                    new TypeToken<Map<String, List<Entry>>>() { }.getType());
            if (data != null) {
                data.forEach((k, list) -> {
                    List<Entry> good = new ArrayList<>();
                    if (list != null) {
                        for (Entry e : list) {
                            if (e != null && e.dimension != null && e.spots != null && e.plan != null) {
                                good.add(e);
                            }
                        }
                    }
                    if (!good.isEmpty()) {
                        PENDING.put(k, good);
                    }
                });
            }
        } catch (Exception ex) {
            McaAiExpansion.LOG.warn("Could not read {}", file, ex);
        }
    }

    public static void flush(MinecraftServer server) {
        if (dirty && server != null) {
            dirty = false;
            load(server);
            try {
                Persist.write(file, new Gson().toJson(PENDING));
            } catch (Exception ex) {
                McaAiExpansion.LOG.warn("Could not save the builders' leftovers", ex);
            }
        }
    }

    /** Villagers this store remembers (for clearing out the dead). */
    public static Set<UUID> ids() {
        Set<UUID> out = new java.util.HashSet<>();
        for (String k : PENDING.keySet()) {
            try {
                out.add(UUID.fromString(k));
            } catch (IllegalArgumentException ignored) {
                // an odd entry
            }
        }
        return out;
    }

    public static void forgetVillager(UUID id) {
        if (PENDING.remove(id.toString()) != null) {
            dirty = true;
        }
    }

    public static synchronized void reset() {
        PENDING.clear();
        file = null;
        dirty = false;
    }

    private Leftovers() {
    }
}
