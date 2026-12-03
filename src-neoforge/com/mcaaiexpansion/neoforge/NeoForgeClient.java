package com.mcaaiexpansion.neoforge;

import com.mcaaiexpansion.client.ClientPreview;
import net.neoforged.fml.ModContainer;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.gui.ConfigurationScreen;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;
import net.neoforged.neoforge.common.NeoForge;

/** NeoForge client setup: the in-game settings screen (Mods -> MCA AI Expansion -> Config) and the build preview renderer. */
final class NeoForgeClient {
    static void init(ModContainer container) {
        container.registerExtensionPoint(IConfigScreenFactory.class, (mc, parent) -> new ConfigurationScreen(container, parent));
        NeoForge.EVENT_BUS.addListener((RenderLevelStageEvent e) -> {
            if (e.getStage() == RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) {
                ClientPreview.render(e.getPoseStack(), e.getCamera().getPosition());
            }
        });
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut e) -> {
            com.mcaaiexpansion.ai.Activities.clear();
            ClientPreview.clearAll();
        });
    }

    private NeoForgeClient() {
    }
}
