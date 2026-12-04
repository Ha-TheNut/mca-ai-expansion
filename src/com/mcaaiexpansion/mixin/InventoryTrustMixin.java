package com.mcaaiexpansion.mixin;

import com.mcaaiexpansion.Config;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.interaction.Constraint;
import net.conczin.mca.entity.interaction.EntityCommandHandler;
import net.conczin.mca.entity.interaction.VillagerCommandHandler;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Set;

// A villager's inventory is its own (gifts, earnings, things held for deals). MCA only shows the Inventory button to
// family and the player's mercenary; Townstead shows it to everyone. Whatever the button: only family, the player's
// mercenary, or someone the villager trusts enough (inventoryHearts) may open it. Others are turned down in the
// villager's own words.
@Mixin(value = VillagerCommandHandler.class, remap = false)
public abstract class InventoryTrustMixin extends EntityCommandHandler<VillagerEntityMCA> {
    protected InventoryTrustMixin(VillagerEntityMCA entity) {
        super(entity);
    }

    @Inject(method = "handle", at = @At("HEAD"), cancellable = true, remap = false)
    private void mcaai$inventoryTrust(ServerPlayer player, String command, CallbackInfoReturnable<Boolean> cir) {
        if (!"inventory".equals(command) || player == null || player.isCreative()) {
            return;
        }
        try {
            VillagerEntityMCA v = this.entity;
            Set<Constraint> rel = Constraint.allMatching(v, player);
            int hearts = v.getVillagerBrain().getMemoriesForPlayer(player).getHearts();
            int need = Config.get(Config.POLICY_INVENTORY_HEARTS::get, 75);
            if (rel.contains(Constraint.FAMILY) || rel.contains(Constraint.MERCENARY) || hearts >= need) {
                return;
            }
            cir.setReturnValue(false);
            com.mcaaiexpansion.McaAiExpansion.LOG.info("[inventory] {} may not look through {}'s things ({} hearts, {} needed)",
                    player.getScoreboardName(), v.getName().getString(), hearts, need);
            if (com.mcaaiexpansion.ai.Brain.ready()) {
                com.mcaaiexpansion.ai.Brain.event(player, v, player.getScoreboardName() + " just tried to look through your belongings, but you do not "
                        + "know or trust them enough for that. Turn them down briefly in your own words, true to how you feel about them.");
            } else {
                player.displayClientMessage(net.minecraft.network.chat.Component.translatable("mca_ai_expansion.inventory.refused", v.getName()), true);
            }
        } catch (Throwable t) {
            com.mcaaiexpansion.McaAiExpansion.warnOnce("inventory-trust", "Could not check who may open a villager's inventory", t);
        }
    }
}
