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
        String q = quests(v, p);
        if (!q.isEmpty()) {
            sb.append(q).append('\n');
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
            int shift = townsteadShift(v);
            if (shift >= 0) {
                out.add(switch (shift) {
                    case 1 -> "you are in your working hours now";
                    case 3 -> "it is your rest time now (outside work hours you only work for someone if you agree to overtime)";
                    case 2 -> "it is your meeting time now, off work";
                    default -> "it is your free time now, off work (outside work hours you only work for someone if you agree to overtime)";
                });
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

    private static Boolean tsWorkFound;
    private static Method tsSystemsOn;

    /** Townstead installed with its "Work and worksites" system on (villagers make goods at worksites, from Order Sheets). */
    public static boolean townsteadWork() {
        if (!Platform.isModLoaded("townstead")) {
            return false;
        }
        try {
            if (tsWorkFound == null) {
                tsSystemsOn = Class.forName("com.aetherianartificer.townstead.switchboard.Systems").getMethod("on", String.class);
                tsWorkFound = true;
            }
            return !tsWorkFound || Boolean.TRUE.equals(tsSystemsOn.invoke(null, "work"));
        } catch (Throwable t) {
            tsWorkFound = false;
            return true; // an older Townstead without the switch: its work system is always on
        }
    }

    /**
     * Townstead's weekly schedule for this villager right now: 0 free time, 1 work, 2 meeting, 3 rest; -1 without Townstead
     * (or no schedule). Server thread.
     */
    public static int townsteadShift(VillagerEntityMCA v) {
        if (!Platform.isModLoaded("townstead")) {
            return -1;
        }
        lookTownstead();
        try {
            Object tv = tsGet == null ? null : tsGet.invoke(null, v);
            Object sched = get(tv, "schedule");
            if (sched == null) {
                return -1;
            }
            int hour = (int) ((v.level().getDayTime() % 24000L) / 1000L);
            Object shift = sched.getClass().getMethod("currentShift", int.class).invoke(sched, hour);
            return shift instanceof Integer i ? i : -1;
        } catch (Throwable t) {
            return -1;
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

    /** The player's quests from MCA Quests: the ones this villager gave (with progress), and what else they are busy with. */
    static String quests(VillagerEntityMCA v, net.minecraft.server.level.ServerPlayer p) {
        if (!questsLoaded() || p == null) {
            return "";
        }
        try {
            Object data = call(m(QU + "state.QuestCapabilities", "get", net.minecraft.world.entity.player.Player.class), null, p);
            if (data instanceof java.util.Optional<?> opt) {
                data = opt.orElse(null);
            }
            Object active = get(data, "active");
            if (!(active instanceof List<?> list) || list.isEmpty()) {
                return "";
            }
            net.minecraft.server.level.ServerLevel level = (net.minecraft.server.level.ServerLevel) v.level();
            List<String> mine = new ArrayList<>(), others = new ArrayList<>();
            for (Object aq : list) {
                Object giver = get(aq, "villagerUuid");
                String title = questTitle(aq, p);
                if (v.getUUID().equals(giver)) {
                    String steps = questSteps(aq, p, level);
                    mine.add("\"" + title + "\"" + (steps.isEmpty() ? "" : " (" + steps + ")"));
                } else if (others.size() < 3) {
                    others.add("\"" + title + "\" for " + words(get(aq, "villagerName"), p));
                }
            }
            List<String> out = new ArrayList<>();
            if (!mine.isEmpty()) {
                out.add(p.getScoreboardName() + " took on your task" + (mine.size() > 1 ? "s " : " ") + String.join("; ", mine)
                        + ": you gave it to them, so you know it and care how it goes");
            }
            if (!others.isEmpty()) {
                out.add(p.getScoreboardName() + " is also busy with tasks for others: " + String.join("; ", others));
            }
            return out.isEmpty() ? "" : "Jobs and favours (talk of them as jobs, favours or errands, never as quests or anything on a screen): "
                    + String.join(". ", out) + ".";
        } catch (Throwable t) {
            return "";
        }
    }

    /** MCA Quests' definition of an active quest (resolved for it), or null. */
    private static Object questDef(Object aq) {
        Object def = call(m(QU + "data.QuestRegistry", "get", net.minecraft.resources.ResourceLocation.class), null, get(aq, "questId"));
        if (def instanceof java.util.Optional<?> o) {
            def = o.orElse(null);
        }
        if (def == null) {
            return null;
        }
        Object resolved = call(m(aq.getClass().getName(), "resolve", def.getClass()), aq, def);
        return resolved != null ? resolved : def;
    }

    private static String questTitle(Object aq, net.minecraft.server.level.ServerPlayer p) {
        Object def = questDef(aq);
        if (def != null) {
            Object resolver = call(m(aq.getClass().getName(), "textResolver", net.minecraft.server.level.ServerPlayer.class), aq, p);
            for (Method mm : def.getClass().getMethods()) {
                if (mm.getName().equals("title") && mm.getParameterCount() == 1 && resolver != null) {
                    String w = words(call(mm, def, resolver), p);
                    if (!w.isEmpty()) {
                        return w;
                    }
                }
            }
        }
        String s = String.valueOf(get(aq, "questId"));
        return s.substring(s.lastIndexOf('/') + 1).replace('_', ' ');
    }

    private static String questSteps(Object aq, net.minecraft.server.level.ServerPlayer p, net.minecraft.server.level.ServerLevel level) {
        Object objs = get(questDef(aq), "objectives");
        if (!(objs instanceof List<?> list)) {
            return "";
        }
        List<String> steps = new ArrayList<>();
        for (int i = 0; i < list.size() && i < 4; i++) {
            Object obj = list.get(i);
            Object prog = call(m(aq.getClass().getName(), "progress", int.class), aq, i);
            String what = "";
            int cur = -1, req = -1;
            for (Method mm : obj.getClass().getMethods()) {
                try {
                    if (mm.getName().equals("describe") && mm.getParameterCount() == 4 && prog != null) {
                        what = words(mm.invoke(obj, p, aq, prog, level), p);
                    } else if (mm.getName().equals("current") && mm.getParameterCount() == 2 && prog != null) {
                        cur = (int) mm.invoke(obj, p, prog);
                    } else if (mm.getName().equals("required") && mm.getParameterCount() == 0) {
                        req = (int) mm.invoke(obj);
                    }
                } catch (Throwable ignored) {
                    // that step: left out
                }
            }
            if (!what.isEmpty()) {
                steps.add(what + (cur >= 0 && req > 0 ? " " + Math.min(cur, req) + "/" + req : ""));
            }
        }
        return String.join(", ", steps);
    }

    /** Opens MCA Quests' quest menu for this villager on the player's screen. Server thread. */
    public static String openQuests(net.minecraft.server.level.ServerPlayer p, VillagerEntityMCA v) {
        Method open = m(QU + "quest.QuestManager", "open", net.minecraft.server.level.ServerPlayer.class, net.minecraft.world.entity.Entity.class);
        if (open == null) {
            return "refused: you have no jobs to give right now";
        }
        try {
            open.invoke(null, p, v);
            return "done: you told them the jobs you have going and they can pick one. Say a few words at most, in character (\"Here's what needs "
                    + "doing...\"); never talk of screens, menus, lists or quests: in your world these are just jobs and favours";
        } catch (Throwable t) {
            com.mcaaiexpansion.McaAiExpansion.warnOnce("quests:open", "Could not open MCA Quests' menu", t);
            return "refused: something went wrong";
        }
    }

    private AddonInfo() {
    }
}
