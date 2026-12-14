package com.mcaaiexpansion.fabric;

import com.mcaaiexpansion.ClientConfig;
import com.mcaaiexpansion.Config;
import com.mcaaiexpansion.McaAiExpansion;
import com.mcaaiexpansion.Platform;
import com.mcaaiexpansion.net.PreviewPayload;
import com.mcaaiexpansion.net.TalkPayloads;
import com.mcaaiexpansion.v120.CustomPacketPayload;
import com.mcaaiexpansion.v120.StreamCodec;
import fuzs.forgeconfigapiport.api.config.v2.ForgeConfigRegistry;
import fuzs.forgeconfigapiport.api.config.v2.ModConfigEvents;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.EntityTrackingEvents;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraftforge.fml.config.ModConfig;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.function.BiConsumer;

/**
 * Fabric entry point for Minecraft 1.20.1: Fabric API's events and packets, Forge Config API Port's config.
 * Packets travel as plain buffers on the channel named by each payload's type.
 */
public final class FabricMod implements ModInitializer {
    /** How to write each payload class (both directions). */
    static final Map<Class<?>, StreamCodec<FriendlyByteBuf, ?>> CODECS = new HashMap<>();

    static {
        CODECS.put(PreviewPayload.class, PreviewPayload.CODEC);
        CODECS.put(TalkPayloads.History.class, TalkPayloads.History.CODEC);
        CODECS.put(TalkPayloads.Activity.class, TalkPayloads.Activity.CODEC);
        CODECS.put(TalkPayloads.Open.class, TalkPayloads.Open.CODEC);
        CODECS.put(TalkPayloads.Say.class, TalkPayloads.Say.CODEC);
        CODECS.put(TalkPayloads.Close.class, TalkPayloads.Close.CODEC);
        CODECS.put(com.mcaaiexpansion.net.WorkPayloads.Request.class, com.mcaaiexpansion.net.WorkPayloads.Request.CODEC);
        CODECS.put(com.mcaaiexpansion.net.WorkPayloads.Act.class, com.mcaaiexpansion.net.WorkPayloads.Act.CODEC);
        CODECS.put(com.mcaaiexpansion.net.WorkPayloads.Board.class, com.mcaaiexpansion.net.WorkPayloads.Board.CODEC);
        CODECS.put(com.mcaaiexpansion.net.Player2Payloads.ToClient.class, com.mcaaiexpansion.net.Player2Payloads.ToClient.CODEC);
        CODECS.put(com.mcaaiexpansion.net.Player2Payloads.Answer.class, com.mcaaiexpansion.net.Player2Payloads.Answer.CODEC);
    }

    @SuppressWarnings("unchecked")
    static FriendlyByteBuf write(CustomPacketPayload payload) {
        FriendlyByteBuf buf = PacketByteBufs.create();
        ((StreamCodec<FriendlyByteBuf, CustomPacketPayload>) CODECS.get(payload.getClass())).encode(buf, payload);
        return buf;
    }

    private static <T extends CustomPacketPayload> void receive(CustomPacketPayload.Type<T> type, StreamCodec<FriendlyByteBuf, T> codec,
                                                                BiConsumer<ServerPlayer, T> handler) {
        ServerPlayNetworking.registerGlobalReceiver(type.id(), (server, player, net, buf, sender) -> {
            T payload = codec.decode(buf);
            server.execute(() -> handler.accept(player, payload));
        });
    }

    @Override
    public void onInitialize() {
        Platform.set(new FabricPlatform());
        ForgeConfigRegistry.INSTANCE.register(McaAiExpansion.MOD_ID, ModConfig.Type.COMMON, Config.SPEC);
        ForgeConfigRegistry.INSTANCE.register(McaAiExpansion.MOD_ID, ModConfig.Type.CLIENT, ClientConfig.SPEC);
        ModConfigEvents.reloading(McaAiExpansion.MOD_ID).register(config -> McaAiExpansion.configReloaded());

        receive(TalkPayloads.Open.TYPE, TalkPayloads.Open.CODEC, (p, m) -> com.mcaaiexpansion.ai.MenuTalk.open(p, m.villager()));
        receive(TalkPayloads.Say.TYPE, TalkPayloads.Say.CODEC, (p, m) -> com.mcaaiexpansion.ai.MenuTalk.say(p, m.villager(), m.text()));
        receive(TalkPayloads.Close.TYPE, TalkPayloads.Close.CODEC, (p, m) -> com.mcaaiexpansion.ai.MenuTalk.close(p));
        receive(com.mcaaiexpansion.net.WorkPayloads.Request.TYPE, com.mcaaiexpansion.net.WorkPayloads.Request.CODEC, (p, m) -> com.mcaaiexpansion.build.WorkBoard.request(p, m.village()));
        receive(com.mcaaiexpansion.net.WorkPayloads.Act.TYPE, com.mcaaiexpansion.net.WorkPayloads.Act.CODEC, (p, m) -> com.mcaaiexpansion.build.WorkBoard.act(p, m));
        receive(com.mcaaiexpansion.net.Player2Payloads.Answer.TYPE, com.mcaaiexpansion.net.Player2Payloads.Answer.CODEC, (p, m) -> com.mcaaiexpansion.ai.Player2.answered(p, m.key()));

        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> McaAiExpansion.playerLoggedOut(handler.player));
        CommandRegistrationCallback.EVENT.register((dispatcher, registries, env) -> com.mcaaiexpansion.ai.Offers.register(dispatcher));
        ServerLifecycleEvents.SERVER_STARTED.register(McaAiExpansion::serverStarted);
        ServerLifecycleEvents.SERVER_STOPPING.register(McaAiExpansion::serverStopping);
        ServerLifecycleEvents.SERVER_STOPPED.register(McaAiExpansion::serverStopped);
        ServerLivingEntityEvents.AFTER_DEATH.register(McaAiExpansion::livingDied);
        // 1.20.1's Fabric API has no after-damage event: the check before damage is close enough for these hooks
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> {
            McaAiExpansion.livingDamaged(entity, source);
            return true;
        });
        EntityTrackingEvents.START_TRACKING.register(McaAiExpansion::startTracking);
        ServerTickEvents.END_SERVER_TICK.register(McaAiExpansion::serverTickEnd);
    }

    private static final class FabricPlatform extends Platform {
        @Override
        protected boolean modLoaded(String id) {
            return FabricLoader.getInstance().isModLoaded(id);
        }

        @Override
        protected Path pathInMod(String id, String path) {
            return FabricLoader.getInstance().getModContainer(id).flatMap(c -> c.findPath(path)).orElse(null);
        }

        @Override
        protected void toPlayer(ServerPlayer p, CustomPacketPayload payload) {
            if (ServerPlayNetworking.canSend(p, payload.type().id())) {
                ServerPlayNetworking.send(p, payload.type().id(), write(payload));
            }
        }

        @Override
        protected void toTracking(Entity e, CustomPacketPayload payload) {
            for (ServerPlayer p : PlayerLookup.tracking(e)) {
                toPlayer(p, payload);
            }
        }

        @Override
        protected void toServer(CustomPacketPayload payload) {
            FabricClient.send(payload);
        }

        @Override
        protected boolean dedicatedServer() {
            return FabricLoader.getInstance().getEnvironmentType() == EnvType.SERVER;
        }
    }
}
