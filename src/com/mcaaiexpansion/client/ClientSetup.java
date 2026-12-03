package com.mcaaiexpansion.client;

import net.neoforged.fml.ModContainer;
import net.neoforged.neoforge.client.gui.ConfigurationScreen;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;
import net.neoforged.neoforge.common.NeoForge;

/** Client-only setup: the in-game settings screen (Mods -> MCA AI Expansion -> Config) and the build preview renderer. */
public final class ClientSetup {
    public static void init(ModContainer container) {
        container.registerExtensionPoint(IConfigScreenFactory.class, (mc, parent) -> new ConfigurationScreen(container, parent));
        NeoForge.EVENT_BUS.addListener(ClientPreview::onRender);
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent.LoggingOut e) -> com.mcaaiexpansion.ai.Activities.clear());
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent.LoggingOut e) -> ClientPreview.clearAll());
    }

    private ClientSetup() {
    }
}
