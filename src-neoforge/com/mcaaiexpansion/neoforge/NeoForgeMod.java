package com.mcaaiexpansion.neoforge;

import com.mcaaiexpansion.ClientConfig;
import com.mcaaiexpansion.Config;
import com.mcaaiexpansion.McaAiExpansion;
import com.mcaaiexpansion.Platform;
import com.mcaaiexpansion.ai.Harvest;
import com.mcaaiexpansion.net.PreviewPayload;
import com.mcaaiexpansion.net.TalkPayloads;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.event.config.ModConfigEvent;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingDropsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.BlockDropsEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import java.nio.file.Path;

/** NeoForge entry point: wires NeoForge's events, packets and config to the shared code. */
@Mod(McaAiExpansion.MOD_ID)
public final class NeoForgeMod {
    public NeoForgeMod(IEventBus modBus, ModContainer container) {
        Platform.set(new NeoForgePlatform());
        container.registerConfig(ModConfig.Type.COMMON, Config.SPEC);
        container.registerConfig(ModConfig.Type.CLIENT, ClientConfig.SPEC);
        modBus.addListener((RegisterPayloadHandlersEvent e) -> {
            // the mod's own version: a client with a different build of the mod is turned away at login (NeoForge names the mod),
            // so client and server always run the same villager code
            var r = e.registrar(container.getModInfo().getVersion().toString());
            r.playToClient(PreviewPayload.TYPE, PreviewPayload.CODEC,
                    (payload, ctx) -> ctx.enqueueWork(() -> com.mcaaiexpansion.client.ClientPreview.accept(payload)));
            r.playToClient(TalkPayloads.History.TYPE, TalkPayloads.History.CODEC,
                    (payload, ctx) -> ctx.enqueueWork(() -> com.mcaaiexpansion.client.ClientTalk.accept(payload)));
            r.playToClient(TalkPayloads.Activity.TYPE, TalkPayloads.Activity.CODEC,
                    (payload, ctx) -> ctx.enqueueWork(() -> com.mcaaiexpansion.ai.Activities.set(payload.villager(), payload.text())));
            r.playToClient(com.mcaaiexpansion.net.WorkPayloads.Board.TYPE, com.mcaaiexpansion.net.WorkPayloads.Board.CODEC,
                    (payload, ctx) -> ctx.enqueueWork(() -> com.mcaaiexpansion.client.PlannerWork.accept(payload)));
            r.playToServer(com.mcaaiexpansion.net.WorkPayloads.Request.TYPE, com.mcaaiexpansion.net.WorkPayloads.Request.CODEC,
                    (payload, ctx) -> ctx.enqueueWork(() -> {
                        if (ctx.player() instanceof ServerPlayer sp) {
                            com.mcaaiexpansion.build.WorkBoard.request(sp, payload.village());
                        }
                    }));
            r.playToServer(com.mcaaiexpansion.net.WorkPayloads.Act.TYPE, com.mcaaiexpansion.net.WorkPayloads.Act.CODEC,
                    (payload, ctx) -> ctx.enqueueWork(() -> {
                        if (ctx.player() instanceof ServerPlayer sp) {
                            com.mcaaiexpansion.build.WorkBoard.act(sp, payload);
                        }
                    }));
            r.playToClient(com.mcaaiexpansion.net.Player2Payloads.ToClient.TYPE, com.mcaaiexpansion.net.Player2Payloads.ToClient.CODEC,
                    (payload, ctx) -> ctx.enqueueWork(() -> com.mcaaiexpansion.client.Player2Login.accept(payload)));
            r.playToServer(com.mcaaiexpansion.net.Player2Payloads.Answer.TYPE, com.mcaaiexpansion.net.Player2Payloads.Answer.CODEC,
                    (payload, ctx) -> ctx.enqueueWork(() -> {
                        if (ctx.player() instanceof ServerPlayer sp) {
                            com.mcaaiexpansion.ai.Player2.answered(sp, payload.key());
                        }
                    }));
            r.playToServer(TalkPayloads.Open.TYPE, TalkPayloads.Open.CODEC,
                    (payload, ctx) -> ctx.enqueueWork(() -> {
                        if (ctx.player() instanceof ServerPlayer sp) {
                            com.mcaaiexpansion.ai.MenuTalk.open(sp, payload.villager());
                        }
                    }));
            r.playToServer(TalkPayloads.Say.TYPE, TalkPayloads.Say.CODEC,
                    (payload, ctx) -> ctx.enqueueWork(() -> {
                        if (ctx.player() instanceof ServerPlayer sp) {
                            com.mcaaiexpansion.ai.MenuTalk.say(sp, payload.villager(), payload.text());
                        }
                    }));
            r.playToServer(TalkPayloads.Close.TYPE, TalkPayloads.Close.CODEC,
                    (payload, ctx) -> ctx.enqueueWork(() -> {
                        if (ctx.player() instanceof ServerPlayer sp) {
                            com.mcaaiexpansion.ai.MenuTalk.close(sp);
                        }
                    }));
        });
        modBus.addListener((ModConfigEvent.Reloading e) -> McaAiExpansion.configReloaded());
        if (FMLEnvironment.dist.isClient()) {
            NeoForgeClient.init(container);
        }
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerLoggedOutEvent e) -> McaAiExpansion.playerLoggedOut(e.getEntity()));
        NeoForge.EVENT_BUS.addListener((RegisterCommandsEvent e) -> com.mcaaiexpansion.ai.Offers.register(e.getDispatcher()));
        NeoForge.EVENT_BUS.addListener((ServerStartedEvent e) -> McaAiExpansion.serverStarted(e.getServer()));
        NeoForge.EVENT_BUS.addListener((ServerStoppingEvent e) -> McaAiExpansion.serverStopping(e.getServer()));
        NeoForge.EVENT_BUS.addListener((ServerStoppedEvent e) -> McaAiExpansion.serverStopped(e.getServer()));
        NeoForge.EVENT_BUS.addListener((LivingDeathEvent e) -> McaAiExpansion.livingDied(e.getEntity(), e.getSource()));
        NeoForge.EVENT_BUS.addListener((LivingDamageEvent.Post e) -> McaAiExpansion.livingDamaged(e.getEntity(), e.getSource()));
        NeoForge.EVENT_BUS.addListener((PlayerEvent.StartTracking e) -> McaAiExpansion.startTracking(e.getTarget(), e.getEntity()));
        NeoForge.EVENT_BUS.addListener((BlockDropsEvent e) -> {
            var v = Harvest.blockKeeper(e.getBreaker());
            if (v != null) {
                Harvest.collect(v, e.getDrops());
            }
        });
        NeoForge.EVENT_BUS.addListener((LivingDropsEvent e) -> {
            var v = Harvest.lootKeeper(e.getEntity(), e.getSource());
            if (v != null) {
                Harvest.collect(v, e.getDrops());
            }
        });
        NeoForge.EVENT_BUS.addListener((ServerTickEvent.Post e) -> McaAiExpansion.serverTickEnd(e.getServer()));
    }

    private static final class NeoForgePlatform extends Platform {
        @Override
        protected boolean modLoaded(String id) {
            return ModList.get().isLoaded(id);
        }

        @Override
        protected Path pathInMod(String id, String path) {
            var file = ModList.get().getModFileById(id);
            return file == null ? null : file.getFile().findResource(path);
        }

        @Override
        protected void toPlayer(ServerPlayer p, CustomPacketPayload payload) {
            PacketDistributor.sendToPlayer(p, payload);
        }

        @Override
        protected void toTracking(Entity e, CustomPacketPayload payload) {
            PacketDistributor.sendToPlayersTrackingEntity(e, payload);
        }

        @Override
        protected void toServer(CustomPacketPayload payload) {
            PacketDistributor.sendToServer(payload);
        }

        @Override
        protected boolean dedicatedServer() {
            return FMLEnvironment.dist.isDedicatedServer();
        }
    }
}
