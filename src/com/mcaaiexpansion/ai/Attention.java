package com.mcaaiexpansion.ai;

import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.MoveState;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.behavior.BehaviorUtils;
import net.minecraft.world.entity.ai.behavior.EntityTracker;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A villager in conversation with a player. Replies are instant; afterwards the villager does what MCA's own message
 * delivery did (walk up to the player at a gentle pace and greet them), then stands still facing them until the
 * conversation ends (chat.lingerSeconds after the last message, "bye", sent off, or the player walks away). Work,
 * patrols and strolling wait meanwhile. Following, "stay", seats, fights, panic and sleep win.
 */
public final class Attention {
    public static final class Entry {
        final UUID player;
        volatile long until;
        volatile boolean arrived;
        volatile long approachSince = -1;

        Entry(UUID player, long until) {
            this.player = player;
            this.until = until;
        }

        public UUID player() {
            return player;
        }

        public long until() {
            return until;
        }
    }

    private static final double NEAR = 3.0;       // MCA delivers within 3 blocks
    private static final double WANDERED = 6.0;   // player stepped away: come over again
    private static final double GONE = 24.0;      // player left: conversation over
    private static final long GIVE_UP = 600;      // can't get there in 30 s: just look

    private static final Map<UUID, Entry> ATTENTION = new ConcurrentHashMap<>();

    public static void start(UUID villager, UUID player, long until) {
        Entry e = ATTENTION.get(villager);
        if (e != null && e.player.equals(player)) {
            e.until = until; // same conversation goes on
        } else {
            ATTENTION.put(villager, new Entry(player, until));
        }
    }

    public static Entry get(UUID villager) {
        return ATTENTION.get(villager);
    }

    public static void stop(UUID villager) {
        ATTENTION.remove(villager);
    }

    /**
     * Every tick per villager, after its brain chose where to go and before it takes the step (server thread):
     * walk up, then hold still facing the player.
     */
    public static void tick(VillagerEntityMCA v) {
        if (v.tickCount % 10 == 3) {
            Entry talk = ATTENTION.get(v.getUUID());
            if (talk != null && v.level().getPlayerByUUID(talk.player) instanceof net.minecraft.server.level.ServerPlayer sp) {
                Duties.collectThrown(v, sp, 3.0); // "there": what the person you are talking to throws at your feet
            }
        }
        if (Lead.steer(v)) {
            return; // leading someone somewhere: it talks while it walks
        }
        Entry a = ATTENTION.get(v.getUUID());
        if (a == null) {
            return;
        }
        ServerLevel level = (ServerLevel) v.level();
        long now = level.getGameTime();
        // someone else right-clicked it (its MCA menu is open for them): that conversation wins over the chat one
        net.minecraft.world.entity.player.Player menu = v.getInteractions().getInteractingPlayer().orElse(null);
        if (menu instanceof ServerPlayer mp && !mp.getUUID().equals(a.player)) {
            a = new Entry(mp.getUUID(), Math.max(a.until, now + 600));
            ATTENTION.put(v.getUUID(), a);
        }
        ServerPlayer player = level.getServer().getPlayerList().getPlayer(a.player);
        if (now > a.until || player == null || player.level() != level || !v.isAlive() || player.distanceTo(v) > GONE) {
            ATTENTION.remove(v.getUUID());
            return;
        }
        if (v.isSleeping() || v.getVillagerBrain().isPanicking() || Combat.fighting(v)
                || v.getVillagerBrain().getMoveState() == MoveState.FOLLOW) {
            return; // these win; following already keeps close
        }
        v.getBrain().setMemory(MemoryModuleType.LOOK_TARGET, new EntityTracker(player, true));
        v.getLookControl().setLookAt(player, 30.0F, 30.0F);

        boolean canWalk = v.getVillagerBrain().getMoveState() != MoveState.STAY && !Seats.sitting(v) && !v.isPassenger();
        double dist = v.distanceTo(player);
        if (a.arrived && dist > WANDERED) {
            a.arrived = false; // the player stepped away: come over again
            a.approachSince = -1;
        }
        if (!a.arrived && canWalk && dist > NEAR) {
            if (a.approachSince < 0) {
                a.approachSince = now;
            }
            if (now - a.approachSince < GIVE_UP) {
                BehaviorUtils.setWalkAndLookTargetMemories(v, player, 0.5F, 2); // MCA's own pace
                return;
            }
        }
        if (!a.arrived) {
            a.arrived = true;
            if (dist <= NEAR) {
                try {
                    v.playWelcomeSound();
                } catch (Throwable ignored) {
                }
            }
        }
        // hold still: drop whatever walk the brain just picked and cancel this tick's step
        v.getBrain().eraseMemory(MemoryModuleType.WALK_TARGET);
        v.getNavigation().stop();
        v.getMoveControl().setWantedPosition(v.getX(), v.getY(), v.getZ(), 0.0);
    }

    /** True while the villager is standing still for a conversation (others leave its movement alone). */
    public static boolean holding(VillagerEntityMCA v) {
        Entry a = ATTENTION.get(v.getUUID());
        return a != null && a.arrived;
    }

    /** World closed: forget per-villager state. */
    public static void reset() {
        ATTENTION.clear();
    }

    /** A villager died or was removed: forget its state. */
    public static void forgetVillager(UUID id) {
        ATTENTION.remove(id);
    }

    private Attention() {
    }
}
