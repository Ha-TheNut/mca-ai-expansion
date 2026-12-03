package com.mcaaiexpansion.mixin;

import net.conczin.mca.entity.ai.chatAI.OpenAIChatAI;
import net.minecraft.util.Tuple;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.List;
import java.util.Map;
import java.util.UUID;

// MCA's per-villager conversation memory, for prompt context.
@Mixin(value = OpenAIChatAI.class, remap = false)
public interface OpenAIChatAIAccessor {
    @Accessor(value = "memory", remap = false)
    static Map<UUID, List<Tuple<String, String>>> mcaai$memory() {
        throw new AssertionError();
    }

    @Accessor(value = "lastInteractions", remap = false)
    static Map<UUID, Long> mcaai$lastInteractions() {
        throw new AssertionError();
    }
}
