package com.mcaaiexpansion.fabric;

import com.mcaaiexpansion.client.ClientPreview;
import com.mcaaiexpansion.client.ClientTalk;
import com.mcaaiexpansion.net.PreviewPayload;
import com.mcaaiexpansion.net.TalkPayloads;
import com.mcaaiexpansion.v120.CustomPacketPayload;
import com.mcaaiexpansion.v120.StreamCodec;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.network.FriendlyByteBuf;

import java.util.function.Consumer;

/** Fabric client setup for Minecraft 1.20.1: packets from the server, the build preview renderer, clean-up on leaving. */
public final class FabricClient implements ClientModInitializer {
    private static <T extends CustomPacketPayload> void receive(CustomPacketPayload.Type<T> type, StreamCodec<FriendlyByteBuf, T> codec,
                                                                Consumer<T> handler) {
        ClientPlayNetworking.registerGlobalReceiver(type.id(), (client, net, buf, sender) -> {
            T payload = codec.decode(buf);
            client.execute(() -> handler.accept(payload));
        });
    }

    @Override
    public void onInitializeClient() {
        receive(PreviewPayload.TYPE, PreviewPayload.CODEC, ClientPreview::accept);
        receive(TalkPayloads.History.TYPE, TalkPayloads.History.CODEC, ClientTalk::accept);
        receive(TalkPayloads.Activity.TYPE, TalkPayloads.Activity.CODEC,
                p -> com.mcaaiexpansion.ai.Activities.set(p.villager(), p.text()));
        WorldRenderEvents.AFTER_TRANSLUCENT.register(ctx -> ClientPreview.render(ctx.matrixStack(), ctx.camera().getPosition()));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            com.mcaaiexpansion.ai.Activities.clear();
            ClientPreview.clearAll();
        });
    }

    /** Client to server (only ever called on the client). */
    static void send(CustomPacketPayload payload) {
        if (ClientPlayNetworking.canSend(payload.type().id())) {
            ClientPlayNetworking.send(payload.type().id(), FabricMod.write(payload));
        }
    }
}
