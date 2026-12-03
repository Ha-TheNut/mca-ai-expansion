package com.mcaaiexpansion.ai;

import com.mcaaiexpansion.Config;
import com.mcaaiexpansion.mixin.AbstractVillagerOffersAccessor;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.item.trading.MerchantOffers;

import java.util.ArrayList;
import java.util.List;

/** What a villager can really trade through its trade menu (its job's fixed trades), for when trades come up. */
public final class TradeInfo {
    public static String describe(VillagerEntityMCA villager) {
        if (!Config.get(Config.TRADES_IN_PROMPT::get, true)) {
            return "";
        }
        try {
            VillagerProfession prof = villager.getVillagerData().getProfession();
            if (villager.isBaby()) {
                return "You are a child, so you have no trade menu and never offer deals.";
            }
            if (prof == VillagerProfession.NITWIT) {
                return "You are the village nitwit: you have no trade menu.";
            }
            if (prof == VillagerProfession.NONE) {
                return "You have no job, so no trade menu.";
            }
            // the field, not getOffers(): that would roll new trades, and this may run on a worker thread
            MerchantOffers offers = ((AbstractVillagerOffersAccessor) villager).mcaai$offers();
            if (offers == null) {
                return "You have not laid out your trade menu yet; open it to show them.";
            }
            if (offers.isEmpty()) {
                return "Your trade menu is empty right now.";
            }
            int max = Config.get(Config.TRADES_MAX::get, 12);
            List<String> parts = new ArrayList<>();
            for (MerchantOffer o : offers) {
                if (parts.size() >= max) {
                    break;
                }
                String cost = stack(o.getCostA()) + (o.getCostB().isEmpty() ? "" : " + " + stack(o.getCostB()));
                parts.add(cost + " for " + stack(o.getResult()) + (o.isOutOfStock() ? " (sold out for now)" : ""));
            }
            return "Your trade menu (they pay the first part, get the second; open it to trade): " + String.join("; ", parts) + ".";
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static String stack(ItemStack s) {
        return s.getCount() + " " + s.getHoverName().getString();
    }

    private TradeInfo() {
    }
}
