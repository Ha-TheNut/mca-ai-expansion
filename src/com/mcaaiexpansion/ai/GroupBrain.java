package com.mcaaiexpansion.ai;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mcaaiexpansion.ChatMemoryStore;
import com.mcaaiexpansion.Config;
import com.mcaaiexpansion.McaAiExpansion;
import com.mcaaiexpansion.mixin.OpenAIChatAIAccessor;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.resources.Rank;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Tuple;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Group orders: one message to several villagers ("everyone follow me", "guards, with me") becomes ONE AI request that
 * voices the whole group. Each villager decides for itself (personality, mood, hearts) and every action still passes
 * the policy per villager. The reply is a few "Name: words" lines, each spoken by that villager.
 */
public final class GroupBrain {
    private record Pending(String message, List<UUID> members, long time) {
    }

    private static final Map<UUID, Pending> PENDING = new ConcurrentHashMap<>();

    private static final String[] GROUP_WORDS = {"everyone", "everybody", "all of you", "you all", "yall", "y all", "you lot",
            "all villagers", "villagers", "folks", "you guys", "guys", "team", "lads", "everyone here"};

    /** Within two typing slips (letters missing, extra or swapped) of the word. */
    private static boolean near(String a, String b) {
        int[] prev = new int[b.length() + 1], cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) {
            prev[j] = j;
        }
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            int[] t = prev;
            prev = cur;
            cur = t;
        }
        return prev[b.length()] <= 2;
    }

    /** Is this message addressed to a group? Returns the members (2+) or null. Called by ChatRouting. */
    static List<VillagerEntityMCA> detect(ServerPlayer player, String message, List<VillagerEntityMCA> near) {
        // only when the group is addressed: at the start (after "hey", "ok"...) or at the end ("follow me, everyone")
        String[] words = ChatRouting.norm(message).split(" ");
        for (int k = 0; k < words.length; k++) {
            String w = words[k];
            if (w.length() >= 6 && w.length() <= 10 && w.startsWith("ev") && (near(w, "everyone") || near(w, "everybody")) || w.equals("every1")) {
                words[k] = "everyone"; // "eveyone", "everone", "evryone"...
            }
        }
        int i = 0;
        while (i < words.length && ChatRouting.LEAD_WORDS.contains(words[i])) {
            i++;
        }
        String head = " " + String.join(" ", java.util.Arrays.copyOfRange(words, Math.min(i, words.length), Math.min(i + 5, words.length))) + " ";
        String tail = " " + String.join(" ", java.util.Arrays.copyOfRange(words, Math.max(0, words.length - 3), words.length)) + " ";
        String n = " " + String.join(" ", words) + " ";
        boolean group = false;
        for (String w : GROUP_WORDS) {
            if (addressed(head, tail, w)) {
                group = true;
                break;
            }
        }
        // a job in the plural ("guards, with me", "farmers, harvest")
        String jobFilter = null;
        for (VillagerEntityMCA v : near) {
            String job = Tools.job(v);
            if (job.equals("no job")) {
                continue;
            }
            for (String plural : new String[]{job + "s", job + "es"}) {
                if (addressed(head, tail, plural)) {
                    jobFilter = job;
                    group = true;
                }
            }
            if (jobFilter != null) {
                break;
            }
        }
        if (!group) {
            return null;
        }
        double range = Config.get(Config.CHAT_RANGE::get, 20.0);
        int max = Config.get(Config.GROUP_MAX::get, 10);
        List<VillagerEntityMCA> members = new ArrayList<>();
        for (VillagerEntityMCA v : near) {
            if (v.distanceTo(player) > range || Ages.babbles(v) || v.isBaby() && jobFilter == null && !n.contains(" children ")) {
                continue;
            }
            if (jobFilter != null && !Tools.job(v).equals(jobFilter)) {
                continue;
            }
            members.add(v);
            if (members.size() >= max) {
                break;
            }
        }
        if (members.size() == 1 && jobFilter != null) {
            return members; // "guards, ..." with one guard around: an ordinary talk with that guard
        }
        if (members.size() < 2) {
            return null;
        }
        PENDING.put(player.getUUID(), new Pending(message, members.stream().map(VillagerEntityMCA::getUUID).toList(),
                player.level().getGameTime()));
        return members;
    }

    private static final String[] PREFIXES = {"", "all ", "all the ", "all you ", "all of the ", "you ", "my ", "can all ", "can all the ",
            "could all ", "can the ", "can you ", "would all ", "will all ", "can all you ", "can everyone ", "i need all ", "i need the ",
            "i need my ", "calling all ", "attention ", "listen up ", "come on "};

    /** The group word is how the message addresses people: at its start (maybe after "all", "can all"...) or its end. */
    private static boolean addressed(String head, String tail, String w) {
        for (String p : PREFIXES) {
            if (head.startsWith(" " + p + w + " ")) {
                return true;
            }
        }
        return tail.endsWith(" " + w + " ");
    }

    /** If this message was routed as a group message, take it (called by the brain hook). */
    public static List<UUID> take(ServerPlayer player, String message) {
        Pending p = PENDING.get(player.getUUID());
        if (p == null || !p.message().equals(message) || player.level().getGameTime() - p.time() > 200) {
            return null;
        }
        PENDING.remove(player.getUUID());
        return p.members();
    }

    public static void answer(ServerPlayer player, List<UUID> ids, String msg) {
        MinecraftServer server = player.server;
        long started = System.currentTimeMillis();
        ChatMemoryStore.load(server);
        net.conczin.mca.Config mca = net.conczin.mca.Config.getInstance();
        String endpoint = Brain.pick(Config.BRAIN_ENDPOINT, mca.villagerChatAIEndpoint);
        String model = Brain.pick(Config.BRAIN_MODEL, mca.villagerChatAIModel);
        String token = Brain.token();
        int timeout = Config.get(Config.BRAIN_TIMEOUT_SECONDS::get, 30);
        int maxRounds = Config.get(Config.BRAIN_MAX_TOOL_ROUNDS::get, 4);

        List<VillagerEntityMCA> members;
        String system;
        try {
            members = Brain.onServer(server, () -> {
                List<VillagerEntityMCA> list = new ArrayList<>();
                for (UUID id : ids) {
                    if (((ServerLevel) player.level()).getEntity(id) instanceof VillagerEntityMCA v && v.isAlive()) {
                        list.add(v);
                    }
                }
                return list;
            });
            if (members.size() < 1) {
                return;
            }
            system = Brain.onServer(server, () -> prompt(player, members));
        } catch (Exception e) {
            McaAiExpansion.LOG.warn("Could not build the group prompt", e);
            return;
        }
        Map<String, VillagerEntityMCA> byName = new LinkedHashMap<>();
        Map<String, Integer> firstCount = new java.util.HashMap<>();
        for (VillagerEntityMCA v : members) {
            firstCount.merge(first(v), 1, Integer::sum);
        }
        for (VillagerEntityMCA v : members) {
            String key = firstCount.get(first(v)) > 1 ? ChatRouting.norm(v.getName().getString()) : first(v);
            byName.put(key, v);
        }
        String userLine = player.getScoreboardName() + " (to all of you): " + msg;
        JsonArray messages = new JsonArray();
        messages.add(Brain.message("system", system));
        messages.add(Brain.message("user", userLine));

        Map<VillagerEntityMCA, List<String>> did = new LinkedHashMap<>();
        String text = "";
        int requests = 0;
        long tin = 0, tout = 0;
        try {
            for (int round = 0; ; round++) {
                boolean allowTools = round < maxRounds;
                JsonObject body = new JsonObject();
                body.addProperty("model", model);
                body.add("messages", messages);
                body.add("tools", tools());
                body.addProperty("tool_choice", allowTools ? "auto" : "none");
                requests++;
                JsonObject res = LlmClient.post(endpoint, token, body, timeout);
                try {
                    tin += res.getAsJsonObject("usage").get("prompt_tokens").getAsLong();
                    tout += res.getAsJsonObject("usage").get("completion_tokens").getAsLong();
                } catch (Exception ignored) {
                    // no usage
                }
                JsonObject m = res.getAsJsonArray("choices").get(0).getAsJsonObject().getAsJsonObject("message");
                String content = m.has("content") && m.get("content").isJsonPrimitive() ? m.get("content").getAsString() : "";
                JsonArray calls = m.has("tool_calls") && m.get("tool_calls").isJsonArray() ? m.getAsJsonArray("tool_calls") : null;
                if (calls == null || calls.isEmpty() || !allowTools) {
                    text = content;
                    break;
                }
                JsonObject echo = new JsonObject();
                echo.addProperty("role", "assistant");
                if (!content.isBlank()) {
                    echo.addProperty("content", content);
                }
                echo.add("tool_calls", calls);
                messages.add(echo);
                for (JsonElement el : calls) {
                    JsonObject call = el.getAsJsonObject();
                    String id = call.has("id") ? call.get("id").getAsString() : "call";
                    JsonObject fn = call.getAsJsonObject("function");
                    JsonObject args;
                    try {
                        String raw = fn.has("arguments") ? fn.get("arguments").getAsString() : "{}";
                        args = raw.isBlank() ? new JsonObject() : JsonParser.parseString(raw).getAsJsonObject();
                    } catch (Exception ex) {
                        args = new JsonObject();
                    }
                    String result = act(server, player, byName, fn.get("name").getAsString(), args, did);
                    McaAiExpansion.LOG.info("[group] {}({}) = {}", fn.get("name").getAsString(), args, result);
                    JsonObject toolMsg = new JsonObject();
                    toolMsg.addProperty("role", "tool");
                    toolMsg.addProperty("tool_call_id", id);
                    toolMsg.addProperty("content", result);
                    messages.add(toolMsg);
                }
            }
        } catch (Exception e) {
            McaAiExpansion.LOG.warn("Group villager AI request failed: {}", e.getMessage());
            server.execute(() -> player.displayClientMessage(Brain.failure(player, e), false));
            return;
        }
        McaAiExpansion.LOG.info("[group] {} villagers answered in {} ms ({} requests, {} tokens in / {} out)", members.size(),
                System.currentTimeMillis() - started, requests, tin, tout);

        // speak: "Name: words" lines, each by that villager
        Map<VillagerEntityMCA, String> said = new LinkedHashMap<>();
        for (String line : text.split("\\r?\\n")) {
            int colon = line.indexOf(':');
            if (colon <= 0) {
                continue;
            }
            String who = ChatRouting.norm(line.substring(0, colon).replace("*", ""));
            String words = Brain.cleanup(line.substring(colon + 1), "");
            VillagerEntityMCA v = byName.containsKey(who) ? byName.get(who) : byName.get(who.contains(" ") ? who.substring(0, who.indexOf(' ')) : who);
            if (v != null && !words.isBlank() && !said.containsKey(v)) {
                said.put(v, words);
            }
        }
        server.execute(() -> {
            for (Map.Entry<VillagerEntityMCA, String> e : said.entrySet()) {
                if (e.getKey().isAlive()) {
                    e.getKey().getLookControl().setLookAt(player, 30.0F, 30.0F);
                    Speech.say(e.getKey(), Component.literal(e.getValue()));
                }
            }
            player.displayClientMessage(Component.translatable("mca_ai_expansion.talk.group", members.size()).withStyle(net.minecraft.ChatFormatting.GOLD), true);
        });
        // memory for each member
        try {
            Brain.onServer(server, () -> {
                long now = player.level().getGameTime();
                for (VillagerEntityMCA v : members) {
                    List<Tuple<String, String>> mem = OpenAIChatAIAccessor.mcaai$memory().computeIfAbsent(v.getUUID(), k -> new LinkedList<>());
                    String reply = said.getOrDefault(v, "(said nothing)");
                    List<String> acts = did.get(v);
                    if (acts != null && !acts.isEmpty()) {
                        reply += " (actions: " + String.join(", ", acts) + ")";
                    }
                    synchronized (mem) {
                        mem.add(new Tuple<>("user", userLine));
                        mem.add(new Tuple<>("assistant", reply));
                        int total = 0;
                        for (Tuple<String, String> t : mem) {
                            total += t.getB().length();
                        }
                        int limit = Config.get(Config.MEMORY_CHARS::get, 4000);
                        while (total > limit && mem.size() > 2) {
                            total -= mem.removeFirst().getB().length();
                        }
                    }
                    OpenAIChatAIAccessor.mcaai$lastInteractions().put(v.getUUID(), now);
                }
                return null;
            });
        } catch (Exception ignored) {
            // memory is best effort
        }
        ChatMemoryStore.save(server);
    }

    // ---- prompt ----

    private static String prompt(ServerPlayer player, List<VillagerEntityMCA> members) {
        StringBuilder sb = new StringBuilder();
        sb.append(Prompts.t("group.opening", "You voice a group of villagers in a small village, fully in character and unaware it is a game. "
                + "{player} just spoke to all of them at once. Plain everyday words, no narration.", "player", player.getScoreboardName())).append("\n\n");
        sb.append(Prompts.t("group.villagers", "The villagers:")).append('\n');
        for (VillagerEntityMCA v : members) {
            int h = Relations.hearts(v, player);
            Rank rank = Relations.rank(v, player);
            String fam = Relations.family(v, player);
            sb.append("- ").append(v.getName().getString()).append(": ").append(Tools.job(v)).append(", personality ").append(Relations.personality(v))
                    .append(", mood ").append(Relations.moodWords(Relations.mood(v))).append(", ").append(h).append(" hearts with ")
                    .append(player.getScoreboardName()).append(" (").append(Relations.heartsWords(h)).append(")");
            if (fam != null) {
                sb.append(", ").append(player.getScoreboardName()).append(" is ").append(fam);
            }
            if (rank != null) {
                sb.append(", their rank here: ").append(rank.name().toLowerCase(Locale.ROOT));
            }
            sb.append(Combat.armed(v) || v.isGuard() ? ", armed" : ", unarmed").append(v.isBaby() ? ", a child" : "")
                    .append(", currently ").append(Tools.doing(v)).append(".\n");
        }
        sb.append("\n\n").append(Prompts.t("group.rules", """

                How this works:
                - Decide for EACH villager on their own whether they go along, from their personality, mood and how they feel about the speaker. A group rarely agrees completely: friends and loyal ones join, strangers may shrug, cowards hide from fights, grumpy ones complain.
                - Act with the tools, listing the villagers who actually do it in "villagers". Every villager who agrees, even grudgingly, MUST be listed in an action: a villager who says "fine" but is in no action has done nothing. Split orders ("half of you...") cover everyone addressed, as evenly as fits. Each villager's action can still come back refused (not enough trust, too upset, a child); respect that.
                - The speaker's rank says what they are to the village: an outlaw is shunned, a peasant is an ordinary newcomer, a merchant a known trader, a noble respected, a mayor runs the village and a monarch rules it. Each villager weighs that in their own way.
                - Work for the speaker: do_chore is an unpaid favour only friends do; when they offer to pay ("I'll pay you to chop"), those willing use offer_work (the usual price: an emerald for 20 minutes).
                - For lasting orders (defend me, guard, fight back) use group_rule. To let them go, use group_act with move_freely.
                - Building together ("build a house here", "everyone build this"): group_act plan_build with a design, listing those willing to help; it is one shared job. Only once a kind of building is clear; if it is not, a villager asks what they want built. To help with a build that already exists, use join_build.
                - Then reply with at most 4 short lines, one per villager who speaks, exactly like "Name: words". Not everyone needs to speak. Never more than one sentence each. Nothing else in the reply.
                """).strip()).append('\n');
        return sb.toString();
    }

    /**
     * "Everyone, build a house here": ONE building job for all of them. The first listed villager willing to take it on
     * proposes the design (the preview, the price), and every other listed villager joins that same job as a builder.
     */
    private static String planTogether(ServerPlayer player, List<VillagerEntityMCA> who, JsonObject args, Map<VillagerEntityMCA, List<String>> did) {
        JsonObject a = new JsonObject();
        a.addProperty("design", Tools.str(args, "design"));
        if (args.has("sink")) {
            a.add("sink", args.get("sink"));
        }
        List<String> results = new ArrayList<>();
        String jobId = null;
        VillagerEntityMCA lead = null;
        for (VillagerEntityMCA v : who) {
            String r = Tools.get("plan_build").run(new ToolContext(v, player), a);
            if (!r.startsWith("refused")) {
                lead = v;
                jobId = com.mcaaiexpansion.build.Builds.jobOf(v).map(j -> j.id).orElse(null);
                results.add(first(v) + " (leads the build): " + r);
                did.computeIfAbsent(v, k -> new ArrayList<>()).add("plan_build");
                break;
            }
            results.add(first(v) + ": " + r);
            did.computeIfAbsent(v, k -> new ArrayList<>()).add("plan_build (refused)");
            if (r.contains("design")) {
                break; // an unknown design is the same for everyone: pick the right name first
            }
        }
        if (lead == null || jobId == null) {
            return String.join("; ", results);
        }
        JsonObject j = new JsonObject();
        j.addProperty("id", jobId);
        for (VillagerEntityMCA v : who) {
            if (v == lead || !results.stream().noneMatch(x -> x.startsWith(first(v) + ":"))) {
                continue; // the leader, or one who already refused to plan it
            }
            String r = Tools.get("join_build").run(new ToolContext(v, player), j);
            results.add(first(v) + ": " + r);
            did.computeIfAbsent(v, k -> new ArrayList<>()).add("join_build" + (r.startsWith("refused") ? " (refused)" : ""));
        }
        return String.join("; ", results);
    }

    private static String first(VillagerEntityMCA v) {
        String n = ChatRouting.norm(v.getName().getString());
        return n.contains(" ") ? n.substring(0, n.indexOf(' ')) : n;
    }

    // ---- tools ----

    private static JsonArray tools() {
        return tools(false);
    }

    /** raw: the built-in wording (for writing the prompt files), else what the prompt files say. */
    static JsonArray tools(boolean raw) {
        JsonArray arr = new JsonArray();
        JsonObject act = Tools.schema(
                "action", "string", "follow, stay, move_freely, go_home, attack, stop_fighting, guard_here, draw_weapon, march (marching orders: to, stance hold/attack, target), mount (get on the nearest free saddled horse or other mount; each takes a different one), dismount, change_job (needs job, e.g. guard, archer, farmer), do_chore (an unpaid favour: only villagers close to the speaker), offer_work (paid work: chore, minutes, price_item, price_count; each villager offers their own job for one click), join_build (help the speaker's newest building job), plan_build (ONE building for the whole group: needs design; the first villager plans it and the others listed join it), add_patrol_post / remove_patrol_post (guards; needs name)",
                "name", "string", "For add_patrol_post / remove_patrol_post: the post's name (or all)",
                "target", "string", "For attack: a name, mob type, \"nearest hostile\" or \"attacker of NAME\"",
                "chore", "string", "For do_chore and offer_work: chop, harvest, fish, hunt or mine",
                "minutes", "integer", "For offer_work: how long each works",
                "price_item", "string", "For offer_work: what each wants, e.g. emerald",
                "price_count", "integer", "For offer_work: how many each wants",
                "radius", "integer", "For guard_here and march",
                "design", "string", "For plan_build: the design, e.g. plains small house 1 (a kind like \"small house\" lists the matching ones)",
                "place", "string", "For guard_here: a village building to guard (tavern, town hall, armory, graveyard...)",
                "to", "string", "For march: here, there (where the speaker looks), a player, a village, a known place, or x y z",
                "stance", "string", "For march: hold (default) or attack",
                "job", "string", "For change_job: the new job (guard, archer, farmer, none...)",
                "borrow", "boolean", "For mount: true if the speaker said to take other players' animals too (each listed villager still chose to)");
        JsonObject list = new JsonObject();
        list.addProperty("type", "array");
        JsonObject str = new JsonObject();
        str.addProperty("type", "string");
        list.add("items", str);
        list.addProperty("description", "Names of the villagers who do it (only those who agreed)");
        act.getAsJsonObject("properties").add("villagers", list);
        arr.add(fn("group_act", "Make the listed villagers do something now.", act, raw));

        JsonObject rule = Tools.ruleSchema();
        rule.getAsJsonObject("properties").add("villagers", list.deepCopy());
        arr.add(fn("group_rule", "Give the listed villagers the same standing order (see add_rule: when/do/filter/value/text/minutes...).", rule, raw));
        arr.add(fn("look_around", "See who and what is around the group.", Tools.schema(), raw));
        return arr;
    }

    private static JsonObject fn(String name, String desc, JsonObject params, boolean raw) {
        String key = "tool." + (name.equals("look_around") ? "group_look_around" : name);
        JsonObject f = new JsonObject();
        f.addProperty("name", name);
        f.addProperty("description", raw ? desc : Prompts.t(key, desc));
        f.add("parameters", raw ? params : Prompts.paramsAt(key, params));
        JsonObject o = new JsonObject();
        o.addProperty("type", "function");
        o.add("function", f);
        return o;
    }

    private static String act(MinecraftServer server, ServerPlayer player, Map<String, VillagerEntityMCA> byName, String name, JsonObject args,
                              Map<VillagerEntityMCA, List<String>> did) {
        try {
            return Brain.onServer(server, () -> {
                if (name.equals("look_around")) {
                    VillagerEntityMCA any = byName.values().iterator().next();
                    return Tools.get("look_around").run(new ToolContext(any, player), new JsonObject());
                }
                List<VillagerEntityMCA> who = new ArrayList<>();
                if (args.has("villagers") && args.get("villagers").isJsonArray()) {
                    for (JsonElement e : args.getAsJsonArray("villagers")) {
                        String n = ChatRouting.norm(e.getAsString());
                        VillagerEntityMCA v = byName.containsKey(n) ? byName.get(n) : byName.get(n.contains(" ") ? n.substring(0, n.indexOf(' ')) : n);
                        if (v != null && v.isAlive() && !who.contains(v)) {
                            who.add(v);
                        }
                    }
                }
                if (who.isEmpty()) {
                    return "nobody listed";
                }
                if (!name.equals("group_rule") && Tools.str(args, "action").equalsIgnoreCase("plan_build")) {
                    return planTogether(player, who, args, did);
                }
                String tool;
                JsonObject a = args.deepCopy();
                a.remove("villagers");
                if (name.equals("group_rule")) {
                    tool = "add_rule";
                } else {
                    String action = Tools.str(args, "action").toLowerCase(Locale.ROOT);
                    tool = switch (action) {
                        case "stay" -> "stay_here";
                        case "follow", "move_freely", "go_home", "attack", "stop_fighting", "guard_here", "draw_weapon", "do_chore", "offer_work", "join_build", "march",
                             "add_patrol_post", "remove_patrol_post", "mount", "dismount", "change_job" -> action;
                        default -> null;
                    };
                    if (tool == null) {
                        return "unknown action " + action;
                    }
                    a.remove("action");
                }
                Tool t = Tools.get(tool);
                List<String> results = new ArrayList<>();
                for (VillagerEntityMCA v : who) {
                    String r = t.run(new ToolContext(v, player), a);
                    results.add(first(v) + ": " + r);
                    did.computeIfAbsent(v, k -> new ArrayList<>()).add(tool + (r.startsWith("refused") ? " (refused)" : ""));
                    if (tool.equals("move_freely")) {
                        Attention.stop(v.getUUID());
                    }
                }
                return String.join("; ", results);
            });
        } catch (Exception e) {
            return "something went wrong";
        }
    }

    /** World closed: forget per-villager state. */
    public static void reset() {
        PENDING.clear();
    }

    /** A villager died or was removed: forget its state. */
    public static void forgetVillager(java.util.UUID id) {
    }

    private GroupBrain() {
    }
}
