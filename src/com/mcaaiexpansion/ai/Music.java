package com.mcaaiexpansion.ai;

import com.mcaaiexpansion.Platform;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;

import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/**
 * Immersive Melodies: a villager carrying an instrument plays a song from Immersive Melodies' song list when asked
 * (its own InstrumentItem.play, as players and the MCA compat use it). Only when the mod is installed.
 */
public final class Music {
    private static final String ITEM = "immersive_melodies.item.InstrumentItem";
    private static List<String> songs;

    public static boolean loaded() {
        return Platform.isModLoaded("immersive_melodies");
    }

    private static boolean instrument(ItemStack s) {
        if (s.isEmpty()) {
            return false;
        }
        Class<?> c = s.getItem().getClass();
        while (c != null) {
            if (c.getName().equals(ITEM)) {
                return true;
            }
            c = c.getSuperclass();
        }
        return false;
    }

    /** The instrument the villager carries (hand first), or empty. */
    public static ItemStack instrumentOf(VillagerEntityMCA v) {
        if (instrument(v.getMainHandItem())) {
            return v.getMainHandItem();
        }
        for (int i = 0; i < v.getInventory().getContainerSize(); i++) {
            if (instrument(v.getInventory().getItem(i))) {
                return v.getInventory().getItem(i);
            }
        }
        return ItemStack.EMPTY;
    }

    /** Immersive Melodies' song list: file names under its data/immersive_melodies/melody folder. */
    static synchronized List<String> songs() {
        if (songs != null) {
            return songs;
        }
        List<String> out = new ArrayList<>();
        Path dir = Platform.modPath("immersive_melodies", "data/immersive_melodies/melody");
        if (dir != null) {
            try (Stream<Path> files = Files.list(dir)) {
                files.map(p -> p.getFileName().toString().replace("/", "")).filter(n -> n.endsWith(".midi")).sorted().forEach(out::add);
            } catch (Exception ignored) {
                // no list: no songs
            }
        }
        songs = out;
        return out;
    }

    private static String pretty(String file) {
        return file.replace(".midi", "").replace("_s_", "'s ").replace('_', ' ');
    }

    /** "skyrim", "the bard's song", "drunken sailor" -> its file, or null. */
    private static String match(String wanted) {
        String w = wanted.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9 ]", " ").replaceAll("\\s+", " ").trim();
        if (w.isEmpty()) {
            return null;
        }
        String best = null;
        for (String s : songs()) {
            String p = pretty(s).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9 ]", " ").replaceAll("\\s+", " ").trim();
            if (p.equals(w)) {
                return s;
            }
            if (best == null && (p.contains(w) || w.contains(p))) {
                best = s;
            }
        }
        return best;
    }

    public static String list() {
        List<String> names = new ArrayList<>();
        for (String s : songs()) {
            names.add(pretty(s));
        }
        return String.join(", ", names);
    }

    /** The instrument item's own method (play(stack, melody, level, player) / pause(stack, level)). */
    private static Method method(Object item, String name, int args) throws NoSuchMethodException {
        for (Method m : item.getClass().getMethods()) {
            if (m.getName().equals(name) && m.getParameterCount() == args
                    && (args < 3 || net.minecraft.world.level.Level.class.isAssignableFrom(m.getParameterTypes()[2]))) {
                return m;
            }
        }
        throw new NoSuchMethodException(ITEM + "." + name);
    }

    /** Play a song (server thread). */
    public static String play(VillagerEntityMCA v, String song) {
        ItemStack inst = instrumentOf(v);
        if (inst.isEmpty()) {
            return "refused: you have no instrument (someone could give you one)";
        }
        String file = match(song == null ? "" : song);
        if (file == null) {
            return "refused: you do not know that tune. The tunes you know: " + list();
        }
        try {
            if (v.getMainHandItem() != inst) { // into the hand to play it; what was there goes where the instrument was
                ItemStack held = v.getMainHandItem().copy();
                for (int i = 0; i < v.getInventory().getContainerSize(); i++) {
                    if (v.getInventory().getItem(i) == inst) {
                        v.getInventory().setItem(i, held);
                        break;
                    }
                }
                v.setItemInHand(InteractionHand.MAIN_HAND, inst);
            }
            ItemStack hand = v.getMainHandItem();
            method(hand.getItem(), "play", 4).invoke(hand.getItem(), hand, ResourceLocation.fromNamespaceAndPath("immersive_melodies", "melody/" + file), v.level(), v);
            Attention.stop(v.getUUID()); // free to play rather than stand to attention
            com.mcaaiexpansion.McaAiExpansion.LOG.info("[music] {} plays {}", v.getName().getString(), pretty(file));
            return "playing: you are now playing \"" + pretty(file) + "\" on your " + v.getMainHandItem().getHoverName().getString()
                    + "; say a few words at most";
        } catch (Throwable t) {
            com.mcaaiexpansion.McaAiExpansion.warnOnce("music:play", "Could not play a song with Immersive Melodies", t);
            return "refused: something went wrong";
        }
    }

    public static String stop(VillagerEntityMCA v) {
        ItemStack inst = v.getMainHandItem();
        if (!instrument(inst)) {
            return "you were not playing";
        }
        try {
            method(inst.getItem(), "pause", 2).invoke(inst.getItem(), inst, v.level());
            return "you stopped playing";
        } catch (Throwable t) {
            return "refused: something went wrong";
        }
    }

    private Music() {
    }
}
