package com.mcaaiexpansion.mixin;

import com.mcaaiexpansion.ai.Patrols;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.brain.tasks.PatrolVillageTask;
import net.minecraft.core.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Optional;

// MCA's guard patrol picks a random spot in the village; a guard with a patrol route walks its named posts instead.
@Mixin(value = PatrolVillageTask.class, remap = false)
public abstract class PatrolRouteMixin {
    @Inject(method = "getNextPosition", at = @At("HEAD"), cancellable = true, remap = false)
    private void mcaai$route(VillagerEntityMCA v, CallbackInfoReturnable<Optional<BlockPos>> cir) {
        Optional<BlockPos> post = Patrols.current(v);
        if (post.isPresent()) {
            cir.setReturnValue(post);
        }
    }
}
