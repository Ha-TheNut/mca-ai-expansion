package com.mcaaiexpansion.mixin;

import com.mcaaiexpansion.ai.Crushes;
import net.conczin.mca.Config;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.server.world.data.Village;
import net.conczin.mca.server.world.data.villageComponents.VillageMarriageManager;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;
import java.util.stream.Collectors;

/**
 * MCA marries two villagers of a village now and then (marriageChancePerMinute), picking the first suitable match.
 * With crushes on, nobody is paired off like that: at the same chance and under the same rules (unmarried adults,
 * attraction, no relatives, the village's marriage threshold) only two villagers with a crush on each other marry.
 */
@Mixin(value = VillageMarriageManager.class, remap = false)
public abstract class VillageMarriageMixin {
    @Shadow
    @Final
    private Village village;

    @Inject(method = "marry", at = @At("HEAD"), cancellable = true, remap = false)
    private void mcaai$couples(ServerLevel world, CallbackInfo ci) {
        if (!Crushes.enabled()) {
            return;
        }
        ci.cancel(); // handled here, with MCA's own chance and rules
        if (world.random.nextFloat() >= Config.getInstance().marriageChancePerMinute) {
            return;
        }
        List<VillagerEntityMCA> all = this.village.getResidents(world);
        List<VillagerEntityMCA> available = all.stream()
                .filter(v -> !v.isBaby())
                .filter(v -> !v.getRelationships().isMarried() && !v.getRelationships().isEngaged() && !v.getRelationships().isPromised())
                .collect(Collectors.toList());
        if (available.size() < 2 || available.size() <= all.size() * (1.0 - this.village.getMarriageThreshold())) {
            return;
        }
        if (!Crushes.roomForWedding(all)) {
            return; // a village keeps a good share of its adults single
        }
        VillagerEntityMCA[] c = Crushes.couple(world, available);
        if (c == null) {
            return;
        }
        c[0].getRelationships().marry(c[1]);
        c[1].getRelationships().marry(c[0]);
        if (Config.getInstance().villagerMarriageNotification) {
            this.village.broadCastMessage(world, "events.marry", c[0], c[1]);
        }
        this.village.getCivilRegistry().ifPresent(r -> r.addText(Component.translatable("events.marry", c[0].getName(), c[1].getName())));
        com.mcaaiexpansion.McaAiExpansion.LOG.info("[crush] {} and {} got married", c[0].getName().getString(), c[1].getName().getString());
    }
}
