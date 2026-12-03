package com.mcaaiexpansion.ai;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import com.mcaaiexpansion.Config;
import com.mcaaiexpansion.McaAiExpansion;
import com.mcaaiexpansion.build.Builds;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.MoveState;
import net.conczin.mca.server.world.data.Building;
import net.conczin.mca.server.world.data.FamilyTree;
import net.conczin.mca.server.world.data.Village;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.WalkTarget;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.neoforge.network.PacketDistributor;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Promises a villager makes in conversation and really keeps. The reply carries a hidden mark with a trigger the game can
 * check and something it can do. When it fires, the villager prepares (picks a real flower, harvests a real crop), walks to
 * the player and says it in chat, in words written then from what actually happened. If it became impossible it comes and
 * says so. What it does is not a fixed list: the AI writes a short plan of its own from a few abilities (go anywhere it can
 * name, gather a plant, wait, eat, give, speak) around what is really nearby. Ones the player asked for have no limit; the villager's own ideas are rare, and it is only told it may have one
 * when it is allowed to, so it never says something that then does not happen.
 */
public final class Promises {
    public static final class Promise {
        public String player = "";
        public boolean own;
        public String when = "";
        public String arg = "";
        public String does = "tell";
        public String doArg = "";
        public String line = "";
        public long created, expires, day, due, stageSince;
        public int stage;
        public boolean fired, armed, arrived;
        public String fact = "";
        public String failed = "";
        public String target = "";
        public int x, y, z;
        public boolean hasPos;
        public String giftItem = "";
        public int giftCount;
        public List<String> steps = new ArrayList<>();   // the plan: "go:inn", "gather:poppy", "wait:2", "eat", "back", "give:poppy", "say"
        public int step;
        public long stepUntil;
        public List<String> gifts = new ArrayList<>();   // "minecraft:poppy*1": gathered for them, in its pockets until given
        public List<String> done = new ArrayList<>();    // what it really did, for the words it says
        public String status = "";                       // the AI's own words for what it is doing ("Having breakfast")
        public boolean eating;
        public String eatingName = "";
    }

    private static final int WAIT = 0, GO = 2, SPEAK = 3, MAX_STEPS = 8;
    private static final int MAX_PER_VILLAGER = 50, SCAN = 16;
    private static final long DAY = 24000, OWN_LIFE = 3 * DAY, ASKED_LIFE = 7 * DAY, STAGE_LIMIT = 1200, CALL_OUT = 900;
    static final Set<String> WHEN = Set.of("now", "minutes", "dawn", "dusk", "tomorrow", "rain_stops", "crop_ripe", "work_done", "build_done", "build_stalled",
            "materials", "player_near", "home", "errand_done", "fetched", "person", "married");
    static final Set<String> VERBS = Set.of("craft", "go", "back", "gather", "wait", "eat", "meal", "give", "say");
    private static final Pattern MARK = Pattern.compile("\\[\\[\\s*promise\\s+(asked|own)\\s+([a-zA-Z_]+)(?:\\s+([^|\\]]*?))?\\s*\\|\\s*([^|\\]]{1,260}?)\\s*\\|\\s*([^\\]]{1,200}?)\\s*\\]\\]");
    private static final Pattern ASKED = Pattern.compile(".*\\b(tell me|let me know|remind|meet|come (and |to )?(find|get|see)|find me|bring|fetch|get me|show me|take me|introduce|"
            + "save me|can you|could you|would you|will you|please|when|once|after)\\b.*");

    private static final Map<UUID, List<Promise>> ALL = new ConcurrentHashMap<>();
    private static final Map<String, Long> OWN_VILLAGER = new ConcurrentHashMap<>();
    private static final Map<String, Long> OWN_PLAYER = new ConcurrentHashMap<>();
    private static final java.util.concurrent.ThreadPoolExecutor WORK = new java.util.concurrent.ThreadPoolExecutor(1, 2, 30,
            java.util.concurrent.TimeUnit.SECONDS, new java.util.concurrent.LinkedBlockingQueue<>(16), r -> {
        Thread t = new Thread(r, "MCA AI Expansion promises");
        t.setDaemon(true);
        return t;
    }, new java.util.concurrent.ThreadPoolExecutor.DiscardOldestPolicy());
    private static Path file;
    private static volatile boolean dirty;

    public static boolean enabled() {
        return Config.get(Config.LIFE_PROMISES::get, true);
    }

    public static boolean hasMark(String text) {
        return text != null && enabled() && MARK.matcher(MarkFix.promise(text)).find();
    }

    /** Busy keeping a promise right now (walks and strolls wait). */
    public static boolean walking(VillagerEntityMCA v) {
        List<Promise> list = ALL.get(v.getUUID());
        if (list == null) {
            return false;
        }
        for (Promise p : list) {
            if (p.stage != WAIT) {
                return true;
            }
        }
        return false;
    }

    /** What it is doing for a promise right now, for its own prompt, or null. */
    public static String status(VillagerEntityMCA v) {
        return walking(v) ? Activities.get(v.getUUID()) : null;
    }

    /**
     * A proper meal it just said it would have: finds food, goes to a table or similar, eats, takes its time, and (with a
     * line) comes back and says it. Started at once.
     */
    public static void meal(VillagerEntityMCA v, ServerPlayer player, int minutes, String status, String line) {
        List<Promise> list = ALL.computeIfAbsent(v.getUUID(), k -> new CopyOnWriteArrayList<>());
        long now = v.level().getGameTime();
        Promise p = new Promise();
        p.player = player.getUUID().toString();
        p.when = "now";
        p.does = "meal";
        p.status = status;
        p.line = line;
        p.fact = "you have finished eating";
        p.fired = true;
        p.created = now;
        p.day = v.level().getDayTime() / DAY;
        p.expires = now + 18000;
        p.steps = new ArrayList<>(List.of("meal", "wait:" + Math.max(1, Math.min(5, minutes))));
        if (!line.isEmpty()) {
            p.steps.add("say");
        }
        list.add(p);
        dirty = true;
        begin(v, p, (ServerLevel) v.level(), now);
        McaAiExpansion.LOG.info("[promise] {}: {} for {} min{}", v.getName().getString(), status, minutes, line.isEmpty() ? "" : ", then back to " + player.getScoreboardName());
    }

    // ---- may it have an idea of its own? ----

    private static boolean close(VillagerEntityMCA v, ServerPlayer p) {
        return Relations.family(v, p) != null || Secrets.together(v, p);
    }

    static boolean mayHaveIdea(VillagerEntityMCA v, ServerPlayer p) {
        long now = v.level().getGameTime();
        long days = Config.get(Config.LIFE_OWN_DAYS::get, 2);
        long wait = close(v, p) ? Math.max(1, days / 2) * DAY : days * DAY;
        Long mine = OWN_VILLAGER.get(v.getUUID().toString()), theirs = OWN_PLAYER.get(p.getUUID().toString());
        return (mine == null || now - mine >= wait)
                && (theirs == null || now - theirs >= Config.get(Config.LIFE_OWN_PLAYER_MINUTES::get, 20) * 1200L);
    }

    // ---- making one ----

    /** Promises in this reply (server thread). */
    public static void fromReply(VillagerEntityMCA v, ServerPlayer p, String msg, String text) {
        if (!enabled() || !v.isAlive()) {
            return;
        }
        Matcher m = MARK.matcher(MarkFix.promise(text));
        while (m.find()) {
            boolean own = m.group(1).equalsIgnoreCase("own") || !ASKED.matcher(" " + ChatRouting.norm(msg) + " ").matches();
            if (own && !mayHaveIdea(v, p)) {
                McaAiExpansion.LOG.info("[promise] {}: idea dropped, too soon after the last one", v.getName().getString());
                continue;
            }
            String no = create(v, p, own, m.group(2).toLowerCase(Locale.ROOT), clean(m.group(3)), m.group(4), m.group(5).trim());
            if (no != null) {
                McaAiExpansion.LOG.info("[promise] {}: could not keep \"{}\": {}", v.getName().getString(), m.group(5).trim(), no);
            } else if (own) {
                long now = v.level().getGameTime();
                OWN_VILLAGER.put(v.getUUID().toString(), now);
                OWN_PLAYER.put(p.getUUID().toString(), now);
            }
        }
    }

    private static String clean(String s) {
        return s == null ? "" : s.trim();
    }

    private static String create(VillagerEntityMCA v, ServerPlayer player, boolean own, String when, String arg, String plan, String line) {
        if (!WHEN.contains(when)) {
            return "unknown trigger";
        }
        ServerLevel level = (ServerLevel) v.level();
        List<Promise> list = ALL.computeIfAbsent(v.getUUID(), k -> new CopyOnWriteArrayList<>());
        if (list.size() >= MAX_PER_VILLAGER) {
            return "too many open";
        }
        long now = level.getGameTime();
        Promise p = new Promise();
        p.player = player.getUUID().toString();
        p.own = own;
        p.when = when;
        p.arg = arg;
        p.steps = parseSteps(plan);
        p.does = String.join("; ", p.steps);
        p.line = Feelings.stripMark(line).replaceAll("^[\"']|[\"']$", "");
        p.created = now;
        p.day = level.getDayTime() / DAY;
        p.expires = now + (own ? OWN_LIFE : ASKED_LIFE);
        switch (when) {
            case "minutes" -> {
                int n;
                try {
                    n = Integer.parseInt(arg.replaceAll("\\D", ""));
                } catch (NumberFormatException e) {
                    n = 5;
                }
                p.due = now + Math.max(1, Math.min(120, n)) * 1200L;
            }
            case "rain_stops" -> {
                if (!level.isRaining()) {
                    return "it is not raining";
                }
            }
            case "crop_ripe" -> {
                BlockPos crop = nearest(v, level, s -> s.getBlock() instanceof CropBlock);
                if (crop == null) {
                    return "no crop nearby";
                }
                setPos(p, crop);
            }
            case "work_done" -> {
                if (!Contracts.has(v)) {
                    return "no paid work under way";
                }
            }
            case "build_done", "build_stalled", "materials" -> {
                Optional<Builds.Job> job = Builds.activeJobOf(v);
                if (job.isEmpty()) {
                    return "no build under way";
                }
                p.target = job.get().id;
                p.armed = job.get().waiting;
            }
            case "person", "married" -> {
                VillagerEntityMCA o = person(v, level, arg);
                if (o == null) {
                    return "no such person here";
                }
                p.target = o.getUUID().toString();
            }
            case "home" -> {
                if (v.getResidency().getHome().isEmpty()) {
                    return "no home";
                }
            }
            default -> {
            }
        }
        list.add(p);
        dirty = true;
        McaAiExpansion.LOG.info("[promise] {} promised {} ({}): {} {} -> {} {}", v.getName().getString(), player.getScoreboardName(), own ? "own idea" : "asked", when, arg, p.does, "");
        return null;
    }

    /** The AI's plan, cut to steps the game can carry out. It always ends with coming to the player and saying so. */
    private static List<String> parseSteps(String plan) {
        List<String> out = new ArrayList<>();
        for (String raw : plan.split("[;>]")) {
            String t = raw.trim().toLowerCase(Locale.ROOT);
            if (t.isEmpty() || out.size() >= MAX_STEPS) {
                continue;
            }
            int cut = t.indexOf(':') >= 0 ? t.indexOf(':') : t.indexOf(' ');
            String verb = cut < 0 ? t : t.substring(0, cut).trim(), target = cut < 0 ? "" : t.substring(cut + 1).trim();
            if (VERBS.contains(verb)) {
                out.add(target.isEmpty() ? verb : verb + ":" + target);
            }
        }
        if (out.isEmpty() || !out.get(out.size() - 1).startsWith("say")) {
            out.add("say");
        }
        return out;
    }

    private static void setPos(Promise p, BlockPos b) {
        p.x = b.getX();
        p.y = b.getY();
        p.z = b.getZ();
        p.hasPos = true;
    }

    private static BlockPos pos(Promise p) {
        return new BlockPos(p.x, p.y, p.z);
    }

    private static VillagerEntityMCA person(VillagerEntityMCA v, ServerLevel level, String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        Optional<Village> home = Relations.home(v);
        if (home.isEmpty()) {
            return null;
        }
        for (VillagerEntityMCA o : home.get().getResidents(level)) {
            if (o != v && o.isAlive() && o.getName().getString().equalsIgnoreCase(name.trim())) {
                return o;
            }
        }
        return null;
    }

    private static BlockPos building(VillagerEntityMCA v, String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        Optional<Village> home = Relations.home(v);
        if (home.isEmpty()) {
            return null;
        }
        String want = name.trim().toLowerCase(Locale.ROOT).replace("the ", "").replace(' ', '_');
        BlockPos best = null;
        double bestDist = Double.MAX_VALUE;
        for (Building b : home.get().getBuildings().values()) {
            if (b.getType().equalsIgnoreCase(want)) {
                double d = b.getCenter().distSqr(v.blockPosition());
                if (d < bestDist) {
                    bestDist = d;
                    best = b.getCenter();
                }
            }
        }
        return best;
    }

    private static boolean inTown(VillagerEntityMCA v, BlockPos b) {
        Optional<Village> home = Relations.home(v);
        return home.isEmpty() ? b.distSqr(v.blockPosition()) <= SCAN * SCAN : home.get().getBox().isInside(b);
    }

    private static BlockPos nearest(VillagerEntityMCA v, ServerLevel level, java.util.function.Predicate<BlockState> test) {
        BlockPos at = v.blockPosition(), best = null;
        double bestDist = Double.MAX_VALUE;
        for (BlockPos b : BlockPos.betweenClosed(at.offset(-SCAN, -4, -SCAN), at.offset(SCAN, 4, SCAN))) {
            if (level.isLoaded(b) && test.test(level.getBlockState(b))) {
                double d = b.distSqr(at);
                if (d < bestDist && inTown(v, b)) {
                    bestDist = d;
                    best = b.immutable();
                }
            }
        }
        return best;
    }

    private static boolean ripe(BlockState s) {
        return s.getBlock() instanceof CropBlock c && c.isMaxAge(s);
    }

    /** A wild-looking flower: on the ground under open sky, not in a pot. */
    private static BlockPos flower(VillagerEntityMCA v, ServerLevel level) {
        BlockPos at = v.blockPosition(), best = null;
        double bestDist = Double.MAX_VALUE;
        for (BlockPos b : BlockPos.betweenClosed(at.offset(-SCAN, -4, -SCAN), at.offset(SCAN, 4, SCAN))) {
            if (level.isLoaded(b) && level.getBlockState(b).is(BlockTags.SMALL_FLOWERS) && level.getBlockState(b.below()).is(BlockTags.DIRT) && level.canSeeSky(b)) {
                double d = b.distSqr(at);
                if (d < bestDist && inTown(v, b)) {
                    bestDist = d;
                    best = b.immutable();
                }
            }
        }
        return best;
    }

    /** Slot of food it can spare (not what it holds for anyone, nothing harmful, nothing named), or -1. */
    private static int food(VillagerEntityMCA v) {
        SimpleContainer inv = v.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            FoodProperties f = s.isEmpty() ? null : s.get(DataComponents.FOOD);
            if (f != null && f.effects().isEmpty() && !s.has(DataComponents.CUSTOM_NAME) && s.getCount() > Deals.heldTotal(v, s)) {
                return i;
            }
        }
        return -1;
    }

    // ---- keeping them ----

    /** Every 40 ticks per villager (server thread); nothing to do for one without promises. */
    public static void tick(VillagerEntityMCA v) {
        List<Promise> list = ALL.get(v.getUUID());
        if (list == null || list.isEmpty() || !(v.level() instanceof ServerLevel level)) {
            return;
        }
        long now = level.getGameTime();
        Promise acting = null;
        for (Promise p : list) {
            if (now > p.expires && p.stage != SPEAK) {
                drop(v, p, "ran out of time");
                continue;
            }
            if (p.stage == WAIT && !p.fired) {
                check(v, p, level, now);
            }
            if (p.stage != WAIT && acting == null) {
                acting = p;
            }
        }
        if (acting == null) {
            for (Promise p : list) {
                if (p.fired && p.stage == WAIT && online(v, p) != null) {
                    acting = p;
                    begin(v, p, level, now);
                    break;
                }
            }
        }
        if (acting == null || v.isSleeping() || v.getVillagerBrain().isPanicking() || Combat.fighting(v) || Defence.called(v)) {
            return;
        }
        ServerPlayer to = online(v, acting);
        switch (acting.stage) {
            case GO -> run(v, acting, to, level, now);
            case SPEAK -> {
                if (now - acting.stageSince > 1200) {
                    acting.stage = GO; // the AI never answered: try again
                    acting.stageSince = now;
                }
            }
            default -> {
            }
        }
    }

    private static ServerPlayer online(VillagerEntityMCA v, Promise p) {
        MinecraftServer s = v.getServer();
        return s == null ? null : s.getPlayerList().getPlayer(UUID.fromString(p.player));
    }

    private static void fire(Promise p, String fact) {
        p.fired = true;
        p.fact = fact;
        dirty = true;
    }

    private static void fail(Promise p, String why) {
        p.fired = true;
        p.failed = why;
        dirty = true;
    }

    private static void check(VillagerEntityMCA v, Promise p, ServerLevel level, long now) {
        long t = level.getDayTime() % DAY, day = level.getDayTime() / DAY;
        ServerPlayer player = online(v, p);
        switch (p.when) {
            case "now" -> fire(p, "you set about it straight away");
            case "minutes" -> {
                if (now >= p.due) {
                    fire(p, "the time you said has come");
                }
            }
            case "dawn" -> {
                if (day > p.day && t < 1500 || t >= 23000 && now - p.created > 1200) {
                    fire(p, "it is dawn");
                }
            }
            case "dusk" -> {
                if (t >= 11500 && t < 13500 && now - p.created > 600) {
                    fire(p, "it is dusk");
                }
            }
            case "tomorrow" -> {
                if (day > p.day && t < 9000) {
                    fire(p, "it is the next day");
                }
            }
            case "rain_stops" -> {
                if (!level.isRaining()) {
                    fire(p, "the rain has stopped");
                }
            }
            case "crop_ripe" -> {
                if (level.isLoaded(pos(p))) {
                    BlockState s = level.getBlockState(pos(p));
                    if (!(s.getBlock() instanceof CropBlock)) {
                        fail(p, "the crop you were watching is gone");
                    } else if (ripe(s)) {
                        fire(p, "the crop is ripe");
                    }
                }
            }
            case "work_done" -> {
                if (!Contracts.has(v)) {
                    fire(p, "your paid work for them is finished");
                }
            }
            case "build_done" -> {
                if (Builds.activeJobOf(v).filter(j -> j.id.equals(p.target)).isEmpty()) {
                    fire(p, "the build is finished or has been stopped");
                }
            }
            case "build_stalled" -> {
                Builds.Job j = Builds.byId(p.target);
                if (j == null) {
                    fail(p, "the build is over");
                } else if (j.waiting) {
                    fire(p, "the build has run out of materials");
                }
            }
            case "materials" -> {
                Builds.Job j = Builds.byId(p.target);
                if (j == null) {
                    fail(p, "the build is over");
                } else if (j.waiting) {
                    p.armed = true;
                } else if (p.armed) {
                    fire(p, "the materials have arrived and the build is going again");
                }
            }
            case "player_near" -> {
                boolean near = player != null && player.level() == level && player.distanceTo(v) <= 12;
                if (!near && (player == null || player.level() != level || player.distanceTo(v) > 24)) {
                    p.armed = true;
                } else if (near && p.armed) {
                    fire(p, "they have come back near you");
                }
            }
            case "home" -> {
                Optional<GlobalPos> home = v.getResidency().getHome();
                if (home.isEmpty()) {
                    fail(p, "you no longer have a home");
                } else if (home.get().dimension().equals(level.dimension()) && v.blockPosition().distSqr(home.get().pos()) <= 16) {
                    fire(p, "you are home");
                }
            }
            case "errand_done" -> {
                if (!Plans.active(v) && ALL.getOrDefault(v.getUUID(), List.of()).stream().noneMatch(x -> x != p && x.stage != WAIT)) {
                    fire(p, "you have finished what you were doing");
                }
            }
            case "fetched" -> {
                if (!Duties.fetching(v)) {
                    fire(p, "you have picked it up");
                }
            }
            case "person" -> {
                UUID id = UUID.fromString(p.target);
                if (gone(level, id)) {
                    fail(p, p.arg + " is no longer around");
                } else if (level.getEntity(id) instanceof VillagerEntityMCA o && o.distanceTo(v) <= 8) {
                    fire(p, p.arg + " is right here near you");
                }
            }
            case "married" -> {
                UUID id = UUID.fromString(p.target);
                if (gone(level, id)) {
                    fail(p, p.arg + " is no longer around");
                } else if (FamilyTree.get(level).getOrEmpty(id).map(n -> n.getRelationshipState().isMarried()).orElse(false)) {
                    fire(p, p.arg + " has got married");
                }
            }
            default -> fail(p, "it could not be done");
        }
    }

    private static boolean gone(ServerLevel level, UUID id) {
        return FamilyTree.get(level).getOrEmpty(id).map(n -> n.isDeceased()).orElse(true);
    }

    private static void begin(VillagerEntityMCA v, Promise p, ServerLevel level, long now) {
        if (!p.failed.isEmpty()) {
            p.steps = new ArrayList<>(List.of("say"));
        }
        p.stage = GO;
        p.step = 0;
        p.hasPos = false;
        p.stepUntil = 0;
        p.stageSince = now;
        dirty = true;
        labelStep(v, p);
    }

    private static String verb(String step) {
        int c = step.indexOf(':');
        return c < 0 ? step : step.substring(0, c);
    }

    private static String target(String step) {
        int c = step.indexOf(':');
        return c < 0 ? "" : step.substring(c + 1).trim();
    }

    private static void labelStep(VillagerEntityMCA v, Promise p) {
        if (p.step >= p.steps.size()) {
            return;
        }
        String step = p.steps.get(p.step), t = target(step).replace('_', ' ');
        String text = switch (verb(step)) {
            case "go" -> "Heading to " + t;
            case "gather" -> "Gathering " + t;
            case "craft" -> "Making " + t;
            case "wait", "meal", "spot" -> p.status.isEmpty() ? (verb(step).equals("wait") ? "Waiting" : "Finding a spot") : p.status;
            case "eat" -> p.status.isEmpty() ? "Having a bite" : p.status;
            default -> "Coming to see you";
        };
        Plans.label(v, text.length() > 28 ? text.substring(0, 28).trim() : text);
    }

    private static void next(VillagerEntityMCA v, Promise p, long now) {
        p.step++;
        p.hasPos = false;
        p.stepUntil = 0;
        p.stageSince = now;
        dirty = true;
        labelStep(v, p);
    }

    /** A step could not be done: drop the rest, come and say so. */
    private static void failStep(VillagerEntityMCA v, Promise p, String why, long now) {
        p.failed = why;
        p.steps = new ArrayList<>(List.of("say"));
        p.step = 0;
        p.hasPos = false;
        p.stepUntil = 0;
        p.stageSince = now;
        dirty = true;
        labelStep(v, p);
    }

    /** One step of the plan at a time. */
    private static void run(VillagerEntityMCA v, Promise p, ServerPlayer to, ServerLevel level, long now) {
        if (p.step >= p.steps.size()) {
            drop(v, p, p.failed.isEmpty() ? "kept" : "could not: " + p.failed);
            return;
        }
        String step = p.steps.get(p.step), t = target(step);
        if (Seats.sitting(v) && !verb(step).equals("eat") && !verb(step).equals("wait")) {
            Seats.standUp(v);
        }
        switch (verb(step)) {
            case "meal" -> {
                p.steps.remove(p.step);
                int at = p.step;
                boolean hasFood = Meals.spareSlot(v, "") >= 0 || Meals.allowed(v, UUID.fromString(p.player));
                boolean canPick = !hasFood && findPlant(v, level, "meal_food") != null;
                if (canPick) {
                    p.steps.add(at++, "gather:meal_food");
                }
                BlockPos table = Meals.spot(v, level);
                if (table != null) {
                    p.steps.add(at++, "spot:" + table.getX() + "," + table.getY() + "," + table.getZ());
                }
                if (hasFood || canPick) {
                    p.steps.add(at, "eat");
                } else {
                    p.done.add("had nothing to eat");
                }
                p.stageSince = now;
                dirty = true;
                labelStep(v, p);
            }
            case "spot" -> {
                String[] c = t.split(",");
                BlockPos dest = new BlockPos(Integer.parseInt(c[0]), Integer.parseInt(c[1]), Integer.parseInt(c[2]));
                if (v.blockPosition().distSqr(dest) <= 9 || now - p.stageSince > 600) {
                    if (v.blockPosition().distSqr(dest) <= 9) {
                        p.done.add("sat down by the " + level.getBlockState(dest).getBlock().getName().getString());
                    }
                    next(v, p, now);
                } else if (mayWalk(v) && !v.getBrain().hasMemoryValue(MemoryModuleType.WALK_TARGET)) {
                    v.getBrain().setMemory(MemoryModuleType.WALK_TARGET, new WalkTarget(dest, 0.5F, 2));
                }
            }
            case "go" -> {
                if (t.equals("player") || t.equals("me")) {
                    if (reach(v, p, to, level, now)) {
                        next(v, p, now);
                    }
                    return;
                }
                BlockPos dest = place(v, p, level, t);
                if (dest == null) {
                    failStep(v, p, "you could not find " + t.replace('_', ' '), now);
                } else if (v.blockPosition().distSqr(dest) <= 12) {
                    p.done.add("went to " + t.replace('_', ' '));
                    next(v, p, now);
                } else if (now - p.stageSince > STAGE_LIMIT) {
                    failStep(v, p, "you could not get to " + t.replace('_', ' '), now);
                } else if (mayWalk(v) && !v.getBrain().hasMemoryValue(MemoryModuleType.WALK_TARGET)) {
                    v.getBrain().setMemory(MemoryModuleType.WALK_TARGET, new WalkTarget(dest, 0.55F, 2));
                }
            }
            case "back" -> {
                if (reach(v, p, to, level, now)) {
                    next(v, p, now);
                }
            }
            case "gather" -> gather(v, p, t, level, now);
            case "craft" -> {
                if (p.stepUntil == 1) { // at the workstation: the step is done when the work is
                    if (!CraftJobs.busy(v)) {
                        next(v, p, now);
                    }
                    return;
                }
                String what = t.replace('_', ' ');
                int n = 1;
                java.util.regex.Matcher cm = java.util.regex.Pattern.compile("^(?:(\\d+)\\s*x?\\s+)?(.*?)(?:\\s*x\\s*(\\d+))?$").matcher(what.trim());
                if (cm.matches()) {
                    n = Integer.parseInt(cm.group(1) != null ? cm.group(1) : cm.group(3) != null ? cm.group(3) : "1");
                    what = cm.group(2);
                }
                Crafting.Made made = Crafting.make(v, what, n, UUID.fromString(p.player));
                if (made.ok()) {
                    p.gifts.add(made.item() + "*" + made.count());
                    p.done.add("made " + made.count() + " " + what);
                    if (CraftJobs.busy(v)) {
                        p.stepUntil = 1;
                        dirty = true;
                    } else {
                        next(v, p, now);
                    }
                } else {
                    failStep(v, p, made.text().replace(". Tell them what you need", ""), now);
                }
            }
            case "wait" -> {
                if (p.stepUntil == 0) {
                    int n;
                    try {
                        n = Integer.parseInt(t.replaceAll("\\D", ""));
                    } catch (NumberFormatException e) {
                        n = 1;
                    }
                    p.stepUntil = now + Math.max(1, Math.min(5, n)) * 1200L;
                    dirty = true;
                } else if (now >= p.stepUntil) {
                    next(v, p, now);
                }
            }
            case "eat" -> {
                if (!p.eating) {
                    Optional<String> name = Meals.start(v, t);
                    if (name.isEmpty()) {
                        name = Meals.startTheirs(v, UUID.fromString(p.player)); // only with their yes
                    }
                    if (name.isEmpty()) {
                        if (!Meals.eating(v)) {
                            p.done.add("had nothing to eat");
                            next(v, p, now);
                        }
                        return;
                    }
                    p.eating = true;
                    p.eatingName = name.get();
                    p.stepUntil = now + 200;
                    dirty = true;
                } else if (!Meals.eating(v) || now >= p.stepUntil) {
                    p.eating = false;
                    p.done.add("ate " + p.eatingName);
                    next(v, p, now);
                }
            }
            case "give" -> {
                if (reach(v, p, to, level, now)) {
                    give(v, p, to, t);
                    next(v, p, now);
                }
            }
            default -> {
                if (reach(v, p, to, level, now)) {
                    speak(v, p, to, level, now);
                }
            }
        }
    }

    private static boolean mayWalk(VillagerEntityMCA v) {
        return v.getVillagerBrain().getMoveState() == MoveState.MOVE && !v.isGuard() && !Contracts.has(v) && Builds.activeJobOf(v).isEmpty()
                && Attention.get(v.getUUID()) == null;
    }

    /** Close enough to the player? Walks there if it can; calls over if it cannot get closer. */
    private static boolean reach(VillagerEntityMCA v, Promise p, ServerPlayer to, ServerLevel level, long now) {
        if (to == null || to.level() != level) {
            return false; // not here: it keeps until they are, or it runs out
        }
        double d = v.distanceTo(to);
        if (d <= 3.5 || !mayWalk(v) && d <= 16 || d <= 20 && now - p.stageSince > CALL_OUT) {
            return true;
        }
        if (mayWalk(v) && d <= 64) {
            v.getBrain().setMemory(MemoryModuleType.WALK_TARGET, new WalkTarget(to, 0.6F, 2));
        }
        return false;
    }

    /** Somewhere it can name: home, a person, a village building, or a kind of block nearby. */
    private static BlockPos place(VillagerEntityMCA v, Promise p, ServerLevel level, String name) {
        if (name.equals("home") || name.equals("bed")) {
            Optional<GlobalPos> home = v.getResidency().getHome();
            return home.isPresent() && home.get().dimension().equals(level.dimension()) ? home.get().pos() : null;
        }
        VillagerEntityMCA who = person(v, level, name);
        if (who != null) {
            return who.blockPosition();
        }
        BlockPos b = building(v, name);
        if (b != null) {
            return b;
        }
        if (!p.hasPos) {
            String term = term(name);
            b = nearest(v, level, s -> !s.isAir() && BuiltInRegistries.BLOCK.getKey(s.getBlock()).getPath().contains(term));
            if (b == null) {
                return null;
            }
            setPos(p, b);
        }
        return pos(p);
    }

    private static String term(String name) {
        return name.trim().toLowerCase(Locale.ROOT).replace("the ", "").replace(' ', '_');
    }

    /** Living plants it may take: flowers and mushrooms growing in the ground, ripe crops and berries (which grow back). */
    private static boolean gatherable(ServerLevel level, BlockPos b, BlockState s) {
        if (s.getBlock() instanceof CropBlock) {
            return ripe(s);
        }
        if (s.getBlock() instanceof net.minecraft.world.level.block.SweetBerryBushBlock) {
            return s.getValue(net.minecraft.world.level.block.SweetBerryBushBlock.AGE) >= 2;
        }
        return (s.is(BlockTags.SMALL_FLOWERS) || s.getBlock() instanceof net.minecraft.world.level.block.MushroomBlock) && level.getBlockState(b.below()).is(BlockTags.DIRT);
    }

    private static boolean wanted(BlockState s, String term) {
        String path = BuiltInRegistries.BLOCK.getKey(s.getBlock()).getPath();
        return switch (term) {
            case "", "something", "anything", "plant", "plants" -> true;
            case "flower", "flowers" -> s.is(BlockTags.SMALL_FLOWERS);
            case "crop", "crops", "harvest" -> s.getBlock() instanceof CropBlock;
            case "berry", "berries" -> s.getBlock() instanceof net.minecraft.world.level.block.SweetBerryBushBlock;
            case "mushroom", "mushrooms" -> s.getBlock() instanceof net.minecraft.world.level.block.MushroomBlock;
            case "meal_food", "food" -> s.getBlock() instanceof net.minecraft.world.level.block.SweetBerryBushBlock
                    || s.getBlock() instanceof CropBlock && new ItemStack(s.getBlock().asItem()).has(DataComponents.FOOD);
            default -> path.contains(term) || term.contains(path) || path.contains(term.replaceAll("e?s$", ""));
        };
    }

    /** Something ripe it could pick for a meal? */
    static boolean hasFoodNearby(VillagerEntityMCA v) {
        return v.level() instanceof ServerLevel level && findPlant(v, level, "meal_food") != null;
    }

    private static BlockPos findPlant(VillagerEntityMCA v, ServerLevel level, String t) {
        BlockPos at = v.blockPosition();
        List<BlockPos> found = new ArrayList<>();
        for (BlockPos b : BlockPos.betweenClosed(at.offset(-SCAN, -4, -SCAN), at.offset(SCAN, 4, SCAN))) {
            if (!level.isLoaded(b)) {
                continue;
            }
            BlockState st = level.getBlockState(b);
            if (!st.isAir() && wanted(st, t) && gatherable(level, b, st) && inTown(v, b) && !skipped(v, b)) {
                found.add(b.immutable());
            }
        }
        found.sort(java.util.Comparator.comparingDouble((BlockPos b) -> b.distSqr(at)));
        for (int i = 0; i < found.size() && i < 8; i++) { // the nearest it can really walk to (not behind a fence or up a wall)
            net.minecraft.world.level.pathfinder.Path path = v.getNavigation().createPath(found.get(i), 1);
            if (path != null && path.canReach()) {
                return found.get(i);
            }
        }
        return null;
    }

    /** Plants it tried and could not get to, per villager, for a while. */
    private static final Map<UUID, Map<Long, Long>> UNREACHABLE = new java.util.concurrent.ConcurrentHashMap<>();

    private static boolean skipped(VillagerEntityMCA v, BlockPos b) {
        Map<Long, Long> m = UNREACHABLE.get(v.getUUID());
        Long at = m == null ? null : m.get(b.asLong());
        return at != null && v.level().getGameTime() - at < 6000;
    }

    private static void skip(VillagerEntityMCA v, BlockPos b) {
        Map<Long, Long> m = UNREACHABLE.computeIfAbsent(v.getUUID(), k -> new java.util.concurrent.ConcurrentHashMap<>());
        if (m.size() > 64) {
            m.clear();
        }
        m.put(b.asLong(), v.level().getGameTime());
    }

    private static void gather(VillagerEntityMCA v, Promise p, String what, ServerLevel level, long now) {
        String t = term(what);
        if (!p.hasPos) {
            BlockPos best = findPlant(v, level, t);
            if (best == null) {
                failStep(v, p, "there was no " + what.replace('_', ' ') + " nearby that you could get to", now);
                return;
            }
            setPos(p, best);
        }
        BlockPos at = pos(p);
        BlockState st = level.getBlockState(at);
        if (!gatherable(level, at, st)) {
            p.hasPos = false; // someone got there first: look again
            return;
        }
        if (v.blockPosition().distSqr(at) <= 7) {
            collect(v, p, level, at, st);
            if (t.equals("meal_food") && !p.gifts.isEmpty()) {
                p.gifts.remove(p.gifts.size() - 1); // for its own meal, not a gift
            }
            next(v, p, now);
        } else if (now - p.stageSince > STAGE_LIMIT) {
            failStep(v, p, "you could not get to the " + what.replace('_', ' '), now);
        } else if (v.getNavigation().isDone() && !v.getBrain().hasMemoryValue(MemoryModuleType.WALK_TARGET) && now - p.stepUntil > 200 && p.stepUntil > 0) {
            skip(v, at); // walked as far as it could and is still not there: try another plant
            p.hasPos = false;
            p.stepUntil = 0;
        } else if (v.getNavigation().isDone() && p.stepUntil == 0) {
            p.stepUntil = now;
        } else if (mayWalk(v) && !v.getBrain().hasMemoryValue(MemoryModuleType.WALK_TARGET)) {
            v.getBrain().setMemory(MemoryModuleType.WALK_TARGET, new WalkTarget(at, 0.55F, 1));
        }
    }

    /** Takes the real thing into its pockets. Crops are replanted and berries left to grow back. */
    private static void collect(VillagerEntityMCA v, Promise p, ServerLevel level, BlockPos at, BlockState s) {
        List<ItemStack> drops;
        if (s.getBlock() instanceof CropBlock crop) {
            drops = Block.getDrops(s, level, at, null);
            level.setBlockAndUpdate(at, crop.getStateForAge(0));
        } else if (s.getBlock() instanceof net.minecraft.world.level.block.SweetBerryBushBlock) {
            drops = List.of(new ItemStack(net.minecraft.world.item.Items.SWEET_BERRIES, 2));
            level.setBlockAndUpdate(at, s.setValue(net.minecraft.world.level.block.SweetBerryBushBlock.AGE, 1));
        } else {
            drops = List.of(new ItemStack(s.getBlock().asItem()));
            level.destroyBlock(at, false, v);
        }
        if (drops.isEmpty()) {
            return;
        }
        ItemStack main = drops.get(0).copy();
        for (ItemStack d : drops) {
            ItemStack left = v.getInventory().addItem(d.copy());
            if (!left.isEmpty()) {
                Block.popResource(level, at, left);
            }
        }
        p.gifts.add(BuiltInRegistries.ITEM.getKey(main.getItem()) + "*" + Math.min(3, main.getCount()));
        p.done.add("gathered " + main.getHoverName().getString());
    }

    /** Only what it gathered for them, or its own spare food: never anything it holds for someone. */
    private static void give(VillagerEntityMCA v, Promise p, ServerPlayer to, String what) {
        String t = term(what);
        SimpleContainer inv = v.getInventory();
        boolean gave = false;
        for (String g : new ArrayList<>(p.gifts)) {
            String id = g.substring(0, g.indexOf('*'));
            if (!t.isEmpty() && !id.contains(t) && !t.equals("food") && !t.equals("it") && !t.equals("them")) {
                continue;
            }
            Item item = BuiltInRegistries.ITEM.get(ResourceLocation.parse(id));
            int left = Integer.parseInt(g.substring(g.indexOf('*') + 1));
            for (int i = 0; i < inv.getContainerSize() && left > 0; i++) {
                ItemStack s = inv.getItem(i);
                if (s.is(item)) {
                    int n = Math.min(left, Math.max(0, s.getCount() - Deals.heldTotal(v, s)));
                    if (n > 0) {
                        ItemStack out = inv.removeItem(i, n);
                        p.done.add("handed them " + out.getCount() + " " + out.getHoverName().getString());
                        Tools.handTo(to, out);
                        left -= n;
                        gave = true;
                    }
                }
            }
            p.gifts.remove(g);
        }
        if (!gave && (t.isEmpty() || t.equals("food") || t.contains("bread") || t.contains("meal") || foodMatches(v, t))) {
            int slot = foodSlot(v, t);
            if (slot >= 0) {
                ItemStack out = inv.removeItem(slot, 1);
                p.done.add("handed them " + out.getHoverName().getString());
                Tools.handTo(to, out);
                gave = true;
            }
        }
        if (!gave) {
            p.done.add("had nothing to hand them after all");
        }
        dirty = true;
    }

    private static boolean foodMatches(VillagerEntityMCA v, String t) {
        return foodSlot(v, t) >= 0;
    }

    private static int foodSlot(VillagerEntityMCA v, String t) {
        SimpleContainer inv = v.getInventory();
        int any = food(v);
        if (t.isEmpty() || t.equals("food")) {
            return any;
        }
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            FoodProperties f = s.isEmpty() ? null : s.get(DataComponents.FOOD);
            if (f != null && f.effects().isEmpty() && !s.has(DataComponents.CUSTOM_NAME) && s.getCount() > Deals.heldTotal(v, s)
                    && BuiltInRegistries.ITEM.getKey(s.getItem()).getPath().contains(t)) {
                return i;
            }
        }
        return -1;
    }

    private static void speak(VillagerEntityMCA v, Promise p, ServerPlayer to, ServerLevel level, long now) {
        p.stage = SPEAK;
        p.stageSince = now;
        dirty = true;
        String system = prompt(v, p, to);
        String user = Plans.recent(v, to);
        MinecraftServer server = level.getServer();
        WORK.execute(() -> {
            String line = null;
            try {
                String raw = Brain.complete(server, system, user, 80);
                line = raw == null ? null : Brain.cleanup(raw, v.getName().getString());
            } catch (Exception e) {
                McaAiExpansion.LOG.debug("Promise line failed", e);
            }
            String said = line == null || line.isBlank() || line.length() > 240 ? (p.failed.isEmpty() ? p.line : "") : line;
            server.execute(() -> deliver(v, p, to, said, level));
        });
    }

    private static String prompt(VillagerEntityMCA v, Promise p, ServerPlayer to) {
        StringBuilder sb = new StringBuilder("You are ").append(v.getName().getString()).append(", a villager (").append(Tools.job(v)).append("), personality ")
                .append(Personalities.describe(v)).append(". You told ").append(to.getScoreboardName()).append(" earlier, in words like: \"").append(p.line).append("\".\n");
        if (!p.failed.isEmpty()) {
            sb.append("It could not be done: ").append(p.failed).append(". Tell them so honestly and briefly.\n");
        } else if (!p.fact.isEmpty()) {
            sb.append("What set this off: ").append(p.fact).append(".\n");
        }
        if (!p.done.isEmpty()) {
            sb.append("What you have really done: ").append(String.join(", ", p.done)).append(".\n");
        }
        if (p.step + 1 < p.steps.size()) {
            sb.append("Next you will: ").append(String.join(", ", p.steps.subList(p.step + 1, p.steps.size()))).append(": tell them if they should come along.\n");
        }
        String secret = Secrets.describe(v, to);
        if (!secret.isEmpty()) {
            sb.append(secret).append("\n");
        }
        if (!Crushes.adult(v) || !Config.get(Config.POLICY_ROMANCE::get, false)) {
            sb.append("Nothing romantic or flirty.\n");
        }
        String young = Ages.voice(v);
        if (!young.isEmpty()) {
            sb.append(young).append("\n");
        }
        sb.append("Say ONE natural line, at most 22 words, as yourself. Only mention what really happened. Do not promise anything new. Reply with only your spoken words: no quotes, name, narration or brackets.");
        return sb.toString();
    }

    private static void deliver(VillagerEntityMCA v, Promise p, ServerPlayer to, String line, ServerLevel level) {
        List<Promise> list = ALL.get(v.getUUID());
        if (list == null || !list.contains(p)) {
            return;
        }
        long now = level.getGameTime();
        if (!v.isAlive() || to.hasDisconnected() || to.level() != level) {
            p.stage = GO;
            p.stageSince = now;
            dirty = true;
            return;
        }
        v.getLookControl().setLookAt(to, 30.0F, 30.0F);
        if (!line.isBlank()) {
            Speech.tell(v, Component.literal(line).withStyle(ChatFormatting.WHITE), to);
            Brain.rememberOwn(level.getServer(), v, "(You came to " + to.getScoreboardName() + " to keep your word: "
                    + (p.failed.isEmpty() ? String.join(", ", p.done) + (p.done.isEmpty() ? p.fact : "") : p.failed) + ".)", line);
        }
        p.stage = GO;
        next(v, p, now);
        if (p.step >= p.steps.size()) {
            ChatRouting.talking(to, v);
            drop(v, p, p.failed.isEmpty() ? "kept" : "could not: " + p.failed);
        } else {
            Attention.stop(v.getUUID()); // the plan goes on
        }
    }

    private static void drop(VillagerEntityMCA v, Promise p, String why) {
        List<Promise> list = ALL.get(v.getUUID());
        if (list != null && list.remove(p)) {
            dirty = true;
            if (list.isEmpty()) {
                ALL.remove(v.getUUID());
            }
            if (p.stage != WAIT) {
                Plans.label(v, "");
            }
            if (why.equals("kept") || why.startsWith("could not")) {
                Diary.add(v, (why.equals("kept") ? "you kept a promise" + (p.own ? " of your own" : "") + ": " : "you could not keep a promise (" + p.failed + "): ")
                        + (p.done.isEmpty() ? (p.fact.isBlank() ? p.does : p.fact) : String.join(", ", p.done)));
            }
            McaAiExpansion.LOG.info("[promise] {}: {} ({} {})", v.getName().getString(), why, p.when, p.does);
        }
    }

    /** A player started seeing this villager: tell them what it is doing. */
    public static void tracking(VillagerEntityMCA v, ServerPlayer player) {
        String label = Activities.get(v.getUUID());
        if (label != null && walking(v)) {
            PacketDistributor.sendToPlayer(player, new com.mcaaiexpansion.net.TalkPayloads.Activity(v.getUUID(), label));
        }
    }

    // ---- what the villager is told ----

    /** For the villager's prompt in a conversation (server thread). */
    private static final Pattern QUIET = Pattern.compile(".*\\b(how are you|how r u|how are ya|hows it going|how is it going|how have you been|how s your day|hows your day|"
            + "how was your day|what are you up to|what you up to|whatcha doing|what are you doing|whats up|what s up|wassup|you ok|you alright|are you ok|bored|"
            + "what shall we do|what should we do|what do you want to do|any plans|anything fun|comes up to talk to you)\\b.*");

    /** Not much going on: a greeting, "how are you", "need anything?". The time for an idea of its own. */
    public static boolean quiet(String msg) {
        String m = " " + ChatRouting.norm(msg == null ? "" : msg) + " ";
        return QUIET.matcher(m).matches() || Tools.QUEST_TALK.matcher(m).matches();
    }

    /** How to write the promise mark. */
    static String markRules() {
        StringBuilder sb = new StringBuilder();
        sb.append(Prompts.t("promise.marks", "- Promises: saying you will do or tell them something later does nothing unless you add a private mark to that reply: [[promise KIND WHEN | PLAN | WORDS]], " + "for example [[promise asked minutes 10 | craft:iron pickaxe; back; give:iron pickaxe; say | Here's your new pickaxe!]]. " + "KIND: asked (they asked and you agreed) or own (your own idea). WORDS: what you will say then. WHEN: now, minutes N, dawn, dusk, tomorrow, rain_stops, crop_ripe, work_done, build_done, build_stalled, materials, " + "player_near, home, errand_done, fetched, person NAME, married NAME. PLAN is whatever you come up with, as steps split by ; using: go:WHERE (a person, a village place, home, or any block " + "you can see), gather:PLANT (flowers, mushrooms, ripe crops, berries growing nearby), wait:MINUTES, eat or eat:FOOD (your own food), meal (find food, go to a table, eat), back (return to them), give:THING (what you gathered, or your spare food), " + "craft:THING (make something of your trade from what you carry; give it afterwards), say (speak to them, also mid-plan). Example: go:inn; gather:poppy; back; give:poppy; say. Be inventive with what is really around you, but you can only do those things.\n"));
        return sb.toString();
    }

    /** Does it have promises open with this player? */
    public static boolean hasOpen(VillagerEntityMCA v, ServerPlayer p) {
        List<Promise> mine = ALL.get(v.getUUID());
        if (mine == null) {
            return false;
        }
        for (Promise x : mine) {
            if (x.player.equals(p.getUUID().toString())) {
                return true;
            }
        }
        return false;
    }

    public static String promptFor(VillagerEntityMCA v, ServerPlayer p, String msg) {
        if (!enabled()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(markRules());
        sb.append(Prompts.t("promise.must_mark", "When they ask you to do or tell them something later and you agree, you MUST add the mark (asked), or it will not happen.\n"));
        List<Promise> mine = ALL.get(v.getUUID());
        if (mine != null) {
            List<String> open = new ArrayList<>();
            for (Promise x : mine) {
                if (x.player.equals(p.getUUID().toString()) && open.size() < 4) {
                    open.add("\"" + x.line + "\" (" + x.when + (x.arg.isEmpty() ? "" : " " + x.arg) + ")");
                }
            }
            if (!open.isEmpty()) {
                sb.append(Prompts.t("promise.already", "You have already promised them: {list}. Do not promise these again.", "list", String.join("; ", open))).append('\n');
            }
        }
        if (mayHaveIdea(v, p) && quiet(msg)) {
            sb.append(Prompts.t("promise.own_idea", "Not much is going on right now, so have ONE small idea of your own, fitting you, your mood and what is really around you, and offer it in this reply with the mark (own){unless}. What is around you: {around}",
                    "unless", Tools.QUEST_TALK.matcher(" " + ChatRouting.norm(msg) + " ").matches() ? Prompts.t("promise.own_idea_unless", ", unless you give them a task instead") : "",
                    "around", snapshot(v))).append(Quirks.ideaHint(v)).append("\n");
        } else {
            sb.append(Prompts.t("promise.no_own", "Do not bring up plans of your own now: stay with what they are talking about, and only promise what they ask of you.\n"));
        }
        return sb.toString();
    }

    /** What is really around it: only things it could act on. */
    static String snapshot(VillagerEntityMCA v) {
        ServerLevel level = (ServerLevel) v.level();
        List<String> out = new ArrayList<>();
        long t = level.getDayTime() % DAY;
        out.add(t < 6000 ? "morning" : t < 11000 ? "afternoon" : t < 13000 ? "evening" : "night");
        out.add(level.isRaining() ? "raining" : "dry");
        out.add(v.getResidency().getHome().isPresent() ? "you have a bed" : "no bed");
        int slot = food(v);
        if (slot >= 0) {
            out.add("you have spare " + v.getInventory().getItem(slot).getHoverName().getString());
        }
        BlockPos at = v.blockPosition();
        Set<String> plants = new java.util.TreeSet<>(), things = new java.util.TreeSet<>();
        boolean growing = false;
        for (BlockPos b : BlockPos.betweenClosed(at.offset(-8, -3, -8), at.offset(8, 3, 8))) {
            BlockState s = level.getBlockState(b);
            if (s.isAir()) {
                continue;
            }
            String name = BuiltInRegistries.BLOCK.getKey(s.getBlock()).getPath();
            if (gatherable(level, b, s)) {
                if (plants.size() < 6) {
                    plants.add(name);
                }
            } else if (s.getBlock() instanceof CropBlock) {
                growing = true;
            } else if ((Meals.furniture(s) || level.getBlockEntity(b) != null) && things.size() < 8) {
                things.add(name);
            }
        }
        if (!plants.isEmpty()) {
            out.add("you could gather: " + String.join(", ", plants));
        }
        if (growing) {
            out.add("crops still growing nearby");
        }
        if (!things.isEmpty()) {
            out.add("around you: " + String.join(", ", things));
        }
        List<String> people = new ArrayList<>();
        for (VillagerEntityMCA o : level.getEntitiesOfClass(VillagerEntityMCA.class, v.getBoundingBox().inflate(16), x -> x != v && x.isAlive())) {
            if (people.size() < 4) {
                people.add(o.getName().getString());
            }
        }
        if (!people.isEmpty()) {
            out.add("near you: " + String.join(", ", people));
        }
        Relations.home(v).ifPresent(h -> {
            Set<String> types = new java.util.TreeSet<>();
            for (Building b : h.getBuildings().values()) {
                if (types.size() < 7 && !b.getType().equals("house") && !b.getType().equals("building") && !b.getType().equals("blocked")) {
                    types.add(b.getType());
                }
            }
            if (!types.isEmpty()) {
                out.add("village places: " + String.join(", ", types));
            }
        });
        return String.join("; ", out) + ".";
    }

    // ---- saving ----

    private static final class Saved {
        Map<String, List<Promise>> promises = new HashMap<>();
        Map<String, Long> ownVillager = new HashMap<>();
        Map<String, Long> ownPlayer = new HashMap<>();
    }

    public static synchronized void load(MinecraftServer server) {
        if (file != null) {
            return;
        }
        file = server.getWorldPath(LevelResource.ROOT).resolve("data").resolve("mca_ai_expansion_promises.json");
        if (!Files.exists(file)) {
            return;
        }
        try {
            Saved s = new Gson().fromJson(Files.readString(file, StandardCharsets.UTF_8), new TypeToken<Saved>() { }.getType());
            if (s != null) {
                if (s.promises != null) {
                    s.promises.forEach((k, list) -> {
                        for (Promise p : list) {
                            if (p.stage == SPEAK) {
                                p.stage = GO; // was mid-sentence when the server stopped
                            }
                        }
                        ALL.put(UUID.fromString(k), new CopyOnWriteArrayList<>(list));
                    });
                }
                if (s.ownVillager != null) {
                    OWN_VILLAGER.putAll(s.ownVillager);
                }
                if (s.ownPlayer != null) {
                    OWN_PLAYER.putAll(s.ownPlayer);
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
        ALL.forEach((k, list) -> s.promises.put(k.toString(), new ArrayList<>(list)));
        s.ownVillager.putAll(OWN_VILLAGER);
        s.ownPlayer.putAll(OWN_PLAYER);
        try {
            com.mcaaiexpansion.Persist.write(file, new Gson().toJson(s));
        } catch (Exception ex) {
            McaAiExpansion.LOG.warn("Could not save promises", ex);
        }
    }

    public static Set<UUID> ids() {
        return new java.util.HashSet<>(ALL.keySet());
    }

    public static void forgetVillager(UUID id) {
        if (ALL.remove(id) != null) {
            dirty = true;
        }
        OWN_VILLAGER.remove(id.toString());
    }

    public static synchronized void reset() {
        ALL.clear();
        OWN_VILLAGER.clear();
        OWN_PLAYER.clear();
        file = null;
        dirty = false;
    }

    private Promises() {
    }
}
