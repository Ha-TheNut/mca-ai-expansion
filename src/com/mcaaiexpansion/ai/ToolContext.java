package com.mcaaiexpansion.ai;

import net.conczin.mca.entity.VillagerEntityMCA;
import net.minecraft.server.level.ServerPlayer;

import java.util.concurrent.atomic.AtomicReference;

/** Who is acting, who asked, and (if the brain decided the message was for someone else) who should answer instead. */
public record ToolContext(VillagerEntityMCA villager, ServerPlayer speaker, AtomicReference<VillagerEntityMCA> handOver) {
    public ToolContext(VillagerEntityMCA villager, ServerPlayer speaker) {
        this(villager, speaker, new AtomicReference<>());
    }
}
