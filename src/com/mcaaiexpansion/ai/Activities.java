package com.mcaaiexpansion.ai;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** What a villager is up to, shown beside its name like "(Following)". Used on both sides, so no server classes here. */
public final class Activities {
    private static final Map<UUID, String> LABELS = new ConcurrentHashMap<>();

    public static String get(UUID villager) {
        return LABELS.get(villager);
    }

    public static void set(UUID villager, String text) {
        if (text == null || text.isEmpty()) {
            LABELS.remove(villager);
        } else {
            LABELS.put(villager, text);
        }
    }

    public static void clear() {
        LABELS.clear();
    }

    private Activities() {
    }
}
