package com.mcaaiexpansion;

import net.neoforged.neoforge.common.ModConfigSpec;

/** config/mca_ai_expansion-client.toml */
public final class ClientConfig {
    public static final ModConfigSpec SPEC;
    public static final ModConfigSpec.BooleanValue COLOUR_CHAT;
    public static final ModConfigSpec.ConfigValue<String> NAME_COLOUR;
    public static final ModConfigSpec.ConfigValue<String> SPEECH_COLOUR;
    public static final ModConfigSpec.BooleanValue MENU_TALK;

    static {
        ModConfigSpec.Builder b = new ModConfigSpec.Builder();
        b.comment("Villager lines in chat.").push("chat");
        COLOUR_CHAT = b.comment("Colour villager lines so they stand out from player chat.").define("colour", true);
        NAME_COLOUR = b.comment("Villager name colour, #RRGGBB.").define("nameColour", "#FFAA00");
        SPEECH_COLOUR = b.comment("Villager speech colour, #RRGGBB.").define("speechColour", "#E8DDB5");
        b.pop();
        b.comment("Talking in MCA's menu.").push("menu");
        MENU_TALK = b.comment("The Talk button opens a conversation you type in (the villager's AI), instead of MCA's scripted dialogue.").define("talk", true);
        b.pop();
        SPEC = b.build();
    }

    public static boolean menuTalk() {
        try {
            return !SPEC.isLoaded() || MENU_TALK.get();
        } catch (Throwable t) {
            return true;
        }
    }

    public static int colour(ModConfigSpec.ConfigValue<String> value, int fallback) {
        try {
            if (!SPEC.isLoaded()) {
                return fallback;
            }
            String s = value.get().trim();
            return Integer.parseInt(s.startsWith("#") ? s.substring(1) : s, 16) & 0xFFFFFF;
        } catch (Throwable t) {
            return fallback;
        }
    }

    private ClientConfig() {
    }
}
