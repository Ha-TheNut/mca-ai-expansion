package com.mcaaiexpansion.client;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * The AI talk box inside Townstead's RPG dialogue (TownsteadDialogueMixin): whether it is showing, so Townstead's
 * dialogue frame moves up a little to make room for it underneath (TownsteadDialogueBoxMixin), and the few things
 * done to Townstead's screen, by name (Townstead's own classes are not compiled against; nothing here is needed).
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

    private static Object field(Object o, String name) {
        try {
            Field f = o.getClass().getDeclaredField(name);
            f.setAccessible(true);
            return f.get(o);
        } catch (Throwable t) {
            return null;
        }
    }

    private static Object call(Object o, String name, Class<?>[] types, Object... args) {
        if (o == null) {
            return null;
        }
        try {
            Method m = o.getClass().getMethod(name, types);
            return m.invoke(o, args);
        } catch (Throwable t) {
            return null;
        }
    }

    /** Townstead's clickable choices are hidden: with the box, the player just says what they want. */
    public static void hideChoices(Object screen) {
        call(field(screen, "choicePanel"), "setVisible", new Class<?>[]{boolean.class}, false);
    }

    /** The player's own line, into Townstead's dialogue log (as one of their choices). */
    public static void logPlayer(Object screen, String text) {
        call(field(screen, "log"), "addChoice", new Class<?>[]{net.minecraft.network.chat.Component.class}, net.minecraft.network.chat.Component.literal(text));
    }

    /** Opens or closes Townstead's dialogue log (the conversation so far). */
    public static void toggleLog(Object screen) {
        Object log = field(screen, "log");
        Object open = call(log, "isOpen", new Class<?>[0]);
        call(log, "setOpen", new Class<?>[]{boolean.class}, !Boolean.TRUE.equals(open));
    }

    public static boolean logOpen(Object screen) {
        return Boolean.TRUE.equals(call(field(screen, "log"), "isOpen", new Class<?>[0]));
    }

    private static Object typewriter(Object screen) {
        return call(field(screen, "dialogueBox"), "getTypewriter", new Class<?>[0]);
    }

    /** Is Townstead still typing out a line (its greeting, or one of ours)? */
    public static boolean typing(Object screen) {
        Object tw = typewriter(screen);
        Object done = call(tw, "isComplete", new Class<?>[0]);
        Object has = call(tw, "hasText", new Class<?>[0]);
        return Boolean.TRUE.equals(has) && Boolean.FALSE.equals(done);
    }

    /** The line just set types out from its first letter, whatever state the screen was in. */
    public static void typeFromStart(Object screen) {
        Object tw = typewriter(screen);
        if (tw == null) {
            return;
        }
        try {
            for (String n : new String[]{"revealedChars", "pageOffset"}) {
                Field f = tw.getClass().getDeclaredField(n);
                f.setAccessible(true);
                f.setInt(tw, 0);
            }
            Field acc = tw.getClass().getDeclaredField("revealAccumulator");
            acc.setAccessible(true);
            acc.setFloat(tw, 0F);
            Field c = tw.getClass().getDeclaredField("complete");
            c.setAccessible(true);
            Object total = call(tw, "getTotalChars", new Class<?>[0]);
            if (total instanceof Integer n && n > 0) {
                c.setBoolean(tw, false);
            }
        } catch (Throwable ignored) {
            // an older or newer Townstead: its own way of showing the line
        }
    }

    private TownsteadTalk() {
    }
}
