package com.mcaaiexpansion;

import com.mcaaiexpansion.mixin.OpenAIChatAIAccessor;
import net.minecraft.util.Tuple;

import java.lang.reflect.Field;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Each villager's conversation memory: a list of ("user" | "assistant", text) lines, newest last.
 * Up to MCA 7.7 this is MCA's own static map (OpenAIChatAI.memory), shared with MCA's chat AI. MCA 7.8 (and its 1.20.1
 * branch) keep a different kind of entry there, so the mod keeps its own map with the same layout instead; it is saved
 * with the world the same way (ChatMemoryStore).
 */
public final class ChatMemory {
    private static final Map<UUID, List<Tuple<String, String>>> OWN = new ConcurrentHashMap<>();
    private static volatile Boolean shared;

    public static Map<UUID, List<Tuple<String, String>>> memory() {
        return sharedWithMca() ? OpenAIChatAIAccessor.mcaai$memory() : OWN;
    }

    /** Last time each villager talked (world ticks), MCA's own map in every version. */
    public static Map<UUID, Long> lastInteractions() {
        return OpenAIChatAIAccessor.mcaai$lastInteractions();
    }

    /** Does MCA keep (role, text) pairs, so the mod can use MCA's own memory? */
    public static boolean sharedWithMca() {
        Boolean s = shared;
        if (s == null) {
            s = false;
            try {
                Field f = net.conczin.mca.entity.ai.chatAI.OpenAIChatAI.class.getDeclaredField("memory");
                if (f.getGenericType() instanceof ParameterizedType map && map.getActualTypeArguments().length == 2
                        && map.getActualTypeArguments()[1] instanceof ParameterizedType list) {
                    Type entry = list.getActualTypeArguments()[0];
                    Type raw = entry instanceof ParameterizedType p ? p.getRawType() : entry;
                    s = raw == Tuple.class;
                }
            } catch (Throwable ignored) {
                // no such field: our own memory
            }
            shared = s;
            McaAiExpansion.LOG.info("Conversation memory: {}", s ? "MCA's own (MCA 7.7)" : "the mod's own (MCA 7.8, and MCA on 1.20.1)");
        }
        return s;
    }

    private ChatMemory() {
    }
}
