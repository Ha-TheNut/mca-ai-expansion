package com.mcaaiexpansion.forge;

import com.mcaaiexpansion.client.ClientPreview;
import com.mcaaiexpansion.client.ClientTalk;
import com.mcaaiexpansion.net.PreviewPayload;
import com.mcaaiexpansion.net.TalkPayloads;
import net.minecraftforge.client.ConfigScreenHandler;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.ModLoadingContext;

/** Forge 1.20.1 client setup: the settings screen (Cloth Config when installed), packets, the build preview renderer. */
final class ForgeClient {
    static void init() {
        if (ModList.get().isLoaded("cloth_config")) {
            ModLoadingContext.get().registerExtensionPoint(ConfigScreenHandler.ConfigScreenFactory.class,
                    () -> new ConfigScreenHandler.ConfigScreenFactory((mc, parent) -> com.mcaaiexpansion.client.ClothScreen.create(parent)));
        }
        MinecraftForge.EVENT_BUS.addListener((RenderLevelStageEvent e) -> {
            if (e.getStage() == RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) {
                ClientPreview.render(e.getPoseStack(), e.getCamera().getPosition());
            }
        });
        MinecraftForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut e) -> {
            com.mcaaiexpansion.ai.Activities.clear();
            ClientPreview.clearAll();
        });
    }

    static void workBoard(com.mcaaiexpansion.net.WorkPayloads.Board b) {
        com.mcaaiexpansion.client.PlannerWork.accept(b);
    }

    static void player2(com.mcaaiexpansion.net.Player2Payloads.ToClient p) {
        com.mcaaiexpansion.client.Player2Login.accept(p);
    }

    static void preview(PreviewPayload p) {
        ClientPreview.accept(p);
    }

    static void history(TalkPayloads.History p) {
        ClientTalk.accept(p);
    }

    private ForgeClient() {
    }
}
