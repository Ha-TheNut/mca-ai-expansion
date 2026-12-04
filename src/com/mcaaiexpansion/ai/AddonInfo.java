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

    // ---- reflection helpers: every addon call is looked up once, by name, and simply left out if missing ----

    private static final java.util.Map<String, java.util.Optional<Method>> METHODS = new java.util.concurrent.ConcurrentHashMap<>();

    private static Method m(String cls, String name, Class<?>... args) {
        return METHODS.computeIfAbsent(cls + "#" + name + java.util.Arrays.toString(args), k -> {
            try {
                return java.util.Optional.of(Class.forName(cls).getMethod(name, args));
            } catch (Throwable t) {
                return java.util.Optional.empty();
            }
        }).orElse(null);
    }

    /** On an object: its public method with that name and no arguments. */
    private static Object get(Object target, String name) {
        if (target == null) {
            return null;
        }
        try {
            Method mm = target.getClass().getMethod(name);
            return mm.invoke(target);
        } catch (Throwable t) {
            return null;
        }
    }

    private static Object call(Method mm, Object target, Object... args) {
        if (mm == null) {
            return null;
        }
        try {
            return mm.invoke(target, args);
        } catch (Throwable t) {
            return null;
        }
    }

    private static String words(Object o, net.minecraft.server.level.ServerPlayer p) {
        if (o == null) {
            return "";
        }
        if (o instanceof net.minecraft.network.chat.Component c) {
            String w = p == null ? null : McaLines.resolve(c, p);
            return (w == null ? c.getString() : w).replaceAll("§.", "").trim();
        }
        return String.valueOf(o).replaceAll("§.", "").trim();
    }

    private static boolean on() {
        return com.mcaaiexpansion.Config.get(com.mcaaiexpansion.Config.ADDON_AWARENESS::get, true);
    }

    /** Everything other addons add to a villager's picture of itself and the player, or "". Server thread. */
    public static String awareness(VillagerEntityMCA v, net.minecraft.server.level.ServerPlayer p) {
        if (!on()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        String c = capitals(v, p);
        if (!c.isEmpty()) {
            sb.append(c).append('\n');
        }
        String t = townstead(v);
        if (!t.isEmpty()) {
            sb.append(t).append('\n');
        }
        return sb.toString();
    }

    // ---- MCA Capitals: kingdoms, courts, nobility, crown justice ----

    private static final String CAP = "com.majesttyx.mcacapitals.";

    static String capitals(VillagerEntityMCA v, net.minecraft.server.level.ServerPlayer p) {
        if (!Platform.isModLoaded("mcacapitals")) {
            return "";
        }
        try {
            net.minecraft.server.level.ServerLevel level = (net.minecraft.server.level.ServerLevel) v.level();
            Class<?> lv = net.minecraft.server.level.ServerLevel.class;
            Object rec = call(m(CAP + "capital.CapitalManager", "getCapitalForResident", java.util.UUID.class), null, v.getUUID());
            if (rec == null) {
                rec = call(m(CAP + "capital.CapitalTitleResolver", "findCapitalForEntity", lv, java.util.UUID.class), null, level, v.getUUID());
            }
            List<String> out = new ArrayList<>();
            String title = words(call(m(CAP + "capital.CapitalTitleResolver", "getDisplayTitleForEntity", lv, java.util.UUID.class), null, level, v.getUUID()), p);
            String office = words(call(m(CAP + "capital.CapitalTitleResolver", "getCourtOfficeLineForEntity", lv, java.util.UUID.class), null, level, v.getUUID()), p);
            String surname = words(call(m(CAP + "identity.VillagerIdentityService", "getCurrentSurname", net.minecraft.world.entity.Entity.class), null, v), p);
            if (!surname.isEmpty() && !surname.equals("null")) {
                out.add("your family name (House) is " + surname);
            }
            if (!title.isEmpty() && !title.equals("null")) {
                out.add("your title is " + title);
            }
            if (!office.isEmpty() && !office.equals("null")) {
                out.add("at court you are " + office);
            }
            if (rec != null) {
                Object sov = get(rec, "getSovereign");
                if (v.getUUID().equals(sov)) {
                    out.add("you are the sovereign of this capital");
                } else if (sov instanceof java.util.UUID id) {
                    String name = words(get(rec, "getPlayerSovereignName"), p);
                    if (name.isEmpty() || name.equals("null")) {
                        var e = level.getEntity(id);
                        name = e == null ? "" : e.getName().getString();
                    }
                    out.add("you live in a royal capital" + (name.isEmpty() ? "" : " ruled by " + name));
                }
                if (Boolean.TRUE.equals(get(rec, "isMourningActive"))) {
                    out.add("the capital is in mourning");
                }
                if (p != null) {
                    Object standing = call(m(rec.getClass().getName(), "getCrownStanding", java.util.UUID.class), rec, p.getUUID());
                    if (standing != null) {
                        out.add(p.getScoreboardName() + " is " + (String.valueOf(standing).contains("ENEMY") ? "an enemy" : "a friend") + " of the crown");
                    }
                    Object warrant = call(m(CAP + "capital.CapitalPlayerWarrantService", "hasWarrant", lv, java.util.UUID.class, rec.getClass()), null, level, p.getUUID(), rec);
                    if (Boolean.TRUE.equals(warrant)) {
                        out.add("the crown has a warrant out for " + p.getScoreboardName() + " (they can pay the fine or surrender)");
                    }
                    String pt = words(call(m(CAP + "capital.CapitalTitleResolver", "getDisplayTitleForEntity", lv, java.util.UUID.class), null, level, p.getUUID()), p);
                    if (!pt.isEmpty() && !pt.equals("null")) {
                        out.add(p.getScoreboardName() + "'s title: " + pt);
                    }
                }
                Object entries = get(rec, "getChronicleEntries");
                if (entries instanceof List<?> list && !list.isEmpty()) {
                    List<String> news = new ArrayList<>();
                    for (int i = Math.max(0, list.size() - 3); i < list.size(); i++) {
                        String w = words(call(m(CAP + "capital.CapitalChronicleService", "renderStoredEntry", String.class), null, String.valueOf(list.get(i))), p);
                        if (!w.isEmpty() && !w.equals("null")) {
                            news.add(w);
                        }
                    }
                    if (!news.isEmpty()) {
                        out.add("recent news in the capital's chronicle (gossip about it in your own words when it fits): " + String.join(" / ", news));
                    }
                }
            }
            return out.isEmpty() ? "" : "The realm: " + String.join("; ", out) + ".";
        } catch (Throwable t) {
            return "";
        }
    }

    // ---- Townstead: calendar, birthday, culture, life stage, learned skills ----

    private static final String TS = "com.aetherianartificer.townstead.";

    static String townstead(VillagerEntityMCA v) {
        if (!Platform.isModLoaded("townstead")) {
            return "";
        }
        try {
            net.minecraft.server.MinecraftServer server = v.getServer();
            List<String> out = new ArrayList<>();
            Class<?> styleCls = Class.forName(TS + "calendar.CalendarDateFormatter$Style");
            Object longStyle = styleCls.getField("LONG").get(null);
            String today = words(call(m(TS + "calendar.CalendarDateFormatter", "formatToday", net.minecraft.server.MinecraftServer.class, styleCls), null, server, longStyle), null);
            if (!today.isEmpty()) {
                out.add("today is " + today);
            }
            Object age = call(m(TS + "calendar.TownsteadCalendar", "ageYears", net.minecraft.server.MinecraftServer.class, VillagerEntityMCA.class), null, server, v);
            if (age instanceof Integer a && a >= 0) {
                out.add("you are " + a + " years old");
            }
            lookTownstead();
            Object tv = tsGet == null ? null : tsGet.invoke(null, v);
            Object life = get(tv, "life");
            if (life != null) {
                if (Boolean.TRUE.equals(get(life, "hasBirth"))) {
                    Object bd = get(life, "birthWorldDay");
                    if (bd instanceof Long day) {
                        String born = words(call(m(TS + "calendar.CalendarDateFormatter", "format", net.minecraft.server.MinecraftServer.class, long.class, styleCls),
                                null, server, day, styleCls.getField("MEDIUM").get(null)), null);
                        if (!born.isEmpty()) {
                            out.add("you were born on " + born);
                        }
                    }
                }
                String culture = words(get(life, "culture"), null);
                if (!culture.isEmpty() && !culture.equals("null")) {
                    out.add("your culture: " + culture.replaceFirst("^[a-z_]+:", "").replace('_', ' '));
                }
                String stage = words(get(life, "currentStageId"), null);
                if (!stage.isEmpty() && !stage.equals("null")) {
                    out.add("stage of life: " + stage.replaceFirst("^[a-z_]+:", "").replace('_', ' '));
                }
            }
            Object skills = get(get(tv, "professionMemory"), "learnedSkills");
            if (skills instanceof java.util.Collection<?> set && !set.isEmpty()) {
                List<String> names = new ArrayList<>();
                for (Object s : set) {
                    if (names.size() >= 6) {
                        break;
                    }
                    String id = String.valueOf(s);
                    int colon = id.indexOf(':');
                    String key = "skill." + (colon < 0 ? "townstead" : id.substring(0, colon)) + "." + (colon < 0 ? id : id.substring(colon + 1)).replace('/', '.');
                    String n = McaLines.textAny(key);
                    names.add(n == null ? id.substring(id.lastIndexOf('/') + 1).replace('_', ' ') : n);
                }
                out.add("skills you have learned at your trade: " + String.join(", ", names));
            }
            return out.isEmpty() ? "" : "Your life: " + String.join("; ", out) + ".";
        } catch (Throwable t) {
            return "";
        }
    }

    // ---- MCA Quests: quests and commissions from villagers ----

    private static final String QU = "dev.otectus.mcaquests.";

    public static boolean questsLoaded() {
        return Platform.isModLoaded("mcaquests");
    }

    /** A player talked with this villager through the AI: counts for MCA Quests' "talk to ..." objectives. Server thread. */
    public static void questsTalked(net.minecraft.server.level.ServerPlayer p, VillagerEntityMCA v) {
        if (!questsLoaded() || p == null) {
            return;
        }
        call(m(QU + "api.McaQuestsApi", "notifyVillagerConversation", net.minecraft.server.level.ServerPlayer.class, net.minecraft.world.entity.Entity.class), null, p, v);
    }

    /** Opens MCA Quests' quest menu for this villager on the player's screen. Server thread. */
    public static String openQuests(net.minecraft.server.level.ServerPlayer p, VillagerEntityMCA v) {
        Method open = m(QU + "quest.QuestManager", "open", net.minecraft.server.level.ServerPlayer.class, net.minecraft.world.entity.Entity.class);
        if (open == null) {
            return "refused: there is no quest board here";
        }
        try {
            open.invoke(null, p, v);
            return "done: your tasks are now in front of them (the quest list on their screen); say a few words at most";
        } catch (Throwable t) {
            com.mcaaiexpansion.McaAiExpansion.warnOnce("quests:open", "Could not open MCA Quests' menu", t);
            return "refused: something went wrong";
        }
    }

    private AddonInfo() {
    }
}
