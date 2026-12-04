package com.mcaaiexpansion.ai;

import com.mcaaiexpansion.Platform;
import net.conczin.mca.entity.VillagerEntityMCA;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * What other MCA addons know about a villager, for its prompt, read by reflection so none of them is needed.
 * Townstead: needs (hunger 0-100, thirst 0-20, fatigue 0-20). Only pressing needs are mentioned, so the villager
 * can say it is starving or exhausted and ask for food or drink, the way Townstead's own lines do.
 */
public final class AddonInfo {
    private static volatile boolean tsLooked;
    private static Method tsGet, tsNeeds, tsHunger, tsThirst, tsFatigue;

    private static synchronized void lookTownstead() {
        if (tsLooked) {
            return;
        }
        tsLooked = true;
        if (!Platform.isModLoaded("townstead")) {
            return;
        }
        try {
            Class<?> villagers = Class.forName("com.aetherianartificer.townstead.villager.TownsteadVillagers");
            Class<?> villager = Class.forName("com.aetherianartificer.townstead.villager.TownsteadVillager");
            Class<?> needs = Class.forName("com.aetherianartificer.townstead.villager.TownsteadVillager$Needs");
            tsGet = villagers.getMethod("get", VillagerEntityMCA.class);
            tsNeeds = villager.getMethod("needs");
            tsHunger = needs.getMethod("hunger");
            tsThirst = needs.getMethod("thirst");
            tsFatigue = needs.getMethod("fatigue");
        } catch (Throwable t) {
            tsGet = null;
            com.mcaaiexpansion.McaAiExpansion.LOG.info("Townstead found but its villager needs could not be read ({}): leaving them out", t.toString());
        }
    }

    /** One line about pressing needs, or "" (no Townstead, or nothing pressing). */
    public static String needs(VillagerEntityMCA v) {
        lookTownstead();
        if (tsGet == null) {
            return "";
        }
        try {
            Object needs = tsNeeds.invoke(tsGet.invoke(null, v));
            int hunger = (int) tsHunger.invoke(needs), thirst = (int) tsThirst.invoke(needs), fatigue = (int) tsFatigue.invoke(needs);
            List<String> say = new ArrayList<>();
            if (hunger <= 15) {
                say.add("starving");
            } else if (hunger <= 35) {
                say.add("hungry");
            }
            if (thirst <= 3) {
                say.add("parched");
            } else if (thirst <= 7) {
                say.add("thirsty");
            }
            if (fatigue >= 17) {
                say.add("exhausted");
            } else if (fatigue >= 13) {
                say.add("tired");
            }
            return say.isEmpty() ? "" : "Your body: you are " + String.join(", ", say) + ". It weighs on you and shows in how you talk; "
                    + "you may ask for food or drink if you have none.";
        } catch (Throwable t) {
            return "";
        }
    }

    private AddonInfo() {
    }
}
