package com.mcaaiexpansion.ai;

import net.conczin.mca.entity.VillagerEntityMCA;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.WalkTarget;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Longer jobs the brain hands out: guarding a spot, and walking over to pick something up. */
public final class Duties {
    public record Post(BlockPos pos, int radius, long until, UUID owner, net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> dimension) {
        public Post(BlockPos pos, int radius, long until, UUID owner) {
            this(pos, radius, until, owner, null);
        }
    }

    private record Fetch(UUID item, long until) {
    }

    private static final Map<UUID, Post> POSTS = new ConcurrentHashMap<>();
    private static final Map<UUID, Fetch> FETCHES = new ConcurrentHashMap<>();

    public static void guard(VillagerEntityMCA v, BlockPos pos, int radius, int minutes, UUID owner) {
        POSTS.put(v.getUUID(), new Post(pos, radius, v.level().getGameTime() + minutes * 1200L, owner, v.level().dimension()));
    }

    public static boolean stopGuarding(VillagerEntityMCA v) {
        return POSTS.remove(v.getUUID()) != null;
    }

    public static Post post(VillagerEntityMCA v) {
        return POSTS.get(v.getUUID());
    }

    public static void fetch(VillagerEntityMCA v, ItemEntity item) {
        FETCHES.put(v.getUUID(), new Fetch(item.getUUID(), v.level().getGameTime() + 20 * 60));
    }

    /**
     * Take an item off the ground into the inventory (what fits). Something a player threw counts as received from them
     * (Payments: it can pay for a barter or a guard's time). Returns how many were taken.
     */
    public static int collect(VillagerEntityMCA v, ItemEntity item) {
        ItemStack before = item.getItem().copy();
        Entity thrower = item.getOwner();
        ItemStack left = v.getInventory().addItem(item.getItem().copy());
        int took = before.getCount() - left.getCount();
        if (took <= 0) {
            return 0;
        }
        if (thrower instanceof net.minecraft.server.level.ServerPlayer sp) {
            Sickness.received(v, sp.getUUID(), before);
            boolean deal = Deals.expecting(v, sp, before);
            if (!(deal && Deals.forBuild(v, sp.getUUID(), before))) {
                Payments.received(v, thrower.getUUID(), before, took); // really received: may count as a payment (build materials do not)
            }
            if (deal) {
                Deals.hold(v, sp.getUUID(), before, took); // part of a deal: payment in advance, a lent tool, or materials for their build
            }
        }
        v.take(item, took);
        if (left.isEmpty()) {
            item.discard();
        } else {
            item.setItem(left);
        }
        Combat.showBetterWeapon(v); // a better weapon goes straight into the hand (it stays in the inventory)
        return took;
    }

    /** Pick up what this player threw near the villager in the last minute ("there, I dropped it for you"). Returns a description, or "". */
    public static String collectThrown(VillagerEntityMCA v, net.minecraft.server.level.ServerPlayer from, double range) {
        if (!v.isAlive() || v.isBaby()) {
            return "";
        }
        List<String> got = new java.util.ArrayList<>();
        for (ItemEntity it : ((ServerLevel) v.level()).getEntitiesOfClass(ItemEntity.class, v.getBoundingBox().inflate(range),
                e -> e.isAlive() && e.getOwner() == from && e.getAge() < 1200 && e.getAge() > 10)) {
            String what = it.getItem().getHoverName().getString();
            int n = collect(v, it);
            if (n > 0) {
                got.add(n + " " + what);
            }
        }
        return String.join(", ", got);
    }

    public static boolean fetching(VillagerEntityMCA v) {
        return FETCHES.containsKey(v.getUUID());
    }

    public static void stopAll(VillagerEntityMCA v) {
        POSTS.remove(v.getUUID());
        March.stop(v);
        FETCHES.remove(v.getUUID());
    }

    /** Every 10 ticks per villager (server thread). */
    public static void tick(VillagerEntityMCA v) {
        ServerLevel level = (ServerLevel) v.level();
        long now = level.getGameTime();

        Fetch f = FETCHES.get(v.getUUID());
        if (f != null) {
            Entity e = level.getEntity(f.item());
            if (now > f.until() || !(e instanceof ItemEntity item) || !item.isAlive()) {
                FETCHES.remove(v.getUUID());
            } else if (v.distanceTo(item) <= 1.8) {
                collect(v, item);
                FETCHES.remove(v.getUUID());
            } else {
                v.getBrain().setMemory(MemoryModuleType.WALK_TARGET, new WalkTarget(item, 0.6F, 0));
            }
            return;
        }

        Post p = POSTS.get(v.getUUID());
        if (p == null) {
            return;
        }
        if (now > p.until() || !v.isAlive() || p.dimension() != null && !p.dimension().equals(level.dimension())) {
            POSTS.remove(v.getUUID()); // expired, or the villager went to another dimension
            return;
        }
        if (Combat.fighting(v) || v.isSleeping()) {
            return;
        }
        LivingEntity threat = level.getEntitiesOfClass(LivingEntity.class, new AABB(p.pos()).inflate(p.radius()),
                        e -> e instanceof Enemy && e.isAlive() && e.blockPosition().closerThan(p.pos(), p.radius()) && v.hasLineOfSight(e))
                .stream().min(Comparator.comparingDouble(e -> e.distanceToSqr(v))).orElse(null);
        if (threat != null) {
            Combat.attack(v, threat);
            return;
        }
        // MCA's own patrol and strolls keep picking walks away from the post, and pulling the guard straight back made it
        // shuttle to and fro. Now: back to the post only once it has really strayed, and at the post any walk that
        // would take it off the post is dropped, so it stands its ground and looks around.
        double slack = Math.max(4, Math.min(8, p.radius() / 2.0));
        if (!v.blockPosition().closerThan(p.pos(), slack)) {
            Travel.walk(v, p.pos(), 0.5F, 2);
            return;
        }
        Travel.forget(v);
        v.getBrain().getMemory(MemoryModuleType.WALK_TARGET).ifPresent(w -> {
            if (!w.getTarget().currentBlockPosition().closerThan(p.pos(), slack)) {
                v.getBrain().eraseMemory(MemoryModuleType.WALK_TARGET);
                v.getNavigation().stop();
            }
        });
    }

    /** World closed: forget per-villager state. */
    public static void reset() {
        POSTS.clear();
        FETCHES.clear();
    }

    /** A villager died or was removed: forget its state. */
    public static void forgetVillager(java.util.UUID id) {
        POSTS.remove(id);
        FETCHES.remove(id);
    }

    private Duties() {
    }
}
