package com.mcaaiexpansion.mixin;

import net.minecraft.world.entity.npc.AbstractVillager;
import net.minecraft.world.item.trading.MerchantOffers;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

// Read a villager's trade list without generating it (getOffers() would roll trades; the chat AI runs on a
// worker thread).
@Mixin(AbstractVillager.class)
public interface AbstractVillagerOffersAccessor {
    @Accessor(value = "offers")
    MerchantOffers mcaai$offers();
}
