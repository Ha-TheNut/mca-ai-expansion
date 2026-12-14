package com.mcaaiexpansion;

import net.conczin.mca.entity.VillagerEntityMCA;
import net.minecraft.core.GlobalPos;

import java.lang.reflect.Method;
import java.util.Optional;

/**
 * The few MCA calls that differ between MCA versions, resolved by name once at run time so one jar works with all.
 * 7.7: Residency.leaveHome() leaves home and village, seekHome() finds a village and home, MCA.executorService exists.
 * 7.8: those are gone; invalidateHome(GlobalPos) releases a home, reconcileVillageMembership() re-joins a village,
 * onHomeClaimed() after a new home is set.
 */
public final class McaCompat {
    private static Method leaveHome, seekHome, invalidateHome, reconcile, homeClaimed;
    private static boolean looked;

    private static synchronized void look() {
        if (looked) {
            return;
        }
        looked = true;
        Class<?> r = net.conczin.mca.entity.ai.Residency.class;
        leaveHome = find(r, "leaveHome");
        seekHome = find(r, "seekHome");
        invalidateHome = find(r, "invalidateHome", GlobalPos.class);
        reconcile = find(r, "reconcileVillageMembership");
        homeClaimed = find(r, "onHomeClaimed");
    }

    private static Method find(Class<?> c, String name, Class<?>... args) {
        try {
            return c.getMethod(name, args);
        } catch (Throwable t) {
            return null;
        }
    }

    private static void call(Method m, Object target, Object... args) {
        try {
            m.invoke(target, args);
        } catch (Throwable t) {
            McaAiExpansion.warnOnce("compat:" + m.getName(), "MCA call " + m.getName() + " failed", t);
        }
    }

    /** The villager no longer lives in its home (its bed is going to someone else, or it moves). */
    public static void leaveHome(VillagerEntityMCA v) {
        look();
        Object res = v.getResidency();
        if (leaveHome != null) {
            call(leaveHome, res);
        } else if (invalidateHome != null) {
            Optional<GlobalPos> home = v.getResidency().getHome();
            home.ifPresent(h -> call(invalidateHome, res, h));
        }
    }

    /** Let MCA find the villager's village (and home) again, after a move or once it settled down. */
    public static void seekHome(VillagerEntityMCA v) {
        look();
        Object res = v.getResidency();
        if (seekHome != null) {
            call(seekHome, res);
            return;
        }
        if (homeClaimed != null && v.getResidency().getHome().isPresent()) {
            call(homeClaimed, res);
        }
        if (reconcile != null) {
            call(reconcile, res);
        }
    }

    private static Method startFood;
    private static boolean lookedFood;

    /**
     * The villager eats the food now in its hand (taken from its inventory), then gets {@code before} back in that hand.
     * MCA 7.7: MCA's own eating (animation, particles) through its private startRecoveryFoodUse(food, true, before).
     * MCA 7.8 dropped that form (its own picks the first food in the inventory, not ours): the villager eats it at once.
     * Returns false if nothing was eaten (the caller puts the food back).
     */
    public static boolean eatHeld(VillagerEntityMCA v, net.minecraft.world.food.FoodProperties food, net.minecraft.world.item.ItemStack before) {
        synchronized (McaCompat.class) {
            if (!lookedFood) {
                lookedFood = true;
                try {
                    startFood = VillagerEntityMCA.class.getDeclaredMethod("startRecoveryFoodUse",
                            net.minecraft.world.food.FoodProperties.class, boolean.class, net.minecraft.world.item.ItemStack.class);
                    startFood.setAccessible(true);
                } catch (Throwable t) {
                    startFood = null;
                }
            }
        }
        if (startFood != null) {
            try {
                return (boolean) startFood.invoke(v, food, true, before);
            } catch (Throwable t) {
                McaAiExpansion.warnOnce("compat:startFood", "MCA's eating failed", t);
                return false;
            }
        }
        net.minecraft.world.InteractionHand hand = v.getDominantHand();
        net.minecraft.world.item.ItemStack bite = v.getItemInHand(hand);
        if (bite.isEmpty() || food == null) {
            return false;
        }
        //#if MC>=12100
        v.eat(v.level(), bite.copy(), food);
        //#else
        //$$ v.eat(v.level(), bite.copy());
        //#endif
        v.setItemInHand(hand, before);
        v.playSound(net.minecraft.sounds.SoundEvents.GENERIC_EAT, 0.8F, 1.0F);
        return true;
    }

    /** A baby for the two of them. MCA 7.8's method answers whether it worked (7.7's returns nothing), so it has another signature. */
    public static boolean procreate(net.conczin.mca.entity.ai.Pregnancy pregnancy, net.minecraft.world.entity.Entity parent) {
        try {
            Object r = net.conczin.mca.entity.ai.Pregnancy.class.getMethod("procreate", net.minecraft.world.entity.Entity.class).invoke(pregnancy, parent);
            return !Boolean.FALSE.equals(r);
        } catch (Throwable t) {
            McaAiExpansion.warnOnce("compat:procreate", "MCA call procreate failed", t);
            return false;
        }
    }

    /** MCA 7.7 keeps a thread that stops a dedicated server's JVM from exiting: shut it down (newer MCA has none). */
    public static void shutdownMcaExecutor() {
        try {
            Object e = net.conczin.mca.MCA.class.getField("executorService").get(null);
            if (e instanceof java.util.concurrent.ExecutorService s) {
                s.shutdown();
            }
        } catch (Throwable ignored) {
            // an MCA without it
        }
    }

    private McaCompat() {
    }
}
