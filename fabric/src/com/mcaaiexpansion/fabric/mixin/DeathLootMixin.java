package com.mcaaiexpansion.fabric.mixin;

import com.mcaaiexpansion.fabric.LootCapture;
import com.mcaaiexpansion.ai.Harvest;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Fabric's stand-in for NeoForge's LivingDropsEvent: while a mob a villager killed drops its loot, the villager keeps it. */
@Mixin(LivingEntity.class)
public abstract class DeathLootMixin {
    @Inject(method = "dropAllDeathLoot", at = @At("HEAD"))
    //#if MC>=12100
    private void mcaai$startCapture(ServerLevel level, DamageSource source, CallbackInfo ci) {
    //#else
    //$$ private void mcaai$startCapture(DamageSource source, CallbackInfo ci) {
    //#endif
        var v = Harvest.lootKeeper((LivingEntity) (Object) this, source);
        if (v != null) {
            LootCapture.start((LivingEntity) (Object) this, v);
        }
    }

    @Inject(method = "dropAllDeathLoot", at = @At("RETURN"))
    //#if MC>=12100
    private void mcaai$endCapture(ServerLevel level, DamageSource source, CallbackInfo ci) {
    //#else
    //$$ private void mcaai$endCapture(DamageSource source, CallbackInfo ci) {
    //#endif
        LootCapture.end((LivingEntity) (Object) this);
    }
}
