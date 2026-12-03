package com.mcaaiexpansion.ai;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import com.mcaaiexpansion.Config;
import com.mcaaiexpansion.McaAiExpansion;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.Memories;
import net.conczin.mca.server.world.data.FamilyTree;
import net.conczin.mca.server.world.data.FamilyTreeNode;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.storage.LevelResource;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * How faithful a married or engaged villager is, 0 to 100. It starts from personality, the match and a fixed bit of chance per
 * villager, then moves with what really happens: dates and time with their spouse, children, rescues, and kind words raise it;
 * returned flirting and dates with someone else, neglect and bad dates lower it. Each line (a date, a secret, a child, leaving)
 * needs it lower than the last. Nothing ticks: it is read when needed and updated from events and the villager's walk timer.
 */
public final class Loyalty {
    public static final class State {
        public String partner = "";
        public double score;
        public long day = -1;
        public int up, down, kids;
        public long lastSpouseDay = -1;
        public String ended = "";
    }

    private static final int DAILY_SMALL = 4;
    private static final double DATE_LIMIT = 65, SECRET_LIMIT = 60, KISS_LIMIT = 45, CHILD_LIMIT = 25, LEAVE_LIMIT = 15, ENDS_SECRET = 85;

    private static final Map<String, State> STATES = new ConcurrentHashMap<>();
    private static final Map<UUID, Long> CHECKED = new ConcurrentHashMap<>();
    private static Path file;
    private static volatile boolean dirty;

    public static boolean enabled() {
        return Config.get(Config.POLICY_ROMANCE::get, false) && Config.get(Config.LIFE_LOYALTY::get, true);
    }

    private static Optional<UUID> partner(VillagerEntityMCA v) {
        try {
            var r = v.getRelationships();
            return r.isMarried() || r.isEngaged() ? r.getPartnerUUID() : Optional.empty();
        } catch (Throwable t) {
            return Optional.empty();
        }
    }

    private static double personalityBase(String p) {
        return switch (p) {
            case "peaceful" -> 70;
            case "friendly", "sensitive", "anxious", "introverted" -> 65;
            case "relaxed" -> 60;
            case "upbeat", "gloomy", "crabby" -> 55;
            case "odd" -> 50;
            case "playful", "greedy", "extroverted" -> 45;
            case "flirty" -> 30;
            default -> 55;
        };
    }

    private static int fixedChance(VillagerEntityMCA v) {
        long h = v.getUUID().getMostSignificantBits() * 31 + v.getUUID().getLeastSignificantBits();
        return Math.floorMod(h ^ (h >>> 23), 21) - 10;
    }

    private static double start(VillagerEntityMCA v, UUID partner) {
        double match = 0;
        ServerLevel level = (ServerLevel) v.level();
        Entity e = level.getEntity(partner);
        if (e instanceof VillagerEntityMCA o) {
            match = Crushes.compatibility(v, o) - 10;
        } else {
            Memories m = v.getVillagerBrain().getMemories().get(partner);
            if (m != null) {
                match = (m.getHearts() - 50) / 4.0;
            }
        }
        return clamp(personalityBase(Relations.personality(v)) + Math.max(-15, Math.min(15, match)) + fixedChance(v));
    }

    private static double clamp(double x) {
        return Math.max(0, Math.min(100, x));
    }

    private static State state(VillagerEntityMCA v) {
        Optional<UUID> partner = partner(v);
        if (partner.isEmpty()) {
            return null;
        }
        String key = v.getUUID().toString();
        State s = STATES.get(key);
        if (s == null || !s.partner.equals(partner.get().toString())) {
            String ended = s == null ? "" : s.ended;
            s = new State();
            s.partner = partner.get().toString();
            s.score = start(v, partner.get());
            s.kids = sharedChildren(v, partner.get());
            s.ended = ended;
            STATES.put(key, s);
            dirty = true;
        }
        return s;
    }

    public static double score(VillagerEntityMCA v) {
        State s = enabled() ? state(v) : null;
        return s == null ? 0 : s.score;
    }

    private static boolean isPartner(VillagerEntityMCA v, UUID who) {
        return partner(v).filter(who::equals).isPresent();
    }

    /** May it cross this line with someone who is not its spouse? kind: date, secret, kiss, child or leave. */
    public static boolean allows(VillagerEntityMCA v, ServerPlayer p, String kind) {
        if (!enabled() || isPartner(v, p.getUUID())) {
            return true;
        }
        State s = state(v);
        if (s == null) {
            return true;
        }
        double limit = switch (kind) {
            case "date" -> DATE_LIMIT;
            case "secret" -> SECRET_LIMIT;
            case "kiss" -> KISS_LIMIT;
            case "child" -> CHILD_LIMIT;
            default -> LEAVE_LIMIT;
        };
        return s.score < limit;
    }

    private static void move(VillagerEntityMCA v, State s, double by, String why) {
        double before = s.score;
        s.score = clamp(s.score + by);
        dirty = true;
        if ((int) (before / 10) != (int) (s.score / 10)) {
            McaAiExpansion.LOG.info("[loyalty] {} is now {} ({})", v.getName().getString(), Math.round(s.score), why);
        }
    }

    private static void rollDay(VillagerEntityMCA v, State s) {
        long day = v.level().getDayTime() / 24000L;
        if (s.day != day) {
            s.day = day;
            s.up = 0;
            s.down = 0;
        }
    }

    /** How a line of talk landed. Kind words from a spouse build it; flirting returned to someone else wears it down. Small, and limited per day. */
    public static void talk(VillagerEntityMCA v, ServerPlayer p, int amount, String kind) {
        if (!enabled() || amount <= 0) {
            return;
        }
        State s = state(v);
        if (s == null) {
            return;
        }
        rollDay(v, s);
        if (isPartner(v, p.getUUID())) {
            s.lastSpouseDay = s.day;
            if (s.up < DAILY_SMALL) {
                s.up++;
                move(v, s, 1, "a good talk with their spouse");
            }
        } else if (kind.equals("flirt") && s.down < DAILY_SMALL) {
            s.down++;
            move(v, s, -1, "flirting with " + p.getScoreboardName());
        }
    }

    /** A date with a player: with their spouse it builds the marriage; with someone else a good one wears it down. */
    public static void dated(VillagerEntityMCA v, ServerPlayer p, String how) {
        State s = enabled() ? state(v) : null;
        if (s == null) {
            return;
        }
        boolean spouse = isPartner(v, p.getUUID());
        double by = switch (how) {
            case "wonderful" -> spouse ? 8 : -6;
            case "good" -> spouse ? 5 : -4;
            case "awkward" -> spouse ? 1 : 1;
            case "bad" -> spouse ? -4 : 3;
            case "ruined" -> 0;
            default -> spouse ? -8 : 6;
        };
        if (spouse) {
            rollDay(v, s);
            s.lastSpouseDay = s.day;
        }
        move(v, s, by, (spouse ? "a date with their spouse" : "a date with " + p.getScoreboardName()) + " went " + how);
    }

    /** Two villager spouses went on a date. */
    public static void spouseDate(VillagerEntityMCA v, String how) {
        State s = enabled() ? state(v) : null;
        if (s != null) {
            move(v, s, how.equals("well") ? 6 : how.equals("badly") ? -4 : 1, "a date with their spouse went " + how);
        }
    }

    /** Saved from a monster: most of all by their own spouse. */
    public static void rescued(VillagerEntityMCA v, ServerPlayer p) {
        State s = enabled() ? state(v) : null;
        if (s != null) {
            boolean spouse = isPartner(v, p.getUUID());
            move(v, s, spouse ? 4 : -1, spouse ? "their spouse saved them" : p.getScoreboardName() + " saved them");
        }
    }

    /** Found out: it shakes them. The gentle recommit; the bold care less. */
    public static void caught(VillagerEntityMCA v) {
        State s = enabled() ? state(v) : null;
        if (s != null) {
            String me = Relations.personality(v);
            boolean gentle = me.equals("sensitive") || me.equals("anxious") || me.equals("introverted") || me.equals("peaceful") || me.equals("friendly");
            move(v, s, gentle ? 10 : -3, "being found out");
        }
    }

    /** The chance per day of a player's spouse starting an affair, by how faithful they are. */
    public static int affairChance(VillagerEntityMCA v, int chance) {
        State s = enabled() ? state(v) : null;
        return s == null ? chance : (int) Math.round(chance * (100 - s.score) / 50.0);
    }

    /** Once per in-game day, on the walk timer: time near their spouse, children, neglect, and whether a secret has to end. */
    public static void daily(VillagerEntityMCA v, ServerLevel level) {
        if (!enabled()) {
            return;
        }
        long day = level.getDayTime() / 24000L;
        Long last = CHECKED.put(v.getUUID(), day);
        if (last != null && last == day) {
            return;
        }
        State s = state(v);
        if (s == null) {
            return;
        }
        rollDay(v, s);
        UUID spouse = UUID.fromString(s.partner);
        Entity e = level.getEntity(spouse);
        if (e instanceof VillagerEntityMCA o && o.distanceTo(v) <= 24) {
            move(v, s, 1, "a day together");
        } else if (e == null && level.getServer().getPlayerList().getPlayer(spouse) == null && s.lastSpouseDay >= 0 && day - s.lastSpouseDay > 3) {
            move(v, s, -1, "their spouse has been away");
        } else if (e instanceof ServerPlayer && s.lastSpouseDay >= 0 && day - s.lastSpouseDay > 3) {
            move(v, s, -1, "their spouse has not talked to them");
        }
        int kids = sharedChildren(v, spouse);
        if (kids > s.kids) {
            move(v, s, 8 * (kids - s.kids), "a child together");
        }
        s.kids = kids;
        if (s.score >= ENDS_SECRET && Secrets.seeingPlayer(v)) {
            String who = Secrets.endForLoyalty(v);
            if (who != null) {
                s.ended = who;
                dirty = true;
                McaAiExpansion.LOG.info("[loyalty] {} chose their marriage and ended it with {}", v.getName().getString(), who);
            }
        }
    }

    private static int sharedChildren(VillagerEntityMCA v, UUID partner) {
        try {
            FamilyTree tree = FamilyTree.get((ServerLevel) v.level());
            Optional<FamilyTreeNode> other = tree.getOrEmpty(partner);
            if (other.isEmpty()) {
                return 0;
            }
            Set<UUID> mine = new HashSet<>(v.getRelationships().getFamilyEntry().children());
            mine.retainAll(other.get().children());
            return mine.size();
        } catch (Throwable t) {
            return 0;
        }
    }

    /** For the villager's prompt when talking to someone who is not their spouse. */
    public static String prompt(VillagerEntityMCA v, ServerPlayer p) {
        if (!enabled() || !Crushes.adult(v)) {
            return "";
        }
        State s = state(v);
        if (s == null) {
            return "";
        }
        String spouseName = v.getRelationships().getPartnerName().map(c -> c.getString()).orElse("your spouse");
        if (isPartner(v, p.getUUID())) {
            return s.score < 35 ? "Things have felt distant between you and your spouse lately, though you would not say so outright." : "";
        }
        String out = "";
        if (s.ended.equals(p.getScoreboardName())) {
            out = "You have chosen your marriage to " + spouseName + " and ended what was between you and " + p.getScoreboardName() + ". Tell them kindly but firmly if it comes up. ";
            s.ended = "";
            dirty = true;
        }
        if (s.score >= 70) {
            return out + "You are devoted to " + spouseName + ". You will not flirt back, kiss, date or start anything with anyone else: turn it aside in your own way.";
        }
        if (s.score >= DATE_LIMIT) {
            return out + "You love " + spouseName + ". A little harmless warmth is as far as it goes: no date, no kiss.";
        }
        if (s.score >= KISS_LIMIT) {
            return out + "You are torn: you love " + spouseName + " but feel the pull. You might flirt or even agree to see someone, with guilt and mixed signals, but you will not kiss them.";
        }
        if (s.score >= CHILD_LIMIT) {
            return out + "Your marriage to " + spouseName + " has grown cold. You could give in to a kiss or something secret, and feel guilty for it, but a child with someone else is out of the question.";
        }
        return out + "Your heart has mostly left " + spouseName + ". You may well act on your feelings for someone else.";
    }

    // ---- saving ----

    public static synchronized void load(MinecraftServer server) {
        if (file != null) {
            return;
        }
        file = server.getWorldPath(LevelResource.ROOT).resolve("data").resolve("mca_ai_expansion_loyalty.json");
        if (!Files.exists(file)) {
            return;
        }
        try {
            Map<String, State> data = new Gson().fromJson(Files.readString(file, StandardCharsets.UTF_8), new TypeToken<HashMap<String, State>>() { }.getType());
            if (data != null) {
                STATES.putAll(data);
            }
        } catch (Exception ex) {
            McaAiExpansion.LOG.warn("Could not read {}", file, ex);
        }
    }

    public static void flush(MinecraftServer server) {
        if (!dirty || server == null) {
            return;
        }
        dirty = false;
        load(server);
        try {
            com.mcaaiexpansion.Persist.write(file, new Gson().toJson(new HashMap<>(STATES)));
        } catch (Exception ex) {
            McaAiExpansion.LOG.warn("Could not save loyalty", ex);
        }
    }

    public static Set<UUID> ids() {
        Set<UUID> out = new HashSet<>();
        STATES.keySet().forEach(k -> out.add(UUID.fromString(k)));
        return out;
    }

    public static void forgetVillager(UUID id) {
        CHECKED.remove(id);
        if (STATES.remove(id.toString()) != null) {
            dirty = true;
        }
    }

    public static synchronized void reset() {
        STATES.clear();
        CHECKED.clear();
        file = null;
        dirty = false;
    }

    private Loyalty() {
    }
}
