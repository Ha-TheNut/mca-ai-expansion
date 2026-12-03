package com.mcaaiexpansion.mixin;

import net.minecraft.world.entity.npc.AbstractVillager;
import net.minecraft.world.item.trading.MerchantOffers;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

// Read a villager's trade list without generating it (getOffers() would roll trades; the chat AI runs on a
// worker thread).
@Mixin(value = AbstractVillager.class, remap = false)
public interface AbstractVillagerOffersAccessor {
    @Accessor(value = "offers", remap = false)
    MerchantOffers mcaai$offers();
}
