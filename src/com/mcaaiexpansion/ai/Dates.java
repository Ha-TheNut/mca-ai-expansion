package com.mcaaiexpansion.ai;

import com.google.gson.Gson;
import com.mcaaiexpansion.Config;
import com.mcaaiexpansion.McaAiExpansion;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.Memories;
import net.conczin.mca.entity.ai.MoveState;
import net.conczin.mca.entity.ai.Relationship;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Tuple;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.WalkTarget;
import net.minecraft.world.entity.monster.Monster;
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
import java.util.regex.Pattern;

/**
 * Dates. With a player: the villager follows them, shows "(On a date)", reacts to where they go, and the date is judged from
 * what really happens: how the talk lands, being left behind, the dark, flirting with someone else, a spouse walking in, being
 * hurt too badly, or being saved. It lasts as long as both want it, and can go wonderfully or end with the villager storming off. Between two villagers who fancy each other: now and then
 * and between villager spouses, on a walk that was due anyway, simulated with no AI request, and the village gets to gossip about how it went.
 */
public final class Dates {
    public static final class PlayerDate {
        public String player = "";
        public String name = "";
        public long started, lastTalk, lastBeat, lastCheck, lastSilence, farSince;
        public int beats;
        public double score;
        public boolean caught;
        public boolean injured;
        public boolean quiet;   // it already said its piece
        public List<String> notes = new ArrayList<>();
    }

    private static final class VillagerDate {
        UUID a, b;
        BlockPos spot;
        long started, together;
        long until;
    }

    public static final class Gossip {
        public String village = "";
        public String a = "", b = "", result = "";
        public boolean married;
        public long at;
    }

    private static final Pattern MARK = Pattern.compile("\\[\\[\\s*date\\s+(start|end)\\s*\\]\\]", Pattern.CASE_INSENSITIVE);
    private static final Pattern DATE_WORD = Pattern.compile(".*\\b(date|dates|dating)\\b.*");
    static final String LABEL = "On a date";
    private static final long DAY = 24000, BEAT = 3600, SILENCE = 6000, CHECK = 1200, LEFT_BEHIND = 1200, PAIR_WAIT = 2 * DAY, PAIR_WALK = 1200;
    private static final double WALK_OUT = -6, AMBIENT_FLOOR = -2;
    private static final float HURT_TOO_MUCH = 0.3F;
    private static final int MAX_GOSSIP = 12, MAX_BEATS = 3;

    private static final Map<UUID, PlayerDate> DATES = new ConcurrentHashMap<>();
    private static final Map<UUID, VillagerDate> PAIRS = new ConcurrentHashMap<>();
    private static final Map<String, Long> LAST = new ConcurrentHashMap<>();
    private static final Map<String, String> RESULT = new ConcurrentHashMap<>();
    private static final List<Gossip> GOSSIP = new java.util.concurrent.CopyOnWriteArrayList<>();
    private static final java.util.concurrent.ThreadPoolExecutor WORK = new java.util.concurrent.ThreadPoolExecutor(1, 1, 30,
            java.util.concurrent.TimeUnit.SECONDS, new java.util.concurrent.LinkedBlockingQueue<>(8), r -> {
        Thread t = new Thread(r, "MCA AI Expansion dates");
        t.setDaemon(true);
        return t;
    }, new java.util.concurrent.ThreadPoolExecutor.DiscardOldestPolicy());
    private static Path file;
    private static volatile boolean dirty;

    public static boolean enabled() {
        return Config.get(Config.POLICY_ROMANCE::get, false) && Config.get(Config.LIFE_DATES::get, true);
    }

    public static boolean active(VillagerEntityMCA v) {
        return DATES.containsKey(v.getUUID()) || PAIRS.containsKey(v.getUUID());
    }

    public static boolean hasMark(String text) {
        return text != null && MARK.matcher(text).find();
    }

    public static boolean wantsStart(String text) {
        var m = MARK.matcher(text);
        while (m.find()) {
            if (m.group(1).equalsIgnoreCase("start")) {
                return true;
            }
        }
        return false;
    }

    public static boolean wantsEnd(String text) {
        var m = MARK.matcher(text);
        while (m.find()) {
            if (m.group(1).equalsIgnoreCase("end")) {
                return true;
            }
        }
        return false;
    }

    /** "follow me" right after they were talking about a date. */
    public static boolean talkedOfDate(List<Tuple<String, String>> history, String msg) {
        if (!enabled()) {
            return false;
        }
        if (DATE_WORD.matcher(" " + ChatRouting.norm(msg) + " ").matches()) {
            return true;
        }
        for (int i = Math.max(0, history.size() - 8); i < history.size(); i++) {
            if (DATE_WORD.matcher(" " + ChatRouting.norm(history.get(i).getB()) + " ").matches()) {
                return true;
            }
        }
        return false;
    }

    private static String pairKey(VillagerEntityMCA v, UUID p) {
        return v.getUUID() + "/" + p;
    }

    /** Begins a date (server thread); the villager is already following. */
    public static void start(VillagerEntityMCA v, ServerPlayer p) {
        if (!enabled() || !Crushes.adult(v) || active(v) || Relationship.IS_RELATIVE.test(v, p) && !v.getRelationships().isMarriedTo(p.getUUID())) {
            return;
        }
        if (!Loyalty.allows(v, p, "date")) {
            return; // it may walk with them, but it is not a date
        }
        long now = v.level().getGameTime();
        Long last = LAST.get(pairKey(v, p.getUUID()));
        if (last != null && now - last < DAY / 2) {
            return; // they only just had one
        }
        PlayerDate d = new PlayerDate();
        d.player = p.getUUID().toString();
        d.name = p.getScoreboardName();
        d.started = now;
        d.lastTalk = now;
        d.lastBeat = now;
        d.lastCheck = now;
        d.lastSilence = now;
        DATES.put(v.getUUID(), d);
        dirty = true;
        Plans.label(v, LABEL);
        McaAiExpansion.LOG.info("[date] {} is on a date with {}", v.getName().getString(), d.name);
    }

    /** On a date with this player right now? */
    static boolean with(VillagerEntityMCA v, ServerPlayer p) {
        PlayerDate d = DATES.get(v.getUUID());
        return d != null && d.player.equals(p.getUUID().toString());
    }

    /** It took them somewhere on the date (Lead). */
    static void ledTo(VillagerEntityMCA v, ServerPlayer p, String where) {
        if (with(v, p)) {
            PlayerDate d = DATES.get(v.getUUID());
            note(d, "you took them to " + where);
            d.lastBeat = v.level().getGameTime();
            dirty = true;
        }
    }

    /** One line to this player about what just happened, on a date or not. */
    static void say(VillagerEntityMCA v, ServerPlayer p, String task, String fallback, String memory) {
        PlayerDate d = with(v, p) ? DATES.get(v.getUUID()) : null;
        String system = d != null ? line(v, d, p, task) : "You are " + v.getName().getString() + ", a villager (" + Tools.job(v) + "), personality " + Personalities.describe(v)
                + ", talking to " + p.getScoreboardName() + ". Around you: " + around(v) + "\n" + task
                + Prompts.t("date.villager_line", " ONE natural line, at most 22 words, tasteful, never explicit. Only mention what is really there. Reply with only your spoken words: no quotes, name, narration or brackets.");
        speak(v, p, system, fallback, memory);
    }

    /** The villager decided it is over (its reply said so). */
    public static void endByVillager(VillagerEntityMCA v, ServerPlayer p) {
        PlayerDate d = DATES.get(v.getUUID());
        if (d != null && d.player.equals(p.getUUID().toString())) {
            finish(v, d, p, "you decided to call it a day", false);
        }
    }

    /** It stormed off in the middle of the date. */
    static void stormOff(VillagerEntityMCA v, ServerPlayer p) {
        PlayerDate d = DATES.get(v.getUUID());
        if (d != null && d.player.equals(p.getUUID().toString())) {
            d.score = Math.min(d.score, -3);
            d.quiet = true;
            note(d, "you stormed off");
            finish(v, d, p, "you stormed off", true);
        }
    }

    public static void talked(VillagerEntityMCA v, ServerPlayer p) {
        PlayerDate d = DATES.get(v.getUUID());
        if (d != null && d.player.equals(p.getUUID().toString())) {
            d.lastTalk = v.level().getGameTime();
            d.beats = 0; // after some quiet they may speak up again
            dirty = true;
        }
    }

    /** How a line of talk landed (from the reply's feeling mark). Flirting with someone else on a date is noticed. */
    public static void felt(VillagerEntityMCA v, ServerPlayer p, int amount, String kind) {
        PlayerDate d = DATES.get(v.getUUID());
        if (d != null && d.player.equals(p.getUUID().toString())) {
            d.score += amount > 0 ? amount * 0.5 : amount * 1.5;
            if (amount <= -2) {
                note(d, "something they said hurt");
            }
            dirty = true;
            check(v, d, p);
            return;
        }
        if (amount > 0 && kind.equals("flirt")) {
            for (Map.Entry<UUID, PlayerDate> e : DATES.entrySet()) {
                if (e.getValue().player.equals(p.getUUID().toString()) && ((ServerLevel) v.level()).getEntity(e.getKey()) instanceof VillagerEntityMCA date
                        && date.distanceTo(p) <= 16) {
                    e.getValue().score -= 3;
                    note(e.getValue(), "they flirted with " + v.getName().getString() + " right in front of you");
                    dirty = true;
                    check(date, e.getValue(), p);
                }
            }
        }
    }

    private static void note(PlayerDate d, String what) {
        if (d.notes.size() < 8 && !d.notes.contains(what)) {
            d.notes.add(what);
        }
    }

    private static void check(VillagerEntityMCA v, PlayerDate d, ServerPlayer p) {
        if (d.score <= WALK_OUT) {
            finish(v, d, p, "it has gone so badly that you are leaving", true);
        }
    }

    /** Hurt during a date. By the player: over, there and then. */
    public static void onHurt(VillagerEntityMCA v, Entity attacker) {
        PlayerDate d = DATES.get(v.getUUID());
        if (d == null) {
            return;
        }
        if (attacker instanceof ServerPlayer p && p.getUUID().toString().equals(d.player)) {
            d.score = Math.min(d.score, WALK_OUT - 4);
            note(d, "they hit you");
            finish(v, d, p, "they actually hurt you", true);
            return;
        }
        if (v.isAlive() && v.getHealth() <= v.getMaxHealth() * HURT_TOO_MUCH) {
            d.injured = true;
            note(d, "you were hurt too badly to carry on");
            ServerPlayer p = ((ServerLevel) v.level()).getServer().getPlayerList().getPlayer(UUID.fromString(d.player));
            finish(v, d, p, "you are too badly hurt to carry on", true);
            return;
        }
        note(d, "you got a bit hurt");
        dirty = true;
    }

    /** Every 40 ticks per villager (server thread); nothing to do for one not on a date. */
    public static void tick(VillagerEntityMCA v) {
        if (!(v.level() instanceof ServerLevel level)) {
            return;
        }
        VillagerDate pair = PAIRS.get(v.getUUID());
        if (pair != null) {
            if (pair.a.equals(v.getUUID())) {
                pairTick(pair, level);
            }
            return;
        }
        PlayerDate d = DATES.get(v.getUUID());
        if (d == null) {
            return;
        }
        long now = level.getGameTime();
        ServerPlayer p = level.getServer().getPlayerList().getPlayer(UUID.fromString(d.player));
        if (p == null || p.level() != level) {
            if (d.farSince == 0) {
                d.farSince = now;
            } else if (now - d.farSince > LEFT_BEHIND * 2) {
                d.score -= 3;
                note(d, "they vanished on you");
                finish(v, d, p, "they left and never came back", true);
            }
            return;
        }
        if (v.getVillagerBrain().getMoveState() == MoveState.MOVE && !Lead.active(v)) {
            finish(v, d, p, "the date has come to an end", false);
            return;
        }
        double dist = v.distanceTo(p);
        if (dist > 40) {
            if (d.farSince == 0) {
                d.farSince = now;
            } else if (now - d.farSince > LEFT_BEHIND) {
                d.score -= 4;
                note(d, "they walked off and left you behind");
                finish(v, d, p, "they left you behind", true);
                return;
            }
        } else {
            d.farSince = 0;
        }
        if (now - d.lastCheck >= CHECK) {
            d.lastCheck = now;
            surroundings(v, d, p, level);
            if (!DATES.containsKey(v.getUUID())) {
                return;
            }
        }
        if (now - d.lastTalk > SILENCE && now - d.lastSilence > SILENCE / 2) {
            d.lastSilence = now;
            ambient(d, 1); // quiet can make it awkward, but never ends a date on its own
            note(d, "long awkward silences");
            dirty = true;
        }
        if (d.beats < MAX_BEATS && now - d.lastBeat > BEAT && now - d.lastTalk > 1200 && dist <= 16) {
            d.beats++;
            d.lastBeat = now;
            dirty = true;
            speak(v, p, line(v, d, p, "Say something about where you are right now or what you two are doing, as you would on a date."), "", "(On your date with " + d.name + ", you spoke up.)");
        }
    }

    private static void surroundings(VillagerEntityMCA v, PlayerDate d, ServerPlayer p, ServerLevel level) {
        String me = Relations.personality(v);
        if (!level.getEntitiesOfClass(Monster.class, v.getBoundingBox().inflate(10), Entity::isAlive).isEmpty()) {
            note(d, "monsters came close"); // part of the story: being hurt or saved is what counts
        }
        boolean open = level.canSeeSky(v.blockPosition());
        if (open && Rest.night(level) && (me.equals("anxious") || me.equals("gloomy"))) {
            ambient(d, 1);
            note(d, "being out in the dark frightens you");
        }
        if (open && level.isRaining() && !me.equals("relaxed")) {
            ambient(d, 0.5);
            note(d, "you are getting rained on");
        }
        if (!d.caught && v.getRelationships().getPartnerUUID().filter(id -> !id.equals(p.getUUID())).isPresent()
                && v.getRelationships().getPartnerUUID().map(level::getEntity).orElse(null) instanceof VillagerEntityMCA spouse
                && spouse.distanceTo(v) <= 10 && spouse.hasLineOfSight(v)) {
            d.caught = true;
            d.score -= 3;
            note(d, "your spouse " + spouse.getName().getString() + " saw you together");
            spouse.getVillagerBrain().modifyMoodValue(-5);
            spouse.getVillagerBrain().rewardHearts(p, -5);
            Secrets.caught(v, p);
            McaAiExpansion.LOG.info("[date] {} saw {} on a date with {}", spouse.getName().getString(), v.getName().getString(), d.name);
        }
        dirty = true;
        check(v, d, p);
    }

    /** Weather, dark and silence can sour a date, but only down to awkward. */
    private static void ambient(PlayerDate d, double by) {
        d.score = d.score <= AMBIENT_FLOOR ? d.score : Math.max(AMBIENT_FLOOR, d.score - by);
    }

    /** They were saved from a monster on the date. */
    static void rescued(VillagerEntityMCA v, ServerPlayer p) {
        PlayerDate d = DATES.get(v.getUUID());
        if (d != null && d.player.equals(p.getUUID().toString())) {
            d.score += 3;
            note(d, "they saved you from a monster");
            dirty = true;
        }
    }

    private static String went(String how) {
        return how.equals("ruined") ? "was ruined when you got badly hurt" : "went " + how;
    }

    private static String result(double score) {
        return score >= 8 ? "wonderful" : score >= 3 ? "good" : score >= -2 ? "awkward" : score > WALK_OUT ? "bad" : "a disaster";
    }

    private static void finish(VillagerEntityMCA v, PlayerDate d, ServerPlayer p, String why, boolean storm) {
        if (DATES.remove(v.getUUID()) == null) {
            return;
        }
        dirty = true;
        Plans.label(v, "");
        ServerLevel level = (ServerLevel) v.level();
        UUID player = UUID.fromString(d.player);
        String how = d.injured ? "ruined" : result(d.score);
        int change = switch (how) {
            case "wonderful" -> 8;
            case "good" -> 4;
            case "awkward" -> 1;
            case "bad" -> -5;
            case "ruined" -> -2; // not their fault, but the day is spoilt
            default -> -12;
        };
        if (change > 0) {
            Memories m = v.getVillagerBrain().getMemories().get(player);
            if (m != null) {
                m.modHearts(change);
            }
            if (p != null) {
                Feelings.book(v, p, change); // a date is a big thing: past the daily limit, but it counts toward it
            }
            v.getVillagerBrain().modifyMoodValue(Math.min(5, change));
        } else if (p != null) {
            v.getVillagerBrain().rewardHearts(p, change);
        } else {
            Memories m = v.getVillagerBrain().getMemories().get(player);
            if (m != null) {
                m.modHearts(change);
            }
            v.getVillagerBrain().modifyMoodValue(-3);
        }
        if (p != null) {
            Loyalty.dated(v, p, how);
        }
        LAST.put(pairKey(v, player), level.getGameTime());
        RESULT.put(pairKey(v, player), how);
        if (p != null) {
            Secrets.dated(v, p);
        }
        try {
            if (v.getVillagerBrain().getMoveState() == MoveState.FOLLOW && p != null) {
                v.getVillagerBrain().setMoveState(MoveState.MOVE, p);
            } else if (v.getVillagerBrain().getMoveState() == MoveState.FOLLOW) {
                v.getBrain().eraseMemory(net.conczin.mca.entity.ai.MemoryModuleTypeMCA.PLAYER_FOLLOWING);
            }
        } catch (Throwable t) {
            McaAiExpansion.LOG.debug("Could not stop following after a date", t);
        }
        Diary.add(v, "you went on a date with " + d.name + ": it " + went(how) + (storm ? ", and you stormed off" : ""));
        McaAiExpansion.LOG.info("[date] {} and {}: {} (score {}, hearts {}{}){}", v.getName().getString(), d.name, how, String.format(java.util.Locale.ROOT, "%.1f", d.score),
                change > 0 ? "+" : "", change, d.notes.isEmpty() ? "" : ": " + String.join("; ", d.notes));
        if (p != null && !d.quiet && p.level() == level && p.distanceTo(v) <= 48) {
            String task = "The date is over: " + why + ". It " + went(how) + ". " + (storm ? "You are upset and leaving now, and it shows. " : "Say goodbye the way someone would after a date that went like that. ");
            String fallback = storm ? "I think I should go." : "Thank you for today.";
            speak(v, p, line(v, d, p, task), fallback, "(Your date with " + d.name + " ended. It " + went(how) + ".)");
        } else {
            Brain.rememberOwn(level.getServer(), v, "(Your date with " + d.name + " ended: " + why + ". It " + went(how) + ".)", "");
        }
    }

    private static String line(VillagerEntityMCA v, PlayerDate d, ServerPlayer p, String task) {
        StringBuilder sb = new StringBuilder("You are ").append(v.getName().getString()).append(", a villager (").append(Tools.job(v)).append("), personality ")
                .append(Personalities.describe(v)).append(". You are on a date with ").append(p.getScoreboardName()).append(". Around you: ").append(around(v)).append("\n");
        if (!d.notes.isEmpty()) {
            sb.append("What has happened on the date: ").append(String.join("; ", d.notes)).append(".\n");
        }
        String secret = Secrets.describe(v, p);
        if (!secret.isEmpty()) {
            sb.append(secret).append("\n");
        }
        sb.append(task).append(Prompts.t("date.villager_line", " ONE natural line, at most 22 words, tasteful, never explicit. Only mention what is really there. Reply with only your spoken words: no quotes, name, narration or brackets."));
        return sb.toString();
    }

    private static void speak(VillagerEntityMCA v, ServerPlayer p, String system, String fallback, String memory) {
        MinecraftServer server = p.server;
        String user = Plans.recent(v, p);
        WORK.execute(() -> {
            String out = null;
            try {
                String raw = Brain.complete(server, system, user, 70);
                out = raw == null ? null : Brain.cleanup(raw, v.getName().getString());
            } catch (Exception e) {
                McaAiExpansion.LOG.debug("Date line failed", e);
            }
            String said = out == null || out.isBlank() || out.length() > 220 ? fallback : out;
            if (said.isBlank()) {
                return;
            }
            server.execute(() -> {
                if (v.isAlive() && !p.hasDisconnected() && p.level() == v.level() && p.distanceTo(v) <= 48) {
                    v.getLookControl().setLookAt(p, 30.0F, 30.0F);
                    Speech.tell(v, Component.literal(said).withStyle(ChatFormatting.WHITE), p);
                    Brain.rememberOwn(server, v, memory, said);
                }
            });
        });
    }

    /** What makes this spot this spot. */
    private static String around(VillagerEntityMCA v) {
        ServerLevel level = (ServerLevel) v.level();
        List<String> out = new ArrayList<>();
        BlockPos at = v.blockPosition();
        out.add(level.canSeeSky(at) ? "outdoors" : "indoors");
        level.getBiome(at).unwrapKey().ifPresent(k -> out.add(k.location().getPath().replace('_', ' ')));
        boolean water = false;
        for (BlockPos b : BlockPos.betweenClosed(at.offset(-8, -4, -8), at.offset(8, 2, 8))) {
            if (level.getFluidState(b).is(FluidTags.WATER)) {
                water = true;
                break;
            }
        }
        if (water) {
            out.add("by the water");
        }
        if (level.canSeeSky(at) && at.getY() - level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.OCEAN_FLOOR, at.getX() + 12, at.getZ()) > 12) {
            out.add("high up with a view");
        }
        return String.join(", ", out) + "; " + Promises.snapshot(v);
    }

    /** For the villager's prompt. */
    public static String prompt(VillagerEntityMCA v, ServerPlayer p) {
        StringBuilder sb = new StringBuilder(Prompts.t("date.follow", "- If you agree to follow or come along right now, you must use follow in that same reply: only saying it does nothing.\n"));
        if (!enabled() || !Crushes.adult(v)) {
            return sb.toString();
        }
        PlayerDate d = DATES.get(v.getUUID());
        if (d != null && d.player.equals(p.getUUID().toString())) {
            String how = d.score >= 5 ? "going really well" : d.score >= 1 ? "going nicely" : d.score >= -2 ? "a bit awkward" : "going badly";
            sb.append(Prompts.t("date.on", "You are on a date with {name} right now, and it is {how}. Where you are: {where} React to the place and to them, honestly and as yourself. You walk along with them; to take them somewhere yourself, use lead_to in that same reply: only saying you lead the way does nothing.", "name", d.name, "how", how, "where", around(v))).append(' ');
            if (!d.notes.isEmpty()) {
                sb.append(Prompts.t("date.so_far", "So far: {notes}.", "notes", String.join("; ", d.notes))).append(' ');
            }
            sb.append(Prompts.t("date.no_limit", "There is no time limit: it lasts as long as you both want it. A date can go badly: show it if it is. Only if you really want it to end, add [[date end]] to your reply.\n"));
            return sb.toString();
        }
        sb.append(Prompts.t("date.start", "- If you agree to go on a date right now, add [[date start]] to that reply and you will go with them. If you want to take them somewhere, use lead_to as well. If it is for later, make it a promise instead.\n"));
        String last = RESULT.get(pairKey(v, p.getUUID()));
        if (last != null) {
            sb.append("Your last date with ").append(p.getScoreboardName()).append(" ").append(went(last)).append(".\n");
        }
        return sb.toString();
    }

    // ---- two villagers ----

    /** A walk is due anyway: does it ask out the one it fancies, if that one fancies it back? Rare; no AI. */
    public static boolean maybeVillagerDate(VillagerEntityMCA v, ServerLevel level) {
        if (!enabled() || !Config.get(Config.LIFE_VILLAGER_DATES::get, true) || !Crushes.adult(v) || active(v) || v.getRandom().nextInt(100) >= 15) {
            return false;
        }
        VillagerEntityMCA o = datePartner(v, level);
        if (o == null || !o.isAlive() || !Crushes.adult(o) || active(o) || v.distanceToSqr(o) > 48 * 48
                || Roam.busy(o) || o.getBrain().hasMemoryValue(MemoryModuleType.ATTACK_TARGET)) {
            return false;
        }
        long now = level.getGameTime();
        String key = v.getUUID().compareTo(o.getUUID()) < 0 ? v.getUUID() + "/" + o.getUUID() : o.getUUID() + "/" + v.getUUID();
        Long last = LAST.get(key);
        if (last != null && now - last < PAIR_WAIT) {
            return false;
        }
        LAST.put(key, now);
        VillagerDate d = new VillagerDate();
        d.a = v.getUUID();
        d.b = o.getUUID();
        BlockPos spot = Meals.spot(v, level);
        d.spot = spot != null ? spot : o.blockPosition();
        d.started = now;
        PAIRS.put(d.a, d);
        PAIRS.put(d.b, d);
        dirty = true;
        Plans.label(v, LABEL);
        Plans.label(o, LABEL);
        McaAiExpansion.LOG.info("[date] {} and {} went on a date", v.getName().getString(), o.getName().getString());
        return true;
    }

    /** Their villager spouse, or, for two single villagers, someone who fancies them back. Never an affair between villagers. */
    private static VillagerEntityMCA datePartner(VillagerEntityMCA v, ServerLevel level) {
        var mine = v.getRelationships();
        if (mine.getRelationshipState() == net.conczin.mca.entity.ai.relationship.RelationshipState.MARRIED_TO_VILLAGER) {
            return mine.getPartnerUUID().map(level::getEntity).orElse(null) instanceof VillagerEntityMCA spouse ? spouse : null;
        }
        if (!Crushes.free(v)) {
            return null;
        }
        Crushes.Crush crush = Crushes.resolve(v);
        if (crush == null || !(level.getEntity(UUID.fromString(crush.target)) instanceof VillagerEntityMCA o) || !Crushes.free(o)) {
            return null;
        }
        Crushes.Crush back = Crushes.resolve(o);
        return back != null && back.target.equals(v.getUUID().toString()) ? o : null;
    }

    private static void pairTick(VillagerDate d, ServerLevel level) {
        if (!(level.getEntity(d.a) instanceof VillagerEntityMCA a) || !(level.getEntity(d.b) instanceof VillagerEntityMCA b) || !a.isAlive() || !b.isAlive()) {
            endPair(d, level, null, null, false);
            return;
        }
        long now = level.getGameTime();
        if (Rest.night(level) || a.isSleeping() || b.isSleeping() || Combat.fighting(a) || Combat.fighting(b) || a.getVillagerBrain().isPanicking() || b.getVillagerBrain().isPanicking()
                || a.getVillagerBrain().getMoveState() != MoveState.MOVE || b.getVillagerBrain().getMoveState() != MoveState.MOVE) {
            endPair(d, level, a, b, false); // the day got in the way
            return;
        }
        if (d.together == 0) {
            if (a.blockPosition().distSqr(d.spot) <= 16 && b.blockPosition().distSqr(d.spot) <= 16 || now - d.started > PAIR_WALK) {
                d.together = now;
                d.until = now + 2400 + a.getRandom().nextInt(1200);
            } else {
                for (VillagerEntityMCA x : List.of(a, b)) {
                    if (Attention.get(x.getUUID()) == null && !x.getBrain().hasMemoryValue(MemoryModuleType.WALK_TARGET)) {
                        x.getBrain().setMemory(MemoryModuleType.WALK_TARGET, new WalkTarget(d.spot, 0.5F, 2));
                    }
                }
            }
            return;
        }
        if (a.distanceTo(b) > 4) {
            if (Attention.get(a.getUUID()) == null) {
                a.getBrain().setMemory(MemoryModuleType.WALK_TARGET, new WalkTarget(b, 0.5F, 2));
            }
        } else {
            a.getLookControl().setLookAt(b, 30.0F, 30.0F);
            b.getLookControl().setLookAt(a, 30.0F, 30.0F);
        }
        if (now >= d.until) {
            endPair(d, level, a, b, true);
        }
    }

    private static void endPair(VillagerDate d, ServerLevel level, VillagerEntityMCA a, VillagerEntityMCA b, boolean finished) {
        PAIRS.remove(d.a);
        PAIRS.remove(d.b);
        dirty = true;
        if (a != null) {
            Plans.label(a, "");
        }
        if (b != null) {
            Plans.label(b, "");
        }
        if (!finished || a == null || b == null) {
            return;
        }
        boolean married = a.getRelationships().isMarriedTo(b.getUUID());
        double chance = Math.max(0.3, Math.min(0.9, (married ? 0.45 : 0.35) + 0.025 * Crushes.compatibility(a, b))); // they know each other
        double roll = a.getRandom().nextDouble();
        String how = roll < chance ? "well" : roll < chance + (1 - chance) / 2 ? "awkwardly" : "badly";
        int mood = how.equals("well") ? 3 : how.equals("badly") ? -3 : 0;
        a.getVillagerBrain().modifyMoodValue(mood);
        b.getVillagerBrain().modifyMoodValue(mood);
        if (married) {
            Loyalty.spouseDate(a, how);
            Loyalty.spouseDate(b, how);
        }
        if (!married) { // a married villager's crush on someone else is none of this date's business
            Crushes.dated(a, how);
            Crushes.dated(b, how);
        }
        Optional<net.conczin.mca.server.world.data.Village> home = Relations.home(a);
        Gossip g = new Gossip();
        g.village = home.map(h -> level.dimension().location() + "#" + h.getId()).orElse("");
        g.a = a.getName().getString();
        g.b = b.getName().getString();
        g.result = how;
        g.married = married;
        g.at = level.getGameTime();
        GOSSIP.add(g);
        while (GOSSIP.size() > MAX_GOSSIP) {
            GOSSIP.remove(0);
        }
        McaAiExpansion.LOG.info("[date] {} and {}: it went {}", g.a, g.b, how);
    }

    /** For love talk: recent dates in this village, or "". */
    public static String hearsay(VillagerEntityMCA teller) {
        if (!enabled() || !(teller.level() instanceof ServerLevel level)) {
            return "";
        }
        Optional<net.conczin.mca.server.world.data.Village> home = Relations.home(teller);
        if (home.isEmpty()) {
            return "";
        }
        String here = level.dimension().location() + "#" + home.get().getId();
        String me = teller.getName().getString();
        List<String> out = new ArrayList<>();
        for (int i = GOSSIP.size() - 1; i >= 0 && out.size() < 3; i--) {
            Gossip g = GOSSIP.get(i);
            if (g.village.equals(here) && level.getGameTime() - g.at < 5 * DAY) {
                out.add(g.a.equals(me) || g.b.equals(me) ? "you went on a date with " + (g.a.equals(me) ? g.b : g.a) + " and it went " + g.result
                        : g.a + " and " + g.b + (g.married ? ", the married couple," : "") + " went on a date, and word is it went " + g.result);
            }
        }
        return out.isEmpty() ? "" : "Recent dates around the village: " + String.join("; ", out) + ".";
    }

    // ---- saving ----

    private static final class Saved {
        Map<String, PlayerDate> dates = new HashMap<>();
        Map<String, Long> last = new HashMap<>();
        Map<String, String> result = new HashMap<>();
        List<Gossip> gossip = new ArrayList<>();
    }

    public static synchronized void load(MinecraftServer server) {
        if (file != null) {
            return;
        }
        file = server.getWorldPath(LevelResource.ROOT).resolve("data").resolve("mca_ai_expansion_dates.json");
        if (!Files.exists(file)) {
            return;
        }
        try {
            Saved s = new Gson().fromJson(Files.readString(file, StandardCharsets.UTF_8), Saved.class);
            if (s != null) {
                if (s.dates != null) {
                    s.dates.forEach((k, d) -> {
                        DATES.put(UUID.fromString(k), d);
                        Activities.set(UUID.fromString(k), LABEL);
                    });
                }
                if (s.last != null) {
                    LAST.putAll(s.last);
                }
                if (s.result != null) {
                    RESULT.putAll(s.result);
                }
                if (s.gossip != null) {
                    GOSSIP.addAll(s.gossip);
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
        Saved s = new Saved();
        DATES.forEach((k, d) -> s.dates.put(k.toString(), d));
        s.last.putAll(LAST);
        s.result.putAll(RESULT);
        s.gossip.addAll(GOSSIP);
        try {
            com.mcaaiexpansion.Persist.write(file, new Gson().toJson(s));
        } catch (Exception ex) {
            McaAiExpansion.LOG.warn("Could not save dates", ex);
        }
    }

    public static java.util.Set<UUID> ids() {
        return new java.util.HashSet<>(DATES.keySet());
    }

    public static void forgetVillager(UUID id) {
        if (DATES.remove(id) != null) {
            dirty = true;
        }
        VillagerDate p = PAIRS.get(id);
        if (p != null) {
            PAIRS.remove(p.a);
            PAIRS.remove(p.b);
            Activities.set(p.a, "");
            Activities.set(p.b, "");
        }
    }

    public static synchronized void reset() {
        DATES.clear();
        PAIRS.clear();
        LAST.clear();
        RESULT.clear();
        GOSSIP.clear();
        file = null;
        dirty = false;
    }

    private Dates() {
    }
}
