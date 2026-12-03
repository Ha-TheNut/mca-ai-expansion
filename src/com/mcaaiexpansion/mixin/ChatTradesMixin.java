package com.mcaaiexpansion.mixin;

import com.mcaaiexpansion.Config;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.chatAI.modules.PersonalityModule;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.item.trading.MerchantOffers;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.ArrayList;
import java.util.List;

// MCA tells the AI a villager's profession but not their trades, so asked "what do you sell?" villagers invent items
// and prices, and nitwits and children offer deals they can never make. Add what the villager can really trade.
@Mixin(value = PersonalityModule.class, remap = false)
public abstract class ChatTradesMixin {
    @Inject(method = "apply", at = @At("TAIL"), remap = false)
    private static void mcaai$addTrades(List<String> input, VillagerEntityMCA villager, ServerPlayer player, CallbackInfo ci) {
        if (!Config.get(Config.TRADES_IN_PROMPT::get, true)) {
            return;
        }
        String t = com.mcaaiexpansion.ai.TradeInfo.describe(villager);
        if (!t.isEmpty()) {
            input.add(t);
        }
    }

    private static String stack(ItemStack s) {
        return s.getCount() + " " + s.getHoverName().getString();
    }
}
