package com.mcaaiexpansion.fabric;

import com.mcaaiexpansion.ClientConfig;
import com.mcaaiexpansion.Config;
import com.mcaaiexpansion.McaAiExpansion;
import com.mcaaiexpansion.Platform;
import com.mcaaiexpansion.net.PreviewPayload;
import com.mcaaiexpansion.net.TalkPayloads;
import fuzs.forgeconfigapiport.fabric.api.neoforge.v4.NeoForgeConfigRegistry;
import fuzs.forgeconfigapiport.fabric.api.neoforge.v4.NeoForgeModConfigEvents;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.EntityTrackingEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.neoforged.fml.config.ModConfig;

import java.nio.file.Path;

/** Fabric entry point: wires Fabric API's events, packets and Forge Config API Port's config to the shared code. */
public final class FabricMod implements ModInitializer {
    @Override
    public void onInitialize() {
        Platform.set(new FabricPlatform());
        NeoForgeConfigRegistry.INSTANCE.register(McaAiExpansion.MOD_ID, ModConfig.Type.COMMON, Config.SPEC);
        NeoForgeConfigRegistry.INSTANCE.register(McaAiExpansion.MOD_ID, ModConfig.Type.CLIENT, ClientConfig.SPEC);
        NeoForgeModConfigEvents.reloading(McaAiExpansion.MOD_ID).register(config -> McaAiExpansion.configReloaded());

        PayloadTypeRegistry.playS2C().register(PreviewPayload.TYPE, PreviewPayload.CODEC);
        PayloadTypeRegistry.playS2C().register(TalkPayloads.History.TYPE, TalkPayloads.History.CODEC);
        PayloadTypeRegistry.playS2C().register(TalkPayloads.Activity.TYPE, TalkPayloads.Activity.CODEC);
        PayloadTypeRegistry.playC2S().register(TalkPayloads.Open.TYPE, TalkPayloads.Open.CODEC);
        PayloadTypeRegistry.playC2S().register(TalkPayloads.Say.TYPE, TalkPayloads.Say.CODEC);
        PayloadTypeRegistry.playC2S().register(TalkPayloads.Close.TYPE, TalkPayloads.Close.CODEC);
        PayloadTypeRegistry.playS2C().register(com.mcaaiexpansion.net.WorkPayloads.Board.TYPE, com.mcaaiexpansion.net.WorkPayloads.Board.CODEC);
        PayloadTypeRegistry.playC2S().register(com.mcaaiexpansion.net.WorkPayloads.Request.TYPE, com.mcaaiexpansion.net.WorkPayloads.Request.CODEC);
        PayloadTypeRegistry.playC2S().register(com.mcaaiexpansion.net.WorkPayloads.Act.TYPE, com.mcaaiexpansion.net.WorkPayloads.Act.CODEC);
        PayloadTypeRegistry.playS2C().register(com.mcaaiexpansion.net.Player2Payloads.ToClient.TYPE, com.mcaaiexpansion.net.Player2Payloads.ToClient.CODEC);
        PayloadTypeRegistry.playC2S().register(com.mcaaiexpansion.net.Player2Payloads.Answer.TYPE, com.mcaaiexpansion.net.Player2Payloads.Answer.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(com.mcaaiexpansion.net.Player2Payloads.Answer.TYPE,
                (payload, ctx) -> ctx.server().execute(() -> com.mcaaiexpansion.ai.Player2.answered(ctx.player(), payload.key())));
        ServerPlayNetworking.registerGlobalReceiver(com.mcaaiexpansion.net.WorkPayloads.Request.TYPE,
                (payload, ctx) -> ctx.server().execute(() -> com.mcaaiexpansion.build.WorkBoard.request(ctx.player(), payload.village())));
        ServerPlayNetworking.registerGlobalReceiver(com.mcaaiexpansion.net.WorkPayloads.Act.TYPE,
                (payload, ctx) -> ctx.server().execute(() -> com.mcaaiexpansion.build.WorkBoard.act(ctx.player(), payload)));
        ServerPlayNetworking.registerGlobalReceiver(TalkPayloads.Open.TYPE,
                (payload, ctx) -> ctx.server().execute(() -> com.mcaaiexpansion.ai.MenuTalk.open(ctx.player(), payload.villager())));
        ServerPlayNetworking.registerGlobalReceiver(TalkPayloads.Say.TYPE,
                (payload, ctx) -> ctx.server().execute(() -> com.mcaaiexpansion.ai.MenuTalk.say(ctx.player(), payload.villager(), payload.text())));
        ServerPlayNetworking.registerGlobalReceiver(TalkPayloads.Close.TYPE,
                (payload, ctx) -> ctx.server().execute(() -> com.mcaaiexpansion.ai.MenuTalk.close(ctx.player())));

        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> McaAiExpansion.playerLoggedOut(handler.player));
        CommandRegistrationCallback.EVENT.register((dispatcher, registries, env) -> com.mcaaiexpansion.ai.Offers.register(dispatcher));
        ServerLifecycleEvents.SERVER_STARTED.register(McaAiExpansion::serverStarted);
        ServerLifecycleEvents.SERVER_STOPPING.register(McaAiExpansion::serverStopping);
        ServerLifecycleEvents.SERVER_STOPPED.register(McaAiExpansion::serverStopped);
        ServerLivingEntityEvents.AFTER_DEATH.register(McaAiExpansion::livingDied);
        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, base, taken, blocked) -> McaAiExpansion.livingDamaged(entity, source));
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
            if (ServerPlayNetworking.canSend(p, payload.type())) {
                ServerPlayNetworking.send(p, payload);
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
