package com.mcaaiexpansion.ai;

import net.conczin.mca.entity.VillagerEntityMCA;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.behavior.BehaviorUtils;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.WalkTarget;
import net.minecraft.world.entity.ai.util.DefaultRandomPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.phys.Vec3;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Villager fighting on top of MCA's own combat. Guards get the target handed to MCA's guard combat (ATTACK_TARGET:
 * MCA chases, uses sword or bow, its own timing). Other villagers only have MCA's self-defence strike, which is tied to
 * the nearest hostile and their panic reaction, so for them we walk to the target and strike with MCA's own attack
 * (doHurtTarget: the villager's attack stat plus its weapon), on MCA's self-defence cooldown.
 */
public final class Combat {
    /** range: how far the target may get before the fight is off; defence: the village's defence sent them (Defence). */
    private record Fight(UUID target, long until, int range, boolean defence) {
    }

    private record Flee(UUID from, long until) {
    }

    private static final Map<UUID, Fight> FIGHTS = new ConcurrentHashMap<>();
    private static final Map<UUID, Flee> FLEES = new ConcurrentHashMap<>();
    private static final Map<UUID, Long> LAST_HIT = new ConcurrentHashMap<>();
    private static final Map<UUID, Long> UNSEEN = new ConcurrentHashMap<>();
    private static final Map<UUID, Long> HOLSTERED = new ConcurrentHashMap<>();
    private static final Map<UUID, Long> RECOVER = new ConcurrentHashMap<>(); // ran from a fight: keeps out of fights until healed

    /** Put away on request: MCA's equipment task leaves the hand alone for a few minutes (or until it fights or draws). */
    public static boolean holstered(VillagerEntityMCA v) {
        Long t = HOLSTERED.get(v.getUUID());
        if (t == null) {
            return false;
        }
        if (FIGHTS.containsKey(v.getUUID()) || v.level().getGameTime() - t > 20 * 180) {
            HOLSTERED.remove(v.getUUID());
            return false;
        }
        return true;
    }

    public static void attack(VillagerEntityMCA v, Entity target) {
        FLEES.remove(v.getUUID());
        drawWeapon(v);
        FIGHTS.put(v.getUUID(), new Fight(target.getUUID(), v.level().getGameTime() + 20 * 60, 32, false));
    }

    /** Sent by the village's defence (renewed every second while it lasts): chase it across the village. */
    public static void defend(VillagerEntityMCA v, Entity target) {
        Fight f = FIGHTS.get(v.getUUID());
        if (f == null || !f.target().equals(target.getUUID())) {
            FLEES.remove(v.getUUID());
            UNSEEN.remove(v.getUUID());
            if (!v.isGuard()) {
                drawWeapon(v); // guards and archers fight with MCA's own kit (an archer keeps its bow)
            }
        }
        FIGHTS.put(v.getUUID(), new Fight(target.getUUID(), v.level().getGameTime() + 20 * 5, Integer.MAX_VALUE, true)); // from anywhere in the village: Defence lets go of mobs that leave it
    }

    /** Off defence duty: a defence fight ends (one a player asked for is left alone). */
    public static void endDefence(VillagerEntityMCA v) {
        Fight f = FIGHTS.get(v.getUUID());
        if (f != null && f.defence()) {
            stop(v);
        }
    }

    public static boolean fleeing(VillagerEntityMCA v) {
        return FLEES.containsKey(v.getUUID());
    }

    /** Ran from a fight and not healed enough yet to go back to one (at most five minutes). */
    public static boolean recovering(VillagerEntityMCA v) {
        Long since = RECOVER.get(v.getUUID());
        if (since == null) {
            return false;
        }
        if (Personalities.recovered(v) || v.level().getGameTime() - since > 20 * 60 * 5) {
            RECOVER.remove(v.getUUID());
            return false;
        }
        return true;
    }

    public static void flee(VillagerEntityMCA v, Entity from) {
        FIGHTS.remove(v.getUUID());
        FLEES.put(v.getUUID(), new Flee(from.getUUID(), v.level().getGameTime() + 20 * 10));
    }

    public static boolean stop(VillagerEntityMCA v) {
        boolean was = FIGHTS.remove(v.getUUID()) != null;
        if (was) {
            v.getBrain().eraseMemory(MemoryModuleType.ATTACK_TARGET);
            v.getBrain().eraseMemory(MemoryModuleType.WALK_TARGET);
        }
        FLEES.remove(v.getUUID());
        return was;
    }

    public static boolean fighting(VillagerEntityMCA v) {
        return FIGHTS.containsKey(v.getUUID());
    }

    /** In a fight the village's defence did not send it to (a player's order, or something at its post). */
    public static boolean fightingOther(VillagerEntityMCA v) {
        Fight f = FIGHTS.get(v.getUUID());
        return f != null && !f.defence();
    }

    public static boolean fighting(VillagerEntityMCA v, Entity target) {
        Fight f = FIGHTS.get(v.getUUID());
        return f != null && target != null && f.target().equals(target.getUUID());
    }

    /**
     * Show the best melee weapon from the inventory in the main hand. Like MCA itself, the item STAYS in the inventory
     * and the hand shows that same stack: MCA rewrites hands from the inventory (chores, guard kit, equipment), so an
     * item that only lived in the hand would be deleted. For guards this replaces MCA's kit sword in the hand (MCA picks
     * the best sword from the inventory itself when on duty, so a better sword given to a guard is used either way).
     */
    public static ItemStack drawWeapon(VillagerEntityMCA v) {
        HOLSTERED.remove(v.getUUID());
        ItemStack best = bestWeapon(v);
        ItemStack held = v.getMainHandItem();
        // only swap what the hand shows if that is empty, itself an inventory item, or a guard's MCA kit (not a real item);
        // never overwrite a real hand-only item. The weapon itself stays in the inventory either way.
        boolean replaceable = held.isEmpty() || inInventory(v, held) || v.isGuard();
        if (best != null && best != held && replaceable) {
            // the hand shows the SAME stack as the inventory: it must never drop on death as well, or it would drop twice
            v.setDropChance(net.minecraft.world.entity.EquipmentSlot.MAINHAND, 0.0F);
            v.setItemInHand(InteractionHand.MAIN_HAND, best);
        }
        return v.getMainHandItem();
    }

    /**
     * A guard or archer with no weapon at all (a villager just made one, say) gets a plain one from the village armoury:
     * an iron sword for a guard, a bow for an archer. Real items in its inventory. Nothing if it has any weapon already.
     */
    public static boolean issueKit(VillagerEntityMCA v) {
        String job = Tools.job(v);
        boolean archer = job.equals("archer");
        if (!archer && !job.equals("guard") || v.isBaby()) {
            return false;
        }
        SimpleContainer inv = v.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (archer ? s.getItem() instanceof net.minecraft.world.item.ProjectileWeaponItem : damage(s) > 0) {
                return false;
            }
        }
        ItemStack held = v.getMainHandItem();
        if (archer ? held.getItem() instanceof net.minecraft.world.item.ProjectileWeaponItem : damage(held) > 0) {
            return false; // MCA's own kit in the hand
        }
        ItemStack kit = new ItemStack(archer ? net.minecraft.world.item.Items.BOW : net.minecraft.world.item.Items.IRON_SWORD);
        if (!inv.addItem(kit).isEmpty()) {
            return false;
        }
        if (archer) {
            v.setDropChance(net.minecraft.world.entity.EquipmentSlot.MAINHAND, 0.0F);
            for (int i = 0; i < inv.getContainerSize(); i++) {
                if (inv.getItem(i).is(net.minecraft.world.item.Items.BOW)) {
                    v.setItemInHand(InteractionHand.MAIN_HAND, inv.getItem(i));
                    break;
                }
            }
        }
        com.mcaaiexpansion.McaAiExpansion.LOG.info("[combat] {} ({}) had no weapon: given {} from the armoury", v.getName().getString(), job, kit.getHoverName().getString());
        return true;
    }

    /** Just received something: if it is a better weapon than what the hand shows, show it. */
    public static void showBetterWeapon(VillagerEntityMCA v) {
        ItemStack best = bestWeapon(v);
        if (best != null && damage(best) > damage(v.getMainHandItem())) {
            drawWeapon(v);
        }
    }

    /** The inventory stack with the most attack damage, or null. */
    static ItemStack bestWeapon(VillagerEntityMCA v) {
        SimpleContainer inv = v.getInventory();
        if (Tools.job(v).equals("archer")) { // an archer's weapon is its bow (or crossbow), whatever a sword would hit for
            for (int i = 0; i < inv.getContainerSize(); i++) {
                if (inv.getItem(i).getItem() instanceof net.minecraft.world.item.ProjectileWeaponItem) {
                    return inv.getItem(i);
                }
            }
        }
        ItemStack best = null;
        double bestDmg = 0;
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            double d = damage(s);
            if (d > bestDmg) {
                bestDmg = d;
                best = s;
            }
        }
        return best;
    }

    public static boolean inInventory(VillagerEntityMCA v, ItemStack stack) {
        SimpleContainer inv = v.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            if (inv.getItem(i) == stack) {
                return true;
            }
        }
        return false;
    }

    /** Empty the main hand. The item itself is in the inventory (or is put there first); never deleted. */
    public static boolean putAwayWeapon(VillagerEntityMCA v) {
        ItemStack held = v.getMainHandItem();
        if (held.isEmpty() || damage(held) <= 0) {
            return false;
        }
        if (!inInventory(v, held)) {
            if (v.isGuard()) {
                // a guard's hand-only item is MCA's kit, not a real item: just lower it, never copy it into the inventory
                v.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                HOLSTERED.put(v.getUUID(), v.level().getGameTime());
                return true;
            }
            // a real item held only in the hand: move it (not copy) into the inventory
            ItemStack left = v.getInventory().addItem(held);
            if (!left.isEmpty()) {
                return false; // no room: keep holding it
            }
        }
        v.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        HOLSTERED.put(v.getUUID(), v.level().getGameTime());
        return true;
    }

    public static boolean armed(VillagerEntityMCA v) {
        return damage(v.getMainHandItem()) > 0 || v.getMainHandItem().getItem() instanceof net.minecraft.world.item.ProjectileWeaponItem
                || bestWeapon(v) != null;
    }

    static double damage(ItemStack s) {
        if (s.isEmpty()) {
            return 0;
        }
        double sum = 0;
        ItemAttributeModifiers mods = s.getOrDefault(DataComponents.ATTRIBUTE_MODIFIERS, ItemAttributeModifiers.EMPTY);
        for (ItemAttributeModifiers.Entry e : mods.modifiers()) {
            if (e.attribute().equals(Attributes.ATTACK_DAMAGE)) {
                sum += e.modifier().amount();
            }
        }
        return sum;
    }

    /** Called every 2 ticks for every villager (server). */
    public static void tick(VillagerEntityMCA v) {
        ServerLevel level = (ServerLevel) v.level();
        long now = level.getGameTime();
        Flee fl = FLEES.get(v.getUUID());
        if (fl != null) {
            Entity from = level.getEntity(fl.from());
            if (now > fl.until() || from == null) {
                FLEES.remove(v.getUUID());
            } else if (v.tickCount % 10 == 0) {
                v.getBrain().eraseMemory(MemoryModuleType.ATTACK_TARGET); // MCA's guard combat would turn straight back
                Vec3 away = DefaultRandomPos.getPosAway(v, 16, 7, from.position());
                if (away != null) {
                    v.getBrain().setMemory(MemoryModuleType.WALK_TARGET, new WalkTarget(away, 0.9F, 0));
                }
            }
            return;
        }
        Fight f = FIGHTS.get(v.getUUID());
        // anyone in a fight (ours, or MCA's own guard combat) runs when hurt past what their personality will take
        LivingEntity mcaTarget = v.getBrain().getMemory(MemoryModuleType.ATTACK_TARGET).orElse(null);
        if ((f != null || mcaTarget != null) && v.tickCount % 10 == 0 && Personalities.fleesFight(v)) {
            Entity from = f != null ? level.getEntity(f.target()) : mcaTarget;
            if (from != null) {
                flee(v, from);
                v.getBrain().eraseMemory(MemoryModuleType.ATTACK_TARGET);
                RECOVER.put(v.getUUID(), now);
                com.mcaaiexpansion.McaAiExpansion.LOG.info("[combat] {} ({}) ran from {} at {} of {} health", v.getName().getString(),
                        Personalities.of(v), from.getName().getString(), (int) Math.ceil(v.getHealth()), (int) v.getMaxHealth());
                return;
            }
        }
        if (f == null) {
            return;
        }
        Entity t = level.getEntity(f.target());
        if (now > f.until() || !(t instanceof LivingEntity target) || !target.isAlive() || target.distanceTo(v) > f.range()
                || v.isSleeping() || !v.isAlive()) {
            FIGHTS.remove(v.getUUID());
            v.getBrain().eraseMemory(MemoryModuleType.WALK_TARGET);
            v.getBrain().eraseMemory(MemoryModuleType.ATTACK_TARGET);
            return;
        }
        if (v.isGuard()) {
            // MCA's guard combat does the rest
            if (v.getBrain().getMemory(MemoryModuleType.ATTACK_TARGET).orElse(null) != target) {
                v.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, target);
            }
            if (f.defence() && v.tickCount % 20 == 0 && v.distanceTo(target) > 16) {
                // from across the village: a long path there (MCA's own chase only looks a short way)
                Travel.walk(v, target.blockPosition(), 0.9F, 2);
            }
            return;
        }
        // no running away while fighting
        v.getBrain().eraseMemory(MemoryModuleType.HURT_BY);
        v.getBrain().eraseMemory(MemoryModuleType.HURT_BY_ENTITY);
        v.getBrain().eraseMemory(MemoryModuleType.NEAREST_HOSTILE);
        if (!v.hasLineOfSight(target)) {
            long since = UNSEEN.computeIfAbsent(v.getUUID(), k -> now);
            if (now - since > 200) {
                FIGHTS.remove(v.getUUID());
                UNSEEN.remove(v.getUUID());
                v.getBrain().eraseMemory(MemoryModuleType.WALK_TARGET);
                v.getBrain().eraseMemory(MemoryModuleType.ATTACK_TARGET);
                return;
            }
        } else {
            UNSEEN.remove(v.getUUID());
        }
        v.getLookControl().setLookAt(target, 30.0F, 30.0F);
        double reach = 2.0 + target.getBbWidth() / 2.0;
        if (v.distanceToSqr(target) > reach * reach) {
            BehaviorUtils.setWalkAndLookTargetMemories(v, target, 0.8F, 1);
        } else {
            long last = LAST_HIT.getOrDefault(v.getUUID(), 0L);
            if (now - last >= 15) { // MCA's self-defence interval
                LAST_HIT.put(v.getUUID(), now);
                v.swing(InteractionHand.MAIN_HAND);
                v.doHurtTarget(target);
            }
        }
    }

    /** World closed: forget per-villager state. */
    public static void reset() {
        FIGHTS.clear();
        FLEES.clear();
        LAST_HIT.clear();
        UNSEEN.clear();
        HOLSTERED.clear();
        RECOVER.clear();
    }

    /** A villager died or was removed: forget its state. */
    public static void forgetVillager(java.util.UUID id) {
        FIGHTS.remove(id);
        FLEES.remove(id);
        LAST_HIT.remove(id);
        UNSEEN.remove(id);
        HOLSTERED.remove(id);
        RECOVER.remove(id);
    }

    private Combat() {
    }
}
