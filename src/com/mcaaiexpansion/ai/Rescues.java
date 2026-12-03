package com.mcaaiexpansion.ai;

import com.mcaaiexpansion.Config;
import com.mcaaiexpansion.McaAiExpansion;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.Memories;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.monster.Monster;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A player who kills the monster that was after a villager has saved them: more hearts the closer the call, on a date or
 * not, and they say thank you. Counts toward the daily limit on hearts, so it cannot be farmed.
 */
public final class Rescues {
    private static final long MEMORY = 600, REWARD_WAIT = 600, THANKS_WAIT = 2400;
    private static final int MAX_TRACKED = 256, RANGE = 32;

    private static final Map<UUID, Map<UUID, Long>> ATTACKS = new ConcurrentHashMap<>();
    private static final Map<String, Long> REWARDED = new ConcurrentHashMap<>();
    private static final Map<UUID, Long> THANKED = new ConcurrentHashMap<>();
    private static final java.util.concurrent.ThreadPoolExecutor WORK = new java.util.concurrent.ThreadPoolExecutor(1, 1, 30,
            java.util.concurrent.TimeUnit.SECONDS, new java.util.concurrent.LinkedBlockingQueue<>(4), r -> {
        Thread t = new Thread(r, "MCA AI Expansion rescues");
        t.setDaemon(true);
        return t;
    }, new java.util.concurrent.ThreadPoolExecutor.DiscardOldestPolicy());

    /** A monster hurt this villager. */
    public static void hurt(VillagerEntityMCA v, Entity attacker) {
        if (!(attacker instanceof Monster) || !Config.get(Config.LIFE_RESCUES::get, true)) {
            return;
        }
        long now = v.level().getGameTime();
        if (ATTACKS.size() > MAX_TRACKED) {
            ATTACKS.values().removeIf(m -> m.values().stream().allMatch(t -> now - t > MEMORY));
        }
        ATTACKS.computeIfAbsent(attacker.getUUID(), k -> new ConcurrentHashMap<>()).put(v.getUUID(), now);
    }

    /** Something died: a monster a player killed while it was after a villager? */
    public static void killed(LivingDeathEvent e) {
        if (!(e.getEntity() instanceof Monster mob) || !(mob.level() instanceof ServerLevel level)) {
            return;
        }
        Map<UUID, Long> hit = ATTACKS.remove(mob.getUUID());
        if (!Config.get(Config.LIFE_RESCUES::get, true) || !(e.getSource().getEntity() instanceof ServerPlayer p)) {
            return;
        }
        long now = level.getGameTime();
        Map<VillagerEntityMCA, Boolean> saved = new HashMap<>();
        if (hit != null) {
            hit.forEach((id, at) -> {
                if (now - at <= MEMORY && level.getEntity(id) instanceof VillagerEntityMCA v) {
                    saved.put(v, true);
                }
            });
        }
        if (mob.getTarget() instanceof VillagerEntityMCA v) {
            saved.putIfAbsent(v, false);
        }
        boolean spoke = false;
        for (Map.Entry<VillagerEntityMCA, Boolean> s : saved.entrySet()) {
            VillagerEntityMCA v = s.getKey();
            if (v.isAlive() && v.distanceTo(p) <= RANGE) {
                spoke |= reward(v, p, s.getValue(), mob, level, now, !spoke);
            }
        }
    }

    private static boolean reward(VillagerEntityMCA v, ServerPlayer p, boolean wasHurt, Monster mob, ServerLevel level, long now, boolean maySpeak) {
        String key = v.getUUID() + "/" + p.getUUID();
        Long last = REWARDED.get(key);
        if (last != null && now - last < REWARD_WAIT) {
            return false;
        }
        REWARDED.put(key, now);
        boolean close = v.getHealth() <= v.getMaxHealth() * 0.5F;
        String me = Relations.personality(v);
        int want = (wasHurt ? 4 : 2) + (close ? 2 : 0) + (me.equals("anxious") || me.equals("sensitive") ? 1 : 0);
        int amount = Feelings.budget(v, p, want);
        if (amount > 0) {
            Memories m = v.getVillagerBrain().getMemoriesForPlayer(p);
            m.modHearts(amount);
            level.broadcastEntityEvent(v, (byte) 16);
            v.getVillagerBrain().modifyMoodValue(amount);
        }
        Dates.rescued(v, p);
        Loyalty.rescued(v, p);
        Diary.add(v, p.getScoreboardName() + " saved you from " + mob.getName().getString().toLowerCase(java.util.Locale.ROOT) + (wasHurt ? " after it hurt you" : ""));
        McaAiExpansion.LOG.info("[rescue] {} saved {} from {} (+{} hearts)", p.getScoreboardName(), v.getName().getString(), mob.getName().getString(), amount);
        if (Ages.babbles(v)) { // no AI for babies: happy baby noises
            if (maySpeak && v.distanceTo(p) <= 24) {
                Speech.tell(v, Component.literal(Ages.babble(v, "thank you so much")).withStyle(ChatFormatting.WHITE), p);
                return true;
            }
            return false;
        }
        Long thanked = THANKED.get(v.getUUID());
        if (!maySpeak || thanked != null && now - thanked < THANKS_WAIT || v.distanceTo(p) > 24) {
            return false;
        }
        THANKED.put(v.getUUID(), now);
        String system = "You are " + v.getName().getString() + ", a villager, personality " + Personalities.describe(v) + ". A " + mob.getName().getString() + " was attacking you"
                + (wasHurt ? " and hurt you" : "") + (close ? " badly" : "") + ", and " + p.getScoreboardName() + " just killed it and saved you. You " + Relations.heartsWords(Relations.hearts(v, p)) + ". "
                + (Crushes.adult(v) && Config.get(Config.POLICY_ROMANCE::get, false) ? "" : "Nothing romantic. ") + Ages.voice(v) + " "
                + Prompts.t("bg.rescue_line", "Say ONE short natural line reacting to it, at most 18 words. Reply with only your spoken words: no quotes, name, narration or brackets.");
        String user = Plans.recent(v, p);
        MinecraftServer server = level.getServer();
        WORK.execute(() -> {
            String out = null;
            try {
                String raw = Brain.complete(server, system, user, 60);
                out = raw == null ? null : Brain.cleanup(raw, v.getName().getString());
            } catch (Exception ex) {
                McaAiExpansion.LOG.debug("Rescue line failed", ex);
            }
            String said = out == null || out.isBlank() || out.length() > 200 ? "Thank you, you saved me!" : out;
            server.execute(() -> {
                if (v.isAlive() && !p.hasDisconnected() && p.level() == v.level() && p.distanceTo(v) <= 32) {
                    v.getLookControl().setLookAt(p, 30.0F, 30.0F);
                    Speech.tell(v, Component.literal(said).withStyle(ChatFormatting.WHITE), p);
                    Brain.rememberOwn(server, v, "(" + p.getScoreboardName() + " killed a " + mob.getName().getString() + " that was attacking you and saved you.)", said);
                }
            });
        });
        return true;
    }

    public static void forgetVillager(UUID id) {
        THANKED.remove(id);
        String pre = id + "/";
        REWARDED.keySet().removeIf(k -> k.startsWith(pre));
        ATTACKS.values().forEach(m -> m.remove(id));
    }

    public static void reset() {
        ATTACKS.clear();
        REWARDED.clear();
        THANKED.clear();
    }

    private Rescues() {
    }
}
