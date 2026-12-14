package com.mcaaiexpansion.net;

import com.mcaaiexpansion.McaAiExpansion;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** A Player2 login is kept on its owner's computer: the server hands it over once and asks for it after a restart. */
public final class Player2Payloads {
    public static final int KEEP = 0, FORGET = 1, ASK = 2;
    private static final int MAX = 2048;

    /** Server -> client: keep this login, forget it, or send back the one you have for this server. */
    public record ToClient(int what, String key) implements CustomPacketPayload {
        public static final Type<ToClient> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(McaAiExpansion.MOD_ID, "player2_login"));
        public static final StreamCodec<RegistryFriendlyByteBuf, ToClient> CODEC = StreamCodec.of(
                (buf, p) -> {
                    buf.writeVarInt(p.what());
                    buf.writeUtf(p.key(), MAX);
                },
                buf -> new ToClient(buf.readVarInt(), buf.readUtf(MAX)));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }

        @Override
        public String toString() {
            return "ToClient[what=" + what + "]"; // never the key
        }
    }

    /** Client -> server: the login kept for this server, "" if none. */
    public record Answer(String key) implements CustomPacketPayload {
        public static final Type<Answer> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(McaAiExpansion.MOD_ID, "player2_answer"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Answer> CODEC = StreamCodec.of(
                (buf, p) -> buf.writeUtf(p.key(), MAX), buf -> new Answer(buf.readUtf(MAX)));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }

        @Override
        public String toString() {
            return "Answer[]"; // never the key
        }
    }

    private Player2Payloads() {
    }
}
