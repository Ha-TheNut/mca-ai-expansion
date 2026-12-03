package com.mcaaiexpansion.ai;

import com.mcaaiexpansion.Config;
import com.mcaaiexpansion.McaAiExpansion;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.MemoryModuleTypeMCA;
import net.conczin.mca.entity.ai.MoveState;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Why a villager is following someone, so it can decide for itself when that is over ("to get my new bed": once it has
 * the bed it stops). The AI decides in its replies; if a villager with a purpose has followed in silence for a while, it
 * is asked once whether to carry on.
 */
public final class Follows {
    private static final class Follow {
        final UUID player;
        final String purpose;
        long lastTalk;
        boolean asked;

        Follow(UUID player, String purpose, long now) {
            this.player = player;
            this.purpose = purpose;
            this.lastTalk = now;
        }
    }

    private static final Map<UUID, Follow> FOLLOWS = new ConcurrentHashMap<>();
    private static final int MAX_PURPOSE = 80, CHECK_RANGE = 32;

    /** It started following (the follow tool). */
    static void started(VillagerEntityMCA v, ServerPlayer p, String purpose) {
        String why = purpose == null ? "" : purpose.replaceAll("[\\p{Cntrl}\\[\\]]", " ").trim();
        if (why.length() > MAX_PURPOSE) {
            why = why.substring(0, MAX_PURPOSE);
        }
        FOLLOWS.put(v.getUUID(), new Follow(p.getUUID(), why, v.level().getGameTime()));
    }

    /** The player spoke to it (server thread). */
    static void talked(VillagerEntityMCA v, ServerPlayer p) {
        Follow f = FOLLOWS.get(v.getUUID());
        if (f != null && f.player.equals(p.getUUID())) {
            f.lastTalk = v.level().getGameTime();
            f.asked = false;
        }
    }

    /** Is it following this player right now? */
    public static boolean following(VillagerEntityMCA v, ServerPlayer p) {
        try {
            return v.getVillagerBrain().getMoveState() == MoveState.FOLLOW && v.getBrain().getMemory(MemoryModuleTypeMCA.PLAYER_FOLLOWING)
                    .map(e -> e.getUUID().equals(p.getUUID())).orElse(false);
        } catch (Throwable t) {
            return false;
        }
    }

    static String purpose(VillagerEntityMCA v) {
        Follow f = FOLLOWS.get(v.getUUID());
        return f == null ? "" : f.purpose;
    }

    /** For the chat prompt: it is following them, and decides when that is over. */
    static String prompt(VillagerEntityMCA v, ServerPlayer p) {
        if (!following(v, p)) {
            return "";
        }
        String why = purpose(v);
        return Prompts.t("follow.now", "You are following {player}{why} You decide when it is over: once what you came along for is done or no longer makes sense (you got there, you have what you came for), "
                + "stop following yourself (move_freely with keep_orders true) and say so, unless they want you to keep coming. When they tell you to stop following, you stop the same way.",
                "player", p.getScoreboardName(), "why", why.isEmpty() ? Prompts.t("follow.no_end", ", with no set end.") : ", " + why + ".");
    }

    /** Other villagers following this player near it ("you can both stop following"). Server thread. */
    static List<VillagerEntityMCA> othersFollowing(VillagerEntityMCA except, ServerPlayer p) {
        List<VillagerEntityMCA> out = new ArrayList<>();
        for (VillagerEntityMCA o : p.serverLevel().getEntitiesOfClass(VillagerEntityMCA.class, p.getBoundingBox().inflate(24))) {
            if (o != except && o.isAlive() && following(o, p)) {
                out.add(o);
            }
        }
        return out;
    }

    /** Every 200 ticks per villager: one that followed for a reason in silence for a while is asked once whether to carry on. */
    public static void tick(VillagerEntityMCA v) {
        Follow f = FOLLOWS.get(v.getUUID());
        if (f == null || !(v.level() instanceof ServerLevel level)) {
            return;
        }
        if (!(level.getPlayerByUUID(f.player) instanceof ServerPlayer p) || !following(v, p)) {
            FOLLOWS.remove(v.getUUID());
            return;
        }
        int minutes = Config.get(Config.LIFE_FOLLOW_CHECK::get, 10);
        if (minutes <= 0 || f.purpose.isEmpty() || f.asked || Ages.babbles(v) || level.getGameTime() - f.lastTalk < minutes * 1200L
                || p.distanceTo(v) > CHECK_RANGE) {
            return;
        }
        f.asked = true;
        McaAiExpansion.LOG.info("[follow] {} has followed {} {} for {} minutes without a word: asking itself whether to carry on",
                v.getName().getString(), p.getScoreboardName(), f.purpose, minutes);
        Brain.event(p, v, Prompts.t("follow.check", "you have been following {player} {purpose}, and they have not spoken to you for {minutes}"
                + " minutes. If that is done or no longer makes sense, stop following (move_freely with keep_orders true) and tell them in a few words. "
                + "If not, keep following and reply with an empty message", "player", p.getScoreboardName(), "purpose", f.purpose, "minutes", minutes));
    }

    public static void forgetVillager(UUID id) {
        FOLLOWS.remove(id);
    }

    public static void reset() {
        FOLLOWS.clear();
    }

    private Follows() {
    }
}
