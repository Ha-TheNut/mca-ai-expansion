package com.mcaaiexpansion.fabric;

import com.mcaaiexpansion.client.ClientPreview;
import com.mcaaiexpansion.client.ClientTalk;
import com.mcaaiexpansion.net.PreviewPayload;
import com.mcaaiexpansion.net.TalkPayloads;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** Fabric client setup: packets from the server, the build preview renderer, clean-up when leaving a world. */
public final class FabricClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        ClientPlayNetworking.registerGlobalReceiver(PreviewPayload.TYPE,
                (payload, ctx) -> ctx.client().execute(() -> ClientPreview.accept(payload)));
        ClientPlayNetworking.registerGlobalReceiver(TalkPayloads.History.TYPE,
                (payload, ctx) -> ctx.client().execute(() -> ClientTalk.accept(payload)));
        ClientPlayNetworking.registerGlobalReceiver(com.mcaaiexpansion.net.WorkPayloads.Board.TYPE,
                (payload, ctx) -> ctx.client().execute(() -> com.mcaaiexpansion.client.PlannerWork.accept(payload)));
        ClientPlayNetworking.registerGlobalReceiver(com.mcaaiexpansion.net.Player2Payloads.ToClient.TYPE,
                (payload, ctx) -> ctx.client().execute(() -> com.mcaaiexpansion.client.Player2Login.accept(payload)));
        ClientPlayNetworking.registerGlobalReceiver(TalkPayloads.Activity.TYPE,
                (payload, ctx) -> ctx.client().execute(() -> com.mcaaiexpansion.ai.Activities.set(payload.villager(), payload.text())));
        // shown by Mod Menu (through Forge Config API Port): Cloth Config's screen when installed, else the NeoForge-style one
        fuzs.forgeconfigapiport.fabric.api.neoforge.v4.client.ConfigScreenFactoryRegistry.INSTANCE.register(com.mcaaiexpansion.McaAiExpansion.MOD_ID,
                (id, parent) -> net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("cloth-config")
                        ? com.mcaaiexpansion.client.ClothScreen.create(parent)
                        : new net.neoforged.neoforge.client.gui.ConfigurationScreen(id, parent));
        WorldRenderEvents.AFTER_TRANSLUCENT.register(ctx -> ClientPreview.render(ctx.matrixStack(), ctx.camera().getPosition()));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            com.mcaaiexpansion.ai.Activities.clear();
            ClientPreview.clearAll();
        });
    }

    /** Client to server (only ever called on the client). */
    static void send(CustomPacketPayload payload) {
        if (ClientPlayNetworking.canSend(payload.type())) {
            ClientPlayNetworking.send(payload);
        }
    }
}
