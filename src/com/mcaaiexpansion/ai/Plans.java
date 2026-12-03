package com.mcaaiexpansion.ai;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import com.mcaaiexpansion.Config;
import com.mcaaiexpansion.McaAiExpansion;
import com.mcaaiexpansion.mixin.OpenAIChatAIAccessor;
import com.mcaaiexpansion.net.TalkPayloads;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.MoveState;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ItemParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Tuple;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.WalkTarget;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.neoforge.network.PacketDistributor;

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
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Villagers doing what they said they would. When a reply promises something ("after breakfast I'll come and find you") it
 * carries a hidden plan: the villager really goes and does it, shows it beside its name like "(Following)", and if it
 * promised to come back, walks to the player and says so in chat. Also: villagers who know a player well sometimes speak
 * first when that player arrives nearby, in the main chat, with a short AI line. Rare by design: only on arrival, with a
 * cooldown per villager and per player.
 */
public final class Plans {
    public static final class Plan {
        public String player = "";
        public String kind = "stroll";
        public String status = "";
        public String line = "";
        public int minutes = 2;
        public int stage;           // 0 going there, 1 doing it, 2 coming back
        public long started, doneAt, giveUp;
        public boolean ate;
    }

    private static final int GOING = 0, DOING = 1, RETURNING = 2;
    private static final long WALK_LIMIT = 600, EXPIRE = 18000, CALL_OUT_AFTER = 900;
    private static final Pattern MARK = Pattern.compile("\\[\\[\\s*do\\s+([a-zA-Z_]+)\\s+(\\d{1,2})\\s*\\|\\s*([^|\\]]{1,60}?)\\s*(?:\\|\\s*([^\\]]{0,180}?)\\s*)?\\]\\]");

    private static final Map<UUID, Plan> PLANS = new ConcurrentHashMap<>();
    private static final Map<UUID, Long> ARRIVING = new ConcurrentHashMap<>();
    private static final Map<String, Long> NEAR = new ConcurrentHashMap<>();
    private static final Map<String, Long> GREETED = new ConcurrentHashMap<>();
    private static final Map<UUID, Long> PLAYER_GREETED = new ConcurrentHashMap<>();
    /** villager/player -> an idea it offered when it spoke first without the note that makes it real: {line, game time} */
    private static final Map<String, Object[]> OFFERED = new ConcurrentHashMap<>();
    private static final java.util.concurrent.ThreadPoolExecutor WORK = new java.util.concurrent.ThreadPoolExecutor(1, 1, 30,
            java.util.concurrent.TimeUnit.SECONDS, new java.util.concurrent.LinkedBlockingQueue<>(4), r -> {
        Thread t = new Thread(r, "MCA AI Expansion greetings");
        t.setDaemon(true);
        return t;
    }, new java.util.concurrent.ThreadPoolExecutor.DiscardOldestPolicy());
    private static Path file;
    private static volatile boolean dirty;

    public static boolean enabled() {
        return Config.get(Config.LIFE_PLANS::get, true);
    }

    public static boolean hasPlan(String text) {
        return text != null && enabled() && MARK.matcher(MarkFix.plan(text)).find();
    }

    /** A plan "to make" something (crafting, forging, brewing...): only craft really makes it. */
    private static final Pattern MAKING = Pattern.compile("(?i)\\b(craft\\w*|mak\\w*|forg\\w*|brew\\w*|smith\\w*|bak\\w*|cook\\w*|sew\\w*|work\\w* on)\\b");
    private static final Map<UUID, Long> MADE_BACK = new ConcurrentHashMap<>();

    /** Off to make something, or just back from that: keeps the craft tool at hand. */
    public static boolean making(VillagerEntityMCA v) {
        Plan p = PLANS.get(v.getUUID());
        if (CraftJobs.busy(v) || p != null && MAKING.matcher(p.status).find()) {
            return true;
        }
        Long back = MADE_BACK.get(v.getUUID());
        return back != null && v.level().getGameTime() - back < 12000;
    }

    public static boolean active(VillagerEntityMCA v) {
        return PLANS.containsKey(v.getUUID());
    }

    /** What it is doing, for its own prompt, or null. */
    public static String status(VillagerEntityMCA v) {
        Plan p = PLANS.get(v.getUUID());
        return p == null ? null : p.stage == RETURNING ? "coming back to " + playerName(v, p) : p.status;
    }

    private static String playerName(VillagerEntityMCA v, Plan p) {
        ServerPlayer sp = player(v, p);
        return sp == null ? "someone" : sp.getScoreboardName();
    }

    private static ServerPlayer player(VillagerEntityMCA v, Plan p) {
        MinecraftServer server = v.getServer();
        return server == null ? null : server.getPlayerList().getPlayer(UUID.fromString(p.player));
    }

    /** The reply promised something (server thread). */
    public static void fromReply(VillagerEntityMCA v, ServerPlayer asker, String text) {
        if (!enabled() || !v.isAlive() || v.isGuard() || v.getVillagerBrain().getMoveState() != MoveState.MOVE
                || Contracts.has(v) || com.mcaaiexpansion.build.Builds.activeJobOf(v).isPresent() || CraftJobs.busy(v)) {
            return;
        }
        Matcher m = MARK.matcher(MarkFix.plan(text));
        if (!m.find()) {
            return;
        }
        String kind = m.group(1).toLowerCase(java.util.Locale.ROOT);
        if (!List.of("eat", "home", "wait", "stroll").contains(kind)) {
            kind = "stroll";
        }
        String status = m.group(3).replaceAll("[^\\p{L}\\p{N} ',-]", "").trim();
        if (status.isEmpty()) {
            return;
        }
        if (kind.equals("eat")) { // a proper meal: food, a table if there is one, then back
            String back = m.group(4) == null ? "" : Feelings.stripMark(m.group(4)).replaceAll("^[\"']|[\"']$", "").trim();
            Promises.meal(v, asker, Math.max(1, Math.min(5, Integer.parseInt(m.group(2)))), status.length() > 28 ? status.substring(0, 28).trim() : status, back);
            return;
        }
        Plan p = new Plan();
        p.player = asker.getUUID().toString();
        p.kind = kind;
        p.status = status.length() > 28 ? status.substring(0, 28).trim() : status;
        p.line = m.group(4) == null ? "" : Feelings.stripMark(m.group(4)).replaceAll("^[\"']|[\"']$", "").trim();
        p.minutes = Math.max(1, Math.min(5, Integer.parseInt(m.group(2))));
        p.started = v.level().getGameTime();
        p.giveUp = p.started + EXPIRE;
        PLANS.put(v.getUUID(), p);
        dirty = true;
        label(v, p.status);
        McaAiExpansion.LOG.info("[plan] {}: {} for {} min ({}){}", v.getName().getString(), p.status, p.minutes, kind,
                p.line.isEmpty() ? "" : ", then back to " + asker.getScoreboardName());
    }

    private static void end(VillagerEntityMCA v, String why) {
        if (PLANS.remove(v.getUUID()) != null) {
            dirty = true;
            ARRIVING.remove(v.getUUID());
            label(v, "");
            McaAiExpansion.LOG.info("[plan] {}: {}", v.getName().getString(), why);
        }
    }

    static void label(VillagerEntityMCA v, String text) {
        Activities.set(v.getUUID(), text);
        PacketDistributor.sendToPlayersTrackingEntity(v, new TalkPayloads.Activity(v.getUUID(), text));
    }

    /** A player started seeing this villager: tell them what it is doing. */
    public static void tracking(VillagerEntityMCA v, ServerPlayer p) {
        Plan plan = PLANS.get(v.getUUID());
        if (plan != null) {
            PacketDistributor.sendToPlayer(p, new TalkPayloads.Activity(v.getUUID(), plan.stage == RETURNING ? "Coming back" : plan.status));
        }
    }

    /** Every 40 ticks per villager (server thread); nothing to do for one without a plan. */
    public static void tick(VillagerEntityMCA v) {
        Plan p = PLANS.get(v.getUUID());
        if (p == null || !(v.level() instanceof ServerLevel level)) {
            return;
        }
        long now = level.getGameTime();
        if (now > p.giveUp) {
            end(v, "gave up on the plan");
            return;
        }
        var brain = v.getVillagerBrain();
        if (brain.getMoveState() != MoveState.MOVE || v.isGuard() || Contracts.has(v) || com.mcaaiexpansion.build.Builds.activeJobOf(v).isPresent()) {
            end(v, "dropped the plan for something else");
            return;
        }
        if (v.isSleeping() || brain.isPanicking() || Combat.fighting(v) || Attention.get(v.getUUID()) != null || Seats.sitting(v)) {
            return; // back to it afterwards
        }
        switch (p.stage) {
            case GOING -> going(v, p, level, now);
            case DOING -> doing(v, p, level, now);
            default -> returning(v, p, level, now);
        }
    }

    private static void going(VillagerEntityMCA v, Plan p, ServerLevel level, long now) {
        BlockPos dest = null;
        if (p.kind.equals("eat") || p.kind.equals("home")) {
            Optional<GlobalPos> home = v.getResidency().getHome();
            if (home.isPresent() && home.get().dimension().equals(level.dimension())) {
                dest = home.get().pos();
            }
        }
        if (dest == null || v.blockPosition().distSqr(dest) <= 9 || now - p.started > WALK_LIMIT) {
            p.stage = DOING;
            p.doneAt = now + p.minutes * 1200L;
            dirty = true;
            return;
        }
        if (!v.getBrain().hasMemoryValue(MemoryModuleType.WALK_TARGET)) {
            v.getBrain().setMemory(MemoryModuleType.WALK_TARGET, new WalkTarget(dest, 0.5F, 2));
        }
    }

    private static void doing(VillagerEntityMCA v, Plan p, ServerLevel level, long now) {
        if (p.kind.equals("eat") && !p.ate) {
            p.ate = true;
            dirty = true;
            eat(v, level);
        }
        if (now < p.doneAt) {
            return;
        }
        if (p.line.isEmpty() || player(v, p) == null) {
            end(v, "finished: " + p.status);
            return;
        }
        p.stage = RETURNING;
        dirty = true;
        ARRIVING.put(v.getUUID(), now);
        label(v, "Coming back");
    }

    /** One bite of its own spare food, if it has any: never what it holds for a player, and nothing harmful. */
    private static void eat(VillagerEntityMCA v, ServerLevel level) {
        var inv = v.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            FoodProperties food = s.isEmpty() ? null : s.get(DataComponents.FOOD);
            if (food == null || !food.effects().isEmpty() || s.has(DataComponents.CUSTOM_NAME) || s.getCount() <= Deals.heldTotal(v, s)) {
                continue;
            }
            ItemStack bite = s.copyWithCount(1);
            inv.removeItem(i, 1);
            v.heal(food.nutrition() / 2.0F);
            v.playSound(SoundEvents.GENERIC_EAT, 0.6F, 1.0F);
            level.sendParticles(new ItemParticleOption(ParticleTypes.ITEM, bite), v.getX(), v.getEyeY() - 0.2, v.getZ(), 6, 0.15, 0.1, 0.15, 0.04);
            return;
        }
    }

    private static void returning(VillagerEntityMCA v, Plan p, ServerLevel level, long now) {
        ServerPlayer to = player(v, p);
        if (to == null || to.level() != level) {
            return; // not here: keeps until they are, or the plan runs out
        }
        double d = v.distanceTo(to);
        if (d > 64) {
            return;
        }
        long since = ARRIVING.computeIfAbsent(v.getUUID(), k -> now);
        if (d <= 3.5 || d <= 20 && now - since > CALL_OUT_AFTER) { // can't get to them: calls over instead
            String line = p.line;
            end(v, "came back to " + to.getScoreboardName());
            v.getLookControl().setLookAt(to, 30.0F, 30.0F);
            if (MAKING.matcher(p.status).find() && Crafting.crafter(v) && !Crafting.madeSince(v, p.started)) {
                // it went off "to make" something but never did: the come-back line would be a lie, so it decides again with craft at hand
                MADE_BACK.put(v.getUUID(), now);
                McaAiExpansion.LOG.info("[plan] {} went off for '{}' but made nothing: asking it again with craft", v.getName().getString(), p.status);
                Brain.event(to, v, "you went off to make what " + to.getScoreboardName() + " asked for (" + p.status + ") and are back with them now, but nothing was "
                        + "actually made yet: things are only made with craft. Make it now with craft if you can and give it to them, or tell them honestly what is still missing.");
                ChatRouting.talking(to, v);
                return;
            }
            Speech.tell(v, Component.literal(line).withStyle(ChatFormatting.WHITE), to);
            Brain.rememberOwn(level.getServer(), v, "(You finished what you were doing and came back to " + to.getScoreboardName() + ", as you promised.)", line);
            ChatRouting.talking(to, v);
            return;
        }
        v.getBrain().setMemory(MemoryModuleType.WALK_TARGET, new WalkTarget(to, 0.6F, 2));
    }

    // ---- speaking first ----

    /** Every 200 ticks per villager (server thread): someone it knows well has just arrived nearby? */
    public static void greetTick(VillagerEntityMCA v) {
        if (!Config.get(Config.LIFE_GREETINGS::get, true) || Ages.babbles(v) || !(v.level() instanceof ServerLevel level) || !v.isAlive() || v.isSleeping()
                || !(level.getNearestPlayer(v, 10) instanceof ServerPlayer p) || p.isSpectator()) {
            return;
        }
        long now = level.getGameTime();
        String key = v.getUUID() + "/" + p.getUUID();
        Long seen = NEAR.put(key, now);
        if (seen != null && now - seen < 2400) {
            return; // they have been around: only an arrival counts
        }
        int hearts = Relations.hearts(v, p);
        boolean partner = v.getRelationships().isMarriedTo(p.getUUID()) || v.getRelationships().isEngagedWith(p.getUUID()) || Secrets.together(v, p);
        boolean family = Relations.family(v, p) != null;
        Diary.warm(v, p, hearts, family || partner);
        if (!partner && !family && hearts < Config.get(Config.LIFE_GREET_HEARTS::get, 50)) {
            return;
        }
        long perVillager = Config.get(Config.LIFE_GREET_MINUTES::get, 30) * 1200L, perPlayer = Config.get(Config.LIFE_GREET_PLAYER_MINUTES::get, 6) * 1200L;
        Long last = GREETED.get(key), lastAny = PLAYER_GREETED.get(p.getUUID());
        if (last != null && now - last < perVillager || lastAny != null && now - lastAny < perPlayer
                || v.getRandom().nextInt(100) >= (partner ? 50 : family ? 35 : 20)
                || ChatRouting.talkingWith(p, v) || Attention.get(v.getUUID()) != null || Combat.fighting(v) || v.getVillagerBrain().isPanicking()
                || p.containerMenu != p.inventoryMenu || Brain.token() == null || Brain.token().isBlank()) {
            return;
        }
        GREETED.put(key, now);
        PLAYER_GREETED.put(p.getUUID(), now);
        boolean idea = Promises.enabled() && Promises.mayHaveIdea(v, p) && !Ages.babbles(v);
        String system = greetingPrompt(v, p, hearts, partner, family, level, idea);
        String user = recent(v, p);
        MinecraftServer server = level.getServer();
        WORK.execute(() -> {
            try {
                String raw = Brain.complete(server, system, user, idea ? 400 : 90);
                String line = whole(raw == null ? "" : Brain.cleanup(raw, v.getName().getString()));
                if (line.isBlank() || line.length() > (idea ? 320 : 220)) {
                    return;
                }
                server.execute(() -> {
                    if (!v.isAlive() || p.hasDisconnected() || p.level() != v.level() || p.distanceTo(v) > 24) {
                        return;
                    }
                    v.getLookControl().setLookAt(p, 30.0F, 30.0F);
                    Speech.tell(v, Component.literal(line).withStyle(ChatFormatting.WHITE), p);
                    Brain.rememberOwn(server, v, "(You noticed " + p.getScoreboardName() + " nearby and spoke to them first.)", line);
                    MenuTalk.spoke(p, v); // opening the talk menu now does not greet them a second time
                    MarkFix.audit(v.getName().getString(), raw);
                    if (idea && raw != null && Promises.hasMark(raw)) {
                        Promises.fromReply(v, p, "", raw); // the idea it offered really happens
                    } else if (idea) {
                        OFFERED.put(v.getUUID() + "/" + p.getUUID(), new Object[]{line, level.getGameTime()}); // made real if they say yes
                    }
                    ChatRouting.talking(p, v);
                    McaAiExpansion.LOG.info("[greet] {} spoke first to {}", v.getName().getString(), p.getScoreboardName());
                });
            } catch (Exception e) {
                McaAiExpansion.LOG.debug("Greeting failed", e);
            }
        });
    }

    /** Only complete sentences: an answer cut off by the token limit ("Morning, D") loses its broken end, or is dropped. */
    static String whole(String line) {
        String s = line == null ? "" : line.trim();
        if (s.isEmpty() || s.matches("(?s).*[.!?\u2026\"')*]$")) {
            return s;
        }
        int end = Math.max(Math.max(s.lastIndexOf(". "), s.lastIndexOf("! ")), s.lastIndexOf("? "));
        return end > 0 ? s.substring(0, end + 1).trim() : "";
    }

    /** For its next reply: the idea it just offered, so a yes makes it happen (once, within 3 minutes). */
    static String offered(VillagerEntityMCA v, ServerPlayer p) {
        Object[] o = OFFERED.remove(v.getUUID() + "/" + p.getUUID());
        if (o == null || v.level().getGameTime() - (Long) o[1] > 3600) {
            return "";
        }
        return "You just offered them: \"" + o[0] + "\". If they say yes, make it happen now: add the promise mark (own, WHEN now) with the plan, "
                + "or use your tools (follow, eat...). If they say no, let it go.";
    }

    private static String greetingPrompt(VillagerEntityMCA v, ServerPlayer p, int hearts, boolean partner, boolean family, ServerLevel level, boolean idea) {
        long t = level.getDayTime() % 24000;
        String time = t < 1000 || t >= 23000 ? "dawn" : t < 6000 ? "morning" : t < 11000 ? "afternoon" : t < 13000 ? "evening" : "night";
        String fam = Relations.family(v, p);
        StringBuilder sb = new StringBuilder("You are ").append(v.getName().getString()).append(", a villager (").append(Tools.job(v)).append("), personality ")
                .append(Personalities.describe(v)).append(". It is ").append(time).append(". ").append(p.getScoreboardName())
                .append(" has just come near you").append(fam == null ? "" : "; they are " + fam).append(". You ").append(Relations.heartsWords(hearts)).append(".\n");
        String bond = Bonds.recall(v, p);
        if (!bond.isEmpty()) {
            sb.append(bond).append("\n");
        }
        String secret = Secrets.describe(v, p);
        if (!secret.isEmpty()) {
            sb.append(secret).append("\n");
        }
        if (!Crushes.adult(v) || family && !partner || !Config.get(Config.POLICY_ROMANCE::get, false)) {
            sb.append(Prompts.t("bg.nothing_romantic", "Nothing romantic or flirty.\n"));
        }
        String young = Ages.voice(v);
        if (!young.isEmpty()) {
            sb.append(young).append("\n");
        }
        if (idea) {
            sb.append(Prompts.t("bg.greet_idea", "You speak first, and you have ONE small idea of your own to offer them, fitting you, your mood and what is really around you: "))
                    .append(Promises.snapshot(v)).append(Quirks.ideaHint(v)).append("\n").append(Promises.markRules())
                    .append(Prompts.t("bg.greet_idea_say", "Say ONE or two short natural lines (at most 35 words) as yourself: greet them and offer your idea, then end with the mark, for example [[promise own now | gather:poppy; back; give:poppy; say | I picked this for you.]]. Write your words FIRST and the mark LAST. " + "Do not invent events between you. Apart from the mark, reply with only your spoken words: no quotes, no name, no narration."));
        } else {
            sb.append(Prompts.t("bg.greet_line", "You speak first. Say ONE short natural line (at most 18 words) as yourself: a greeting, something small on your mind, a bit of news from your day, teasing, " + "or asking them for something small. Do not promise items or actions, and do not invent events between you. Reply with only your spoken words: no quotes, " + "no name, no narration, no brackets."));
        }
        return sb.toString();
    }

    static String recent(VillagerEntityMCA v, ServerPlayer p) {
        List<Tuple<String, String>> mem = OpenAIChatAIAccessor.mcaai$memory().get(v.getUUID());
        if (mem == null) {
            return "You have not talked much yet. Say your line.";
        }
        List<String> lines = new ArrayList<>();
        synchronized (mem) {
            for (Tuple<String, String> x : mem) {
                if (!x.getB().startsWith("(")) {
                    lines.add(("user".equals(x.getA()) ? "" : "You: ") + Brain.stripActions(x.getB()));
                }
            }
        }
        List<String> last = lines.subList(Math.max(0, lines.size() - 6), lines.size());
        return "Your last talk with them:\n" + String.join("\n", last) + "\n\nSay your line now; do not simply repeat any of this.";
    }

    // ---- saving ----

    public static synchronized void load(MinecraftServer server) {
        if (file != null) {
            return;
        }
        file = server.getWorldPath(LevelResource.ROOT).resolve("data").resolve("mca_ai_expansion_plans.json");
        if (!Files.exists(file)) {
            return;
        }
        try {
            Map<String, Plan> data = new Gson().fromJson(Files.readString(file, StandardCharsets.UTF_8), new TypeToken<HashMap<String, Plan>>() { }.getType());
            if (data != null) {
                data.forEach((k, p) -> {
                    UUID id = UUID.fromString(k);
                    PLANS.put(id, p);
                    Activities.set(id, p.stage == RETURNING ? "Coming back" : p.status);
                });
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
        Map<String, Plan> out = new HashMap<>();
        PLANS.forEach((k, p) -> out.put(k.toString(), p));
        try {
            com.mcaaiexpansion.Persist.write(file, new Gson().toJson(out));
        } catch (Exception ex) {
            McaAiExpansion.LOG.warn("Could not save plans", ex);
        }
    }

    public static java.util.Set<UUID> ids() {
        return new java.util.HashSet<>(PLANS.keySet());
    }

    public static void forgetVillager(UUID id) {
        if (PLANS.remove(id) != null) {
            dirty = true;
        }
        ARRIVING.remove(id);
        Activities.set(id, "");
        String prefix = id + "/";
        NEAR.keySet().removeIf(k -> k.startsWith(prefix));
        GREETED.keySet().removeIf(k -> k.startsWith(prefix));
    }

    public static synchronized void reset() {
        PLANS.clear();
        ARRIVING.clear();
        NEAR.clear();
        GREETED.clear();
        PLAYER_GREETED.clear();
        Activities.clear();
        file = null;
        dirty = false;
    }

    private Plans() {
    }
}
