package com.mcaaiexpansion.client;

/**
 * The AI talk box inside Townstead's RPG dialogue (TownsteadDialogueMixin): whether it is showing, so Townstead's
 * dialogue frame moves up a little to make room for it underneath (TownsteadDialogueBoxMixin).
 */
public final class TownsteadTalk {
    /** Height kept free under Townstead's dialogue frame for the box. */
    public static final int ROOM = 20;
    private static boolean on;

    public static boolean room() {
        return on;
    }

    public static void set(boolean b) {
        on = b;
    }

    private TownsteadTalk() {
    }
}
