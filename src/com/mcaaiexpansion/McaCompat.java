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
