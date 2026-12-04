package com.mcaaiexpansion;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Developer check, only with -Dmcaai.selftest=true: loads every class the mod's mixins target, so every hook is applied
 * (or fails, loudly) at server start instead of the first time a player happens to use it, and logs which MCA
 * version-dependent paths were picked. Used to test the jar against several MCA versions on bare servers.
 */
public final class SelfTest {
    private static final Pattern TARGET = Pattern.compile("L((?:net|forge|fabric)/[\\w/$]+);");

    public static void run() {
        if (!Boolean.getBoolean("mcaai.selftest")) {
            return;
        }
        McaAiExpansion.LOG.info("[selftest] start");
        int loaded = 0, missing = 0;
        for (String cfg : new String[] {"mca_ai_expansion.mixins.json", "mca_ai_expansion.fabric.mixins.json"}) {
            String json = read(cfg);
            if (json == null) {
                continue;
            }
            Matcher pkg = Pattern.compile("\"package\"\\s*:\\s*\"([^\"]+)\"").matcher(json);
            if (!pkg.find()) {
                continue;
            }
            Matcher names = Pattern.compile("\"([A-Z][A-Za-z0-9]+)\"").matcher(json);
            while (names.find()) {
                String mixin = pkg.group(1) + "." + names.group(1);
                byte[] bytes = readBytes(mixin.replace('.', '/') + ".class");
                if (bytes == null) {
                    continue;
                }
                Set<String> targets = new LinkedHashSet<>();
                Matcher m = TARGET.matcher(new String(bytes, StandardCharsets.ISO_8859_1));
                while (m.find()) {
                    String t = m.group(1);
                    if (t.contains("/conczin/mca/") || t.startsWith("net/minecraft/")) {
                        targets.add(t.replace('/', '.'));
                    }
                }
                for (String t : targets) {
                    try {
                        Class.forName(t, true, SelfTest.class.getClassLoader());
                        loaded++;
                    } catch (Throwable e) {
                        missing++;
                        McaAiExpansion.LOG.info("[selftest] {} -> {} not loaded: {}", names.group(1), t, e.toString());
                    }
                }
            }
        }
        McaAiExpansion.LOG.info("[selftest] loaded {} hooked classes ({} not loadable, normally client-only ones on a server)", loaded, missing);
        McaAiExpansion.LOG.info("[selftest] conversation memory shared with MCA: {}", ChatMemory.sharedWithMca());
        McaAiExpansion.LOG.info("[selftest] done");
    }

    private static String read(String path) {
        byte[] b = readBytes(path);
        return b == null ? null : new String(b, StandardCharsets.UTF_8);
    }

    private static byte[] readBytes(String path) {
        try (InputStream in = SelfTest.class.getClassLoader().getResourceAsStream(path)) {
            return in == null ? null : in.readAllBytes();
        } catch (Throwable t) {
            return null;
        }
    }

    private SelfTest() {
    }
}
