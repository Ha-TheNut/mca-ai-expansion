package com.mcaaiexpansion.ai;

import com.mcaaiexpansion.Config;
import com.mcaaiexpansion.McaAiExpansion;
import com.mcaaiexpansion.build.Builds;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Villagers clear out junk now and then so their inventory doesn't fill up with their own harvest and loot (into the
 * village storage room when their village has one, else thrown away): cheap
 * stackables beyond one stack of each kind (300 seeds -> 64), and worn-out spare gear (only the best of each kind is kept,
 * plus any spare that is still sturdy, enchanted or named). Never touched: gifts, what it holds or wears, materials its
 * build uses, named items, and anything worth more than a little.
 */
public final class Tidy {
    /** Every tidy.minutes per villager (server thread). */
    public static void tick(VillagerEntityMCA v) {
        if (!Config.get(Config.TIDY_ENABLED::get, true) || v.isBaby()) {
            return;
        }
        try {
            tidy(v);
        } catch (Throwable t) {
            McaAiExpansion.warnOnce("tidy", "inventory tidy failed", t);
        }
    }

    private static void tidy(VillagerEntityMCA v) {
        // a village with a storage room: the spare things go there, not away; away from the village, they wait in the pockets
        var store = VillageStorage.homeStoreHere(v);
        if (store.isEmpty() && Relations.home(v).isEmpty()) {
            store = net.conczin.mca.server.world.data.Village.findNearest(v).filter(vi -> vi.isWithinBorder(v))
                    .flatMap(vi -> VillageStorage.of((ServerLevel) v.level(), vi)); // no home village: the storage of the village it is in
        }
        if (store.isEmpty() && VillageStorage.homeHasStore(v)) {
            return;
        }
        List<ItemStack> spare = new ArrayList<>();
        SimpleContainer inv = v.getInventory();
        int keepStack = Config.get(Config.TIDY_KEEP_STACK::get, 64);
        double cheap = Config.get(Config.TIDY_CHEAP_EACH::get, 0.2);
        int sturdy = Config.get(Config.TIDY_STURDY_DURABILITY::get, 250);

        Map<Item, Integer> needed = new HashMap<>();
        Builds.jobOf(v).ifPresent(j -> needed.putAll(Builds.planItems(j, (ServerLevel) v.level())));
        List<ItemStack> worn = new ArrayList<>();
        for (EquipmentSlot s : EquipmentSlot.values()) {
            ItemStack e = v.getItemBySlot(s);
            if (!e.isEmpty()) {
                worn.add(e);
            }
        }

        // 1. cheap stackables: one stack of each kind (more if a gift or the build needs it)
        Map<String, Integer> seen = new HashMap<>();
        int removed = 0;
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (s.isEmpty() || s.getMaxStackSize() <= 1 || s.has(DataComponents.CUSTOM_NAME) || Worth.each(v, s) > cheap) {
                continue;
            }
            String key = s.getItem() + "|" + s.getComponentsPatch();
            int allowed = Math.max(keepStack, Gifts.gifted(v, s) + needed.getOrDefault(s.getItem(), 0) + Contracts.owed(v, s) + Deals.heldTotal(v, s));
            int have = seen.getOrDefault(key, 0);
            int keep = Math.max(0, Math.min(s.getCount(), allowed - have));
            seen.put(key, have + keep);
            if (keep < s.getCount()) {
                removed += s.getCount() - keep;
                spare.add(s.copyWithCount(s.getCount() - keep));
                s.setCount(keep);
                if (keep == 0) {
                    inv.setItem(i, ItemStack.EMPTY);
                }
            }
        }

        // 2. spare gear: per kind (armour slot, else item type) keep the best; spares only if sturdy, enchanted or named
        Map<String, List<Integer>> kinds = new HashMap<>();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (!s.isEmpty() && s.isDamageableItem()) {
                String kind = s.getItem() instanceof ArmorItem a ? "armor:" + a.getEquipmentSlot().getName() : s.getItem().getClass().getName();
                kinds.computeIfAbsent(kind, k -> new ArrayList<>()).add(i);
            }
        }
        for (List<Integer> slots : kinds.values()) {
            if (slots.size() < 2) {
                continue;
            }
            int best = slots.get(0);
            for (int i : slots) {
                if (score(v, inv.getItem(i)) > score(v, inv.getItem(best))) {
                    best = i;
                }
            }
            for (int i : slots) {
                ItemStack s = inv.getItem(i);
                if (i == best || Stock.ofTrade(v, s) || s.has(DataComponents.CUSTOM_NAME) || Gifts.gifted(v, s) > 0 || Contracts.owed(v, s) > 0 || Deals.heldTotal(v, s) > 0 || isWorn(worn, s)) {
                    continue;
                }
                int left = s.getMaxDamage() - s.getDamageValue();
                boolean enchanted = s.isEnchanted() && left > s.getMaxDamage() / 4;
                if (left > sturdy || enchanted) {
                    continue;
                }
                removed += s.getCount();
                spare.add(s.copy());
                inv.setItem(i, ItemStack.EMPTY);
            }
        }
        if (removed == 0) {
            return;
        }
        if (store.isPresent()) {
            int stored = 0;
            for (ItemStack sp : spare) {
                ItemStack rest = VillageStorage.deposit((ServerLevel) v.level(), store.get(), sp);
                stored += sp.getCount() - rest.getCount();
            }
            if (Config.get(Config.BRAIN_LOG_TOOLS::get, false)) {
                McaAiExpansion.LOG.info("[tidy] {} put {} spare items in the village storage{}", v.getName().getString(), stored,
                        stored < removed ? " (" + (removed - stored) + " thrown out: the storage is full)" : "");
            }
            if (stored >= 32) { // only a real haul is worth remembering
                Diary.add(v, "you took your spare things to the village storage");
            }
            return;
        }
        if (Config.get(Config.BRAIN_LOG_TOOLS::get, false)) {
            McaAiExpansion.LOG.info("[tidy] {} threw out {} items", v.getName().getString(), removed);
        }
    }

    /** Better gear first: worth (tier, enchantments) times how much of it is left. */
    private static double score(VillagerEntityMCA v, ItemStack s) {
        double left = s.getMaxDamage() <= 0 ? 1 : (double) (s.getMaxDamage() - s.getDamageValue()) / s.getMaxDamage();
        return Worth.each(v, s) * (0.25 + left);
    }

    private static boolean isWorn(List<ItemStack> worn, ItemStack s) {
        for (ItemStack e : worn) {
            if (ItemStack.isSameItemSameComponents(e, s)) {
                return true;
            }
        }
        return false;
    }

    private Tidy() {
    }
}
