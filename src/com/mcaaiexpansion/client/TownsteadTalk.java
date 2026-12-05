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
    /** True while we put a line in Townstead's frame ourselves; any other line waits (see hold). */
    public static boolean ours;
    /** True while Townstead tells one of its stories (a persona's lesson): its own lines and choices, the box steps aside. */
    public static boolean story;

    /** Is Townstead telling a story on this screen? */
    public static boolean storyActive(Object screen) {
        return Boolean.TRUE.equals(field(screen, "storyActive"));
    }
    private static net.minecraft.network.chat.Component held;

    /** A line Townstead (or MCA) wanted to show while the AI talk is on: kept back, the latest one only. */
    public static void hold(net.minecraft.network.chat.Component line) {
        held = line;
    }

    public static net.minecraft.network.chat.Component takeHeld() {
        net.minecraft.network.chat.Component h = held;
        held = null;
        return h;
    }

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

    /** A story this villager has for the player (a persona calling them over), as Townstead's choice label, or null. */
    public static net.minecraft.network.chat.Component storyOffer(Object screen) {
        Object e = field(field(screen, "choicePanel"), "storyEntry");
        return e instanceof net.minecraft.network.chat.Component c ? c : null;
    }

    /** Townstead's own story mark for this villager (the "!" over its head, in the player's chosen style), or null. */
    public static net.minecraft.resources.ResourceLocation storyMark(net.minecraft.world.entity.Entity e) {
        try {
            Class<?> c = Class.forName("com.aetherianartificer.townstead.client.story.StoryCallMarks");
            byte state = 2; // calling
            if (e != null) {
                Method st = c.getDeclaredMethod("state", net.minecraft.world.entity.Entity.class);
                st.setAccessible(true);
                Object s = st.invoke(null, e);
                if (s instanceof Byte b && b > 0) {
                    state = b;
                }
            }
            Object rl = c.getMethod("sprite", byte.class).invoke(null, state);
            return rl instanceof net.minecraft.resources.ResourceLocation r ? r : null;
        } catch (Throwable t) {
            return null;
        }
    }

    /** Start that story, exactly as Townstead's own choice does. */
    public static void startStory(Object screen) {
        try {
            Method m = screen.getClass().getDeclaredMethod("selectChoice", String.class);
            m.setAccessible(true);
            m.invoke(screen, "townstead:story");
        } catch (Throwable ignored) {
            // no story to start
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

    /** The frame's top edge (Townstead's dialogue box), or -1. */
    public static int frameTop(Object screen) {
        Object y = call(field(screen, "dialogueBox"), "getY", new Class<?>[0]);
        return y instanceof Integer i ? i : -1;
    }

    /** The player's own line in the frame, under their name, while the villager thinks about it. */
    public static void showOwn(Object screen, net.minecraft.network.chat.Component name, String text, net.minecraft.client.gui.Font font) {
        Object box = field(screen, "dialogueBox");
        ours = true;
        try {
            call(box, "setVillagerName", new Class<?>[]{net.minecraft.network.chat.Component.class}, name);
            call(box, "setText", new Class<?>[]{net.minecraft.network.chat.Component.class, net.minecraft.client.gui.Font.class},
                    net.minecraft.network.chat.Component.literal(text).withStyle(net.minecraft.ChatFormatting.GRAY), font);
            typeFromStart(screen);
            playing(screen); // Townstead only types a line out while its screen is in its "typing" state
        } finally {
            ours = false;
        }
    }

    /** Puts Townstead's screen in its "typing a line" state, so the line in the frame is typed out letter by letter. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void playing(Object screen) {
        try {
            Field f = screen.getClass().getDeclaredField("state");
            f.setAccessible(true);
            f.set(screen, Enum.valueOf((Class<Enum>) f.getType(), "TYPEWRITER_PLAYING"));
        } catch (Throwable ignored) {
            // another Townstead: the line just shows
        }
    }

    /** The name over the frame (the speaker): the villager's again after the player's own line was shown. */
    public static void setName(Object screen, net.minecraft.network.chat.Component name) {
        call(field(screen, "dialogueBox"), "setVillagerName", new Class<?>[]{net.minecraft.network.chat.Component.class}, name);
    }

    /**
     * Has the line in the frame moved on past its first page (its start no longer to be seen)? Townstead's page count,
     * or else: the first line the frame shows is not the start of the reply.
     */
    public static boolean pagedOn(Object screen, String reply) {
        Object tw = typewriter(screen);
        Object off = tw == null ? null : field(tw, "pageOffset");
        if (off instanceof Integer i && i > 0) {
            return true;
        }
        Object rows = call(tw, "getRevealedLines", new Class<?>[0]);
        if (reply != null && rows instanceof java.util.List<?> list && !list.isEmpty() && list.get(0) instanceof net.minecraft.util.FormattedCharSequence seq) {
            StringBuilder first = new StringBuilder();
            seq.accept((pos, style, cp) -> {
                first.appendCodePoint(cp);
                return true;
            });
            String f = first.toString().trim();
            return !f.isEmpty() && !reply.trim().startsWith(f);
        }
        return false;
    }

    /** Does the frame's line have another page to come? (the dialogue box itself) */
    public static boolean morePages(Object dialogueBox) {
        return Boolean.TRUE.equals(call(call(dialogueBox, "getTypewriter", new Class<?>[0]), "hasMorePages", new Class<?>[0]));
    }

    private static Object typewriter(Object screen) {
        return call(field(screen, "dialogueBox"), "getTypewriter", new Class<?>[0]);
    }

    /** Is a line still going: being typed out, or with more pages to come? */
    public static boolean typing(Object screen) {
        Object tw = typewriter(screen);
        Object done = call(tw, "isComplete", new Class<?>[0]);
        Object has = call(tw, "hasText", new Class<?>[0]);
        return Boolean.TRUE.equals(has) && (Boolean.FALSE.equals(done) || Boolean.TRUE.equals(call(tw, "hasMorePages", new Class<?>[0])));
    }

    /** Has the frame filled a page and is waiting to turn to the next? */
    public static boolean waitingForPage(Object screen) {
        Object tw = typewriter(screen);
        return Boolean.TRUE.equals(call(tw, "needsPageAdvance", new Class<?>[0])) || Boolean.TRUE.equals(call(tw, "isPaused", new Class<?>[0]));
    }

    public static void nextPage(Object screen) {
        call(typewriter(screen), "advancePage", new Class<?>[0]);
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
