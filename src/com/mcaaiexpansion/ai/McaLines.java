package com.mcaaiexpansion.ai;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mcaaiexpansion.McaAiExpansion;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.level.ServerPlayer;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * MCA's villager lines leave the server as keys like "#Gmale.#Emca:sensitive.#Pcleric.#TADULT.villager.grieving", and
 * only MCA's client picks the words (the most specific of "male.sensitive.cleric.adult.villager.grieving/3" ... down to
 * "villager.grieving/1"). The server cannot read them, so the talk menu showed the key. This picks the line on the
 * server, from MCA's own language files in the player's language, so chat and the menu show the same words.
 */
public final class McaLines {
    private static final Map<String, Map<String, List<String>>> POOLS = new ConcurrentHashMap<>();
    /** The key (without its tags) of the line just resolved on this thread, so its memory note can say what it was about. */
    static final ThreadLocal<String> LAST_BASE = new ThreadLocal<>();

    /** villager/category -> game time of its last line of that kind */
    private static final Map<String, Long> LAST_LINE = new ConcurrentHashMap<>();

    /**
     * MCA repeats battle cries, screams and mourning lines very often. True if this villager said one of the same kind
     * too recently, so this one is left out (the same line to several players in one tick still goes to all of them).
     */
    public static boolean tooSoon(Component message, ServerPlayer player, java.util.UUID villager) {
        if (message == null || villager == null || !(message.getContents() instanceof TranslatableContents t)) {
            return false;
        }
        String base = t.getKey();
        while (base.startsWith("#") && base.indexOf('.') > 0) {
            base = base.substring(base.indexOf('.') + 1);
        }
        base = fighter(base, player, villager);
        String kind;
        int seconds;
        if (base.equals("villager.attack")) {
            kind = "cry";
            seconds = com.mcaaiexpansion.Config.get(com.mcaaiexpansion.Config.CHAT_CRY_SECONDS::get, 45);
        } else if (base.equals("villager.scream") || base.equals("villager.badly_hurt") || base.equals("villager.hurt")) {
            kind = "hurt";
            seconds = com.mcaaiexpansion.Config.get(com.mcaaiexpansion.Config.CHAT_HURT_SECONDS::get, 30);
        } else if (base.contains("grieving")) {
            kind = "grief";
            seconds = com.mcaaiexpansion.Config.get(com.mcaaiexpansion.Config.CHAT_GRIEF_SECONDS::get, 300);
        } else {
            return false;
        }
        if (seconds <= 0) {
            return false;
        }
        long now = player.serverLevel().getGameTime();
        String key = villager + "/" + kind;
        Long last = LAST_LINE.get(key);
        if (last != null && last != now && now - last < seconds * 20L) {
            return true;
        }
        if (LAST_LINE.size() > 4096) {
            LAST_LINE.clear();
        }
        LAST_LINE.put(key, now);
        return false;
    }

    /** A note for the villager's memory about a line of this kind, or null for the plain one. */
    static String note(String base, String player) {
        if (base == null) {
            return null;
        }
        if (base.contains("grieving")) {
            return "(You were at the graveyard, mourning someone of yours who died, and said this aloud with " + player + " nearby.)";
        }
        return null;
    }

    /** The words for this line in the player's language, or null if it is not one of MCA's keyed lines. */
    public static String resolve(Component message, ServerPlayer player) {
        return resolve(message, player, null);
    }

    /** Fighters do not scream for help: a guard or archer in a fight gets one of MCA's battle cries instead of a panic line. */
    private static String fighter(String base, ServerPlayer player, java.util.UUID villager) {
        if (villager == null || !(base.equals("villager.scream") || base.equals("villager.badly_hurt"))) {
            return base;
        }
        if (player.serverLevel().getEntity(villager) instanceof net.conczin.mca.entity.VillagerEntityMCA v) {
            String job = Tools.job(v);
            if (v.isGuard() || job.equals("guard") || job.equals("archer") || Combat.fighting(v)) {
                return "villager.attack";
            }
        }
        return base;
    }

    public static String resolve(Component message, ServerPlayer player, java.util.UUID villager) {
        if (message == null || !(message.getContents() instanceof TranslatableContents t)) {
            return null;
        }
        String key = t.getKey();
        List<String> tags = new ArrayList<>();
        String base = key;
        LAST_BASE.remove();
        while (base.startsWith("#")) {
            int dot = base.indexOf('.');
            if (dot < 0) {
                break;
            }
            String tag = base.substring(2, dot); // "#Gmale" -> "male", "#Emca:sensitive" -> "mca:sensitive"
            int colon = tag.indexOf(':');
            tags.add((colon >= 0 ? tag.substring(colon + 1) : tag).toLowerCase(Locale.ROOT));
            base = base.substring(dot + 1);
        }
        String lang = "en_us";
        try {
            lang = com.mcaaiexpansion.V.language(player).toLowerCase(Locale.ROOT);
        } catch (Throwable ignored) {
            // older or odd client
        }
        base = fighter(base, player, villager);
        LAST_BASE.set(base);
        String out = pick(pool(lang), tags, base);
        if (out == null && !lang.equals("en_us")) {
            out = pick(pool("en_us"), tags, base);
        }
        if (out == null) {
            return null;
        }
        Object[] args = t.getArgs();
        if (args.length > 0) {
            Object[] plain = new Object[args.length];
            for (int i = 0; i < args.length; i++) {
                plain[i] = args[i] instanceof Component c ? c.getString() : String.valueOf(args[i]);
            }
            try {
                out = String.format(Locale.ROOT, out, plain);
            } catch (Exception ignored) {
                // a line without matching placeholders: as written
            }
        }
        return out;
    }

    /** The most specific variant first: every combination of the tags, in order, longest first. */
    private static String pick(Map<String, List<String>> pool, List<String> tags, String base) {
        if (pool.isEmpty()) {
            return null;
        }
        int n = Math.min(tags.size(), 6);
        List<Integer> masks = new ArrayList<>();
        for (int m = (1 << n) - 1; m >= 0; m--) {
            masks.add(m);
        }
        masks.sort((a, b) -> Integer.bitCount(b) - Integer.bitCount(a));
        for (int m : masks) {
            StringBuilder k = new StringBuilder();
            for (int i = 0; i < n; i++) {
                if ((m & (1 << i)) != 0) {
                    k.append(tags.get(i)).append('.');
                }
            }
            List<String> options = pool.get(k.append(base).toString());
            if (options != null && !options.isEmpty()) {
                return options.get(ThreadLocalRandom.current().nextInt(options.size()));
            }
        }
        return null;
    }

    /** MCA addons whose lines and dialogue labels are read as well (their whole jar; MCA's own: its mca* namespaces). */
    private static final List<String> ADDONS = List.of("mcacapitals", "townstead", "mcaquests", "mca_descendants");

    /** The words for a translation key (an MCA or addon line or dialogue label) in the player's language, or null. */
    public static String text(String key, ServerPlayer player) {
        return resolve(Component.translatable(key), player);
    }

    /** The English words for a translation key, or null (no player to ask for a language). */
    public static String textAny(String key) {
        String out = pick(pool("en_us"), new ArrayList<>(), key);
        return out == null ? null : out.replaceAll("§.", "");
    }

    /** "villager.grieving" -> its variants, from every mca* namespace in MCA's jar (and the addons' jars), for one language. */
    private static Map<String, List<String>> pool(String lang) {
        return POOLS.computeIfAbsent(lang, l -> {
            Map<String, List<String>> m = new HashMap<>();
            List<String> mods = new ArrayList<>();
            mods.add("mca");
            mods.addAll(ADDONS);
            for (String mod : mods) {
                try {
                    Path assets = com.mcaaiexpansion.Platform.modPath(mod, "assets");
                    if (assets == null) {
                        if (mod.equals("mca")) {
                            throw new java.io.IOException("MCA's assets not found");
                        }
                        continue; // that addon is not installed
                    }
                    try (var dirs = Files.list(assets)) {
                        for (Path dir : dirs.toList()) {
                            String ns = dir.getFileName().toString().replace("/", "");
                            Path file = dir.resolve("lang").resolve(l + ".json");
                            if (mod.equals("mca") && !ns.startsWith("mca") || !Files.exists(file)) {
                                continue;
                            }
                            JsonObject o = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
                            for (Map.Entry<String, JsonElement> e : o.entrySet()) {
                                if (e.getValue().isJsonPrimitive()) {
                                    m.computeIfAbsent(e.getKey().replaceAll("/[0-9]+$", ""), x -> new ArrayList<>()).add(e.getValue().getAsString());
                                }
                            }
                        }
                    }
                } catch (Throwable t) {
                    McaAiExpansion.LOG.debug("Could not read {}'s {} lines", mod, l, t);
                }
            }
            return m;
        });
    }

    private McaLines() {
    }
}
