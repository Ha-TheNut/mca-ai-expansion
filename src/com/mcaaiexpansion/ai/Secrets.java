package com.mcaaiexpansion.ai;

import com.google.gson.Gson;
import com.mcaaiexpansion.Config;
import com.mcaaiexpansion.McaAiExpansion;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.Memories;
import net.conczin.mca.entity.ai.Pregnancy;
import net.conczin.mca.entity.ai.Traits;
import net.conczin.mca.entity.ai.relationship.Gender;
import net.conczin.mca.entity.ai.relationship.RelationshipState;
import net.conczin.mca.server.world.data.FamilyTree;
import net.conczin.mca.server.world.data.FamilyTreeNode;
import net.conczin.mca.server.world.data.PlayerSaveData;
import net.conczin.mca.server.world.data.Village;
import net.conczin.mca.util.WorldUtils;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.LevelResource;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Secret relationships (only with policy.romance on, adults only, never family, never explicit). Between a player and a
 * villager, by talking; a villager married to a player can also drift into an affair with another villager, more likely the
 * lower their hearts with that player (one roll per in-game day, on the villager's walk timer: nothing else runs on its own,
 * and villagers not married to a player never start one). Secrets can turn official, spouses can find out and turn cold,
 * and a found-out secret becomes a village scandal. With a player it usually begins unspoken: flirting the villager returns,
 * on more than one day, is enough. Until it is named it only shows between the lines; it is named when the player says it,
 * a bold villager says it first, they have met on enough days, or it goes as far as a child.
 */
public final class Secrets {
    public static final class Secret {
        public String villager = "";
        public String partner = "";
        public String partnerName = "";
        public boolean partnerPlayer;
        public long since;
        public boolean exposed;
        public int children;
        public long lastChild;
        public long lastJealous;
        public boolean spoken;      // named out loud between them; until then, only between the lines
        public int meetDays;        // in-game days they have talked since it began
        public long lastMeetDay = -1;
    }

    /** Flirting a villager has returned, before anything has begun. */
    public static final class Spark {
        public int moments;
        public int days;
        public long lastDay = -1;
    }

    public record Linger(Entity who, int gap) {
    }

    private static final long DAY = 24000;
    private static final int MAX_HEARSAY = 3, OPEN_AFTER_DAYS = 5, OPEN_AFTER_DAYS_SHY = 10, SHY_OFFICIAL_HEARTS = 20;
    private static final Pattern NAMED = Pattern.compile(".*\\b(our secret|this secret|secret (relationship|romance|thing|lover|affair)|keep (this|us|it) (a )?secret|affair|"
            + "lovers?|girlfriend|boyfriend|our relationship|seeing each other|are we together|be together|what are we|between us|behind (his|her|their|your))\\b.*");
    private static final Pattern TALK = Pattern.compile(".*\\b(secret\\w*|affair|lover|mistress|cheat\\w*|behind|sneak\\w*|run away|leave (him|her|them|your)|divorce|"
            + "official|openly|public|together|baby|babies|child|children|kid|kids|husband|wife|spouse|partner|marry|married|relationship)\\b.*");

    private static final Map<String, Secret> SECRETS = new ConcurrentHashMap<>();
    private static final Map<String, Spark> SPARKS = new ConcurrentHashMap<>(); // "villager/player"
    private static final Map<UUID, Long> CHECKED = new ConcurrentHashMap<>();
    private static final Map<UUID, Long> END_ASKED = new ConcurrentHashMap<>();
    private static Path file;
    private static volatile boolean dirty;

    public static boolean enabled() {
        return Config.get(Config.POLICY_ROMANCE::get, false) && Config.get(Config.POLICY_SECRET_ROMANCE::get, true);
    }

    public static boolean relevant(VillagerEntityMCA v, ServerPlayer p, String normalised) {
        if (!enabled() || !Crushes.adult(v)) {
            return false;
        }
        Secret s = with(v, p);
        return s != null && (s.spoken || mayName(v, s)) || TALK.matcher(normalised).matches() || Crushes.loveTalk(normalised);
    }

    /** Their spouse saw them on a date with this player: it is out. */
    static void caught(VillagerEntityMCA v, ServerPlayer p) {
        Secret s = with(v, p);
        if (s != null && !s.exposed) {
            s.exposed = true;
            s.spoken = true;
            dirty = true;
            v.getVillagerBrain().modifyMoodValue(-5);
            Loyalty.caught(v);
        }
    }

    /** A date counts as a meeting, and enough of them means it can be spoken of. */
    static void dated(VillagerEntityMCA v, ServerPlayer p) {
        Secret s = with(v, p);
        if (s != null) {
            s.meetDays++;
            dirty = true;
        }
    }

    /** It chose its marriage: the secret with a player is over. Who it was with, or null. */
    static String endForLoyalty(VillagerEntityMCA v) {
        Secret s = SECRETS.get(v.getUUID().toString());
        if (s == null || !s.partnerPlayer) {
            return null;
        }
        SECRETS.remove(v.getUUID().toString());
        dirty = true;
        return s.partnerName;
    }

    /** Seeing any player in secret? Village weddings leave them alone. */
    public static boolean seeingPlayer(VillagerEntityMCA v) {
        Secret s = SECRETS.get(v.getUUID().toString());
        return enabled() && s != null && s.partnerPlayer;
    }

    /** Seeing this player in secret? */
    public static boolean together(VillagerEntityMCA v, ServerPlayer p) {
        return enabled() && with(v, p) != null;
    }

    private static Secret with(VillagerEntityMCA v, ServerPlayer p) {
        Secret s = SECRETS.get(v.getUUID().toString());
        return s != null && s.partnerPlayer && s.partner.equals(p.getUUID().toString()) ? s : null;
    }

    private static boolean shy(String p) {
        return p.equals("introverted") || p.equals("anxious") || p.equals("sensitive");
    }

    /** Hearts before this villager would start something secret: shy people take longer to open up. */
    private static int heartsToStart(VillagerEntityMCA v, ServerPlayer p) {
        String personality = Relations.personality(v);
        int need = Config.get(Config.POLICY_SECRET_HEARTS::get, 40);
        need += shy(personality) ? 10 : personality.equals("flirty") ? -10 : personality.equals("crabby") ? 10 : 0;
        if (!Crushes.free(v)) {
            need += 10;
        }
        if (Crushes.onPlayer(v, p)) {
            need -= 10;
        }
        return Math.max(10, need);
    }

    private static String mayBeTogether(VillagerEntityMCA v, ServerPlayer p) {
        if (!enabled()) {
            return "refused: romance is off on this server";
        }
        if (!Crushes.adult(v)) {
            return "refused: you are a child and this is never appropriate";
        }
        if (Relations.family(v, p) != null && !v.getRelationships().isMarriedTo(p.getUUID())
                || v.getRelationships().getFamilyEntry().isRelative(p.getUUID())) {
            return "refused: they are family";
        }
        try {
            if (!v.canBeAttractedTo(PlayerSaveData.get(p))) {
                return "refused: you are not attracted to them that way";
            }
        } catch (Throwable t) {
            return "refused: not possible";
        }
        return null;
    }

    /** The secret_romance tool (server thread). */
    public static String act(VillagerEntityMCA v, ServerPlayer p, String action) {
        String no = mayBeTogether(v, p);
        if (no != null) {
            return no;
        }
        no = Policy.check(Policy.Order.SMALL, v, p);
        if (no != null) {
            return "refused: " + no;
        }
        return switch (action == null ? "" : action.trim().toLowerCase(java.util.Locale.ROOT)) {
            case "start" -> start(v, p);
            case "end" -> end(v, p);
            case "make_official" -> official(v, p);
            case "leave_spouse" -> leaveSpouse(v, p);
            case "child" -> child(v, p);
            case "say_it" -> sayIt(v, p);
            default -> "refused: action must be start, say_it, end, make_official, leave_spouse or child";
        };
    }

    private static String start(VillagerEntityMCA v, ServerPlayer p) {
        if (v.getRelationships().isMarriedTo(p.getUUID()) || v.getRelationships().isEngagedWith(p.getUUID())) {
            return "refused: you are already openly together";
        }
        String key = v.getUUID().toString();
        Secret old = SECRETS.get(key);
        if (old != null) {
            return old.partner.equals(p.getUUID().toString()) ? "you are already seeing each other in secret" : "refused: you are already seeing someone else in secret";
        }
        if (!Loyalty.allows(v, p, "secret")) {
            return "refused: you are faithful to your spouse and will not do this";
        }
        int have = Relations.hearts(v, p), need = heartsToStart(v, p);
        if (have < need) {
            return "refused: you are not close enough to them for that yet (" + have + " hearts, need " + need + ")";
        }
        Secret s = new Secret();
        s.villager = key;
        s.partner = p.getUUID().toString();
        s.partnerName = p.getScoreboardName();
        s.partnerPlayer = true;
        s.spoken = true; // agreed in so many words
        s.since = v.level().getGameTime();
        SECRETS.put(key, s);
        dirty = true;
        McaAiExpansion.LOG.info("[secret] {} and {} are seeing each other in secret", v.getName().getString(), p.getScoreboardName());
        return "you are now seeing each other in secret; keep it from everyone else";
    }

    private static String end(VillagerEntityMCA v, ServerPlayer p) {
        if (with(v, p) == null) {
            return "there is nothing secret between you to end";
        }
        boolean timid = shy(Relations.personality(v));
        if (timid) {
            long now = v.level().getGameTime();
            Long asked = END_ASKED.get(v.getUUID());
            if (asked == null || now - asked > DAY) {
                END_ASKED.put(v.getUUID(), now);
                return "not done yet: this hurts you and you do not want to let go. Plead with them or ask why; only if they insist call this again";
            }
            END_ASKED.remove(v.getUUID());
        }
        SECRETS.remove(v.getUUID().toString());
        dirty = true;
        v.getVillagerBrain().modifyMoodValue(timid ? -6 : -3);
        McaAiExpansion.LOG.info("[secret] {} and {} ended their secret relationship", v.getName().getString(), p.getScoreboardName());
        return "it is over between you; it stings";
    }

    private static String official(VillagerEntityMCA v, ServerPlayer p) {
        if (with(v, p) == null) {
            return "refused: you are not seeing each other in secret";
        }
        if (shy(Relations.personality(v))) {
            int need = heartsToStart(v, p) + SHY_OFFICIAL_HEARTS, have = Relations.hearts(v, p);
            if (have < need) {
                return "refused: the thought of everyone knowing frightens you; you would rather keep this private for now (" + have + " hearts, need " + need + ")";
            }
        }
        var mine = v.getRelationships();
        if (mine.isMarried() || mine.isEngaged() || mine.isPromised()) {
            return "refused: you are still promised to " + mine.getPartnerName().map(c -> c.getString()).orElse("someone else") + "; that has to end first";
        }
        PlayerSaveData theirs = PlayerSaveData.get(p);
        if (theirs.isMarried() || theirs.isEngaged() || theirs.isPromised()) {
            return "refused: " + p.getScoreboardName() + " is still with someone else; they have to end that first";
        }
        mine.promise(p);
        theirs.promise(v);
        SECRETS.remove(v.getUUID().toString());
        dirty = true;
        McaAiExpansion.LOG.info("[secret] {} and {} are now openly together", v.getName().getString(), p.getScoreboardName());
        return "you are openly together now, promised to each other; they can propose with a ring whenever they like";
    }

    private static String leaveSpouse(VillagerEntityMCA v, ServerPlayer p) {
        Secret s = with(v, p);
        if (s == null) {
            return "refused: you are not seeing them in secret";
        }
        var mine = v.getRelationships();
        if (!mine.isMarried() && !mine.isEngaged()) {
            return "you are not married or engaged to anyone";
        }
        if (mine.getRelationshipState() == RelationshipState.MARRIED_TO_PLAYER) {
            return "refused: your spouse is a player; that marriage only ends through the village's own divorce";
        }
        if (!Loyalty.allows(v, p, "leave")) {
            return "refused: for all of this, you are not ready to leave your spouse";
        }
        int have = Relations.hearts(v, p), need = Config.get(Config.POLICY_LEAVE_SPOUSE_HEARTS::get, 90);
        if (have < need) {
            return "refused: you are not ready to throw away your marriage for them (" + have + " hearts, need " + need + ")";
        }
        Optional<UUID> spouse = mine.getPartnerUUID();
        mine.endRelationShip(RelationshipState.SINGLE);
        spouse.map(id -> ((ServerLevel) v.level()).getEntity(id)).ifPresent(e -> {
            if (e instanceof VillagerEntityMCA o) {
                o.getVillagerBrain().modifyMoodValue(-15);
                o.getVillagerBrain().rewardHearts(p, -15);
            }
        });
        v.getVillagerBrain().modifyMoodValue(-3);
        s.exposed = true;
        s.spoken = true;
        dirty = true;
        McaAiExpansion.LOG.info("[secret] {} left their spouse for {}", v.getName().getString(), p.getScoreboardName());
        return "you left your spouse; the whole village will talk. You are free to make it official now";
    }

    private static String child(VillagerEntityMCA v, ServerPlayer p) {
        Secret s = with(v, p);
        if (s == null) {
            return "refused: you are not together in secret";
        }
        if (!Loyalty.allows(v, p, "child")) {
            return "refused: a child with someone other than your spouse is a line you will not cross";
        }
        int have = Relations.hearts(v, p), need = Config.get(Config.POLICY_SECRET_CHILD_HEARTS::get, 80);
        if (have < need) {
            return "refused: you are not nearly close enough for that (" + have + " hearts, need " + need + ")";
        }
        if (v.getTraits().hasTrait(Traits.INFERTILE)) {
            return "refused: you cannot have children";
        }
        Pregnancy pregnancy = v.getRelationships().getPregnancy();
        long now = v.level().getGameTime();
        if (pregnancy.isPregnant() || s.lastChild != 0 && now - s.lastChild < 7 * DAY) {
            return "refused: it is too soon";
        }
        int free = 0;
        for (ItemStack here : p.getInventory().items) {
            free += here.isEmpty() ? 1 : 0;
        }
        if (free < 2) {
            return "refused: " + p.getScoreboardName() + " needs two free inventory slots to carry the baby";
        }
        if (!com.mcaaiexpansion.McaCompat.procreate(pregnancy, p)) {
            return "refused: it can't happen right now";
        }
        s.children++;
        s.lastChild = now;
        s.spoken = true;
        dirty = true;
        McaAiExpansion.LOG.info("[secret] {} and {} had a child in secret", v.getName().getString(), p.getScoreboardName());
        return "you have a baby together, now in " + p.getScoreboardName() + "'s arms. Let the moment fade to black first in a short asterisk line (\"*takes your hand and leads you inside*\", time passing), describing nothing more, then a few tender words about your baby";
    }

    // ---- unspoken at first ----

    /** How many days they must have met before this villager would be the first to say it; shy people never are. */
    private static boolean mayName(VillagerEntityMCA v, Secret s) {
        int days = switch (Relations.personality(v)) {
            case "flirty" -> 1;
            case "extroverted", "playful" -> 2;
            case "upbeat", "friendly" -> 3;
            case "relaxed", "odd", "greedy", "peaceful" -> 4;
            default -> Integer.MAX_VALUE;
        };
        return !s.spoken && s.meetDays >= days;
    }

    private static String sayIt(VillagerEntityMCA v, ServerPlayer p) {
        Secret s = with(v, p);
        if (s == null) {
            return "refused: there is nothing between you yet";
        }
        if (s.spoken) {
            return "it has already been said between you";
        }
        if (!mayName(v, s)) {
            return "refused: you cannot bring yourself to say it out loud yet; keep it between the lines";
        }
        s.spoken = true;
        dirty = true;
        McaAiExpansion.LOG.info("[secret] {} was the first to say it out loud to {}", v.getName().getString(), p.getScoreboardName());
        return "you have said it: this is a secret between you now, and you can speak of it when you are alone";
    }

    /**
     * The villager just warmed to the player's flirting (from its own reply). Enough of that, on more than one day, and
     * something has begun without anyone saying so. Flirty villagers need less of it, shy ones more.
     */
    public static void warmed(VillagerEntityMCA v, ServerPlayer p, String kind) {
        if (!enabled() || !kind.equals("flirt") || !Crushes.adult(v)) {
            return;
        }
        String key = v.getUUID().toString();
        if (SECRETS.containsKey(key) || v.getRelationships().isMarriedTo(p.getUUID()) || v.getRelationships().isEngagedWith(p.getUUID())
                || v.getRelationships().isPromisedTo(p.getUUID())) {
            return;
        }
        Spark spark = SPARKS.computeIfAbsent(key + "/" + p.getUUID(), k -> new Spark());
        long day = v.level().getDayTime() / DAY;
        spark.moments++;
        if (spark.lastDay != day) {
            spark.lastDay = day;
            spark.days++;
        }
        dirty = true;
        String personality = Relations.personality(v);
        boolean flirty = personality.equals("flirty");
        boolean timid = shy(personality);
        int moments = flirty ? 2 : timid ? 4 : 3, days = flirty ? 1 : timid ? 3 : 2;
        if (spark.moments < moments || spark.days < days || Relations.hearts(v, p) < heartsToStart(v, p)
                || mayBeTogether(v, p) != null || Policy.check(Policy.Order.SMALL, v, p) != null || !Loyalty.allows(v, p, "secret")) {
            return;
        }
        Secret s = new Secret();
        s.villager = key;
        s.partner = p.getUUID().toString();
        s.partnerName = p.getScoreboardName();
        s.partnerPlayer = true;
        s.since = v.level().getGameTime();
        s.meetDays = 1;
        s.lastMeetDay = day;
        SECRETS.put(key, s);
        SPARKS.remove(key + "/" + p.getUUID());
        McaAiExpansion.LOG.info("[secret] something unspoken has begun between {} and {}", v.getName().getString(), p.getScoreboardName());
    }

    // ---- what the villager knows ----

    /** For the villager's own prompt, or "". */
    public static String describe(VillagerEntityMCA v, ServerPlayer p) {
        if (!enabled() || !Crushes.adult(v)) {
            return "";
        }
        Secret mine = SECRETS.get(v.getUUID().toString());
        if (mine != null && mine.partnerPlayer && mine.partner.equals(p.getUUID().toString())) {
            if (!mine.spoken && !mine.exposed) {
                boolean first = mayName(v, mine);
                return "Something unspoken is growing between you and " + p.getScoreboardName() + ". Neither of you has named it, so do NOT call it a relationship, a secret, an affair "
                        + "or seeing each other, and do not ask what it is. Let it show only between the lines: a warmer voice, a private joke, remembering small things about them, an excuse "
                        + "for them to come back, a pause when your " + (v.getRelationships().isMarried() ? "spouse" : "love life") + " comes up. If they name it plainly, you can answer honestly. "
                        + (first ? "You are bold enough to be the first to say it, if the moment is right: then say it in your own words and use secret_romance say_it."
                        : "You could not bring yourself to be the first to say it.") + " Keep it tasteful, never explicit.";
            }
            return "You and " + p.getScoreboardName() + " are in a secret relationship" + (v.getRelationships().isMarried() ? ", behind your spouse's back" : "")
                    + (mine.children > 0 ? ", with a secret child" : "") + (mine.exposed ? ". It has come out and the village is talking" : ". Nobody is meant to know")
                    + ". Be tender and keep it tasteful, never explicit. secret_romance can end it, make it official, leave your spouse, or have a child if you both want that.";
        }
        if (mine != null) {
            boolean spouse = v.getRelationships().isMarriedTo(p.getUUID());
            return "You are secretly seeing " + mine.partnerName + (spouse ? ", behind the back of " + p.getScoreboardName() + ", your spouse, who you are talking to now. "
                    + "Be evasive and a little too nice; if they press you, you might slip or confess, as your personality would."
                    : ". Keep it hidden from " + p.getScoreboardName() + ".");
        }
        String me = v.getUUID().toString();
        for (Secret s : SECRETS.values()) {
            if (!s.partnerPlayer && s.partner.equals(me)
                    && ((ServerLevel) v.level()).getEntity(UUID.fromString(s.villager)) instanceof VillagerEntityMCA lover) {
                boolean theirSpouse = lover.getRelationships().isMarriedTo(p.getUUID());
                return "You are secretly seeing " + lover.getName().getString() + ", who is married to a player" + (theirSpouse
                        ? ": " + p.getScoreboardName() + ", the very person in front of you. Act natural, and be nervous or defiant if they seem to suspect, as your personality would."
                        : ". Keep it hidden from " + p.getScoreboardName() + ".");
            }
        }
        Secret wronged = spouseSecret(v, p);
        if (wronged != null && knows(v, wronged, p)) {
            return "You have found out that your spouse is secretly seeing " + p.getScoreboardName() + ", the person in front of you. You feel betrayed: be cold, jealous or "
                    + "confront them, as your personality would.";
        }
        Entity spouse = partner(v);
        if (spouse instanceof VillagerEntityMCA o && Crushes.onPlayer(o, p)
                && Crushes.heard(v, o, p, 20 + Relations.hearts(o, p) / 2) >= 2) {
            return "You suspect your spouse " + o.getName().getString() + " has feelings for " + p.getScoreboardName() + ". You are wary and a bit jealous of them.";
        }
        return "";
    }

    private static Entity partner(VillagerEntityMCA v) {
        try {
            return v.getRelationships().getPartnerUUID().map(id -> ((ServerLevel) v.level()).getEntity(id)).orElse(null);
        } catch (Throwable t) {
            return null;
        }
    }

    private static Secret spouseSecret(VillagerEntityMCA v, ServerPlayer p) {
        Optional<UUID> id = v.getRelationships().getPartnerUUID();
        if (id.isEmpty()) {
            return null;
        }
        Secret s = SECRETS.get(id.get().toString());
        return s != null && s.partnerPlayer && s.partner.equals(p.getUUID().toString()) ? s : null;
    }

    /** Shy people are careful: about half of those around them never notice. Fixed per pair, so it does not flicker. */
    private static boolean hidesWell(VillagerEntityMCA observer, VillagerEntityMCA v) {
        if (!shy(Relations.personality(v))) {
            return false;
        }
        long h = (observer.getUUID().getMostSignificantBits() * 31 + v.getUUID().getLeastSignificantBits()) * 0x9E3779B97F4A7C15L;
        return Math.floorMod(h ^ (h >>> 29), 100) < 50;
    }

    private static boolean knows(VillagerEntityMCA spouse, Secret s, ServerPlayer p) {
        if (s.exposed) {
            return true;
        }
        if (!s.spoken) {
            return false; // nothing has been said yet, so there is nothing to find out
        }
        Entity e = ((ServerLevel) spouse.level()).getEntity(UUID.fromString(s.villager));
        return e instanceof VillagerEntityMCA o && !hidesWell(spouse, o) && Crushes.heard(spouse, o, p, shy(Relations.personality(o)) ? 30 : 60) >= 2;
    }

    /** The speaker just talked to this villager: a spouse who knows turns cold, once per in-game day (server thread). */
    public static void talked(VillagerEntityMCA v, ServerPlayer p, String msg) {
        if (!enabled() || !Crushes.adult(v)) {
            return;
        }
        Secret ours = with(v, p);
        if (ours != null) {
            long today = v.level().getDayTime() / DAY;
            if (ours.lastMeetDay != today) {
                ours.lastMeetDay = today;
                ours.meetDays++;
                dirty = true;
            }
            if (!ours.spoken && (ours.meetDays >= (shy(Relations.personality(v)) ? OPEN_AFTER_DAYS_SHY : OPEN_AFTER_DAYS) || NAMED.matcher(" " + ChatRouting.norm(msg) + " ").matches())) {
                ours.spoken = true; // they said it, or it has gone on long enough that you both know
                dirty = true;
            }
        }
        Secret s = spouseSecret(v, p);
        long now = v.level().getGameTime();
        if (s != null && knows(v, s, p)) {
            if (!s.exposed) {
                s.exposed = true; // once the spouse knows, it does not stay quiet
                s.spoken = true;
                dirty = true;
                if (((ServerLevel) v.level()).getEntity(UUID.fromString(s.villager)) instanceof VillagerEntityMCA o) {
                    o.getVillagerBrain().modifyMoodValue(-5);
                    Loyalty.caught(o);
                }
                McaAiExpansion.LOG.info("[secret] {} found out about {} and {}: a village scandal", v.getName().getString(), s.partnerName, s.villager);
            }
            if (now - s.lastJealous >= DAY) {
                s.lastJealous = now;
                dirty = true;
                v.getVillagerBrain().rewardHearts(p, -3);
            }
        }
    }

    /** When the talk is about love or gossip: secrets this villager has picked up, or "". */
    public static String hearsay(VillagerEntityMCA teller, ServerPlayer speaker) {
        if (!enabled() || !(teller.level() instanceof ServerLevel level) || !Crushes.adult(teller)) {
            return "";
        }
        Optional<Village> home = Relations.home(teller);
        if (home.isEmpty()) {
            return "";
        }
        Set<UUID> residents = new HashSet<>();
        home.get().getResidentsUUIDs().forEach(residents::add);
        List<String> out = new ArrayList<>();
        for (Secret s : SECRETS.values()) {
            UUID id = UUID.fromString(s.villager);
            if (out.size() >= MAX_HEARSAY || !residents.contains(id) || id.equals(teller.getUUID()) || s.partner.equals(teller.getUUID().toString())) {
                continue;
            }
            if (!(level.getEntity(id) instanceof VillagerEntityMCA o)) {
                continue;
            }
            String who = o.getName().getString();
            String with = s.partner.equals(speaker.getUUID().toString()) ? "you-know-who (the person you are talking to)" : s.partnerName;
            boolean aboutSpeakerSpouse = o.getRelationships().isMarriedTo(speaker.getUUID());
            if (s.exposed) {
                out.add("it is a village scandal that " + who + " has been seeing " + with + " in secret");
            } else {
                Entity partner = s.partnerPlayer ? level.getServer().getPlayerList().getPlayer(UUID.fromString(s.partner)) : level.getEntity(UUID.fromString(s.partner));
                int tier = hidesWell(teller, o) ? 0 : Crushes.heard(teller, o, partner, shy(Relations.personality(o)) ? 20 : 40);
                if (s.partnerPlayer && !s.spoken) {
                    if (tier >= 2) {
                        out.add(who + " and " + with + " seem awfully friendly lately, though you could not say why");
                    }
                } else if (tier >= 3) {
                    out.add(who + " is secretly seeing " + with + (aboutSpeakerSpouse ? " (and " + who + " is the spouse of the person you are talking to, so think hard before saying so)" : ""));
                } else if (tier == 2) {
                    out.add(who + " has been slipping away to meet someone, maybe " + with);
                }
            }
        }
        return out.isEmpty() ? "" : "Secrets you have picked up: " + String.join("; ", out) + ". Share them only as your personality would, as hearsay.";
    }

    // ---- on the walk timer ----

    /** A walk is due anyway: does the villager go to be near someone it is secretly drawn to? Or null. */
    public static Linger linger(VillagerEntityMCA v, ServerLevel level) {
        if (!enabled() || !Crushes.adult(v)) {
            return null;
        }
        Secret s = SECRETS.get(v.getUUID().toString());
        if (s != null) {
            Entity who = s.partnerPlayer ? level.getServer().getPlayerList().getPlayer(UUID.fromString(s.partner)) : level.getEntity(UUID.fromString(s.partner));
            return who != null && who.level() == level && who.isAlive() && v.distanceToSqr(who) < 48 * 48 && v.getRandom().nextBoolean() ? new Linger(who, 3) : null;
        }
        if (!(level.getNearestPlayer(v, 48) instanceof ServerPlayer p) || !Crushes.onPlayer(v, p)) {
            return null;
        }
        int chance = Crushes.free(v) ? 25 : 12;
        return v.getRandom().nextInt(100) < chance ? new Linger(p, Crushes.driftGap(v)) : null;
    }

    /** Once per in-game day for a villager married to a player: an affair may begin, end, or bring a child. */
    public static void daily(VillagerEntityMCA v, ServerLevel level) {
        if (!enabled() || !Config.get(Config.POLICY_SPOUSE_AFFAIRS::get, true) || !Crushes.adult(v)
                || v.getRelationships().getRelationshipState() != RelationshipState.MARRIED_TO_PLAYER) {
            return;
        }
        long day = level.getDayTime() / DAY;
        Long last = CHECKED.put(v.getUUID(), day);
        if (last != null && last == day) {
            return;
        }
        Optional<UUID> spouse = v.getRelationships().getPartnerUUID();
        if (spouse.isEmpty()) {
            return;
        }
        Memories m = v.getVillagerBrain().getMemories().get(spouse.get());
        int hearts = m == null ? 0 : m.getHearts();
        String key = v.getUUID().toString();
        Secret s = SECRETS.get(key);
        if (s != null) {
            if (!s.partnerPlayer) {
                if (hearts >= (shy(Relations.personality(v)) ? 85 : 75) || Loyalty.score(v) >= 80) {
                    SECRETS.remove(key); // they came back to their spouse
                    dirty = true;
                    McaAiExpansion.LOG.info("[secret] {} ended their affair with {}", v.getName().getString(), s.partnerName);
                } else {
                    affairChild(v, s, spouse.get(), level);
                }
            }
            return;
        }
        int chance = hearts >= 60 ? 0 : hearts >= 30 ? 2 : hearts >= 0 ? 6 : 15;
        String personality = Relations.personality(v);
        chance = personality.equals("flirty") ? chance * 2 : shy(personality) ? chance * 3 / 4 : chance;
        chance = Loyalty.affairChance(v, chance);
        if (chance <= 0 || v.getRandom().nextInt(100) >= chance) {
            return;
        }
        VillagerEntityMCA lover = pickLover(v, level, spouse.get());
        if (lover == null) {
            return;
        }
        s = new Secret();
        s.villager = key;
        s.partner = lover.getUUID().toString();
        s.partnerName = lover.getName().getString();
        s.since = level.getGameTime();
        SECRETS.put(key, s);
        dirty = true;
        McaAiExpansion.LOG.info("[secret] {} began an affair with {} ({} hearts with their spouse)", v.getName().getString(), s.partnerName, hearts);
    }

    private static VillagerEntityMCA pickLover(VillagerEntityMCA v, ServerLevel level, UUID spouse) {
        Crushes.Crush c = Crushes.resolve(v);
        if (c != null && level.getEntity(UUID.fromString(c.target)) instanceof VillagerEntityMCA o && fits(v, o, spouse)) {
            return o;
        }
        Optional<Village> home = Relations.home(v);
        if (home.isEmpty()) {
            return null;
        }
        VillagerEntityMCA best = null;
        double bestScore = 10; // at least an average match
        for (VillagerEntityMCA o : home.get().getResidents(level)) {
            if (fits(v, o, spouse)) {
                double score = Crushes.compatibility(v, o) + v.getRandom().nextDouble() * 8;
                if (score > bestScore) {
                    best = o;
                    bestScore = score;
                }
            }
        }
        return best;
    }

    private static boolean fits(VillagerEntityMCA v, VillagerEntityMCA o, UUID spouse) {
        return o != v && o.isAlive() && Crushes.adult(o) && !o.getUUID().equals(spouse) && v.canBeAttractedTo(o) && o.canBeAttractedTo(v)
                && !v.getRelationships().getFamilyEntry().isRelative(o.getUUID()) && !SECRETS.containsKey(o.getUUID().toString());
    }

    /** Rare, and only after a week: the child officially counts as the player's if the wife is its mother. */
    private static void affairChild(VillagerEntityMCA v, Secret s, UUID spouse, ServerLevel level) {
        long now = level.getGameTime();
        if (now - s.since < 7 * DAY || s.lastChild != 0 && now - s.lastChild < 14 * DAY || v.getRandom().nextInt(100) >= 3
                || !(level.getEntity(UUID.fromString(s.partner)) instanceof VillagerEntityMCA lover) || !lover.isAlive()) {
            return;
        }
        boolean wifeIsMother = v.getGenetics().getGender() == Gender.FEMALE;
        VillagerEntityMCA mother = wifeIsMother ? v : lover, father = wifeIsMother ? lover : v;
        if (mother.getGenetics().getGender() != Gender.FEMALE || father.getGenetics().getGender() != Gender.MALE
                || mother.getTraits().hasTrait(Traits.INFERTILE) || father.getTraits().hasTrait(Traits.INFERTILE)
                || mother.getRelationships().getPregnancy().isPregnant()) {
            return;
        }
        VillagerEntityMCA child = mother.getRelationships().getPregnancy().createChild(v.getRandom().nextBoolean() ? Gender.MALE : Gender.FEMALE, father);
        child.setPos(mother.getX(), mother.getY(), mother.getZ());
        WorldUtils.spawnEntity(level, child, MobSpawnType.BREEDING);
        if (wifeIsMother) {
            FamilyTree tree = FamilyTree.get(level);
            Optional<FamilyTreeNode> official = tree.getOrEmpty(spouse);
            if (official.isPresent()) {
                child.getRelationships().getFamilyEntry().replaceParents(mother.getRelationships().getFamilyEntry(), official);
            }
        }
        s.children++;
        s.lastChild = now;
        dirty = true;
        McaAiExpansion.LOG.info("[secret] {} and {} had a child from their affair", v.getName().getString(), s.partnerName);
    }

    // ---- saving ----

    private static final class Saved {
        Map<String, Secret> secrets = new HashMap<>();
        Map<String, Spark> sparks = new HashMap<>();
    }

    public static synchronized void load(MinecraftServer server) {
        if (file != null) {
            return;
        }
        file = server.getWorldPath(LevelResource.ROOT).resolve("data").resolve("mca_ai_expansion_secrets.json");
        if (!Files.exists(file)) {
            return;
        }
        try {
            Saved data = new Gson().fromJson(Files.readString(file, StandardCharsets.UTF_8), Saved.class);
            if (data != null) {
                if (data.secrets != null) {
                    SECRETS.putAll(data.secrets);
                }
                if (data.sparks != null) {
                    SPARKS.putAll(data.sparks);
                }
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
            Saved data = new Saved();
            data.secrets.putAll(SECRETS);
            data.sparks.putAll(SPARKS);
            com.mcaaiexpansion.Persist.write(file, new Gson().toJson(data));
        } catch (Exception ex) {
            McaAiExpansion.LOG.warn("Could not save secrets", ex);
        }
    }

    public static Set<UUID> ids() {
        Set<UUID> out = new HashSet<>();
        for (Secret s : SECRETS.values()) {
            out.add(UUID.fromString(s.villager));
            if (!s.partnerPlayer) {
                out.add(UUID.fromString(s.partner));
            }
        }
        return out;
    }

    /** A villager died: what it was part of is over. */
    public static void forgetVillager(UUID id) {
        String s = id.toString();
        CHECKED.remove(id);
        END_ASKED.remove(id);
        if (SECRETS.remove(s) != null) {
            dirty = true;
        }
        if (SECRETS.values().removeIf(x -> !x.partnerPlayer && x.partner.equals(s))) {
            dirty = true;
        }
        if (SPARKS.keySet().removeIf(k -> k.startsWith(s + "/"))) {
            dirty = true;
        }
    }

    public static synchronized void reset() {
        SECRETS.clear();
        SPARKS.clear();
        CHECKED.clear();
        END_ASKED.clear();
        file = null;
        dirty = false;
    }

    private Secrets() {
    }
}
