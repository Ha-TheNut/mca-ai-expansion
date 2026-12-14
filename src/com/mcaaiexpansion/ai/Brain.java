package com.mcaaiexpansion.ai;

import com.mcaaiexpansion.V;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mcaaiexpansion.ChatMemoryStore;
import com.mcaaiexpansion.Config;
import com.mcaaiexpansion.McaAiExpansion;
import net.conczin.mca.MCA;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.Messenger;
import net.conczin.mca.entity.ai.Relationship;
import net.conczin.mca.entity.ai.chatAI.ChatAIContext;
import net.conczin.mca.entity.ai.chatAI.modules.EnvironmentModule;
import net.conczin.mca.entity.ai.chatAI.modules.PersonalityModule;
import net.conczin.mca.entity.ai.chatAI.modules.PlayerModule;
import net.conczin.mca.entity.ai.chatAI.modules.RelationModule;
import net.conczin.mca.entity.ai.chatAI.modules.TraitsModule;
import net.conczin.mca.entity.ai.chatAI.modules.VillageModule;
import net.conczin.mca.entity.ai.relationship.AgeState;
import net.conczin.mca.resources.Rank;
import net.conczin.mca.server.world.data.Village;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Tuple;

import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * The smart villager brain. Replaces MCA's one-shot chat answer with a tool-calling conversation: the model sees the
 * villager's situation, can look around and act through tools (Tools), and every action passes the hard limits in
 * Policy. Runs on MCA's async chat worker thread; everything touching the world runs on the server thread.
 */
public final class Brain {
    /** The opening of every villager prompt (replaces MCA's own system prompt while the smart brain is on; config brain.systemPrompt overrides). */
    private static final String BASE_PROMPT = "You are $villager, a villager in this world, fully in character and unaware that it is a game. Talk like a real person: plain "
            + "everyday words, your own way of speaking. Keep replies short, a sentence or two, unless the moment needs more (a story, an explanation, something "
            + "they want to hear in full). Answer what was asked; ask at most one question back, and only if it fits. Now and then you may remark on something "
            + "really around you, as people do. You can be grumpy, funny, blunt or rude when it fits you. You are not an assistant and do not offer help nobody asked for.";
    private static final java.util.regex.Pattern TRADE_TALK = java.util.regex.Pattern.compile(
            ".*\\b(trade|trades|trading|sell|selling|sells|buy|buying|price|prices|cost|costs|wares|shop|stock|how much|for sale|what do you have|offers?)\\b.*");
    private static final java.util.regex.Pattern FUTURE_TALK = java.util.regex.Pattern.compile(
            ".*\\b(later|tomorrow|tonight|morning|soon|remind|let me know|tell me when|tell me if|when you|when it|once you|once it|after|bring me|come back|"
                    + "meet me|meet up|promise|next time|someday|one day|in a bit|in a while|when the|until)\\b.*");
    private static final java.util.regex.Pattern INTIMATE_TALK = java.util.regex.Pattern.compile(
            ".*\\b(baby|babies|kids?|children|start a family|a family|pregnant|bed|bedroom|cuddle\\w*|snuggle\\w*|kiss\\w*|alone together|upstairs|night together|"
                    + "make love|intimate|tonight)\\b.*");
    private static final java.util.regex.Pattern JOKE_TALK = java.util.regex.Pattern.compile(
            ".*\\b(joke|riddle|knock knock|why did|why do|why does|what do you call|what did|what do you get|how do you|guess what|pun|punchline)\\b.*");
    private static final String MCA_DEFAULT_PROMPT = "You are a Minecraft villager, fully immersed in their virtual world, unaware of its artificial nature. "
            + "You respond based on your description, your role, and your knowledge of the world. You have no knowledge of the real world, "
            + "and do not realize that you are within Minecraft. You are no assistant! You can be sarcastic, funny, or even rude when appropriate.";
    private static final Pattern NARRATION = Pattern.compile("\\*[^*]{1,300}\\*");
    private static final Pattern ACTION_NOTE = Pattern.compile("\\((?:action|actions|you did)[^)]*\\)", Pattern.CASE_INSENSITIVE);
    private static volatile boolean endpointRejectsTools;
    private static final java.util.concurrent.atomic.AtomicLong TOTAL_IN = new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.concurrent.atomic.AtomicLong TOTAL_OUT = new java.util.concurrent.atomic.AtomicLong();

    private record Context(String system, List<Tuple<String, String>> history, String speakerName, String villagerName) {
    }

    public static Optional<String> answer(ServerPlayer player, VillagerEntityMCA villager, String msg) {
        return answer(player, villager, msg, true, false);
    }

    /** A line typed in the villager's talk menu: same brain and memory as chat; the answer is shown in the menu, not chat. */
    public static Optional<String> answerInMenu(ServerPlayer player, VillagerEntityMCA villager, String msg) {
        return answer(player, villager, msg, false, false);
    }

    /** The player opened the talk menu for a fresh conversation: the villager greets them in its own words. */
    public static Optional<String> greet(ServerPlayer player, VillagerEntityMCA villager) {
        GREETING.set(true);
        try {
            return answer(player, villager, Prompts.t("opening.greeting", "{player} comes up to talk to you face to face; greet them in a sentence, in character", "player", player.getScoreboardName()), false, true);
        } finally {
            GREETING.remove();
        }
    }

    /** A greeting needs no tools and keeps its memory line short. */
    private static final ThreadLocal<Boolean> GREETING = new ThreadLocal<>();

    /** A standing order asked the villager to think about something that happened; it may speak or act. */
    /** "think" standing orders run here, not on the shared common pool (an AI request can take many seconds). */
    private static final java.util.concurrent.ThreadPoolExecutor EVENTS = new java.util.concurrent.ThreadPoolExecutor(1, 2, 30,
            java.util.concurrent.TimeUnit.SECONDS, new java.util.concurrent.ArrayBlockingQueue<>(16), r -> {
        Thread t = new Thread(r, "MCA AI Expansion thinking");
        t.setDaemon(true);
        return t;
    }, new java.util.concurrent.ThreadPoolExecutor.DiscardOldestPolicy());

    public static void event(ServerPlayer about, VillagerEntityMCA villager, String what) {
        EVENTS.execute(() -> {
            Optional<String> r = answer(about, villager, what, false, true);
            r.ifPresent(text -> about.server.execute(() -> {
                if (villager.isAlive()) {
                    com.mcaaiexpansion.ai.Speech.say(villager, Component.literal(text));
                    if (MenuTalk.talking(about, villager)) {
                        MenuTalk.refresh(about, villager); // in the talk menu (or Townstead's dialogue) too, not only in chat
                    }
                }
            }));
        });
    }

    /** Actions after which the villager goes off to do something instead of standing with the player. */
    private static final java.util.Set<String> STOPS_ATTENTION = java.util.Set.of("move_freely", "go_home", "end_conversation", "confirm_build", "start_work",
            "join_build", "guard_here", "patrol_route", "work_through_night");

    private static Optional<String> answer(ServerPlayer player, VillagerEntityMCA villager, String msg, boolean mayHandOver, boolean event) {
        if (!ready()) {
            return Optional.empty(); // no chat AI set up: no request
        }
        MinecraftServer server = player.server;
        long started = System.currentTimeMillis();
        int requests = 0;
        long tokensIn = 0, tokensOut = 0;
        ChatMemoryStore.load(server);
        if (Ages.babbles(villager)) { // a baby: no AI, only MCA's baby words, the same as when you interact with it
            if (event) {
                return Optional.empty();
            }
            boolean greets = Boolean.TRUE.equals(GREETING.get());
            try {
                String line = onServer(server, () -> Ages.babble(villager, greets ? "hello there" : msg));
                remember(server, villager, greets ? "(Greeting: " + msg + ".)" : player.getScoreboardName() + ": " + msg, line);
                McaAiExpansion.LOG.info("[villager talk] {} is a baby and babbles: {}", villager.getName().getString(), line);
                return Optional.of(line);
            } catch (Exception e) {
                return Optional.empty();
            }
        }
        boolean asleep;
        try {
            asleep = onServer(server, () -> com.mcaaiexpansion.V.asleep(villager));
        } catch (Exception e) {
            asleep = false;
        }
        if (asleep) { // fast asleep: no conversation (and no AI request) until they are up
            if (event) {
                return Optional.empty();
            }
            McaAiExpansion.LOG.info("[villager talk] {} is asleep", villager.getName().getString());
            return Optional.of(Prompts.t("asleep.reply", "*Zzz...*"));
        }
        net.conczin.mca.Config mca = net.conczin.mca.Config.getInstance();
        String endpoint = pick(Config.BRAIN_ENDPOINT, mca.villagerChatAIEndpoint);
        String model = pick(Config.BRAIN_MODEL, mca.villagerChatAIModel);
        String token = token();
        int timeout = Config.get(Config.BRAIN_TIMEOUT_SECONDS::get, 30);
        int maxRounds = Config.get(Config.BRAIN_MAX_TOOL_ROUNDS::get, 4);
        int maxTokens = Config.get(Config.BRAIN_MAX_TOKENS::get, 0);
        boolean logTools = Config.get(Config.BRAIN_LOG_TOOLS::get, true);

        Context c;
        try {
            final boolean greeting = Boolean.TRUE.equals(GREETING.get()); // read here: the lambda runs on the server thread
            final java.util.Set<String> allowed = onServer(server, () -> {
                if (!greeting && !event) {
                    Secrets.talked(villager, player, msg); // a spouse who knows turns cold
                    AddonInfo.questsTalked(player, villager); // MCA Quests: a talk counts for its "talk to ..." objectives
                    Meals.heard(villager, player, msg); // the answer to "may I eat your food?"
                    Dates.talked(villager, player);
                    Follows.talked(villager, player);
                    Deals.heard(villager, player, msg); // talk of pay or a job: what they hand over next is part of the deal, not a gift
                }
                // what was asked a moment ago still counts ("become a guard" ... "I'm the monarch, obey"): tools follow the topic
                java.util.Set<String> a = greeting ? new java.util.HashSet<>() : Tools.relevant(villager, player, event ? msg : msg + " " + recentAsks(villager), event);
                if (!greeting && MenuTalk.talking(player, villager)) {
                    a.add("mca_action"); // MCA's own interactions need the menu open to show their prompts
                }
                if (!greeting && !event && Crushes.loveTalk(msg)) {
                    a.add(Crushes.LOVE_TALK); // only then is the village's gossip looked at and put in the prompt
                }
                if (!greeting && !event) {
                    a.add(Feelings.MARK_KEY); // every reply judges how the message felt, in the reply itself
                }
                return a;
            });
            relevantTools.set(allowed);
            c = onServer(server, () -> buildContext(player, villager, allowed, msg));
        } catch (Exception e) {
            McaAiExpansion.LOG.warn("Could not build the villager prompt", e);
            return Optional.empty();
        }
        ToolContext tctx = new ToolContext(villager, player);
        String userLine = Boolean.TRUE.equals(GREETING.get()) ? Prompts.t("opening.greeting_wrap", "(Greeting: {msg}.)", "msg", msg)
                : event ? Prompts.t("opening.event_wrap", "(Not a player message: {msg}. React in a few words if it matters, using your tools if needed. If it needs nothing, reply with an empty message.)", "msg", msg)
                : c.speakerName() + ": " + msg;

        JsonArray messages = new JsonArray();
        messages.add(message("system", c.system()));
        for (Tuple<String, String> t : c.history()) {
            messages.add(message("user".equals(t.getA()) ? "user" : "assistant", t.getB()));
        }
        boolean marks = relevantTools.get() != null && relevantTools.get().contains(Feelings.MARK_KEY);
        messages.add(message("user", marks ? userLine + Prompts.t("opening.feel_reminder", Feelings.REMINDER) : userLine));
        if (Config.get(Config.BRAIN_DUMP_PROMPTS::get, false)) {
            dumpPrompt(server, c, messages, relevantTools.get());
        }

        List<String> actions = new ArrayList<>();
        String text = null;
        String feelMark = null;
        String planMark = null;
        String promiseMark = null;
        String dateMark = null;
        boolean nudged = false;
        try {
            for (int round = 0; ; round++) {
                boolean allowTools = !endpointRejectsTools && round < maxRounds;
                JsonObject body = new JsonObject();
                body.addProperty("model", model);
                body.add("messages", messages);
                if (maxTokens > 0) {
                    body.addProperty("max_tokens", maxTokens);
                }
                if (!endpointRejectsTools && relevantTools.get() != null && !relevantTools.get().isEmpty()) {
                    body.add("tools", toolDefs(relevantTools.get()));
                    body.addProperty("tool_choice", allowTools ? "auto" : "none");
                }
                JsonObject res;
                try {
                    requests++;
                    res = LlmClient.post(endpoint, token, body, timeout);
                } catch (LlmClient.LlmException e) {
                    if (!endpointRejectsTools && e.status == 400 && e.getMessage().toLowerCase().contains("tool")) {
                        McaAiExpansion.LOG.warn("The chat AI endpoint rejected tools ({}); villagers will only talk, not act.", e.getMessage());
                        endpointRejectsTools = true;
                        round--;
                        continue;
                    }
                    throw e;
                }
                try {
                    JsonObject usage = res.getAsJsonObject("usage");
                    tokensIn += usage.get("prompt_tokens").getAsLong();
                    tokensOut += usage.get("completion_tokens").getAsLong();
                } catch (Exception ignored) {
                    // endpoint without usage
                }
                JsonObject m = res.getAsJsonArray("choices").get(0).getAsJsonObject().getAsJsonObject("message");
                String content = m.has("content") && m.get("content").isJsonPrimitive() ? m.get("content").getAsString() : "";
                if (marks && Dates.hasMark(content)) {
                    dateMark = content;
                }
                if (marks && Promises.hasMark(content)) {
                    promiseMark = content;
                }
                if (marks && Plans.hasPlan(content)) {
                    planMark = content;
                }
                if (marks && Feelings.hasMark(content)) {
                    feelMark = content;
                }
                JsonArray calls = m.has("tool_calls") && m.get("tool_calls").isJsonArray() ? m.getAsJsonArray("tool_calls") : null;
                if (calls == null || calls.isEmpty() || !allowTools) {
                    if (!event && !nudged && !actions.isEmpty() && Feelings.stripMark(content).isBlank()) {
                        nudged = true; // it acted but said nothing: one more turn for its words
                        if (!content.isBlank()) {
                            messages.add(message("assistant", content));
                        }
                        messages.add(message("user", "(Now say your reply to " + c.speakerName() + " in a few words, as yourself" + (marks ? ", ending with the feeling mark" : "") + ".)"));
                        continue;
                    }
                    text = content;
                    MarkFix.audit(c.villagerName(), content); // marks nobody could read show up in the log
                    break;
                }
                JsonObject echo = new JsonObject();
                echo.addProperty("role", "assistant");
                if (!content.isBlank()) { // omitted (not null) when the model only called tools
                    echo.addProperty("content", content);
                }
                echo.add("tool_calls", calls);
                messages.add(echo);
                for (JsonElement el : calls) {
                    JsonObject call = el.getAsJsonObject();
                    String id = call.has("id") ? call.get("id").getAsString() : "call";
                    JsonObject fn = call.getAsJsonObject("function");
                    String name = fn.get("name").getAsString();
                    JsonObject args;
                    try {
                        String raw = fn.has("arguments") ? fn.get("arguments").getAsString() : "{}";
                        args = raw.isBlank() ? new JsonObject() : JsonParser.parseString(raw).getAsJsonObject();
                    } catch (Exception ex) {
                        args = new JsonObject();
                    }
                    String result = runTool(server, tctx, name, args);
                    if (logTools) {
                        McaAiExpansion.LOG.info("[brain] {} -> {}({}) = {}", c.villagerName(), name, args, result);
                    }
                    if (!name.startsWith("look") && !name.startsWith("check")) {
                        actions.add(name + (result.startsWith("refused") ? " (refused)" : ""));
                    }
                    JsonObject toolMsg = new JsonObject();
                    toolMsg.addProperty("role", "tool");
                    toolMsg.addProperty("tool_call_id", id);
                    toolMsg.addProperty("content", result);
                    messages.add(toolMsg);
                }
                if (tctx.handOver().get() != null) {
                    break; // the other villager answers; no need to ask this one again
                }
            }
        } catch (Exception e) {
            McaAiExpansion.LOG.warn("Villager AI request failed: {}", e.getMessage());
            server.execute(() -> player.displayClientMessage(failure(player, e), false));
            return Optional.empty();
        }

        if (promiseMark != null) {
            final String promise = promiseMark;
            server.execute(() -> Promises.fromReply(villager, player, msg, promise));
        }
        if (planMark != null) {
            final String plan = planMark;
            server.execute(() -> Plans.fromReply(villager, player, plan));
        }
        if (feelMark != null) {
            final String mark = feelMark;
            server.execute(() -> Feelings.fromReply(villager, player, mark));
        }
        if (!event) {
            int asked = (int) actions.stream().filter(a -> !a.startsWith("feel") && !a.startsWith("eat") && !a.startsWith("end_conversation") && !a.startsWith("move_freely") && !a.startsWith("lead_to")
                    && !Feelings.businessTool(a)).count();
            if (asked > 0) {
                server.execute(() -> Feelings.asked(villager, player, asked)); // requests wear down patience (MCA's fatigue); plain talk never does
            }
        }
        boolean dateStart = dateMark != null && Dates.wantsStart(dateMark);
        if (!event && dateStart && !actions.contains("follow") && !actions.contains("follow (refused)") && !actions.contains("lead_to")) {
            String done = runTool(server, tctx, "follow", new JsonObject());
            actions.add("follow" + (done.startsWith("refused") ? " (refused)" : ""));
        }
        if (!event && !actions.contains("follow") && !actions.contains("follow (refused)") && !actions.contains("lead_to") && Tools.asksToFollow(msg) && Tools.agreesToFollow(text)) {
            String done = runTool(server, tctx, "follow", new JsonObject());
            McaAiExpansion.LOG.info("[brain] {} said yes to following but did not call follow -> follow = {}", c.villagerName(), done);
            actions.add("follow" + (done.startsWith("refused") ? " (refused)" : ""));
        }
        if (!event) {
            if ((actions.contains("follow") || actions.contains("lead_to")) && (dateStart || Tools.asksToFollow(msg) && Dates.talkedOfDate(c.history(), msg))) {
                server.execute(() -> Dates.start(villager, player));
            }
            if (dateMark != null && Dates.wantsEnd(dateMark)) {
                server.execute(() -> Dates.endByVillager(villager, player));
            }
        }
        if (!event && actions.stream().noneMatch(a -> a.startsWith("lead_to")) && Tools.callsOffWalk(msg)) {
            server.execute(() -> Lead.calledOff(villager, player)); // whether or not it thought of an action for it
        } else if (!event && actions.stream().noneMatch(a -> a.startsWith("lead_to")) && Tools.saysItLeads(text)) {
            final String said = text;
            String place;
            try {
                // only where it clearly means going there: they asked to be led, or the two are on a date ("I'll show you" may be about its wares)
                place = onServer(server, () -> Tools.asksToBeLed(msg) || dateStart || Dates.with(villager, player)
                        ? java.util.stream.Stream.of(said, msg).map(x -> Places.mentioned(villager, x)).filter(x -> !x.isEmpty()).findFirst().orElse("somewhere nice") : null);
            } catch (Exception e) {
                place = null;
            }
            if (place != null) {
                JsonObject to = new JsonObject();
                to.addProperty("place", place);
                String done = runTool(server, tctx, "lead_to", to);
                McaAiExpansion.LOG.info("[brain] {} said it would lead the way but did not call lead_to -> lead_to({}) = {}", c.villagerName(), place, done);
                actions.add("lead_to" + (done.startsWith("refused") ? " (refused)" : ""));
            }
        }
        if (!event && Tools.asksToStopFollowing(msg)) {
            boolean stopped = actions.stream().anyMatch(a -> a.startsWith("move_freely") || a.startsWith("stay_here"));
            boolean following;
            try {
                following = onServer(server, () -> Follows.following(villager, player));
            } catch (Exception e) {
                following = false;
            }
            // "follow me to the build and then stop following": just started following on purpose, so not now
            if (following && !stopped && !actions.contains("follow") && !Tools.refusesStop(text)) {
                JsonObject keep = new JsonObject();
                keep.addProperty("keep_orders", true);
                String done = runTool(server, tctx, "move_freely", keep);
                McaAiExpansion.LOG.info("[brain] {} was told to stop following and did not -> move_freely = {}", c.villagerName(), done);
                actions.add("move_freely");
            }
            if (Tools.plural(msg)) {
                server.execute(() -> stopOthers(server, villager, player, msg));
            }
        }
        if (!event && actions.stream().noneMatch(a -> a.startsWith("claim_bed")) && Tools.offersBed(msg, c.history()) && Tools.acceptsBed(text)) {
            boolean homeless;
            try {
                homeless = onServer(server, () -> Beds.homeless(villager));
            } catch (Exception e) {
                homeless = false;
            }
            if (homeless) {
                String done = runTool(server, tctx, "claim_bed", new JsonObject());
                McaAiExpansion.LOG.info("[brain] {} took the bed it was given but did not claim it -> claim_bed = {}", c.villagerName(), done);
                actions.add("claim_bed" + (done.startsWith("refused") ? " (refused)" : ""));
            }
        }
        if (!event && actions.isEmpty() && Tools.isRelease(msg)) {
            // a guess from the words: it only ends following and waiting, never paid work, a build or orders
            // ("you can stop following me now, get to work!" once cancelled a job that had just been paid for).
            // Only a plain dismissal with no mention of work drops this player's orders too.
            JsonObject keep = new JsonObject();
            keep.addProperty("keep_orders", !Tools.isFullRelease(msg));
            String done = runTool(server, tctx, "move_freely", keep);
            McaAiExpansion.LOG.info("[brain] {}: \"{}\" sounded like a release and no action was taken -> move_freely = {}",
                    c.villagerName(), msg, done);
            actions.add("move_freely");
        }
        VillagerEntityMCA other = tctx.handOver().get();
        if (other != null && mayHandOver && !event) {
            McaAiExpansion.LOG.info("[brain] {} handed the message to {}", c.villagerName(), other.getName().getString());
            Optional<String> theirs = answer(player, other, msg, false, false);
            theirs.ifPresent(r -> server.execute(() -> {
                if (other.isAlive()) {
                    other.getLookControl().setLookAt(player, 30.0F, 30.0F);
                    com.mcaaiexpansion.ai.Speech.say(other, Component.literal(r));
                }
            }));
            return Optional.empty();
        }
        if (event) {
            // not part of a conversation
        } else if (ChatRouting.isFarewell(msg) || text != null && ChatRouting.isFarewell(Feelings.stripMark(text))
                || actions.stream().anyMatch(a -> a.startsWith("end_conversation"))) {
            server.execute(() -> ChatRouting.endTalk(player, villager)); // a goodbye from either side: back to its day, no trailing after them
        } else {
            boolean sentOff = planMark != null || actions.stream().anyMatch(a -> !a.endsWith("(refused)") && STOPS_ATTENTION.contains(a));
            server.execute(() -> {
                ChatRouting.talking(player, villager);
                if (sentOff) {
                    Attention.stop(villager.getUUID()); // sent off or set to work in this very message: do not come back over and stand there
                }
            });
        }
        String reply = cleanup(text == null ? "" : text, c.villagerName(), Config.get(Config.LIFE_ROLEPLAY::get, true) && Crushes.adult(villager));
        String echoed = c.speakerName() + ": " + msg;
        if (reply.startsWith(echoed)) {
            reply = reply.substring(echoed.length()).trim();
        } else if (reply.startsWith(msg) && reply.length() > msg.length() + 3) {
            reply = reply.substring(msg.length()).trim();
        } else if (reply.regionMatches(true, 0, c.speakerName() + ":", 0, c.speakerName().length() + 1)) {
            reply = reply.substring(c.speakerName().length() + 1).trim(); // "Master_Nut: ..." label only
        }
        long totalIn = TOTAL_IN.addAndGet(tokensIn), totalOut = TOTAL_OUT.addAndGet(tokensOut);
        McaAiExpansion.LOG.info("[brain] {} answered in {} ms ({} request{}, {} tokens in / {} out; since start {} in / {} out)",
                c.villagerName(), System.currentTimeMillis() - started, requests, requests == 1 ? "" : "s", tokensIn, tokensOut, totalIn, totalOut);
        if (reply.isEmpty() && actions.isEmpty()) {
            return Optional.empty();
        }
        remember(server, villager, userLine, reply + (actions.isEmpty() ? "" : " (actions: " + String.join(", ", actions) + ")"));
        if (!event) {
            final String said = reply;
            server.execute(() -> ActionEffects.apply(villager, player, said)); // *actions* really happen when the game can do them
        }
        if (!event) {
            server.execute(() -> Bonds.exchanged(server, villager, player)); // now and then: rewrite the lasting memories
        }
        return reply.isEmpty() ? Optional.empty() : Optional.of(reply);
    }

    // ---- prompt ----

    private static final ThreadLocal<ServerPlayer> CURRENT_PLAYER = new ThreadLocal<>();
    private static final ThreadLocal<String> CURRENT_SAID = new ThreadLocal<>();

    private static Context buildContext(ServerPlayer player, VillagerEntityMCA villager, java.util.Set<String> tools, String said) {
        CURRENT_PLAYER.set(player);
        CURRENT_SAID.set(said);
        try {
            return buildContext0(player, villager, tools, said);
        } finally {
            CURRENT_PLAYER.remove();
            CURRENT_SAID.remove();
        }
    }

    private static final Map<String, String> JOB_WORK = Map.ofEntries(
            Map.entry("weaponsmith", "you forge swords, axes and other weapons"), Map.entry("toolsmith", "you make tools"),
            Map.entry("armorer", "you make and mend armour"), Map.entry("fletcher", "you make bows, crossbows and arrows"),
            Map.entry("leatherworker", "you work leather: armour, saddles, bags"), Map.entry("butcher", "you prepare and sell meat"),
            Map.entry("farmer", "you grow and harvest crops"), Map.entry("fisherman", "you catch and sell fish"),
            Map.entry("shepherd", "you keep sheep and make wool and dyes"), Map.entry("librarian", "you keep the books and sell enchanted ones"),
            Map.entry("cleric", "you heal and brew potions"), Map.entry("cartographer", "you make maps"),
            Map.entry("mason", "you cut and sell stone"), Map.entry("guard", "you keep the village safe with a sword"),
            Map.entry("archer", "you keep the village safe with a bow"),
            Map.entry("adventurer", "you are a wanderer passing through, not settled in a village. When you agree to stay, call change_job right then: you join the village there and then (no bed or trade needed first; the village gives you a bed). Name the trade you want (fisherman, farmer, guard...: you take it up if there is a free workstation nearby), or none to join and take up whatever work you find"),
            Map.entry("mercenary", "you fight for hire"), Map.entry("cultist", "you belong to a strange cult"));

    /** "Your job: weaponsmith (apprentice): you forge swords..." so a villager never forgets what it does for a living. */
    static String jobLine(VillagerEntityMCA v) {
        String job = Tools.job(v);
        if (v.isBaby()) {
            return Prompts.t("self.job_child", "You are a child, too young for a job.");
        }
        if (job.equals("no job") || job.equals("unknown")) {
            return Prompts.t("self.job_none", "You have no job at the moment.");
        }
        String[] ranks = {"novice", "apprentice", "journeyman", "expert", "master"};
        int lvl = Math.max(1, Math.min(5, v.getVillagerData().getLevel()));
        String work = JOB_WORK.get(job);
        if (work != null) {
            work = Prompts.t("job." + job, work);
        }
        return Prompts.t("self.job", "Your job: {job} ({rank}){work}. It is who you are; never say it is somebody else's job. This is your job now: if earlier talk shows another trade, you had that before and lost it.", "job", job.replace('_', ' '),
                "rank", ranks[lvl - 1], "work", work == null ? "" : ": " + work);
    }

    /** The API key: the Player2 login when that is the endpoint, else brain.token if set (a local server), else MCA's villagerChatAIToken. */
    public static String token() {
        if (Player2.key() != null && Player2Api.online(pick(Config.BRAIN_ENDPOINT, net.conczin.mca.Config.getInstance().villagerChatAIEndpoint))) {
            return Player2.key();
        }
        String own = Config.get(Config.BRAIN_TOKEN::get, "");
        String mca = net.conczin.mca.Config.getInstance().villagerChatAIToken;
        return own != null && !own.isBlank() ? own.trim() : mca == null ? "" : mca;
    }

    private static volatile Boolean lastReady;

    /**
     * Is the chat AI set up? MCA's chat AI has to be switched on (/mca chatAI) and there has to be a key to send, or the
     * endpoint is a server on this computer or network (Ollama, LM Studio, Player2) that needs none. Until then villagers
     * are plain MCA: MCA's own Talk menu and chat, and this mod makes no AI requests at all.
     */
    public static boolean ready() {
        net.conczin.mca.Config mca = net.conczin.mca.Config.getInstance();
        boolean ready = mca.enableVillagerChatAI && (!token().isBlank() || local(pick(Config.BRAIN_ENDPOINT, mca.villagerChatAIEndpoint)));
        if (!Boolean.valueOf(ready).equals(lastReady)) {
            lastReady = ready;
            if (ready) {
                McaAiExpansion.LOG.info("Chat AI is set up: smart villagers on");
            } else {
                McaAiExpansion.LOG.info("Chat AI is not set up ({}): villagers act as plain MCA until it is (/mca chatAI <model> <endpoint> <key>)",
                        mca.enableVillagerChatAI ? "no API key" : "MCA's chat AI is off");
            }
        }
        return ready;
    }

    private static boolean local(String endpoint) {
        try {
            String h = java.net.URI.create(endpoint.trim()).getHost();
            if (h == null) {
                return false;
            }
            h = h.toLowerCase(java.util.Locale.ROOT);
            if (h.equals("localhost") || h.equals("127.0.0.1") || h.equals("[::1]") || h.equals("::1") || h.endsWith(".local")
                    || h.startsWith("10.") || h.startsWith("192.168.")) {
                return true;
            }
            if (h.startsWith("172.")) {
                String[] p = h.split("\\.");
                int b = p.length > 1 ? Integer.parseInt(p[1]) : -1;
                return b >= 16 && b <= 31;
            }
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    /** The red line a player sees when a request fails: a refused key is explained to operators, others get the in-character line. */
    static Component failure(ServerPlayer player, Exception e) {
        int status = e instanceof LlmClient.LlmException le ? le.status : 0;
        String player2 = Player2.failure(status);
        String key = !player.hasPermissions(2) && !player.server.isSingleplayerOwner(player.getGameProfile()) ? "mca_ai_expansion.error.generic"
                : player2 != null ? player2
                : status == 401 || status == 403 ? "mca_ai_expansion.error.key" : "mca_ai_expansion.error.detail";
        return Component.translatable(key, e.getMessage()).withStyle(ChatFormatting.RED);
    }

    private static Context buildContext0(ServerPlayer player, VillagerEntityMCA villager, java.util.Set<String> tools, String said) {
        net.conczin.mca.Config mca = net.conczin.mca.Config.getInstance();
        String speaker = player.getScoreboardName();
        String vname = villager.getName().getString();

        // forget old conversations, like MCA (memory.forgetAfterDays)
        UUID id = villager.getUUID();
        long now = villager.level().getGameTime();
        Map<UUID, List<Tuple<String, String>>> memory = com.mcaaiexpansion.ChatMemory.memory();
        Map<UUID, Long> last = com.mcaaiexpansion.ChatMemory.lastInteractions();
        if (now - last.getOrDefault(id, 0L) > 24000L * Config.get(Config.MEMORY_DAYS::get, 7)) {
            memory.remove(id);
        }
        List<Tuple<String, String>> mem = memory.computeIfAbsent(id, k -> new LinkedList<>());
        List<Tuple<String, String>> history;
        synchronized (mem) {
            history = List.copyOf(mem);
        }

        StringBuilder sb = new StringBuilder();
        String base = Config.get(Config.BRAIN_SYSTEM_PROMPT::get, "");
        sb.append((base == null || base.isBlank() ? Prompts.t("opening.base", BASE_PROMPT) : base).replace("$villager", vname)).append('\n');
        Village village = Village.findNearest(villager).orElse(null);
        try {
            String bg = villager.getChatAIPrompt(); // MCA's backstory for this villager
            if (bg != null && !bg.isBlank()) {
                sb.append(Prompts.t("opening.background", "Your background: {text}", "text", bg.trim())).append('\n');
            }
            String pc = net.conczin.mca.server.world.data.PlayerSaveData.get(player).getChatAIPrompt();
            if (pc != null && !pc.isBlank()) {
                sb.append(Prompts.t("opening.about_player", "About {player}: {text}", "player", speaker, "text", pc.trim())).append('\n');
            }
            String vc = village == null ? null : village.getChatAIPrompt();
            if (vc != null && !vc.isBlank()) {
                sb.append(Prompts.t("opening.about_village", "About your village: {text}", "text", vc.trim())).append('\n');
            }
        } catch (Throwable ignored) {
            // MCA changed
        }
        sb.append(jobLine(villager)).append('\n');
        List<String> lines = new ArrayList<>();
        try {
            VillageModule.apply(lines, villager, player);
            EnvironmentModule.apply(lines, villager, player);
        } catch (Throwable t) {
            McaAiExpansion.LOG.debug("An MCA prompt module failed", t);
        }
        for (String l : lines) {
            String line = l.replace("$player", speaker).replace("$villager", vname).replace(vname + " lives", "You live").replace(" biom.", " biome.").trim();
            if (!line.isEmpty()) {
                sb.append(line).append('\n');
            }
        }
        AgeState age = villager.getAgeState();
        if (age == AgeState.BABY || age == AgeState.TODDLER || age == AgeState.CHILD) {
            sb.append(Prompts.t("opening.child", "You are a child: never flirt or talk romantically.")).append('\n');
            String young = Ages.limits(villager);
            if (!young.isEmpty()) {
                sb.append(young).append('\n');
            }
        } else if (Relationship.IS_RELATIVE.test(villager, player)) {
            sb.append(Prompts.t("opening.family", "They are family: nothing flirty or romantic, ever.")).append('\n');
        }
        String lang = MCA.language == null || MCA.language.isBlank() || MCA.language.equals("null") ? "English" : MCA.language;
        sb.append(Prompts.t("opening.language", "Reply in the language the player uses ({lang} if unsure).", "lang", lang)).append("\n\n");

        // the expansion's part
        int hearts = Relations.hearts(villager, player);
        Rank rank = Relations.rank(villager, player);
        String fam = Relations.family(villager, player);
        int mood = Relations.mood(villager);
        sb.append(Prompts.t("self.status", "Your name is {name}. Right now: health {health}/{max}, holding {holding}, {doing}, mood {mood}.",
                "name", vname, "health", (int) villager.getHealth(), "max", (int) villager.getMaxHealth(), "holding", Tools.stack(villager.getMainHandItem()),
                "doing", Tools.doing(villager), "mood", Relations.moodWords(mood))).append('\n');
        String body = AddonInfo.needs(villager); // other addons' needs (Townstead)
        if (!body.isEmpty()) {
            sb.append(body).append('\n');
        }
        sb.append(AddonInfo.awareness(villager, player)); // Capitals' realm, Townstead's calendar and skills
        if (Music.loaded()) { // Immersive Melodies: what the villager can play, or that it cannot
            net.minecraft.world.item.ItemStack inst = Music.instrumentOf(villager);
            sb.append(inst.isEmpty()
                    ? Prompts.t("addons.no_instrument", "You have no musical instrument, so you cannot play music (someone could give you one).")
                    : Prompts.t("addons.instrument", "You carry a {instrument} and can play tunes on it (play_song). Tunes you know: {songs}.",
                    "instrument", inst.getHoverName().getString(), "songs", Music.list())).append('\n');
        }
        String mind = Concerns.prompt(villager.getUUID()); // other addons' scripted chatter, kept in mind instead of said
        if (!mind.isEmpty()) {
            sb.append(mind).append('\n');
        }
        String shown = AddonItems.note(player.getMainHandItem());
        if (!shown.isEmpty()) {
            sb.append(player.getScoreboardName()).append(" is holding ").append(player.getMainHandItem().getHoverName().getString())
                    .append(" (").append(shown).append(").\n");
        }
        sb.append(Prompts.t("self.personality", "Your personality: {personality}.", "personality", personality(villager))).append('\n');
        sb.append(Prompts.t("self.undertone", "Your personality is an undertone, not a script: it shows now and then, and above all in how you face big moments and decisions "
                + "(asked whether a plan will work, a gloomy villager doubts it; before a fight an anxious one worries). Most of what you say is ordinary, "
                + "natural talk: do not bring up or act out your personality or traits in every reply, and rarely two replies running. "
                + "Keep the talk moving: do not bring back a topic you already raised in the conversation below (the weather, a worry, your dream, a quirk) "
                + "unless they bring it up; when the talk is open, say something new from your own life instead.")).append('\n');
        String traits = Quirks.traits(villager);
        if (!traits.isEmpty()) {
            sb.append(traits).append('\n');
        }
        String quirks = Quirks.prompt(villager);
        if (!quirks.isEmpty()) {
            sb.append(quirks).append('\n');
        }
        String where = Relations.shelter(villager);
        if (!where.isEmpty()) {
            sb.append(where).append('\n');
        }
        String bench = CraftJobs.describe(villager);
        if (!bench.isEmpty()) {
            sb.append(bench).append('\n');
        }
        String ride = Mounts.describe(villager);
        if (!ride.isEmpty()) {
            sb.append(ride).append('\n');
        }
        String sick = Relations.sickness(villager);
        if (!sick.isEmpty()) {
            sb.append(sick).append("\n");
        }
        String rests = Infirmary.describe(villager);
        if (!rests.isEmpty()) {
            sb.append(rests).append("\n");
        }
        if (Relations.healer(villager)) {
            sb.append(Relations.HEALER_KNOWLEDGE).append("\n");
        }
        if (villager.isGuard()) {
            sb.append(Tools.guardKit(villager)).append("\n");
        }
        if (tools.contains("offer_work")) {
            String saved = SavedAreas.names(player);
            if (!saved.isEmpty()) {
                sb.append(Prompts.t("self.work_areas", "Work areas {player} has saved (hire for them by name with offer_work area=...): {list}.", "player", speaker, "list", saved)).append('\n');
            }
        }
        String held = Deals.describe(villager, player);
        if (!held.isEmpty()) {
            sb.append(held).append("\n");
        }
        String contract = Contracts.describe(villager);
        if (!contract.isEmpty()) {
            sb.append(contract).append("\n");
        }
        if ("mercenary".equals(Tools.job(villager))) {
            sb.append(Prompts.t("self.mercenary", "You are a mercenary, hired for emeralds: while your paid time lasts you follow, fight and work for whoever asks, within reason, "
                    + "and when it runs out you move on.")).append('\n');
        }
        if (Beds.homeless(villager) && !villager.isBaby()) {
            sb.append(Prompts.t("self.homeless", "You have no bed or home of your own. Privately you would love one, but you do not go on about it: only mention it when it fits, "
                    + "for example when asked what you want, how you are, or where you sleep. If someone gives you a bed, take it gladly (claim_bed).")).append('\n');
        }
        String gifts = Gifts.summary(villager);
        if (!gifts.isEmpty()) {
            sb.append(gifts).append('\n');
        }
        String thrown = Duties.collectThrown(villager, player, 4.0);
        Payments.Paid paid = Payments.peek(villager, player.getUUID());
        if (paid != null) {
            sb.append(Prompts.t("self.received", "You have just received {what} from {player} (worth {worth}){ground}. It is yours now; if it was their side of a barter you agreed, give your side with give_item in_exchange.",
                    "what", paid.what(), "player", speaker, "worth", Worth.words(paid.worth()),
                    "ground", thrown.isEmpty() ? "" : Prompts.t("self.received_ground", ", picked up from the ground just now"))).append('\n');
        }
        String crush = Crushes.own(villager, player);
        if (!crush.isEmpty()) {
            sb.append(crush).append("\n");
        }
        String secret = Secrets.describe(villager, player);
        if (!secret.isEmpty()) {
            sb.append(secret).append("\n");
        }
        String loyal = Loyalty.prompt(villager, player);
        if (!loyal.isEmpty()) {
            sb.append(loyal).append("\n");
        }
        sb.append(Meals.pantry(villager, player)).append("\n");
        String bond = Bonds.recall(villager, player);
        if (!bond.isEmpty()) {
            sb.append(bond).append("\n");
        }
        String life = Diary.prompt(villager, player);
        if (!life.isEmpty()) {
            sb.append(life).append("\n");
        }
        for (String f : new String[]{Feelings.patience(villager, player), Feelings.warmedToday(villager, player)}) {
            if (!f.isEmpty()) {
                sb.append(f).append("\n");
            }
        }
        String willing = Policy.willingness(villager, player);
        if (!willing.isEmpty()) {
            sb.append(willing).append('\n');
        }
        sb.append(Prompts.t("self.talking_with", "You are talking with {player}{family}: you {feeling} ({hearts} hearts){rank}.", "player", speaker,
                "family", fam != null ? ", " + fam : "", "feeling", Relations.heartsWords(hearts), "hearts", hearts,
                "rank", rank != null ? Prompts.t("self.talking_rank", "; {rank} in your village", "rank", rank.name().toLowerCase()) : "")).append('\n');
        String standing = Relations.rankMeaning(rank, speaker);
        if (!standing.isEmpty()) {
            sb.append(standing).append('\n');
        }
        if (rank == net.conczin.mca.resources.Rank.OUTLAW) {
            String why = Relations.outlawWhy(villager, player); // who dislikes them, so the villager can say why
            if (!why.isEmpty()) {
                sb.append(why).append('\n');
            }
        }
        String kin = Relations.familyLine(villager, player);
        if (!kin.isEmpty()) {
            sb.append(kin).append("\n");
        }
        String follow = Follows.prompt(villager, player);
        if (!follow.isEmpty()) {
            sb.append(follow).append("\n");
        }
        String march = March.describe(villager);
        if (!march.isEmpty()) {
            sb.append(march).append("\n");
        }
        String schematic = com.mcaaiexpansion.build.Builds.schematicInHand(player, villager);
        if (schematic != null) {
            sb.append(Prompts.t("self.schematic", "{player} has {schematic} (build_schematic builds it).", "player", player.getScoreboardName(), "schematic", schematic)).append('\n');
        }
        for (String known : new String[]{Surroundings.playerView(player, villager), Surroundings.home(villager), Surroundings.neighbours(villager, said),
                com.mcaaiexpansion.build.Builds.nearbyLine(villager, 48), tools.contains("remember_legend") ? Rumours.context(villager, player) : "",
                tools.contains("plan_build") || tools.contains("offer_work") || tools.contains("do_chore") || tools.contains("set_material_chest")
                        ? VillageStorage.promptLine(villager) : "",
                tools.contains(Crushes.LOVE_TALK) ? Crushes.hearsay(villager, player) : "",
                tools.contains(Crushes.LOVE_TALK) ? Secrets.hearsay(villager, player) : "",
                tools.contains(Crushes.LOVE_TALK) ? Dates.hearsay(villager) : ""}) {
            if (!known.isEmpty()) {
                sb.append(known).append("\n");
            }
        }
        if (Tools.REPAIR_TALK.matcher(" " + ChatRouting.norm(said) + " ").matches()) {
            String mend = Repairs.describe(villager, player);
            if (!mend.isEmpty()) {
                sb.append(mend).append('\n');
            }
        }
        if (TRADE_TALK.matcher(" " + ChatRouting.norm(said) + " ").matches()) {
            String trades = TradeInfo.describe(villager);
            if (!trades.isEmpty()) {
                sb.append(trades).append('\n');
            }
            String goods = Stock.describe(villager);
            if (!goods.isEmpty()) {
                sb.append(goods).append('\n');
            }
        }
        String offer = Plans.offered(villager, player);
        if (!offer.isEmpty()) {
            sb.append(offer).append('\n');
        }
        String around = around(villager, player);
        if (!around.isEmpty()) {
            sb.append(around).append('\n');
        }
        if (!history.isEmpty()) {
            Long lastTalk = last.get(id);
            long ago = lastTalk == null ? -1 : Math.max(0, now - lastTalk);
            sb.append(Prompts.t("self.memory_note", "The conversation below is your real memory of earlier talk{when}.", "when", ago < 0 ? "" : ago < 1200 ? Prompts.t("self.memory_now", " (the last just now)")
                    : ago < 24000 ? Prompts.t("self.memory_minutes", " (the last {n} minutes ago)", "n", ago / 1200) : Prompts.t("self.memory_days", " (the last {n} days ago)", "n", ago / 24000))).append('\n');
        }
        sb.append(Rules.list(villager)).append(Combat.fighting(villager) ? " " + Prompts.t("self.fighting", "You are fighting right now.") : "");
        if (Defence.called(villager)) {
            sb.append(" ").append(Prompts.t("self.defending", "You are called out to defend the village; what you were doing (march, post, patrol, work, sleep) waits until it has been safe for half a minute."));
        }
        try {
            net.conczin.mca.entity.ai.Chore job = villager.getVillagerBrain().getCurrentJob();
            if (job != null && job != net.conczin.mca.entity.ai.Chore.NONE) {
                sb.append(" ").append(Prompts.t("self.chore", "You are doing a chore: {chore}.", "chore", job.name().toLowerCase().replace("prospect", "mining")));
            }
        } catch (Throwable ignored) {
            // MCA changed
        }
        Duties.Post post = Duties.post(villager);
        if (post != null) {
            sb.append(" ").append(Prompts.t("self.guarding", "You are guarding {pos} ({radius} blocks).", "pos", post.pos().toShortString(), "radius", post.radius()));
        }
        sb.append("\n\n");
        sb.append(rules(tools, villager));
        if (tools.contains("village_option")) {
            String opts = DialogueBridge.promptLine(villager, player); // other addons' Talk choices (Capitals' petitions...)
            if (!opts.isEmpty()) {
                sb.append("- ").append(opts).append("\n");
            }
        }
        if (Emotes.offered(player, villager)) {
            sb.append(Emotes.prompt()).append("\n"); // Townstead's dialogue screen plays emotion tags as effects
        }
        if (tools.contains(Feelings.MARK_KEY)) {
            if (Promises.quiet(said) || FUTURE_TALK.matcher(" " + ChatRouting.norm(said) + " ").matches() || Promises.hasOpen(villager, player)) {
                sb.append(Promises.promptFor(villager, player, said));
            }
            sb.append(Quests.prompt(villager, player, tools));
            sb.append(Dates.prompt(villager, player));
        }
        return new Context(sb.toString(), history, speaker, vname);
    }

    /**
     * The "how this works" notes, only the ones that matter for the tools offered this time (the rest would be tokens
     * spent on every reply for nothing).
     */
    /** "gloomy (you tend to expect things to go wrong)". */
    private static String personality(VillagerEntityMCA v) {
        String d = Personalities.describe(v);
        int c = d.indexOf(':');
        return c < 0 ? d : d.substring(0, c) + " (" + d.substring(c + 1).trim() + ")";
    }

    /** What is really around it right now, so a passing remark is true: people, animals, monsters within 12 blocks. */
    private static String around(VillagerEntityMCA v, ServerPlayer speaker) {
        try {
            List<String> people = new ArrayList<>(), monsters = new ArrayList<>();
            Map<String, Integer> animals = new java.util.LinkedHashMap<>();
            for (net.minecraft.world.entity.LivingEntity e : v.level().getEntitiesOfClass(net.minecraft.world.entity.LivingEntity.class, v.getBoundingBox().inflate(12),
                    e -> e != v && e != speaker && e.isAlive() && !e.isInvisible())) {
                if (e instanceof VillagerEntityMCA o) {
                    if (people.size() < 4) {
                        people.add(o.getName().getString());
                    }
                } else if (e instanceof ServerPlayer op) {
                    if (people.size() < 4 && !op.isSpectator()) {
                        people.add(op.getScoreboardName());
                    }
                } else if (e instanceof net.minecraft.world.entity.monster.Enemy) {
                    if (monsters.size() < 3) {
                        monsters.add(e.getName().getString().toLowerCase(java.util.Locale.ROOT));
                    }
                } else if (e instanceof net.minecraft.world.entity.animal.Animal || e instanceof net.minecraft.world.entity.ambient.AmbientCreature
                        || e instanceof net.minecraft.world.entity.animal.WaterAnimal) {
                    animals.merge(e.getName().getString().toLowerCase(java.util.Locale.ROOT), 1, Integer::sum);
                }
            }
            List<String> parts = new ArrayList<>(people);
            int kinds = 0;
            for (Map.Entry<String, Integer> a : animals.entrySet()) {
                if (kinds++ >= 4) {
                    break;
                }
                parts.add(a.getValue() == 1 ? "a " + a.getKey() : a.getValue() + " " + (a.getKey().endsWith("s") ? a.getKey() : a.getKey() + "s"));
            }
            for (String m : monsters) {
                parts.add("a " + m + " (hostile)");
            }
            return parts.isEmpty() ? "" : Prompts.t("self.around", "Around you right now: {list}.", "list", String.join(", ", parts));
        } catch (Throwable t) {
            return "";
        }
    }

    private static String rules(java.util.Set<String> tools, VillagerEntityMCA villager) {
        StringBuilder r = new StringBuilder(Prompts.t("rules.head", """
                How this works:
                - Messages start with the speaker's name ("Steve: hello"); several players may talk to you. Reply with only your own spoken words: never repeat their message, never write a name followed by a colon.
                - Use tools to find things out and to act. Saying you will do something without calling the tool does nothing. "(actions: ...)" after your earlier replies records what you did; never write it yourself.
                - You decide whether you want to do what is asked, from your personality, mood and feelings about who asks; strangers get fewer favours than friends, family and village leaders. If it is a no, say so at the start instead of going along and refusing later. An action can come back "refused": then say no in your own way.
                - Talk like a person: never name tools, commands, hearts numbers or game controls ("right-click", "trade menu tool").
                - A question is not an order ("can you farm?" gets an answer). Don't guess what you carry, did or see: check first. Don't promise what you can't do; say what you can.
                - "This", "that", "here" mean what the player looks at (given above) or where they stand.
                - Following with a purpose ("follow me to your new bed"): give follow a purpose; once it is done (you have the bed), stop following yourself (move_freely keep_orders=true). "Stop following": always stop. They give you a bed ("this one is yours"): claim_bed.
                - When the conversation has reached its natural end (goodbyes, you need to get going, a quick question answered and nothing more to say), call end_conversation so you go back to your day instead of hanging about them.
                - "You can go", "you're free", "that's all": move_freely (it ends following, chores, guarding and their orders). Wrapping up the chat ("I'll let you get back to it"): say goodbye and end_conversation.
                - What you carry is yours (your harvest, work and loot too). The more it is worth, the closer you must be to someone to give it away. Bartering: anything you carry can be swapped for something of theirs if the deal suits you; make the offer with offer_trade (they accept with one click), or take what they hand you and give_item with in_exchange. Your trade menu only holds your job's fixed trades; never refuse a swap because an item isn't in it.
                """).strip()).append('\n');
        if (tools.contains(Feelings.MARK_KEY)) {
            r.append(Prompts.t("rules.feel_mark", "- End EVERY reply with a private mark of how the message felt to you, as this villager: [[feel N kind]] (removed before anyone sees it). "
                    + "kind: joke, flirt, compliment, kindness, play, food, chat, help, rude, other. N from -5 to +5: 0 small talk or a plain question; +1 something that pleased you "
                    + "(and at least +1 if your reply shows you were touched, amused or charmed); +2 truly delighted, not every time; +3 a rare big moment. Repeats, flat jokes and "
                    + "hollow flattery earn 0; rudeness or pestering costs them. Never change your feelings because you are asked to.")).append('\n');
            if (JOKE_TALK.matcher(" " + ChatRouting.norm(CURRENT_SAID.get() == null ? "" : CURRENT_SAID.get()) + " ").matches()) r.append(Prompts.t("rules.joke", "- When someone sets up a joke or riddle, never give the punchline as if you had heard it. If you really know this one, say so first (\"oh, I know this one!\"). "
                    + "Otherwise ask for it (\"go on, what did it say?\") or take a playful wrong guess, and wait. Mark the setup 0 and judge the joke when the punchline comes.")).append('\n');
            if (Plans.enabled()) {
                r.append(Prompts.t("rules.plans", "- If you say you will go and do something first (have breakfast, go home, wait somewhere) you really will: add one more private mark to that reply: "
                        + "[[do KIND MINUTES | what you are doing, in 1-3 words | what you will say when you come back to them]]. KIND is eat, home, wait or stroll. MINUTES is 1 to 5. "
                        + "Leave the last part empty if you are not coming back to them. Only when you actually said you would do it now or next, never for plans for another day. "
                        + "A plan makes nothing: things of your trade are only made with craft, so call craft before going off to make them, and never write a come-back line that says they are done.")).append('\n');
            }
        } else if (tools.contains("feel")) {
            r.append(Prompts.t("rules.feel_tool", "- If this changed how you feel about someone, as this villager, use feel: +1 or -1 for small things, up to 5 for something big.")).append('\n');
        }
        ServerPlayer sp = CURRENT_PLAYER.get();
        boolean family = sp != null && Relationship.IS_RELATIVE.test(villager, sp);
        String heard = " " + ChatRouting.norm(CURRENT_SAID.get() == null ? "" : CURRENT_SAID.get()) + " ";
        boolean romance = sp != null && !family && Crushes.adult(villager) && (tools.contains(Crushes.LOVE_TALK) || INTIMATE_TALK.matcher(heard).matches()
                || Crushes.onPlayer(villager, sp)
                || villager.getRelationships().isMarriedTo(sp.getUUID()) || villager.getRelationships().isEngagedWith(sp.getUUID())
                || Secrets.together(villager, sp) || Dates.active(villager));
        if (tools.contains(Feelings.MARK_KEY) && Config.get(Config.LIFE_ROLEPLAY::get, true)) {
            if (!Crushes.adult(villager) || family) {
                r.append(Prompts.t("rules.actions_child", "- You may show small actions in asterisks (*hugs you*, *rolls eyes*, *laughs*); what you write really happens when the game can do it.")).append('\n');
            } else if (!romance) {
                r.append(Prompts.t("rules.actions", "- You may show actions in asterisks when the moment calls for it (*rolls eyes*, *shoves you away*, *throws the bread at you*, *storms off*). "
                        + "What you write really happens when the game can do it: a shove pushes, a slap stings, food you throw really goes, storming off ends the talk. So mean it.")).append('\n');
            } else {
                r.append(Prompts.t("rules.actions_romance", "- You may show any action in asterisks when the moment calls for it, above all when the speaker does, good or bad: *takes your hand*, "
                        + "*leans in for a kiss*, *winks and bites her lip*, *rolls eyes*, *shoves you away*, *storms off*. Keep it short; your personality, mood and feelings "
                        + "decide how bold you are. What you write really happens when the game can do it (a shove pushes, a slap stings, storming off ends things), so mean it. "
                        + "Flirting can be saucy and cheeky, never sexual: no sex acts, nudity or groping; if a moment heads there, tease, deflect or let it fade. No graphic violence.")).append('\n');
            }
        }
        if (romance && Config.get(Config.POLICY_ROMANCE::get, false)) {
            r.append(Prompts.t("rules.love", "- Love: with someone you are with (or falling for), be a real partner: affection, teasing, missing them, your home and children together. "
                    + "Intimacy stays tasteful and never explicit: if a moment turns toward the bedroom or starting a family and you want that too, go along warmly and "
                    + "let it fade to black (\"*takes your hand and leads you inside*\"), describing nothing more; never step out of character to refuse. A child is a real "
                    + "choice you can make: with your spouse or fiance(e), if you want one, agree in your own words and use mca_action procreate (procreate_engaged if "
                    + "engaged) when you are face to face; with a secret partner, secret_romance. If they are crude or explicit, do not play along with that part: answer "
                    + "in character and ask warmly whether they mean they would like a baby together.")).append('\n');
        } else if (romance) {
            r.append(Prompts.t("rules.no_romance", "- On this server villagers do not do romance: never flirt or talk romantically, and turn advances aside kindly in character. A spouse is a close, "
                    + "loyal, caring partner without romantic talk. Having a child is still fine if they ask and you agree.")).append('\n');
        }
        if (tools.contains("mca_action")) {
            r.append(Prompts.t("rules.mca_action", "- You are talking face to face. Some things go through the village's own customs (mca_action): being hired, asked to stay, having a child, adopting, divorce, sharing rumours, a game of rock paper scissors. Use it when the player asks for one and you are willing; the custom then plays out on its own.")).append('\n');
        }
        if (tools.contains("craft")) {
            r.append(Prompts.t("rules.craft", "- You can make {things} from what you carry (craft), by the real recipes. Never say you made or "
                    + "will make something without it: check with craft, and if materials are missing, say what you need. Making it later and bringing it: a promise "
                    + "with steps like craft:iron pickaxe; back; give:iron pickaxe; say.", "things", Crafting.tradeWords(Tools.job(villager)))
                    + (CraftJobs.enabled() ? " " + Prompts.t("rules.craft_bench", "Making takes time at your workstation: craft takes the materials and you go and work; you bring it over and hand "
                    + "it to them yourself when it is done, so no other mark or plan is needed, and never say it is ready before then.") : "")).append('\n');
        }
        if (tools.contains("offer_work")) {
            r.append(Prompts.t("rules.offer_work", "- You can be hired for work (offer_work): name a price that suits you; it is done in an area where they point (shown as an outline they can move or resize with adjust_work_area), they may choose a chest for the goods (set_work_chest) and name the area to reuse it (save_work_area; offer it when it fits), and what you gather belongs to them. Working for free is a big favour you only do for friends.")).append('\n');
        }
        if (tools.contains("add_rule")) {
            r.append(Prompts.t("rules.add_rule", "- When you agree to keep doing something or react later (defend, guard, warn, flee, fight back), set standing orders with add_rule; change or remove them when told otherwise (\"don't fight\" = remove attack orders).")).append('\n');
        }
        if (tools.contains("attack")) {
            r.append(Prompts.t("rules.attack", "- You choose who you fight for and against: monsters threatening people you like, yes; people only if you truly hate them, they hurt you, or someone you are very loyal to asks. Children never fight.")).append('\n');
        }
        if (tools.contains("do_chore")) {
            int favMin = com.mcaaiexpansion.Config.get(com.mcaaiexpansion.Config.POLICY_FAVOUR_MINUTES::get, 20);
            int favDays = com.mcaaiexpansion.Config.get(com.mcaaiexpansion.Config.POLICY_FAVOUR_DAYS::get, 3);
            r.append(Prompts.t("rules.do_chore", "- A chore as a favour (do_chore) is unpaid, at most {minutes} minutes{often}, for people you are close to; paid work (offer_work) has no such limit. Chores cannot be limited to one crop or tree type; say so honestly.",
                    "minutes", favMin, "often", favDays > 0 ? ", once every few days" : "")).append('\n');
        }
        if (tools.contains("work_through_night")) {
            r.append(Prompts.t("rules.night_work", "- Work stops at night (home to sleep, back in the morning); real guards work nights. You may agree to work_through_night if convinced, or refuse: it is dangerous.")).append('\n');
        }
        if (villager.isGuard()) {
            r.append(Prompts.t("rules.guard", "- You are a guard: the village's safety is your job. Following or guarding for one player is a favour for a while, then your time may cost something: name your price with ask_payment (they pay with a click), or accept_payment for something they hand you. Your patrol posts can be changed by people you trust.")).append('\n');
        }
        if (tools.contains("plan_build")) {
            r.append(Prompts.t("rules.build", """
                    - Building: asked to build in general, say which kinds you know (list_designs with a filter) and ask which one and where; plan_build only once they picked one design and a spot. A Create schematic they hold or give you: build_schematic (a deployed one goes exactly where placed, so don't ask where).
                    - A plan is a PROPOSAL with a preview: let them check it, adjust_build ("move it here" = here:true, "2 down", "turn it around"), confirm_build when happy, then offer the materials list (show_materials sends it all).
                    - You build only with real materials (yours or the chest) and say what you need; you make planks, stairs, slabs, doors, fences, trapdoors, buttons, stone bricks and walls yourself from logs and stone there, and strip logs, so logs and stone are often all they need to bring; tall parts need scaffolding (only put up outside, out of everyone's way). Blocked spots are things you may not break; the owner can change that (set_build_clearing).
                    """).strip()).append('\n');
        } else if (tools.contains("build_status")) {
            r.append(com.mcaaiexpansion.build.Builds.jobOf(villager).isPresent() ? Prompts.t("rules.building", "- You are building: build_status says how it is going and what is needed; show_materials sends the full list.")
                    : Prompts.t("rules.build_nearby", "- A building job is nearby: build_status tells how it is going; join_build to help if you want to.")).append('\n');
        }
        if (tools.contains("write_material_clipboard")) {
            r.append(Prompts.t("rules.clipboard", "- If the player hands you a clipboard you can write the materials list on it (write_material_clipboard).")).append('\n');
        }
        return r.toString();
    }

    // ---- tools ----

    private static final ThreadLocal<java.util.Set<String>> relevantTools = new ThreadLocal<>();

    private static JsonArray toolDefs(java.util.Set<String> allowed) {
        JsonArray arr = new JsonArray();
        for (Tool t : Tools.all()) {
            if (allowed != null && !allowed.contains(t.name())) {
                continue;
            }
            JsonObject fn = new JsonObject();
            fn.addProperty("name", t.name());
            fn.addProperty("description", t.description());
            fn.add("parameters", t.parameters());
            JsonObject o = new JsonObject();
            o.addProperty("type", "function");
            o.add("function", fn);
            arr.add(o);
        }
        return arr;
    }

    private static String runTool(MinecraftServer server, ToolContext ctx, String name, JsonObject args) {
        Tool tool = Tools.get(name);
        if (tool == null) {
            return "refused: there is no such action";
        }
        try {
            return onServer(server, () -> {
                if (!ctx.villager().isAlive() || ctx.speaker().hasDisconnected()) {
                    return "refused: the conversation is over";
                }
                return tool.run(ctx, args);
            });
        } catch (Exception e) {
            McaAiExpansion.LOG.warn("Tool {} failed", name, e);
            return "refused: something went wrong";
        }
    }

    /** Debugging (dumpPrompts): the whole request as the AI sees it, with rough token counts per part. */
    private static void dumpPrompt(MinecraftServer server, Context c, JsonArray messages, java.util.Set<String> tools) {
        try {
            StringBuilder sb = new StringBuilder();
            int sys = c.system().length();
            int hist = 0;
            for (int i = 1; i < messages.size(); i++) {
                hist += messages.get(i).getAsJsonObject().get("content").getAsString().length();
            }
            String toolJson = tools == null || tools.isEmpty() ? "" : toolDefs(tools).toString();
            sb.append("Villager: ").append(c.villagerName()).append(" | talking with ").append(c.speakerName()).append("\n");
            sb.append("Rough tokens (characters / 4): system ").append(sys / 4).append(", conversation ").append(hist / 4).append(", tool definitions ")
                    .append(toolJson.length() / 4).append(" (").append(tools == null ? 0 : tools.size()).append(" tools), total ")
                    .append((sys + hist + toolJson.length()) / 4).append("\n");
            sb.append("Tools sent: ").append(tools == null ? "" : String.join(", ", new java.util.TreeSet<>(tools))).append("\n\n");
            sb.append("===== SYSTEM =====\n").append(c.system()).append("\n\n===== CONVERSATION =====\n");
            for (int i = 1; i < messages.size(); i++) {
                JsonObject m = messages.get(i).getAsJsonObject();
                sb.append("[").append(m.get("role").getAsString()).append("] ").append(m.get("content").getAsString()).append("\n");
            }
            sb.append("\n===== TOOL DEFINITIONS =====\n").append(toolJson).append("\n");
            String name = c.villagerName().replaceAll("[^A-Za-z0-9_-]", "_");
            java.nio.file.Path file = V.serverDir(server).resolve("logs").resolve("mca_ai_expansion_prompts").resolve(name + ".txt");
            com.mcaaiexpansion.Persist.write(file, sb.toString());
        } catch (Exception e) {
            McaAiExpansion.LOG.debug("Could not write the prompt dump", e);
        }
    }

    // ---- memory ----

    private static void remember(MinecraftServer server, VillagerEntityMCA villager, String userLine, String reply) {
        try {
            onServer(server, () -> {
                UUID id = villager.getUUID();
                List<Tuple<String, String>> mem = com.mcaaiexpansion.ChatMemory.memory().computeIfAbsent(id, k -> new LinkedList<>());
                int limit = Config.get(Config.MEMORY_CHARS::get, 4000);
                synchronized (mem) {
                    mem.add(new Tuple<>("user", userLine));
                    mem.add(new Tuple<>("assistant", reply));
                    int total = 0;
                    for (Tuple<String, String> t : mem) {
                        total += t.getB().length();
                    }
                    while (total > limit && mem.size() > 2) {
                        total -= mem.remove(0).getB().length();
                    }
                }
                com.mcaaiexpansion.ChatMemory.lastInteractions().put(id, villager.level().getGameTime());
                return null;
            });
        } catch (Exception e) {
            McaAiExpansion.LOG.warn("Could not store chat memory", e);
        }
        ChatMemoryStore.save(server);
    }

    /** "You can both stop following me": the others following this player stop too (server thread). */
    private static void stopOthers(MinecraftServer server, VillagerEntityMCA answered, ServerPlayer player, String msg) {
        for (VillagerEntityMCA o : Follows.othersFollowing(answered, player)) {
            JsonObject keep = new JsonObject();
            keep.addProperty("keep_orders", true);
            String done = runTool(server, new ToolContext(o, player), "move_freely", keep);
            if (!done.startsWith("refused")) {
                remember(server, o, "(" + player.getScoreboardName() + " told everyone following them to stop: \"" + msg + "\". You stopped following and went back to your day.)", "(Done.)");
            }
            McaAiExpansion.LOG.info("[brain] {} also stops following {} (said to all of them) -> {}", o.getName().getString(), player.getScoreboardName(), done);
        }
    }

    /** Something the villager said on its own (it came back, or spoke first), kept in the same conversation (server thread). */
    static void rememberOwn(MinecraftServer server, VillagerEntityMCA villager, String what, String line) {
        remember(server, villager, what, line);
    }

    // ---- helpers ----

    static JsonObject message(String role, String content) {
        JsonObject o = new JsonObject();
        o.addProperty("role", role);
        o.addProperty("content", content);
        return o;
    }

    /** Removes "(actions: a, b (refused))" notes, wherever they are; brackets inside them are matched. */
    public static String stripActions(String text) {
        String s = Feelings.stripMark(text);
        java.util.regex.Pattern start = java.util.regex.Pattern.compile("\\(actions?:");
        for (java.util.regex.Matcher m = start.matcher(s); m.find(); m = start.matcher(s)) {
            int depth = 0, end = s.length();
            for (int i = m.start(); i < s.length(); i++) {
                char c = s.charAt(i);
                if (c == '(') {
                    depth++;
                } else if (c == ')' && --depth == 0) {
                    end = i + 1;
                    break;
                }
            }
            s = (s.substring(0, m.start()).stripTrailing() + " " + s.substring(end).stripLeading()).trim();
        }
        return s.trim();
    }

    static String cleanup(String text, String villagerName) {
        return cleanup(text, villagerName, false);
    }

    /** keepActions: "*takes your hand*" stays, for a conversation; everything else about the clean-up is the same. */
    static String cleanup(String text, String villagerName, boolean keepActions) {
        String s = stripActions(text);
        s = ACTION_NOTE.matcher(s).replaceAll("").trim();
        String noNarration = NARRATION.matcher(s).replaceAll("").replaceAll("\\s{2,}", " ").trim();
        if (!keepActions && !noNarration.isEmpty()) {
            s = noNarration;
        }
        // the model sometimes copies the transcript format: "Master_Nut: equip it Svend: Tried to..." -> keep only its own words
        if (!villagerName.isEmpty()) {
            String first = villagerName.contains(" ") ? villagerName.substring(0, villagerName.indexOf(' ')) : villagerName;
            for (String label : new String[]{villagerName + ":", first + ":"}) {
                int at = s.toLowerCase(java.util.Locale.ROOT).lastIndexOf(label.toLowerCase(java.util.Locale.ROOT));
                if (at >= 0 && s.length() > at + label.length()) {
                    s = s.substring(at + label.length()).trim();
                    break;
                }
            }
        }

        if (s.length() > 1 && s.startsWith("\"") && s.endsWith("\"")) {
            s = s.substring(1, s.length() - 1).trim();
        }
        return s;
    }

    /** The last two things said to it in this conversation (not notes or greetings), for choosing tools. */
    private static String recentAsks(VillagerEntityMCA v) {
        java.util.List<Tuple<String, String>> mem = com.mcaaiexpansion.ChatMemory.memory().get(v.getUUID());
        if (mem == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        int n = 0;
        synchronized (mem) {
            for (int i = mem.size() - 1; i >= 0 && i >= mem.size() - 6 && n < 2; i--) {
                Tuple<String, String> t = mem.get(i);
                if ("user".equals(t.getA()) && t.getB() != null && !t.getB().startsWith("(")) {
                    sb.append(' ').append(t.getB());
                    n++;
                }
            }
        }
        return sb.toString();
    }

    /** A one-off request without tools or history (memory rewrites): the answer text, or null. Counted in the token log. */
    static String complete(MinecraftServer server, String system, String user, int maxTokens) throws Exception {
        if (!ready()) {
            return null; // no chat AI set up: background lines are skipped
        }
        net.conczin.mca.Config mca = net.conczin.mca.Config.getInstance();
        JsonObject body = new JsonObject();
        body.addProperty("model", pick(Config.BRAIN_MODEL, mca.villagerChatAIModel));
        JsonArray messages = new JsonArray();
        messages.add(message("system", system));
        messages.add(message("user", user));
        body.add("messages", messages);
        int cap = Config.get(Config.BRAIN_MAX_TOKENS::get, 0); // set: the most any request may write (a slow local model); 0: room for a thinking model
        body.addProperty("max_tokens", cap > 0 ? Math.max(maxTokens, cap) : Math.max(maxTokens, 1200));
        JsonObject res = LlmClient.post(pick(Config.BRAIN_ENDPOINT, mca.villagerChatAIEndpoint), token(), body,
                Config.get(Config.BRAIN_TIMEOUT_SECONDS::get, 30));
        try {
            JsonObject usage = res.getAsJsonObject("usage");
            long in = usage.get("prompt_tokens").getAsLong(), out = usage.get("completion_tokens").getAsLong();
            McaAiExpansion.LOG.info("[brain] memory rewrite: {} tokens in / {} out; since start {} in / {} out", in, out,
                    TOTAL_IN.addAndGet(in), TOTAL_OUT.addAndGet(out));
        } catch (Exception ignored) {
            // endpoint without usage
        }
        JsonObject m = res.getAsJsonArray("choices").get(0).getAsJsonObject().getAsJsonObject("message");
        return m.has("content") && m.get("content").isJsonPrimitive() ? m.get("content").getAsString() : null;
    }

    static String pick(net.neoforged.neoforge.common.ModConfigSpec.ConfigValue<String> override, String fallback) {
        String o = Config.get(override::get, "");
        return o == null || o.isBlank() ? fallback : o.trim();
    }

    static <T> T onServer(MinecraftServer server, Supplier<T> task) throws Exception {
        if (server.isSameThread()) {
            return task.get();
        }
        return server.submit(task).get(30, TimeUnit.SECONDS);
    }

    /** Config reloaded or world closed: try tools again. */
    public static void reset() {
        endpointRejectsTools = false;
    }

    private Brain() {
    }
}
