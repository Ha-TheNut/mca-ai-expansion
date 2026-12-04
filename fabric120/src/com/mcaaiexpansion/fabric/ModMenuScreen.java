package com.mcaaiexpansion.fabric;

import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;
import net.fabricmc.loader.api.FabricLoader;

/** Mod Menu's settings button (Minecraft 1.20.1): Cloth Config's screen when it is installed, else none. */
public final class ModMenuScreen implements ModMenuApi {
    @Override
    public ConfigScreenFactory<?> getModConfigScreenFactory() {
        return parent -> FabricLoader.getInstance().isModLoaded("cloth-config")
                ? com.mcaaiexpansion.client.ClothScreen.create(parent)
                : null;
    }
}
