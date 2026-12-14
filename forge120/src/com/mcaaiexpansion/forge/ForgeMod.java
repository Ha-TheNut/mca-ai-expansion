package com.mcaaiexpansion.forge;

import com.mcaaiexpansion.ClientConfig;
import com.mcaaiexpansion.Config;
import com.mcaaiexpansion.McaAiExpansion;
import com.mcaaiexpansion.Platform;
import com.mcaaiexpansion.ai.Harvest;
import com.mcaaiexpansion.net.PreviewPayload;
import com.mcaaiexpansion.net.TalkPayloads;
import com.mcaaiexpansion.v120.CustomPacketPayload;
import com.mcaaiexpansion.v120.StreamCodec;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.living.LivingDropsEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.config.ModConfig;
import net.minecraftforge.fml.event.config.ModConfigEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.fml.loading.FMLEnvironment;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.nio.file.Path;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

/** Forge entry point for Minecraft 1.20.1: wires Forge's events, packets (a SimpleChannel) and config to the shared code. */
@Mod(McaAiExpansion.MOD_ID)
public final class ForgeMod {
    /** Client and server must run the same build of the mod (as on NeoForge): the channel version is the mod version. */
    private static final String VERSION = ModList.get().getModContainerById(McaAiExpansion.MOD_ID)
            .map(c -> c.getModInfo().getVersion().toString()).orElse("1");
    static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            new ResourceLocation(McaAiExpansion.MOD_ID, "main"), () -> VERSION, VERSION::equals, VERSION::equals);
    private static int nextId;

    private static <T extends CustomPacketPayload> void register(Class<T> type, StreamCodec<FriendlyByteBuf, T> codec,
                                                                NetworkDirection dir, BiConsumer<T, NetworkEvent.Context> handler) {
        CHANNEL.messageBuilder(type, nextId++, dir)
                .encoder((msg, buf) -> codec.encode(buf, msg))
                .decoder(codec::decode)
                .consumerMainThread((msg, ctx) -> {
                    handler.accept(msg, ctx.get());
                    ctx.get().setPacketHandled(true);
                })
                .add();
    }

    private static <T extends CustomPacketPayload> void toServer(Class<T> type, StreamCodec<FriendlyByteBuf, T> codec,
                                                                BiConsumer<T, ServerPlayer> handler) {
        register(type, codec, NetworkDirection.PLAY_TO_SERVER, (msg, ctx) -> {
            if (ctx.getSender() != null) {
                handler.accept(msg, ctx.getSender());
            }
        });
    }

    public ForgeMod() {
        Platform.set(new ForgePlatform());
        ModLoadingContext.get().registerConfig(ModConfig.Type.COMMON, Config.SPEC);
        ModLoadingContext.get().registerConfig(ModConfig.Type.CLIENT, ClientConfig.SPEC);
        var modBus = FMLJavaModLoadingContext.get().getModEventBus();
        modBus.addListener((ModConfigEvent.Reloading e) -> McaAiExpansion.configReloaded());

        // client-bound packets are handled by ForgeClient (only loaded on a client)
        register(PreviewPayload.class, PreviewPayload.CODEC, NetworkDirection.PLAY_TO_CLIENT, (m, c) -> ForgeClient.preview(m));
        register(TalkPayloads.History.class, TalkPayloads.History.CODEC, NetworkDirection.PLAY_TO_CLIENT, (m, c) -> ForgeClient.history(m));
        register(TalkPayloads.Activity.class, TalkPayloads.Activity.CODEC, NetworkDirection.PLAY_TO_CLIENT,
                (m, c) -> com.mcaaiexpansion.ai.Activities.set(m.villager(), m.text()));
        register(com.mcaaiexpansion.net.WorkPayloads.Board.class, com.mcaaiexpansion.net.WorkPayloads.Board.CODEC, NetworkDirection.PLAY_TO_CLIENT, (m, c) -> ForgeClient.workBoard(m));
        toServer(com.mcaaiexpansion.net.WorkPayloads.Request.class, com.mcaaiexpansion.net.WorkPayloads.Request.CODEC, (m, p) -> com.mcaaiexpansion.build.WorkBoard.request(p, m.village()));
        toServer(com.mcaaiexpansion.net.WorkPayloads.Act.class, com.mcaaiexpansion.net.WorkPayloads.Act.CODEC, (m, p) -> com.mcaaiexpansion.build.WorkBoard.act(p, m));
        toServer(TalkPayloads.Open.class, TalkPayloads.Open.CODEC, (m, p) -> com.mcaaiexpansion.ai.MenuTalk.open(p, m.villager()));
        toServer(TalkPayloads.Say.class, TalkPayloads.Say.CODEC, (m, p) -> com.mcaaiexpansion.ai.MenuTalk.say(p, m.villager(), m.text()));
        register(com.mcaaiexpansion.net.Player2Payloads.ToClient.class, com.mcaaiexpansion.net.Player2Payloads.ToClient.CODEC, NetworkDirection.PLAY_TO_CLIENT, (m, c) -> ForgeClient.player2(m));
        toServer(com.mcaaiexpansion.net.Player2Payloads.Answer.class, com.mcaaiexpansion.net.Player2Payloads.Answer.CODEC, (m, p) -> com.mcaaiexpansion.ai.Player2.answered(p, m.key()));
        toServer(TalkPayloads.Close.class, TalkPayloads.Close.CODEC, (m, p) -> com.mcaaiexpansion.ai.MenuTalk.close(p));

        if (FMLEnvironment.dist.isClient()) {
            ForgeClient.init();
        }
        var bus = MinecraftForge.EVENT_BUS;
        bus.addListener((PlayerEvent.PlayerLoggedOutEvent e) -> McaAiExpansion.playerLoggedOut(e.getEntity()));
        bus.addListener((RegisterCommandsEvent e) -> com.mcaaiexpansion.ai.Offers.register(e.getDispatcher()));
        bus.addListener((ServerStartedEvent e) -> McaAiExpansion.serverStarted(e.getServer()));
        bus.addListener((ServerStoppingEvent e) -> McaAiExpansion.serverStopping(e.getServer()));
        bus.addListener((ServerStoppedEvent e) -> McaAiExpansion.serverStopped(e.getServer()));
        bus.addListener((LivingDeathEvent e) -> McaAiExpansion.livingDied(e.getEntity(), e.getSource()));
        bus.addListener((LivingDamageEvent e) -> McaAiExpansion.livingDamaged(e.getEntity(), e.getSource()));
        bus.addListener((PlayerEvent.StartTracking e) -> McaAiExpansion.startTracking(e.getTarget(), e.getEntity()));
        bus.addListener((LivingDropsEvent e) -> {
            var v = Harvest.lootKeeper(e.getEntity(), e.getSource());
            if (v != null) {
                Harvest.collect(v, e.getDrops());
            }
        });
        bus.addListener((TickEvent.ServerTickEvent e) -> {
            if (e.phase == TickEvent.Phase.END) {
                McaAiExpansion.serverTickEnd(e.getServer());
            }
        });
    }

    private static final class ForgePlatform extends Platform {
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
            if (CHANNEL.isRemotePresent(p.connection.connection)) {
                CHANNEL.send(PacketDistributor.PLAYER.with(() -> p), payload);
            }
        }

        @Override
        protected void toTracking(Entity e, CustomPacketPayload payload) {
            CHANNEL.send(PacketDistributor.TRACKING_ENTITY.with(() -> e), payload);
        }

        @Override
        protected void toServer(CustomPacketPayload payload) {
            CHANNEL.sendToServer(payload);
        }

        @Override
        protected boolean dedicatedServer() {
            return FMLEnvironment.dist.isDedicatedServer();
        }
    }
}
