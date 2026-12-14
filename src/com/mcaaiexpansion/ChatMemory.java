package com.mcaaiexpansion;

import net.conczin.mca.entity.ai.chatAI.OpenAIChatAI;
import net.minecraft.util.Tuple;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Each villager's conversation memory: a list of ("user" | "assistant", text) lines, newest last.
 * Up to MCA 7.7 this is MCA's own static map (OpenAIChatAI.memory), shared with MCA's chat AI. MCA 7.8 (and its 1.20.1
 * branch) keep a different kind of entry there, and from 7.8.2 none at all, so the mod keeps its own map with the same
 * layout instead; it is saved with the world the same way (ChatMemoryStore).
 */
public final class ChatMemory {
    private static final Map<UUID, List<Tuple<String, String>>> OWN = new ConcurrentHashMap<>();
    private static final Map<UUID, Long> OWN_LAST = new ConcurrentHashMap<>();
    private static Map<UUID, List<Tuple<String, String>>> memory;
    private static Map<UUID, Long> last;

    public static Map<UUID, List<Tuple<String, String>>> memory() {
        look();
        return memory;
    }

    /** Last time each villager talked (world ticks). */
    public static Map<UUID, Long> lastInteractions() {
        look();
        return last;
    }

    /** Use MCA's own maps if it keeps (role, text) pairs, else ours. */
    @SuppressWarnings("unchecked")
    private static synchronized void look() {
        if (memory != null) {
            return;
        }
        Object mem = null, times = null;
        try {
            Field f = OpenAIChatAI.class.getDeclaredField("memory");
            if (Modifier.isStatic(f.getModifiers()) && f.getGenericType() instanceof ParameterizedType map && map.getActualTypeArguments().length == 2
                    && map.getActualTypeArguments()[1] instanceof ParameterizedType list) {
                Type entry = list.getActualTypeArguments()[0];
                Type raw = entry instanceof ParameterizedType p ? p.getRawType() : entry;
                Field t = OpenAIChatAI.class.getDeclaredField("lastInteractions");
                if (raw == Tuple.class && Modifier.isStatic(t.getModifiers())) {
                    f.setAccessible(true);
                    t.setAccessible(true);
                    mem = f.get(null);
                    times = t.get(null);
                }
            }
        } catch (Throwable ignored) {
            // no such fields: our own memory
        }
        boolean shared = mem instanceof Map && times instanceof Map;
        last = shared ? (Map<UUID, Long>) times : OWN_LAST;
        memory = shared ? (Map<UUID, List<Tuple<String, String>>>) mem : OWN;
        McaAiExpansion.LOG.info("Conversation memory: {}", shared ? "MCA's own (MCA 7.7)" : "the mod's own (MCA 7.8, and MCA on 1.20.1)");
    }

    /** World closed: the next one loads its own. */
    static void reset() {
        OWN.clear();
        OWN_LAST.clear();
    }

    private ChatMemory() {
    }
}
