package com.mcaaiexpansion.ai;

import com.mcaaiexpansion.mixin.AbstractVillagerOffersAccessor;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.item.trading.MerchantOffers;

import java.util.Map;

/**
 * What something is worth, in emeralds: the villager's own trade price if it trades the item, else an estimate from
 * the item (precious materials, durability, rarity, enchantments, how many stack). Used to scale how much trust or
 * village standing a villager wants before handing its things over, and what a fair exchange is.
 */
public final class Worth {
    private static final Map<String, Double> KNOWN = Map.ofEntries(
            Map.entry("minecraft:emerald", 1.0), Map.entry("minecraft:emerald_block", 9.0),
            Map.entry("minecraft:diamond", 4.0), Map.entry("minecraft:diamond_block", 36.0),
            Map.entry("minecraft:gold_ingot", 0.5), Map.entry("minecraft:gold_block", 4.5), Map.entry("minecraft:gold_nugget", 0.05),
            Map.entry("minecraft:iron_ingot", 0.3), Map.entry("minecraft:iron_block", 2.7), Map.entry("minecraft:iron_nugget", 0.03),
            Map.entry("minecraft:netherite_scrap", 4.0), Map.entry("minecraft:netherite_ingot", 16.0), Map.entry("minecraft:netherite_block", 144.0),
            Map.entry("minecraft:lapis_lazuli", 0.1), Map.entry("minecraft:amethyst_shard", 0.1), Map.entry("minecraft:copper_ingot", 0.05),
            Map.entry("minecraft:ender_pearl", 0.5), Map.entry("minecraft:experience_bottle", 0.3), Map.entry("minecraft:name_tag", 2.0),
            Map.entry("minecraft:saddle", 2.0), Map.entry("minecraft:golden_apple", 3.0), Map.entry("minecraft:nether_star", 64.0),
            Map.entry("minecraft:elytra", 64.0), Map.entry("minecraft:beacon", 80.0));

    /** Worth of one of these items, in emeralds. */
    public static double each(VillagerEntityMCA v, ItemStack s) {
        if (s.isEmpty()) {
            return 0;
        }
        Double trade = tradePrice(v, s);
        double w;
        if (trade != null) {
            w = trade;
        } else {
            Double known = KNOWN.get(BuiltInRegistries.ITEM.getKey(s.getItem()).toString());
            if (known != null) {
                w = known;
            } else if (s.isDamageableItem()) {
                w = 1 + s.getMaxDamage() / 150.0; // wooden tools ~1.4, iron ~2.7, diamond ~11
            } else {
                int max = s.getMaxStackSize();
                w = max >= 64 ? 0.05 : max >= 16 ? 0.25 : 3;
            }
            Rarity r = s.getRarity();
            w *= r == Rarity.EPIC ? 8 : r == Rarity.RARE ? 4 : r == Rarity.UNCOMMON ? 2 : 1;
        }
        ItemEnchantments ench = s.getOrDefault(DataComponents.ENCHANTMENTS, ItemEnchantments.EMPTY);
        ItemEnchantments stored = s.getOrDefault(DataComponents.STORED_ENCHANTMENTS, ItemEnchantments.EMPTY);
        int levels = 0;
        for (var e : ench.entrySet()) {
            levels += e.getIntValue();
        }
        for (var e : stored.entrySet()) {
            levels += e.getIntValue();
        }
        return (w + 2.0 * levels) * ApothCompat.worthFactor(s); // an affix item is worth a good deal more
    }

    public static double of(VillagerEntityMCA v, ItemStack s, int count) {
        return each(v, s) * count;
    }

    /** Emeralds per item from the villager's own trades (buying or selling it), or null if it doesn't trade it. */
    private static Double tradePrice(VillagerEntityMCA v, ItemStack s) {
        MerchantOffers offers;
        try {
            offers = ((AbstractVillagerOffersAccessor) v).mcaai$offers(); // never generates trades
        } catch (Throwable t) {
            return null;
        }
        if (offers == null) {
            return null;
        }
        for (MerchantOffer o : offers) {
            ItemStack a = o.getBaseCostA();
            ItemStack res = o.getResult();
            if (ItemStack.isSameItem(res, s) && a.is(Items.EMERALD) && res.getCount() > 0) {
                return (double) a.getCount() / res.getCount(); // it sells this
            }
            if (ItemStack.isSameItem(a, s) && res.is(Items.EMERALD) && a.getCount() > 0) {
                return (double) res.getCount() / a.getCount(); // it buys this
            }
        }
        return null;
    }

    /** "about 3 emeralds" style wording for the AI. */
    public static String words(double w) {
        if (w < 0.5) {
            return "next to nothing";
        }
        if (w < 1.5) {
            return "about an emerald";
        }
        return "about " + Math.round(w) + " emeralds";
    }

    private Worth() {
    }
}
