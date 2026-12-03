package com.mcaaiexpansion.ai;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import com.mcaaiexpansion.Config;
import com.mcaaiexpansion.McaAiExpansion;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.relationship.AgeState;
import net.conczin.mca.server.world.data.PlayerSaveData;
import net.conczin.mca.server.world.data.Village;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.storage.LevelResource;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Crushes (only with policy.romance on). Static: nothing ticks and no AI is asked. A villager's crush is worked out from
 * its data only when it matters (it is talking, or MCA's wedding check runs) and remembered for an in-game day:
 * - about half of villagers are the type (fixed per villager, from its id);
 * - most singles' crush (60%) is the best sensible match among the adults of their village: same job, an introvert with an
 *   extrovert (two of a kind less so), other personality pairs; never a relative, only someone MCA says they can be
 *   attracted to, and only if the match is clearly better than average. The rest (policy.crushWildChance, fixed per
 *   villager) fall for someone at random, whoever is not a truly bad match, so hearts cross and triangles form. Someone married or engaged can be the one
 *   (drama), a little less often, and the villager knows it is complicated. A few married villagers have a wandering
 *   eye (about 1 in 8, fixed): they can have a crush too, on a clearly better match or (half as often) a player. Compatibility is mutual, so best matches are
 *   often mutual crushes;
 * - a crush on a player is fixed per villager and player, among villagers MCA says can be attracted to them: about
 *   1 in 10 at 10 hearts, 3 in 10 at 50, 5 in 10 at 100 (a villager who crossed the line stays over it).
 * Once it has one, it stays until something real ends it (the villager marries, the one they like dies or moves away). Villagers admit their own crush to people they
 * trust enough (by personality), and asked about love or gossip they tell what they have heard (see heard). Village
 * weddings only happen between mutual crushes, and a crush first runs its course: 4 to 24 days by the pair (see courtDays).
 * Saved in world/data/mca_ai_expansion_crushes.json.
 */
public final class Crushes {
    public static final class Crush {
        public String target = ""; // villager UUID, "" = none
        public String name = "";
        public int strength;       // from the match: 1..100
        public long computed;      // game time it was worked out
        public long since;         // game time this crush began (weddings wait a while)
        public boolean returned;   // grew from someone's crush on them, so even a villager not "the type" keeps it
    }

    private static final long FRESH = 24000;   // re-check once an in-game day at most
    private static final double WANDERING = 22; // a married villager needs a clearly better match (an average one is about 10)
    private static final double WILD_FLOOR = 3; // "within reason": a random crush is never on someone this bad a match

    private static final Map<String, Crush> CACHE = new ConcurrentHashMap<>();
    private static final Map<UUID, Long> RETURN_CHECKED = new ConcurrentHashMap<>();
    private static Path file;
    private static volatile boolean dirty;

    public static boolean enabled() {
        return Config.get(Config.POLICY_ROMANCE::get, false) && Config.get(Config.POLICY_CRUSHES::get, true);
    }

    /** Unmarried, unpromised adult. */
    static boolean free(VillagerEntityMCA v) {
        try {
            return v.getAgeState() == AgeState.ADULT && !v.getRelationships().isMarried() && !v.getRelationships().isEngaged()
                    && !v.getRelationships().isPromised();
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * A married or engaged villager with a wandering eye: about 1 in 8 of them (the crushing type, and one more bit of
     * its id), fixed per villager. Only these taken villagers ever get crushes.
     */
    static boolean wanderingEye(VillagerEntityMCA v) {
        long h = v.getUUID().getMostSignificantBits() ^ v.getUUID().getLeastSignificantBits();
        return theCrushingType(v) && ((h >>> 19) & 3L) == 0;
    }

    /** Can have a crush at all: a single adult of the crushing type, or a taken one with a wandering eye. */
    static boolean canHaveCrush(VillagerEntityMCA v) {
        return adult(v) && theCrushingType(v) && (free(v) || wanderingEye(v));
    }

    static boolean adult(VillagerEntityMCA v) {
        try {
            return v.getAgeState() == AgeState.ADULT;
        } catch (Throwable t) {
            return false;
        }
    }

    /** " You are married to Anna yourself..." for a villager with a wandering eye, or "". */
    private static String selfTaken(VillagerEntityMCA v) {
        try {
            var r = v.getRelationships();
            if (!(r.isMarried() || r.isEngaged())) {
                return "";
            }
            String who = r.getPartnerName().map(net.minecraft.network.chat.Component::getString).orElse("your partner");
            return " You are " + (r.isMarried() ? "married" : "engaged") + " to " + who + " yourself, so this is a feeling you should not have: "
                    + "guilt, temptation or denial, your personality decides.";
        } catch (Throwable e) {
            return "";
        }
    }

    /** "; they are married to Anna" when the one they like is taken, for the prompt. */
    private static String taken(Entity t) {
        try {
            net.conczin.mca.entity.ai.relationship.EntityRelationship r = t instanceof VillagerEntityMCA o ? o.getRelationships()
                    : t instanceof ServerPlayer p ? PlayerSaveData.get(p) : null;
            if (r == null || !(r.isMarried() || r.isEngaged())) {
                return "";
            }
            String who = r.getPartnerName().map(net.minecraft.network.chat.Component::getString).orElse("someone else");
            return " They are " + (r.isMarried() ? "married" : "engaged") + " to " + who
                    + ", which makes it complicated: you know you should not, and how you handle that (hiding it, pining, jealousy, hope) is up to you.";
        } catch (Throwable e) {
            return "";
        }
    }

    /** Only about half of villagers ever get crushes; fixed per villager (from its id), so it never changes. Flirty villagers always do. */
    static boolean theCrushingType(VillagerEntityMCA v) {
        if (flirty(v)) {
            return true;
        }
        long h = v.getUUID().getMostSignificantBits() ^ v.getUUID().getLeastSignificantBits();
        return ((h >>> 7) & 1L) == 0;
    }

    static boolean flirty(VillagerEntityMCA v) {
        return "flirty".equals(Relations.personality(v));
    }

    /** This villager's crush on someone in its village, worked out if needed (server thread), or null. */
    static Crush resolve(VillagerEntityMCA v) {
        if (!enabled() || !(v.level() instanceof ServerLevel level)) {
            return null;
        }
        String key = v.getUUID().toString();
        long now = level.getGameTime();
        Crush c = CACHE.get(key);
        if (c != null && now - c.computed < FRESH && valid(v, level, c)) {
            if (!c.target.isEmpty() && c.since == 0) {
                c.since = now;
                dirty = true;
            }
            return c.target.isEmpty() ? null : c;
        }
        if (c != null && !c.target.isEmpty() && c.computed != 0 && valid(v, level, c) && stillHere(v, c)) {
            c.computed = now; // a crush stays until something real ends it: a job or a newcomer does not move it
            if (c.since == 0) {
                c.since = now;
                dirty = true;
            }
            return c;
        }
        Crush fresh = compute(v, level);
        fresh.computed = now;
        fresh.since = c != null && c.since != 0 && c.target.equals(fresh.target) ? c.since : now;
        if (c == null || !c.target.equals(fresh.target)) {
            dirty = true;
            if (!fresh.target.isEmpty()) {
                McaAiExpansion.LOG.info("[crush] {} has a crush on {} (match {})", v.getName().getString(), fresh.name, fresh.strength);
            } else if (c != null && !c.target.isEmpty()) {
                McaAiExpansion.LOG.info("[crush] {} no longer has a crush on {}", v.getName().getString(), c.name);
            }
        }
        CACHE.put(key, fresh);
        return fresh.target.isEmpty() ? null : fresh;
    }

    /** Still true? Both free (when the other is loaded to check). */
    private static boolean valid(VillagerEntityMCA v, ServerLevel level, Crush c) {
        if (c.target.isEmpty()) {
            return !(flirty(v) && free(v)); // a single flirty villager always looks for someone
        }
        if (c.returned ? !free(v) : !canHaveCrush(v)) {
            return false;
        }
        try {
            if (v.getRelationships().getPartnerUUID().filter(p -> p.toString().equals(c.target)).isPresent()) {
                return false; // they married the one they liked: not "a crush" any more
            }
        } catch (Throwable ignored) {
        }
        Entity t = level.getEntity(UUID.fromString(c.target));
        return !(t instanceof VillagerEntityMCA o) || o.isAlive();
    }

    /** The one they like still lives in their village, and is alive (known even when not loaded). */
    private static boolean stillHere(VillagerEntityMCA v, Crush c) {
        try {
            UUID target = UUID.fromString(c.target);
            Optional<Village> home = Relations.home(v);
            if (home.isEmpty() || home.get().getResidentsUUIDs().noneMatch(target::equals)) {
                return false;
            }
            return net.conczin.mca.server.world.data.FamilyTree.get((ServerLevel) v.level()).getOrEmpty(target).map(n -> !n.isDeceased()).orElse(true);
        } catch (Throwable t) {
            return true; // MCA changed: keep what we have
        }
    }

    private static Crush compute(VillagerEntityMCA v, ServerLevel level) {
        Crush out = new Crush();
        if (!canHaveCrush(v)) {
            return out;
        }
        boolean taken = !free(v);
        java.util.Optional<UUID> partner = java.util.Optional.empty();
        try {
            partner = v.getRelationships().getPartnerUUID();
        } catch (Throwable ignored) {
        }
        Optional<Village> home = Relations.home(v);
        if (home.isEmpty()) {
            return out;
        }
        boolean wild = !taken && wildHeart(v);
        VillagerEntityMCA random = null;
        double randomRoll = -1;
        VillagerEntityMCA best = null;
        double bestScore = taken ? WANDERING - 0.001 // a wandering eye needs a clearly better match
                : flirty(v) ? -Double.MAX_VALUE // flirty and single: always has a crush on someone, the best match there is
                : Config.get(Config.POLICY_CRUSH_MATCH::get, 12.0) - 0.001;
        for (VillagerEntityMCA o : home.get().getResidents(level)) {
            if (o == v || !o.isAlive() || !adult(o) || !v.canBeAttractedTo(o) || relative(v, o.getUUID())
                    || partner.isPresent() && partner.get().equals(o.getUUID())) {
                continue;
            }
            double match = compatibility(v, o);
            if (wild && match >= WILD_FLOOR) {
                // highest fixed roll wins, so a newcomer or a death only changes the crush if it involves the one they like
                double roll = unit(mix(pairKey(v, o)));
                roll = free(o) ? roll : roll * roll; // someone taken is half as likely
                if (roll > randomRoll) {
                    random = o;
                    randomRoll = roll;
                }
            }
            double s = match - (free(o) ? 0 : 4); // someone taken can still be the one (drama), just less often
            if (s > bestScore || s == bestScore && best != null && o.getUUID().compareTo(best.getUUID()) < 0) {
                best = o;
                bestScore = s;
            }
        }
        if (random != null) {
            out.target = random.getUUID().toString();
            out.name = random.getName().getString();
            // love is blind: how hard they fell has nothing to do with the match. Under 60, so it alone never forces a wedding
            out.strength = 15 + (int) (unit(mix(pairKey(v, random) + 1)) * 36);
            return out;
        }
        if (best != null) {
            out.target = best.getUUID().toString();
            out.name = best.getName().getString();
            out.strength = (int) Math.max(flirty(v) ? 20 : 1, Math.min(100, bestScore * 1.6));
        }
        return out;
    }

    /** Falls for someone at random instead of their best match; fixed per villager. */
    private static boolean wildHeart(VillagerEntityMCA v) {
        long id = v.getUUID().getMostSignificantBits() ^ Long.rotateLeft(v.getUUID().getLeastSignificantBits(), 21);
        return Math.floorMod(mix(id + 0x5DEECE66DL), 100) < Config.get(Config.POLICY_CRUSH_WILD_CHANCE::get, 40);
    }

    /** One-way: how a feels about b need not be how b feels about a. */
    private static long pairKey(VillagerEntityMCA a, VillagerEntityMCA b) {
        return a.getUUID().getMostSignificantBits() * 31 + a.getUUID().getLeastSignificantBits()
                ^ Long.rotateLeft(b.getUUID().getMostSignificantBits() * 17 + b.getUUID().getLeastSignificantBits(), 29);
    }

    private static long mix(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    /** 0..1 from a hash. */
    private static double unit(long h) {
        return (h >>> 1) / (double) Long.MAX_VALUE;
    }

    /** A crush on this player? Fixed per villager and player; more likely the more the villager likes them (rare). */
    static boolean onPlayer(VillagerEntityMCA v, ServerPlayer p) {
        if (!enabled() || !adult(v)) {
            return false;
        }
        boolean taken = !free(v);
        if (taken && (!wanderingEye(v) || Relations.family(v, p) != null)) {
            return false; // married villagers only with a wandering eye, and never "a crush" on their own spouse
        }
        int hearts = Relations.hearts(v, p);
        if (hearts < 10 || relative(v, p.getUUID())) {
            return false;
        }
        try {
            PlayerSaveData d = PlayerSaveData.get(p);
            if (!v.canBeAttractedTo(d)) {
                return false;
            }
        } catch (Throwable t) {
            return false;
        }
        // of the villagers who could be attracted to them: about 1 in 10 at 10 hearts, 3 in 10 at 50, 5 in 10 at 100
        double share = hearts < 50 ? 10 + (hearts - 10) * 0.5 : Math.min(50, 30 + (hearts - 50) * 0.4);
        if (taken) {
            share /= 2;
        }
        long h = v.getUUID().getLeastSignificantBits() * 31 + p.getUUID().getMostSignificantBits();
        return Math.floorMod(h ^ (h >>> 29), 100) < share;
    }

    // ---- compatibility ----

    /** How well two villagers would get on (an average match is about 10; higher is better). The same both ways. */
    public static double compatibility(VillagerEntityMCA a, VillagerEntityMCA b) {
        double s = 10;
        if (hasTrade(a) && Tools.job(a).equals(Tools.job(b))) {
            s += 10; // same work, same talk
        }
        s += pair(Relations.personality(a), Relations.personality(b));
        s += personalityAlone(a) + personalityAlone(b);
        return s;
    }

    /** Having no job, or being the village nitwit, is not something two people have in common at work. */
    private static boolean hasTrade(VillagerEntityMCA v) {
        String j = Tools.job(v);
        return !j.equals("no job") && !j.equals("nitwit") && !j.equals("unknown");
    }

    private static double personalityAlone(VillagerEntityMCA v) {
        return switch (Relations.personality(v)) {
            case "flirty" -> 4;
            case "friendly", "upbeat" -> 2;
            case "crabby" -> -4;
            case "gloomy", "anxious" -> -1;
            default -> 0;
        };
    }

    /** Personality pairs: opposites that complete each other, likes that clash or bore. */
    private static double pair(String a, String b) {
        String k = a.compareTo(b) <= 0 ? a + "+" + b : b + "+" + a;
        return switch (k) {
            case "extroverted+introverted" -> 12;
            case "extroverted+extroverted" -> -3;
            case "introverted+introverted" -> -5;
            case "gloomy+upbeat", "anxious+relaxed", "anxious+peaceful", "playful+relaxed" -> 6;
            case "playful+playful", "peaceful+peaceful", "odd+odd" -> 5;
            case "friendly+sensitive", "friendly+introverted", "peaceful+sensitive" -> 4;
            case "crabby+sensitive", "crabby+crabby", "greedy+greedy", "anxious+crabby" -> -6;
            case "gloomy+gloomy" -> -4;
            default -> 0;
        };
    }

    private static boolean relative(VillagerEntityMCA v, UUID other) {
        try {
            return v.getRelationships().getFamilyEntry().isRelative(other);
        } catch (Throwable t) {
            return false;
        }
    }

    // ---- what the AI knows ----

    private static String how(int s) {
        return s < 30 ? "a little" : s < 50 ? "quite a lot" : s < 70 ? "a great deal" : "head over heels";
    }

    /** For the villager's own prompt (server thread): its crush, or a crush on the speaker, or "". */
    public static String own(VillagerEntityMCA v, ServerPlayer speaker) {
        if (!enabled()) {
            return "";
        }
        if (onPlayer(v, speaker)) {
            int h = Relations.hearts(v, speaker);
            return "You have a crush on the person you are talking to, " + speaker.getScoreboardName() + ", and like them " + how(20 + h / 2)
                    + ". " + secrecy(v, speaker) + "How shy or bold you are about it depends on your personality; you might blush, fumble your words, or hint."
                    + taken(speaker) + selfTaken(v);
        }
        Crush c = resolve(v);
        if (c != null) {
            Entity t = ((ServerLevel) v.level()).getEntity(UUID.fromString(c.target));
            return "You have a crush on " + c.name + " from your village and like them " + how(c.strength)
                    + ". " + secrecy(v, speaker) + "If they come up, you may get flustered."
                    + (t == null ? "" : taken(t)) + selfTaken(v);
        }
        return "";
    }

    // ---- who admits it, who knows ----

    /** The marker Brain adds to the tool set when the talk is about love or gossip (the village's crushes are only looked at then). */
    public static final String LOVE_TALK = "#love_talk";
    private static final java.util.regex.Pattern LOVE_WORDS = java.util.regex.Pattern.compile(
            ".*\\b(crush\\w*|fancy|fancies|sweet on|in love|love|loves|lover|romance|romantic|flirt\\w*|dating|courting|single|seeing anyone|seeing someone"
            + "|likes? anyone|likes? someone|who likes|who do you like|gossip\\w*|rumou?rs?|admirer|sweetheart|soft spot)\\b.*");
    private static final int MAX_HEARSAY = 4;

    public static boolean loveTalk(String msg) {
        return enabled() && LOVE_WORDS.matcher(" " + ChatRouting.norm(msg) + " ").matches();
    }

    /** Hearts with someone before this villager would admit its own crush to them. */
    static int admitHearts(VillagerEntityMCA v) {
        return switch (Relations.personality(v)) {
            case "flirty" -> 0;
            case "extroverted" -> 5;
            case "playful", "upbeat" -> 8;
            case "friendly" -> 10;
            case "relaxed", "odd", "peaceful" -> 12;
            case "gloomy", "crabby" -> 20;
            case "sensitive" -> 25;
            case "anxious" -> 28;
            case "introverted" -> 30;
            default -> 15;
        };
    }

    private static String secrecy(VillagerEntityMCA v, ServerPlayer speaker) {
        return Relations.hearts(v, speaker) >= admitHearts(v)
                ? "You trust " + speaker.getScoreboardName() + " enough: if they ask who you like, you may admit it, as shyly or boldly as your personality would. "
                : "It is your secret for now: you do not trust " + speaker.getScoreboardName() + " enough to name them, even if asked, though you might blush or dodge the question. ";
    }

    private static boolean outgoing(String p) {
        return p.equals("extroverted") || p.equals("flirty") || p.equals("playful") || p.equals("upbeat");
    }

    private static boolean shy(String p) {
        return p.equals("introverted") || p.equals("anxious") || p.equals("sensitive");
    }

    private static boolean close(VillagerEntityMCA teller, UUID other) {
        try {
            return relative(teller, other) || teller.getRelationships().getPartnerUUID().filter(other::equals).isPresent();
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean sameWork(VillagerEntityMCA a, Entity b) {
        return b instanceof VillagerEntityMCA o && hasTrade(a) && Tools.job(a).equals(Tools.job(o));
    }

    /**
     * What the teller has heard about crusher's crush on target (a villager, a player, or null when not loaded): 0 nothing,
     * 1 that there is someone, 2 probably who, 3 for sure. The crush must be at least as strong as a threshold of 0 to 30:
     * lower for each outgoing person among the three, for family and for people who work together; higher for each shy
     * one and when the crusher is taken. Whether this teller heard is fixed per teller and crusher, so it never flickers.
     */
    static int heard(VillagerEntityMCA teller, VillagerEntityMCA crusher, Entity target, int strength) {
        int out = 0, quiet = 0;
        List<String> three = new ArrayList<>(List.of(Relations.personality(teller), Relations.personality(crusher)));
        if (target instanceof VillagerEntityMCA t) {
            three.add(Relations.personality(t));
        }
        for (String p : three) {
            out += outgoing(p) ? 1 : 0;
            quiet += shy(p) ? 1 : 0;
        }
        boolean family = close(teller, crusher.getUUID()) || target != null && close(teller, target.getUUID());
        boolean work = sameWork(teller, crusher) || sameWork(teller, target);
        boolean hidden = !free(crusher);
        int threshold = 18 - 6 * out + 6 * quiet - (family ? 14 : 0) - (work ? 8 : 0) + (hidden ? 5 : 0);
        threshold = Math.max(0, Math.min(30, threshold));
        int chance = Math.max(5, Math.min(100, 35 + 15 * out - 15 * quiet + (family ? 45 : 0) + (work ? 25 : 0) - (hidden ? 10 : 0)));
        long h = teller.getUUID().getMostSignificantBits() * 31 + crusher.getUUID().getLeastSignificantBits();
        if (strength < threshold || Math.floorMod(h ^ (h >>> 23), 100) >= chance) {
            return 0;
        }
        int margin = strength - threshold;
        return family || margin >= 12 ? 3 : margin >= 4 ? 2 : 1;
    }

    /** When the talk is about love or gossip: what this villager has heard about the crushes in its village, or "". */
    public static String hearsay(VillagerEntityMCA teller, ServerPlayer speaker) {
        if (!enabled() || !(teller.level() instanceof ServerLevel level)) {
            return "";
        }
        Optional<Village> home = Relations.home(teller);
        if (home.isEmpty()) {
            return "";
        }
        List<String> sure = new ArrayList<>(), maybe = new ArrayList<>(), vague = new ArrayList<>();
        for (VillagerEntityMCA o : home.get().getResidents(level)) {
            if (o == teller || !o.isAlive() || !adult(o)) {
                continue;
            }
            String who = o.getName().getString();
            Crush c = resolve(o);
            Entity target = null;
            String name = null;
            int strength = 0;
            if (onPlayer(o, speaker)) {
                target = speaker;
                name = speaker.getScoreboardName() + " (the person you are talking to)";
                strength = 20 + Relations.hearts(o, speaker) / 2;
            } else if (c != null) {
                target = level.getEntity(UUID.fromString(c.target));
                name = c.target.equals(teller.getUUID().toString()) ? "you" : c.name;
                strength = c.strength;
            }
            if (name == null) {
                continue;
            }
            switch (heard(teller, o, target, strength)) {
                case 3 -> sure.add(who + " is sweet on " + name);
                case 2 -> maybe.add(who + " seems to fancy " + name + ", though you are not certain");
                case 1 -> vague.add(who + " has a soft spot for someone, but you do not know who");
                default -> { }
            }
        }
        List<String> all = new ArrayList<>(sure);
        all.addAll(maybe);
        all.addAll(vague);
        if (all.isEmpty()) {
            return "You have not heard of anyone in the village having a crush.";
        }
        return "Village gossip you have picked up about who likes whom: " + String.join("; ", all.subList(0, Math.min(MAX_HEARSAY, all.size())))
                + ". Share it only as far as your personality would, in your own words, as hearsay; do not invent other couples.";
    }

    // ---- drifting towards them ----

    /**
     * Asked only when the villager is about to take one of its walks anyway (Roam, every 10 to 20 minutes): does it go and
     * hang around its crush this time? The bolder and fonder, the more often; someone married is more careful. Or null.
     */
    static VillagerEntityMCA drift(VillagerEntityMCA v, ServerLevel level) {
        if (!Config.get(Config.POLICY_CRUSH_DRIFT::get, true)) {
            return null;
        }
        Crush c = resolve(v);
        if (c == null || !(level.getEntity(UUID.fromString(c.target)) instanceof VillagerEntityMCA o)
                || !o.isAlive() || o.isSleeping() || v.distanceToSqr(o) > 64 * 64) {
            return null;
        }
        int base = switch (Relations.personality(v)) {
            case "flirty" -> 60;
            case "extroverted" -> 50;
            case "playful", "upbeat" -> 40;
            case "friendly" -> 35;
            case "gloomy", "crabby" -> 25;
            case "sensitive" -> 20;
            case "anxious", "introverted" -> 15;
            default -> 30;
        };
        int chance = Math.min(70, base + c.strength / 5);
        if (!free(v)) {
            chance /= 2;
        }
        return v.getRandom().nextInt(100) < chance ? o : null;
    }

    /** How close it dares to stand: right beside them if bold, a shy distance away if not. */
    static int driftGap(VillagerEntityMCA v) {
        int gap = switch (Relations.personality(v)) {
            case "flirty", "extroverted" -> 2;
            case "playful", "upbeat", "friendly" -> 3;
            case "gloomy", "crabby" -> 5;
            case "sensitive" -> 6;
            case "anxious", "introverted" -> 8;
            default -> 4;
        };
        return free(v) ? gap : Math.max(gap, 5);
    }

    // ---- feelings returned ----

    /** Percent per in-game day that this villager starts to like someone who has been pining for them. */
    private static double returnChance(VillagerEntityMCA v, VillagerEntityMCA admirer, Crush theirs) {
        double chance = Math.max(0, Math.min(20, compatibility(v, admirer) - 4)) + theirs.strength / 10.0;
        if (compatibility(v, admirer) < 5) {
            return 0; // a poor match may never happen
        }
        return chance * switch (Relations.personality(v)) {
            case "flirty" -> 1.5;
            case "extroverted", "playful", "upbeat", "friendly" -> 1.25;
            case "introverted", "anxious", "sensitive", "crabby", "gloomy" -> 0.6;
            default -> 1.0;
        };
    }

    /**
     * Asked when a walk is due, acts at most once per in-game day: a single villager with no crush may come to return the
     * feelings of someone whose crush on them has run its course. Then both still wait out their time before a wedding. The
     * roll is fixed per pair and day, so a restart cannot re-roll it.
     */
    static void mayReturn(VillagerEntityMCA v, ServerLevel level) {
        if (!enabled() || !Config.get(Config.POLICY_CRUSH_RETURN::get, true) || !adult(v) || !free(v) || Secrets.seeingPlayer(v)) {
            return;
        }
        long day = level.getDayTime() / 24000L;
        Long last = RETURN_CHECKED.put(v.getUUID(), day);
        if (last != null && last == day || resolve(v) != null) {
            return;
        }
        String me = v.getUUID().toString();
        long now = level.getGameTime();
        VillagerEntityMCA chosen = null;
        double bestMargin = 0;
        for (Map.Entry<String, Crush> e : CACHE.entrySet()) {
            Crush theirs = e.getValue();
            if (!me.equals(theirs.target) || !(level.getEntity(UUID.fromString(e.getKey())) instanceof VillagerEntityMCA o) || !o.isAlive() || !adult(o) || !free(o)
                    || Secrets.seeingPlayer(o) || relative(v, o.getUUID()) || !v.canBeAttractedTo(o) || !o.canBeAttractedTo(v)
                    || now - theirs.since < courtDays(o, theirs, level) * 24000L) {
                continue;
            }
            double margin = returnChance(v, o, theirs) - unit(mix(pairKey(v, o) + day * 7919)) * 100;
            if (margin > bestMargin) {
                bestMargin = margin;
                chosen = o;
            }
        }
        if (chosen == null) {
            return;
        }
        Crush mine = new Crush();
        mine.target = chosen.getUUID().toString();
        mine.name = chosen.getName().getString();
        mine.strength = (int) Math.max(20, Math.min(100, compatibility(v, chosen) * 1.6));
        mine.computed = now;
        mine.since = now;
        mine.returned = true;
        CACHE.put(me, mine);
        dirty = true;
        McaAiExpansion.LOG.info("[crush] {} has started to return {}'s feelings", v.getName().getString(), mine.name);
    }

    /** How a date between two villagers went: a good one brings a wedding closer and deepens it; a bad one cools it and starts the wait over. */
    static void dated(VillagerEntityMCA v, String how) {
        Crush c = CACHE.get(v.getUUID().toString());
        if (c == null || c.target.isEmpty()) {
            return;
        }
        if (how.equals("well")) {
            c.strength = Math.min(100, c.strength + 5);
            c.since -= 24000L;
        } else if (how.equals("badly")) {
            c.strength = Math.max(1, c.strength - 8);
            c.since = v.level().getGameTime();
        }
        dirty = true;
    }

    // ---- MCA's weddings ----

    /** Would one more wedding still leave enough of this village's adults single (policy.minSingleShare)? */
    public static boolean roomForWedding(List<VillagerEntityMCA> residents) {
        int adults = 0, single = 0;
        for (VillagerEntityMCA r : residents) {
            if (adult(r)) {
                adults++;
                single += free(r) ? 1 : 0;
            }
        }
        return adults > 0 && (single - 2) / (double) adults >= Config.get(Config.POLICY_MIN_SINGLE_SHARE::get, 0.4);
    }

    /** How much this personality hurries (-) or holds back (+) a romance. */
    private static double pace(String personality) {
        return switch (personality) {
            case "flirty" -> -2;
            case "extroverted" -> -1.5;
            case "playful", "upbeat" -> -1;
            case "friendly" -> -0.5;
            case "relaxed", "greedy" -> 0.5;
            case "crabby", "gloomy", "sensitive" -> 1;
            case "anxious", "introverted" -> 2;
            default -> 0;
        };
    }

    /**
     * In-game days this crush lasts before a wedding (policy.crushCourtMinDays to crushCourtMaxDays, 4 to 24 by default):
     * sooner the more they like each other and the bolder the two are, with a share of chance. The chance is fixed per
     * pair and the same from both sides, so a couple's wait does not change from one check to the next.
     */
    static int courtDays(VillagerEntityMCA v, Crush c, ServerLevel level) {
        int min = Config.get(Config.POLICY_CRUSH_COURT_MIN_DAYS::get, 4);
        int max = Math.max(min, Config.get(Config.POLICY_CRUSH_COURT_MAX_DAYS::get, 24));
        UUID other = UUID.fromString(c.target);
        double together = pace(Relations.personality(v))
                + (level.getEntity(other) instanceof VillagerEntityMCA o ? pace(Relations.personality(o)) : 0);
        double bold = Math.max(0, Math.min(1, (together + 4) / 8));   // 0 two bold people .. 1 two shy ones
        double fond = Math.max(0, Math.min(1, (c.strength - 15) / 55.0)); // 0 a mild liking .. 1 head over heels
        long h = (v.getUUID().getMostSignificantBits() ^ other.getMostSignificantBits()) * 31
                + (v.getUUID().getLeastSignificantBits() ^ other.getLeastSignificantBits());
        double luck = Math.floorMod(h ^ (h >>> 27), 1000) / 999.0;
        return min + (int) Math.round((0.40 * (1 - fond) + 0.35 * bold + 0.25 * luck) * (max - min));
    }

    /**
     * Pick a couple for a village wedding: only two villagers with a crush on each other, once both crushes have run their
     * course, and never someone in a secret relationship with a player. Null = no wedding this time.
     */
    public static VillagerEntityMCA[] couple(ServerLevel level, List<VillagerEntityMCA> candidates) {
        if (!enabled() || candidates.size() < 2) {
            return null;
        }
        long now = level.getGameTime();
        List<VillagerEntityMCA> available = new ArrayList<>();
        for (VillagerEntityMCA x : candidates) {
            Crush cx = resolve(x);
            if (cx != null && !Secrets.seeingPlayer(x) && now - cx.since >= courtDays(x, cx, level) * 24000L) {
                available.add(x); // someone whose crush has not run its course yet is left to pine
            }
        }
        if (available.size() < 2) {
            return null;
        }
        VillagerEntityMCA[] best = null;
        double bestScore = -1;
        for (VillagerEntityMCA a : available) {
            Crush ca = resolve(a);
            if (ca == null) {
                continue;
            }
            for (VillagerEntityMCA b : available) {
                if (b == a || !b.getUUID().toString().equals(ca.target) || !b.canBeAttractedTo(a) || relative(a, b.getUUID())) {
                    continue;
                }
                Crush cb = resolve(b);
                boolean mutual = cb != null && cb.target.equals(a.getUUID().toString());
                double s = mutual ? ca.strength + cb.strength : -1;
                if (s > bestScore) {
                    bestScore = s;
                    best = new VillagerEntityMCA[]{a, b};
                }
            }
        }
        return best; // nobody is married off without wanting it
    }

    // ---- saving ----

    public static synchronized void load(MinecraftServer server) {
        if (file != null) {
            return;
        }
        file = server.getWorldPath(LevelResource.ROOT).resolve("data").resolve("mca_ai_expansion_crushes.json");
        if (!Files.exists(file)) {
            return;
        }
        try {
            Map<String, Crush> data = new Gson().fromJson(Files.readString(file, StandardCharsets.UTF_8), new TypeToken<HashMap<String, Crush>>() { }.getType());
            if (data != null) {
                data.forEach((k, c) -> {
                    if (c != null && c.target != null && !c.target.isEmpty()) {
                        CACHE.put(k, c);
                    }
                });
            }
        } catch (Exception ex) {
            McaAiExpansion.LOG.warn("Could not read {} (it is worked out again)", file);
        }
    }

    public static void flush(MinecraftServer server) {
        if (!dirty || server == null) {
            return;
        }
        dirty = false;
        load(server);
        Map<String, Crush> real = new HashMap<>();
        CACHE.forEach((k, c) -> {
            if (!c.target.isEmpty()) {
                real.put(k, c);
            }
        });
        try {
            com.mcaaiexpansion.Persist.write(file, new Gson().toJson(real));
        } catch (Exception ex) {
            McaAiExpansion.LOG.warn("Could not save crushes", ex);
        }
    }

    public static java.util.Set<UUID> ids() {
        java.util.Set<UUID> out = new java.util.HashSet<>();
        for (String s : CACHE.keySet()) {
            try {
                out.add(UUID.fromString(s));
            } catch (IllegalArgumentException ignored) {
            }
        }
        return out;
    }

    /** A villager died: its crush goes, and anyone with a crush on it works theirs out again. */
    public static void forgetVillager(UUID id) {
        String s = id.toString();
        RETURN_CHECKED.remove(id);
        if (CACHE.remove(s) != null) {
            dirty = true;
        }
        CACHE.values().forEach(c -> {
            if (c.target.equals(s)) {
                c.computed = 0;
            }
        });
    }

    public static synchronized void reset() {
        CACHE.clear();
        RETURN_CHECKED.clear();
        file = null;
        dirty = false;
    }

    private Crushes() {
    }
}
