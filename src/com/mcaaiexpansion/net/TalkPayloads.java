package com.mcaaiexpansion.net;

import com.mcaaiexpansion.McaAiExpansion;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Talking to a villager inside MCA's menu (the Talk button): the client opens a conversation, sends lines, and gets the
 * conversation back. The conversation is the same one as in chat (one memory per villager), filtered to this player.
 */
public final class TalkPayloads {
    public static final int MAX_TEXT = 256;
    public static final int MAX_LINES = 60;

    /** Client -> server: the player pressed Talk. */
    public record Open(UUID villager) implements CustomPacketPayload {
        public static final Type<Open> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(McaAiExpansion.MOD_ID, "talk_open"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Open> CODEC = StreamCodec.of(
                (buf, p) -> buf.writeUUID(p.villager()), buf -> new Open(buf.readUUID()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** Client -> server: the player left the talk view (or closed the menu). */
    public record Close(UUID villager) implements CustomPacketPayload {
        public static final Type<Close> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(McaAiExpansion.MOD_ID, "talk_close"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Close> CODEC = StreamCodec.of(
                (buf, p) -> buf.writeUUID(p.villager()), buf -> new Close(buf.readUUID()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** Client -> server: a line the player typed in the menu. */
    public record Say(UUID villager, String text) implements CustomPacketPayload {
        public static final Type<Say> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(McaAiExpansion.MOD_ID, "talk_say"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Say> CODEC = StreamCodec.of(
                (buf, p) -> {
                    buf.writeUUID(p.villager());
                    buf.writeUtf(p.text(), MAX_TEXT);
                },
                buf -> new Say(buf.readUUID(), buf.readUtf(MAX_TEXT)));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /**
     * Server -> client: the conversation so far. Lines start with "y|" (the player), "v|" (the villager) or "e|"
     * (something that happened). enabled=false: the server does not do menu talk, so the client falls back to MCA's own.
     */
    public record History(UUID villager, boolean enabled, boolean thinking, List<String> lines) implements CustomPacketPayload {
        public static final Type<History> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(McaAiExpansion.MOD_ID, "talk_history"));
        public static final StreamCodec<RegistryFriendlyByteBuf, History> CODEC = StreamCodec.of(
                (buf, p) -> {
                    buf.writeUUID(p.villager());
                    buf.writeBoolean(p.enabled());
                    buf.writeBoolean(p.thinking());
                    int n = Math.min(MAX_LINES, p.lines().size());
                    buf.writeVarInt(n);
                    for (String l : p.lines().subList(p.lines().size() - n, p.lines().size())) {
                        buf.writeUtf(l, 4096);
                    }
                },
                buf -> {
                    UUID id = buf.readUUID();
                    boolean enabled = buf.readBoolean();
                    boolean thinking = buf.readBoolean();
                    int n = buf.readVarInt();
                    if (n < 0 || n > MAX_LINES) {
                        throw new IllegalArgumentException("too many talk lines: " + n);
                    }
                    List<String> lines = new ArrayList<>(n);
                    for (int i = 0; i < n; i++) {
                        lines.add(buf.readUtf(4096));
                    }
                    return new History(id, enabled, thinking, lines);
                });

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** Server -> client: what a villager is up to, shown beside its name ("" = nothing). */
    public record Activity(UUID villager, String text) implements CustomPacketPayload {
        public static final Type<Activity> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(McaAiExpansion.MOD_ID, "activity"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Activity> CODEC = StreamCodec.of(
                (buf, p) -> {
                    buf.writeUUID(p.villager());
                    buf.writeUtf(p.text(), 64);
                },
                buf -> new Activity(buf.readUUID(), buf.readUtf(64)));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    private TalkPayloads() {
    }
}
