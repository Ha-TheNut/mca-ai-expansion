package com.mcaaiexpansion.ai;

import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.MoveState;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;

import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Villagers who walk onto a seat or chair (Create seats, Let's Do / Macaw's chairs...) sit down and never get up.
 * Let them stand up when they have somewhere to be, or after a while; told to stay, they keep sitting. Real vehicles
 * (boats, minecarts, Create/Sable contraptions, mounts) are never touched.
 */
public final class Seats {
    private static final Map<UUID, Long> SAT_SINCE = new ConcurrentHashMap<>();
    private static final Map<UUID, Integer> SIT_FOR = new ConcurrentHashMap<>();
    private static final Map<UUID, Long> STOOD_UP = new ConcurrentHashMap<>();
    private static final long COOLDOWN = 20 * 60; // a minute before sitting down again

    public static boolean isSeat(Entity vehicle) {
        if (vehicle == null || vehicle instanceof LivingEntity) {
            return false;
        }
        String cls = vehicle.getClass().getSimpleName().toLowerCase(Locale.ROOT);
        // real vehicles and ridden machines are never touched (turtle seats carry the rider around)
        if (cls.contains("contraption") || cls.contains("ship") || cls.contains("boat") || cls.contains("minecart") || cls.contains("turtle")) {
            return false;
        }
        // Create seats, Create Interiors big seats, Kaleidoscope Cookery / Tavern sit entities, Let's Do and Macaw's chairs
        // and couches, MineVegas casino seats and sofas...
        return cls.contains("seat") || cls.contains("chair") || cls.contains("couch") || cls.contains("sofa") || cls.contains("stool")
                || cls.contains("bench") || cls.equals("sitentity") || cls.startsWith("sit");
    }

    /** Just stood up: no sitting down again for a while. */
    public static boolean coolingDown(VillagerEntityMCA v) {
        Long t = STOOD_UP.get(v.getUUID());
        if (t == null) {
            return false;
        }
        if (v.level().getGameTime() - t > COOLDOWN) {
            STOOD_UP.remove(v.getUUID());
            return false;
        }
        return true;
    }

    public static boolean sitting(VillagerEntityMCA v) {
        return v.isPassenger() && isSeat(v.getVehicle());
    }

    public static boolean standUp(VillagerEntityMCA v) {
        if (!sitting(v)) {
            return false;
        }
        net.minecraft.core.BlockPos seat = v.blockPosition();
        STOOD_UP.put(v.getUUID(), v.level().getGameTime());
        v.stopRiding();
        SAT_SINCE.remove(v.getUUID());
        SIT_FOR.remove(v.getUUID());
        // step off the seat onto a free spot next to it
        net.minecraft.world.level.Level level = v.level();
        for (net.minecraft.core.Direction d : net.minecraft.core.Direction.Plane.HORIZONTAL.shuffledCopy(v.getRandom())) {
            for (int dy = 0; dy >= -1; dy--) {
                net.minecraft.core.BlockPos p = seat.relative(d).above(dy);
                if (level.getBlockState(p).getCollisionShape(level, p).isEmpty()
                        && level.getBlockState(p.above()).getCollisionShape(level, p.above()).isEmpty()
                        && level.getBlockState(p.below()).isFaceSturdy(level, p.below(), net.minecraft.core.Direction.UP)) {
                    v.teleportTo(p.getX() + 0.5, p.getY(), p.getZ() + 0.5);
                    return true;
                }
            }
        }
        return true;
    }

    /** Every 20 ticks per villager (server thread). */
    public static void tick(VillagerEntityMCA v) {
        if (!sitting(v)) {
            SAT_SINCE.remove(v.getUUID());
            return;
        }
        long now = v.level().getGameTime();
        long since = SAT_SINCE.computeIfAbsent(v.getUUID(), k -> now);
        int sitFor = SIT_FOR.computeIfAbsent(v.getUUID(), k -> 600 + v.getRandom().nextInt(1800)); // 30 s - 2 min
        boolean urgent = Combat.fighting(v) || v.getVillagerBrain().isPanicking() || v.getHealth() < v.getMaxHealth() * 0.5F;
        if (v.getVillagerBrain().getMoveState() == MoveState.STAY && !urgent) {
            return; // told to stay: sitting counts
        }
        boolean somewhereToBe = urgent
                || v.getVillagerBrain().getMoveState() == MoveState.FOLLOW
                || Duties.post(v) != null || Duties.fetching(v) || com.mcaaiexpansion.build.Builds.activeJobOf(v).isPresent()
                || v.getVillagerBrain().getCurrentJob() != net.conczin.mca.entity.ai.Chore.NONE
                || now - since > 300 && v.getBrain().getMemory(MemoryModuleType.WALK_TARGET) // ordinary wandering: sit at least 15 s
                    .map(t -> t.getTarget().currentPosition().distanceTo(v.position()) > 3.0).orElse(false);
        Attention.Entry a = Attention.get(v.getUUID());
        if (a != null) {
            net.minecraft.server.level.ServerPlayer p = v.level().getServer().getPlayerList().getPlayer(a.player());
            if (p != null && p.distanceTo(v) > 4) {
                somewhereToBe = true; // someone wants to talk and is not right here
            }
        }
        if (somewhereToBe || now - since > sitFor) {
            standUp(v);
        }
    }

    /** World closed: forget per-villager state. */
    public static void reset() {
        SAT_SINCE.clear();
        SIT_FOR.clear();
        STOOD_UP.clear();
    }

    /** A villager died or was removed: forget its state. */
    public static void forgetVillager(java.util.UUID id) {
        SAT_SINCE.remove(id);
        SIT_FOR.remove(id);
        STOOD_UP.remove(id);
    }

    private Seats() {
    }
}
