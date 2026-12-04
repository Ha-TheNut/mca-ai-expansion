package com.mcaaiexpansion.v120;

import net.minecraft.resources.ResourceLocation;

/**
 * Minecraft 1.20.1 has no CustomPacketPayload: this stands in for it, so the shared packet records compile unchanged
 * (the preprocessor points their imports here). The 1.20.1 loader code sends them as plain FriendlyByteBuf packets on
 * the channel named by {@link Type#id()}.
 */
public interface CustomPacketPayload {
    Type<? extends CustomPacketPayload> type();

    record Type<T extends CustomPacketPayload>(ResourceLocation id) {
    }
}
