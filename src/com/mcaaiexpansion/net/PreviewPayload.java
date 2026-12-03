package com.mcaaiexpansion.net;

import com.mcaaiexpansion.McaAiExpansion;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Server -> client: show (or clear) the ghost preview of a planned build. Sent once when the preview opens or moves;
 * the client draws it from then on. Blocks are packed positions plus global block-state ids (synced registries).
 */
public record PreviewPayload(String id, String dimension, int ticks, long min, long max, long[] positions, int[] states) implements CustomPacketPayload {
    public static final int MAX_BLOCKS = 20000;

    public static final Type<PreviewPayload> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(McaAiExpansion.MOD_ID, "build_preview"));

    public static final StreamCodec<RegistryFriendlyByteBuf, PreviewPayload> CODEC = new Codec();

    private static final class Codec implements StreamCodec<RegistryFriendlyByteBuf, PreviewPayload> {
        @Override
        public void encode(RegistryFriendlyByteBuf buf, PreviewPayload p) {
            buf.writeUtf(p.id());
            buf.writeUtf(p.dimension());
            buf.writeVarInt(p.ticks());
            buf.writeLong(p.min());
            buf.writeLong(p.max());
            int n = Math.min(p.positions().length, MAX_BLOCKS);
            buf.writeVarInt(n);
            for (int i = 0; i < n; i++) {
                buf.writeLong(p.positions()[i]);
                buf.writeVarInt(p.states()[i]);
            }
        }

        @Override
        public PreviewPayload decode(RegistryFriendlyByteBuf buf) {
            String id = buf.readUtf();
            String dim = buf.readUtf();
            int ticks = buf.readVarInt();
            long min = buf.readLong();
            long max = buf.readLong();
            int n = buf.readVarInt();
            if (n < 0 || n > MAX_BLOCKS) {
                throw new IllegalArgumentException("build preview too large: " + n);
            }
            long[] pos = new long[n];
            int[] st = new int[n];
            for (int i = 0; i < n; i++) {
                pos[i] = buf.readLong();
                st[i] = buf.readVarInt();
            }
            return new PreviewPayload(id, dim, ticks, min, max, pos, st);
        }
    }

    /** A "remove this preview" message. */
    public static PreviewPayload clear(String id) {
        return new PreviewPayload(id, "", 0, 0, 0, new long[0], new int[0]);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
