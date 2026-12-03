package com.mcaaiexpansion.ai;

import com.mcaaiexpansion.ChatMemoryStore;
import com.mcaaiexpansion.Config;
import com.mcaaiexpansion.mixin.OpenAIChatAIAccessor;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Tuple;

import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * MCA's own villager lines in chat (a guard's battle cry, the answer to an interaction, a baby's babble) also go into
 * the villager's conversation, so the talk menu shows the same as chat and the AI knows what it said. Lines the
 * expansion sends itself are already there and are left alone.
 */
public final class Mirror {
    private static final long MIN_GAP = 60, SAME_GAP = 1200; // 3 s between lines; the same line again only after a minute
    private static final int MAX_KEYS = 2048, MAX_LENGTH = 300;
    private static final Map<String, Long> LAST_AT = new ConcurrentHashMap<>();
    private static final Map<String, String> LAST_TEXT = new ConcurrentHashMap<>();

    /** MCA is sending this player a villager's line. */
    public static void sent(ServerPlayer p, UUID villager, Component message) {
        if (p == null || villager == null || message == null || Speech.ours() || !Config.get(Config.CHAT_MIRROR::get, true)
                || !Config.get(Config.BRAIN_ENABLED::get, true)) {
            return;
        }
        MinecraftServer server = p.server;
        String text = message.getString().trim();
        if (text.isEmpty() || text.length() > MAX_LENGTH || !text.contains(" ") && text.matches("[#A-Za-z0-9_.:/]+[.][A-Za-z0-9_./]+")) {
            return; // empty, too long, or a key nobody could read
        }
        String note = McaLines.note(McaLines.LAST_BASE.get(), p.getScoreboardName());
        McaLines.LAST_BASE.remove();
        if (!server.isSameThread()) {
            server.execute(() -> record(server, p, villager, text, note));
        } else {
            record(server, p, villager, text, note);
        }
    }

    private static void record(MinecraftServer server, ServerPlayer p, UUID villager, String text, String note) {
        if (p.hasDisconnected() || !(p.serverLevel().getEntity(villager) instanceof VillagerEntityMCA v)) {
            return;
        }
        long now = v.level().getGameTime();
        String key = villager + "/" + p.getUUID();
        Long at = LAST_AT.get(key);
        if (at != null && (now - at < MIN_GAP || now - at < SAME_GAP && text.equals(LAST_TEXT.get(key)))) {
            return; // a guard shouting every swing would flood the conversation
        }
        if (LAST_AT.size() > MAX_KEYS) {
            LAST_AT.clear();
            LAST_TEXT.clear();
        }
        LAST_AT.put(key, now);
        LAST_TEXT.put(key, text);
        ChatMemoryStore.load(server);
        List<Tuple<String, String>> mem = OpenAIChatAIAccessor.mcaai$memory().computeIfAbsent(villager, k -> new LinkedList<>());
        synchronized (mem) {
            if (!mem.isEmpty() && text.equals(Brain.stripActions(mem.get(mem.size() - 1).getB()).trim())) {
                return; // already in the conversation (an AI answer MCA delivered its own way)
            }
        }
        if (note != null && note.contains("graveyard")) {
            note = Graves.mourningNote(v, p.getScoreboardName()); // whose grave it really is, so it does not make one up
            Diary.add(v, note.replaceFirst("^\\(You ", "you ").replaceFirst(", and said this aloud.*$", ""));
        }
        Brain.rememberOwn(server, v, note != null ? note :"(You said this aloud with " + p.getScoreboardName() + " nearby.)", text);
        MenuTalk.refresh(p, v);
    }

    public static void forgetVillager(UUID id) {
        String pre = id + "/";
        LAST_AT.keySet().removeIf(k -> k.startsWith(pre));
        LAST_TEXT.keySet().removeIf(k -> k.startsWith(pre));
    }

    public static void reset() {
        LAST_AT.clear();
        LAST_TEXT.clear();
    }

    private Mirror() {
    }
}
