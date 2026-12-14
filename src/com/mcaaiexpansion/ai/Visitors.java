package com.mcaaiexpansion.ai;

import com.mcaaiexpansion.Config;
import com.mcaaiexpansion.McaAiExpansion;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * MCA's inn visitors count their stay down one tick at a time, but only while the game updates them. In a village kept
 * loaded with no player near, the inn keeps spawning visitors while those that wandered into the outer, not-updated
 * chunks stop counting and never leave, so they pile up (55 at one inn on a live server). Here each visitor's leaving
 * time is fixed on the world clock when it is first seen; once it has passed, the visitor leaves the way MCA would
 * (settles if it has a partner or a friend, otherwise goes), whether or not it is being updated.
 */
public final class Visitors {
    private static final int EVERY = 200; // ticks (10 s)
    private static final Map<UUID, Long> LEAVE_AT = new HashMap<>();
    private static Method tickDespawnDelay;
    private static boolean reflectFailed;

    private Visitors() {
    }

    private static boolean on() {
        return Config.get(Config.LIFE_VISITORS_ON_TIME::get, true);
    }

    public static void tick(MinecraftServer server) {
        if (server.getTickCount() % EVERY != 0 || !on()) {
            return;
        }
        Map<UUID, Long> seen = new HashMap<>();
        List<String> left = new ArrayList<>();
        for (ServerLevel level : server.getAllLevels()) {
            long now = level.getGameTime();
            List<VillagerEntityMCA> due = new ArrayList<>();
            for (Entity e : level.getAllEntities()) {
                if (!(e instanceof VillagerEntityMCA v) || !v.isAlive() || v.getDespawnDelay() <= 0) {
                    continue;
                }
                long at = LEAVE_AT.getOrDefault(v.getUUID(), now + v.getDespawnDelay());
                seen.put(v.getUUID(), at);
                if (now >= at && v.getDespawnDelay() > 1) {
                    due.add(v);
                }
            }
            for (VillagerEntityMCA v : due) {
                String name = v.getName().getString();
                v.setDespawnDelay(1);
                if (!level.isPositionEntityTicking(v.blockPosition())) {
                    leaveNow(v); // MCA would only do this on its next update, which may never come
                }
                left.add(name);
            }
        }
        LEAVE_AT.clear();
        LEAVE_AT.putAll(seen);
        if (!left.isEmpty()) {
            McaAiExpansion.LOG.info("[visitors] stay over by the world clock, leaving or settling now: {}", String.join(", ", left));
        }
    }

    /** Run MCA's own end-of-stay step (settle with a partner or friend, otherwise go) on a villager the game is not updating. */
    private static void leaveNow(VillagerEntityMCA v) {
        if (!reflectFailed) {
            try {
                if (tickDespawnDelay == null) {
                    tickDespawnDelay = VillagerEntityMCA.class.getDeclaredMethod("tickDespawnDelay");
                    tickDespawnDelay.setAccessible(true);
                }
                tickDespawnDelay.invoke(v);
                return;
            } catch (Throwable t) {
                reflectFailed = true;
                McaAiExpansion.LOG.warn("[visitors] could not use MCA's own leaving step ({}); visitors not being updated leave when next updated", t.toString());
            }
        }
    }

    public static void reset() {
        LEAVE_AT.clear();
    }
}
