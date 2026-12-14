package com.mcaaiexpansion;

import net.neoforged.neoforge.common.ModConfigSpec;

import java.util.function.Supplier;

/** config/mca_ai_expansion-common.toml (server side). */
public final class Config {
    public static final ModConfigSpec SPEC;

    public static final ModConfigSpec.IntValue MOOD_START_MIN;
    public static final ModConfigSpec.IntValue MOOD_START_MAX;
    public static final ModConfigSpec.IntValue MOOD_RECOVERY_TARGET;
    public static final ModConfigSpec.IntValue MOOD_RECOVERY_MINUTES;

    public static final ModConfigSpec.BooleanValue CHAT_SHOW_ACTION_NOTES;
    public static final ModConfigSpec.BooleanValue CHAT_NEARBY_ONLY;
    public static final ModConfigSpec.DoubleValue CHAT_RANGE;
    public static final ModConfigSpec.BooleanValue CHAT_INSTANT_REPLIES;
    public static final ModConfigSpec.BooleanValue CHAT_MIRROR;
    public static final ModConfigSpec.IntValue CHAT_CRY_SECONDS;
    public static final ModConfigSpec.IntValue CHAT_HURT_SECONDS;
    public static final ModConfigSpec.IntValue CHAT_GRIEF_SECONDS;
    public static final ModConfigSpec.BooleanValue AGE_SPEECH;
    public static final ModConfigSpec.BooleanValue CHAT_SMART_ROUTING;
    public static final ModConfigSpec.IntValue CHAT_LINGER_SECONDS;
    public static final ModConfigSpec.BooleanValue CHAT_MENU_TALK;
    public static final ModConfigSpec.BooleanValue CHAT_MENU_GREETING;
    public static final ModConfigSpec.BooleanValue CHAT_HEARTS_FROM_TALK;
    public static final ModConfigSpec.IntValue CHAT_HEARTS_MAX_STEP;
    public static final ModConfigSpec.IntValue CHAT_HEARTS_DAILY_GAIN;
    public static final ModConfigSpec.IntValue CHAT_HEARTS_TALK_MAX;
    public static final ModConfigSpec.IntValue CHAT_HEARTS_GIFT_MAX;
    public static final ModConfigSpec.IntValue CHAT_HEARTS_INTERACTION_MAX;
    public static final ModConfigSpec.BooleanValue CHAT_HEARTS_SLOW_MCA;
    public static final ModConfigSpec.BooleanValue GROUP_ENABLED;
    public static final ModConfigSpec.IntValue GROUP_MAX;

    public static final ModConfigSpec.BooleanValue MEMORY_PERSIST;
    public static final ModConfigSpec.IntValue MEMORY_CHARS;
    public static final ModConfigSpec.IntValue MEMORY_DAYS;
    public static final ModConfigSpec.BooleanValue MEMORY_BONDS;
    public static final ModConfigSpec.IntValue MEMORY_BONDS_MIN_TALKS;
    public static final ModConfigSpec.IntValue MEMORY_BONDS_EVERY;
    public static final ModConfigSpec.IntValue MEMORY_BONDS_CHARS;
    public static final ModConfigSpec.BooleanValue POLICY_ROMANCE;
    public static final ModConfigSpec.BooleanValue POLICY_CRUSHES;
    public static final ModConfigSpec.DoubleValue POLICY_CRUSH_MATCH;
    public static final ModConfigSpec.IntValue POLICY_CRUSH_WILD_CHANCE;
    public static final ModConfigSpec.BooleanValue POLICY_JOB_CHANGES;
    public static final ModConfigSpec.BooleanValue POLICY_VILLAGE_DEFENCE;
    public static final ModConfigSpec.ConfigValue<String> POLICY_DEFEND_PLAYERS_RANK;
    public static final ModConfigSpec.BooleanValue POLICY_DEFEND_AGAINST_PLAYERS;
    public static final ModConfigSpec.BooleanValue POLICY_SECRET_ROMANCE;
    public static final ModConfigSpec.BooleanValue POLICY_SPOUSE_AFFAIRS;
    public static final ModConfigSpec.IntValue POLICY_SECRET_HEARTS;
    public static final ModConfigSpec.IntValue POLICY_SECRET_CHILD_HEARTS;
    public static final ModConfigSpec.IntValue POLICY_LEAVE_SPOUSE_HEARTS;
    public static final ModConfigSpec.BooleanValue POLICY_CRUSH_DRIFT;
    public static final ModConfigSpec.BooleanValue POLICY_CRUSH_RETURN;
    public static final ModConfigSpec.DoubleValue POLICY_MIN_SINGLE_SHARE;
    public static final ModConfigSpec.IntValue POLICY_CRUSH_COURT_MIN_DAYS;
    public static final ModConfigSpec.IntValue POLICY_CRUSH_COURT_MAX_DAYS;

    public static final ModConfigSpec.BooleanValue BRAIN_ENABLED;
    public static final ModConfigSpec.ConfigValue<String> BRAIN_ENDPOINT;
    public static final ModConfigSpec.ConfigValue<String> BRAIN_MODEL;
    public static final ModConfigSpec.ConfigValue<String> BRAIN_TOKEN;
    public static final ModConfigSpec.IntValue BRAIN_MAX_TOOL_ROUNDS;
    public static final ModConfigSpec.IntValue BRAIN_MAX_TOKENS;
    public static final ModConfigSpec.IntValue BRAIN_TIMEOUT_SECONDS;
    public static final ModConfigSpec.BooleanValue BRAIN_LOG_TOOLS;
    public static final ModConfigSpec.ConfigValue<String> BRAIN_PROMPT_STYLE;
    public static final ModConfigSpec.BooleanValue BRAIN_DUMP_PROMPTS;
    public static final ModConfigSpec.ConfigValue<String> BRAIN_SYSTEM_PROMPT;

    public static final ModConfigSpec.BooleanValue POLICY_HEARTS_GATE;
    public static final ModConfigSpec.IntValue POLICY_FOLLOW_HEARTS;
    public static final ModConfigSpec.IntValue POLICY_SMALL_ORDER_HEARTS;
    public static final ModConfigSpec.IntValue POLICY_ARMOR_HEARTS;
    public static final ModConfigSpec.IntValue POLICY_WORK_HEARTS;
    public static final ModConfigSpec.IntValue POLICY_FAVOUR_HEARTS;
    public static final ModConfigSpec.IntValue POLICY_NIGHT_WORK_HEARTS;
    public static final ModConfigSpec.IntValue POLICY_FAVOUR_MINUTES;
    public static final ModConfigSpec.IntValue POLICY_FAVOUR_DAYS;
    public static final ModConfigSpec.ConfigValue<String> POLICY_PATROL_RANK;
    public static final ModConfigSpec.IntValue POLICY_PATROL_HEARTS;
    public static final ModConfigSpec.IntValue POLICY_INVENTORY_HEARTS;
    public static final ModConfigSpec.IntValue POLICY_GUARD_FREE_MINUTES;
    public static final ModConfigSpec.IntValue POLICY_SHARE_HEARTS;
    public static final ModConfigSpec.DoubleValue POLICY_SHARE_PER_EMERALD;
    public static final ModConfigSpec.ConfigValue<java.util.List<? extends Double>> POLICY_SHARE_RANK_WORTH;
    public static final ModConfigSpec.DoubleValue POLICY_EXCHANGE_RATIO;
    public static final ModConfigSpec.BooleanValue WORK_KEEP_HARVEST;
    public static final ModConfigSpec.BooleanValue WORK_KEEP_LOOT;
    public static final ModConfigSpec.ConfigValue<java.util.List<? extends String>> WORK_HEALER_JOBS;
    public static final ModConfigSpec.BooleanValue TIDY_ENABLED;
    public static final ModConfigSpec.IntValue TIDY_MINUTES;
    public static final ModConfigSpec.BooleanValue ROAM_ENABLED;
    public static final ModConfigSpec.IntValue ROAM_MINUTES;
    public static final ModConfigSpec.BooleanValue ROAM_LOG;
    public static final ModConfigSpec.BooleanValue LIFE_PLANS;
    public static final ModConfigSpec.BooleanValue LIFE_GREETINGS;
    public static final ModConfigSpec.BooleanValue LIFE_PROMISES;
    public static final ModConfigSpec.BooleanValue LIFE_DATES;
    public static final ModConfigSpec.BooleanValue LIFE_LOYALTY;
    public static final ModConfigSpec.BooleanValue LIFE_VILLAGER_DATES;
    public static final ModConfigSpec.BooleanValue LIFE_RESCUES;
    public static final ModConfigSpec.BooleanValue LIFE_QUESTS;
    public static final ModConfigSpec.BooleanValue LIFE_QUIRKS;
    public static final ModConfigSpec.BooleanValue LIFE_THOUGHTS;
    public static final ModConfigSpec.BooleanValue LIFE_CRAFT_AT_WORKSTATION;
    public static final ModConfigSpec.BooleanValue BUILD_AUTOCRAFT;
    public static final ModConfigSpec.BooleanValue BUILD_DIG_OUT;
    public static final ModConfigSpec.BooleanValue LIFE_CRAFT_AFFIXES;
    public static final ModConfigSpec.BooleanValue LIFE_STOCK;
    public static final ModConfigSpec.BooleanValue LIFE_REPAIRS;
    public static final ModConfigSpec.BooleanValue LIFE_REPAIR_SKILL;
    public static final ModConfigSpec.IntValue LIFE_FOLLOW_CHECK;
    public static final ModConfigSpec.IntValue LIFE_HOME_NIGHTS;
    public static final ModConfigSpec.BooleanValue LIFE_RESCUE_TELEPORTS;
    public static final ModConfigSpec.IntValue LIFE_HOME_TELEPORT_MINUTES;
    public static final ModConfigSpec.IntValue LIFE_HOME_MAX_BLOCKS;
    public static final ModConfigSpec.BooleanValue LIFE_VISITORS_ON_TIME;
    public static final ModConfigSpec.IntValue LIFE_UNSTICK_DAYS;
    public static final ModConfigSpec.BooleanValue LIFE_ROLEPLAY;
    public static final ModConfigSpec.BooleanValue LIFE_ACTION_EFFECTS;
    public static final ModConfigSpec.DoubleValue LIFE_IDLE_LAUGH;
    public static final ModConfigSpec.BooleanValue LIFE_ACTION_HITS;
    public static final ModConfigSpec.BooleanValue LIFE_ASK_HELP;
    public static final ModConfigSpec.DoubleValue LIFE_HELP_HEALTH;
    public static final ModConfigSpec.BooleanValue LIFE_GOLDEN_APPLES;
    public static final ModConfigSpec.IntValue LIFE_CURE_HEARTS;
    public static final ModConfigSpec.BooleanValue LIFE_INFIRMARY;
    public static final ModConfigSpec.DoubleValue LIFE_INFIRMARY_HEALTH;
    public static final ModConfigSpec.IntValue LIFE_INFIRMARY_HEAL;
    public static final ModConfigSpec.BooleanValue BUILD_RETURN_LEFTOVERS;
    public static final ModConfigSpec.IntValue LIFE_OWN_DAYS;
    public static final ModConfigSpec.IntValue LIFE_OWN_PLAYER_MINUTES;
    public static final ModConfigSpec.IntValue LIFE_GREET_MINUTES;
    public static final ModConfigSpec.IntValue LIFE_GREET_PLAYER_MINUTES;
    public static final ModConfigSpec.IntValue LIFE_GREET_HEARTS;
    public static final ModConfigSpec.IntValue TIDY_KEEP_STACK;
    public static final ModConfigSpec.DoubleValue TIDY_CHEAP_EACH;
    public static final ModConfigSpec.IntValue TIDY_STURDY_DURABILITY;
    public static final ModConfigSpec.ConfigValue<String> POLICY_BED_RANK;
    public static final ModConfigSpec.IntValue POLICY_GIFT_BACK_HEARTS;
    public static final ModConfigSpec.IntValue POLICY_GIFT_BACK_PER_VALUE;
    public static final ModConfigSpec.BooleanValue POLICY_MAYOR_OVERRIDES;
    public static final ModConfigSpec.BooleanValue POLICY_OUTLAWS_REFUSED;
    public static final ModConfigSpec.IntValue POLICY_SULK_MOOD;
    public static final ModConfigSpec.IntValue POLICY_FIGHT_MOBS_HEARTS;
    public static final ModConfigSpec.BooleanValue POLICY_ATTACK_PLAYERS;
    public static final ModConfigSpec.BooleanValue POLICY_ORDERED_PLAYER_ATTACKS;
    public static final ModConfigSpec.IntValue POLICY_HATE_HEARTS;
    public static final ModConfigSpec.IntValue POLICY_LOYAL_HEARTS;

    public static final ModConfigSpec.BooleanValue RULES_ENABLED;
    public static final ModConfigSpec.IntValue RULES_MAX_PER_VILLAGER;
    public static final ModConfigSpec.IntValue RULES_DEFAULT_MINUTES;
    public static final ModConfigSpec.IntValue RULES_WAKE_COOLDOWN;

    public static final ModConfigSpec.BooleanValue BUILD_ENABLED;
    public static final ModConfigSpec.ConfigValue<java.util.List<? extends String>> BUILD_FAST_JOBS;
    public static final ModConfigSpec.IntValue BUILD_FAST_TICKS;
    public static final ModConfigSpec.IntValue BUILD_SLOW_TICKS;
    public static final ModConfigSpec.BooleanValue BUILD_BOSS_BAR;
    public static final ModConfigSpec.BooleanValue BUILD_ALLOW_CLEAR_EVERYTHING;

    public static final ModConfigSpec.BooleanValue TRADES_IN_PROMPT;
    public static final ModConfigSpec.BooleanValue ADDON_OPTIONS;
    public static final ModConfigSpec.ConfigValue<java.util.List<? extends String>> ADDON_CONFIRM;
    public static final ModConfigSpec.BooleanValue ADDON_AWARENESS;
    public static final ModConfigSpec.IntValue TRADES_MAX;

    static {
        ModConfigSpec.Builder b = new ModConfigSpec.Builder();

        b.comment("Villager mood (MCA range -15..15).").push("mood");
        MOOD_START_MIN = b.comment("Lowest mood a newly generated villager starts with (MCA default rolls -15..15).")
                .defineInRange("startMin", 2, -15, 15);
        MOOD_START_MAX = b.comment("Highest mood a newly generated villager starts with.")
                .defineInRange("startMax", 12, -15, 15);
        MOOD_RECOVERY_TARGET = b.comment("Villagers below this mood slowly drift up to it on their own.")
                .defineInRange("recoveryTarget", 5, -15, 15);
        MOOD_RECOVERY_MINUTES = b.comment("Minutes per +1 mood of recovery. 0 turns recovery off.")
                .defineInRange("recoveryMinutes", 5, 0, 1440);
        b.pop();

        b.comment("Talking to villagers through normal chat.").push("chat");
        CHAT_NEARBY_ONLY = b.comment("Show a player's message to a villager only to players nearby, like MCA does for the villager's reply.")
                .define("nearbyOnly", true);
        CHAT_RANGE = b.comment("Range in blocks for nearbyOnly.")
                .defineInRange("range", 20.0, 1.0, 256.0);
        CHAT_INSTANT_REPLIES = b.comment("Villagers answer AI chat at once. MCA's own way makes them walk up to the player first, which can take a long time.")
                .define("instantReplies", true);
        CHAT_SMART_ROUTING = b.comment("Work out which villager a message is for: a villager addressed by name, the one you are looking at, the one",
                        "you are already talking to, then any villager named. MCA's own way sends it to any villager whose name appears.")
                .define("smartRouting", true);
        CHAT_LINGER_SECONDS = b.comment("After answering, a villager walks over and stays near you, looking at you, for this many seconds after",
                        "your last message in game chat (not the talk menu), unless following, staying, or the conversation ended (a goodbye from either side). 0 = off.")
                .defineInRange("lingerSeconds", 30, 0, 600);
        CHAT_MENU_TALK = b.comment("MCA's Talk button opens a typed conversation with the villager's AI (the same conversation as in chat), shown in the menu.",
                "false = MCA's scripted dialogue.").define("menuTalk", true);
        CHAT_SHOW_ACTION_NOTES = b.comment("Debugging: show the notes kept for the AI in the talk window, in brackets: which tools a villager used after each reply",
                "(\"(actions: follow)\"), and its private notes about deals. false = only what villagers say, and gifts you gave.")
                .define("showActionNotes", false);
        CHAT_MIRROR = b.comment("MCA's own villager lines in chat (a guard's battle cry, answers to interactions, baby noises) also go into the",
                "villager's conversation, so the talk menu shows the same as chat and the AI knows what it said.").define("mirrorVillagerLines", true);
        CHAT_CRY_SECONDS = b.comment("MCA's battle cries (\"For honor!\"): at most one per villager this often, in seconds. 0 = as often as MCA likes.").defineInRange("battleCrySeconds", 45, 0, 3600);
        CHAT_HURT_SECONDS = b.comment("MCA's screams, cries for help and \"ow\" lines: at most one per villager this often, in seconds. 0 = as often as MCA likes.").defineInRange("panicLineSeconds", 30, 0, 3600);
        CHAT_GRIEF_SECONDS = b.comment("MCA's mourning lines at the graveyard: at most one per villager this often, in seconds. 0 = as often as MCA likes.").defineInRange("mourningLineSeconds", 300, 0, 3600);
        AGE_SPEECH = b.comment("Babies never use the AI: chat or the talk menu gets MCA's baby words, the same as interacting with them. Toddlers and",
                "children talk like children and can only play, follow, eat and ask for food.").define("ageSpeech", true);
        CHAT_MENU_GREETING = b.comment("Opening a fresh conversation in the menu (10 minutes since the last one), the villager greets you in its own words (one AI request).")
                .define("menuGreeting", true);
        CHAT_HEARTS_FROM_TALK = b.comment("The villager's AI may change its hearts with you from what you say or do in conversation, through MCA's own hearts",
                "(particles, mood, interaction fatigue).").define("heartsFromTalk", true);
        CHAT_HEARTS_MAX_STEP = b.comment("Most hearts one change can move (MCA's joke or hug is about 5).").defineInRange("heartsMaxStep", 5, 1, 20);
        CHAT_HEARTS_DAILY_GAIN = b.comment("Daily warmth: most hearts a player can gain with one villager per Minecraft day from conversation with the AI",
                        "(losses are not capped). With slowMcaHearts on, gifts and MCA's own interactions count toward it too. Gains never add MCA's",
                        "interaction fatigue; losses do. Finished tasks go past it but count toward it.",
                        "Past half of it gains are at most 1 at a time, and near it the villager softly has to get on with its day.")
                .defineInRange("heartsDailyGain", 20, 0, 1000);
        CHAT_HEARTS_TALK_MAX = b.comment("Most hearts one nice message can earn (personality bonus included), about what MCA gives for a good chat or joke.",
                "Gifts, rescues and tasks are separate.").defineInRange("heartsTalkMax", 5, 1, 20);
        CHAT_HEARTS_SLOW_MCA = b.comment("Off (default): MCA's own hearts are left as MCA (and other MCA addons) made them: gifts and Interact actions",
                        "(chat, joke, hug, flirt, kiss...) give their usual hearts. On: slower relationships everywhere: gifts give hearts on a curve",
                        "(heartsGiftMax), Interact actions give half (heartsInteractionMax), and both count in the daily limit.")
                .define("slowMcaHearts", false);
        CHAT_HEARTS_GIFT_MAX = b.comment("With slowMcaHearts on: most hearts one gift can give. MCA's gift value is turned into hearts on a curve",
                "(value^0.6: 1 -> 1, 10 -> 4, 31 -> 8), then capped here, then counted in the daily limit.").defineInRange("heartsGiftMax", 5, 1, 50);
        CHAT_HEARTS_INTERACTION_MAX = b.comment("With slowMcaHearts on: MCA's own Interact actions give half their usual hearts, at most this many,",
                "and count in the daily limit. Losses are unchanged.").defineInRange("heartsInteractionMax", 4, 1, 50);
        GROUP_ENABLED = b.comment("Group orders: \"everyone ...\", \"all of you ...\", \"guards, ...\" go to every villager within range in one AI request.")
                .define("groupOrders", true);
        GROUP_MAX = b.comment("Most villagers in one group order.").defineInRange("groupMax", 10, 2, 32);
        b.pop();

        b.comment("Conversation memory (MCA keeps ~768 characters for 45 minutes, lost on restart).").push("memory");
        MEMORY_PERSIST = b.comment("Save conversation memory with the world so it survives restarts.")
                .define("persist", true);
        MEMORY_CHARS = b.comment("Characters of conversation each villager remembers.")
                .defineInRange("characters", 4000, 256, 32000);
        MEMORY_DAYS = b.comment("In-game days without talking before a villager forgets a conversation.")
                .defineInRange("forgetAfterDays", 7, 1, 3650);
        MEMORY_BONDS = b.comment("Lasting memories: spouses, family and people a villager talks with a lot get a few lines that last for good (key moments,",
                "promises, what they told each other). The AI rewrites them now and then (one small extra request).").define("lastingMemories", true);
        MEMORY_BONDS_MIN_TALKS = b.comment("Exchanges with someone (not family) before the villager starts keeping lasting memories of them.")
                .defineInRange("lastingAfterTalks", 20, 1, 1000);
        MEMORY_BONDS_EVERY = b.comment("Rewrite the lasting memories every this many exchanges.").defineInRange("lastingEvery", 10, 2, 200);
        MEMORY_BONDS_CHARS = b.comment("Size of the lasting memories per person, in characters.").defineInRange("lastingCharacters", 700, 100, 4000);
        b.pop();

        b.comment("The smart villager brain: replaces MCA's chat AI answer with a tool-calling conversation.",
                "Uses MCA's chat AI settings (endpoint, model, token from /mca chatAI) unless overridden here.",
                "Any OpenAI-compatible /chat/completions endpoint that supports tools works (Anthropic, OpenAI, OpenRouter, local Ollama...).").push("brain");
        BRAIN_ENABLED = b.comment("Use the smart brain. false = MCA's own chat AI answers (with this mod's memory, trades and colour fixes).")
                .define("enabled", true);
        BRAIN_ENDPOINT = b.comment("Override the endpoint (blank = MCA's villagerChatAIEndpoint).").define("endpoint", "");
        BRAIN_MODEL = b.comment("Override the model (blank = MCA's villagerChatAIModel).").define("model", "");
        BRAIN_TOKEN = b.comment("Override the API key sent with endpoint (blank = MCA's villagerChatAIToken). For a local server such as LM Studio",
                "or Ollama set any text (e.g. local), so MCA's real key is never sent to it.").define("token", "");
        BRAIN_MAX_TOOL_ROUNDS = b.comment("Most tool-call rounds per answer (each round is one more request).")
                .defineInRange("maxToolRounds", 4, 0, 10);
        BRAIN_MAX_TOKENS = b.comment("max_tokens sent with each request, also the most background lines (thoughts, memories) may use. 0 = endpoint default (background: 1200). A slow local model: about 400.")
                .defineInRange("maxTokens", 0, 0, 8192);
        BRAIN_TIMEOUT_SECONDS = b.comment("HTTP timeout per request.").defineInRange("timeoutSeconds", 30, 5, 300);
        BRAIN_LOG_TOOLS = b.comment("Log every tool call and its result to the server log.").define("logTools", true);
        BRAIN_PROMPT_STYLE = b.comment("Wording of the instructions sent to the AI: full (plain sentences) or condensed (short keyword lists, fewer tokens; may answer a bit worse).",
                "Both sets are text files in config/mca_ai_expansion/prompts/ (full/ and condensed/), read at server start; a line missing from condensed uses the full one.")
                .define("promptStyle", "full", o -> o instanceof String s && (s.equalsIgnoreCase("full") || s.equalsIgnoreCase("condensed")));
        BRAIN_DUMP_PROMPTS = b.comment("Debugging: write each villager's latest full prompt (system text, conversation, tools sent, rough token counts) to",
                "logs/mca_ai_expansion_prompts/<villager>.txt, overwritten every reply. Contains players' chat: leave off normally.").define("dumpPrompts", false);
        BRAIN_SYSTEM_PROMPT = b.comment("The opening of every villager prompt ($villager = its name). Empty = the built-in one. MCA's own villagerChatAISystemPrompt",
                "is not used while the smart brain is on.").define("systemPrompt", "");
        b.pop();

        b.comment("What a villager will do for whom. The AI decides whether it wants to; these are hard limits it cannot be",
                "talked past. Hearts are MCA hearts with the player asking (0 = stranger, 100 = marriage level).").push("policy");
        POLICY_HEARTS_GATE = b.comment("Hard hearts limits below: true = following, small orders, armour and work are refused under those hearts whatever the villager",
                "thinks. false (default) = the villager decides for itself from how close you are, its personality and mood. Outlaws, sulking and the attack rules apply either way.")
                .define("heartsLimits", false);
        POLICY_FOLLOW_HEARTS = b.comment("Hearts needed before a villager will follow a player.")
                .defineInRange("followHearts", 10, -1000, 1000);
        POLICY_SMALL_ORDER_HEARTS = b.comment("Hearts needed for small requests: stay here, move along, go home.")
                .defineInRange("smallOrderHearts", -10, -1000, 1000);
        POLICY_ARMOR_HEARTS = b.comment("Hearts needed to make a villager put on or take off armour.")
                .defineInRange("armorHearts", 30, -1000, 1000);
        POLICY_WORK_HEARTS = b.comment("Hearts needed before a villager will do a chore (chop, harvest, fish, hunt, mine) or guard a spot for a player.")
                .defineInRange("workHearts", 50, -1000, 1000);
        POLICY_FAVOUR_HEARTS = b.comment("Hearts needed before a villager will do a chore for a player as a favour (unpaid; see favourMinutes and favourDays).",
                        "Paid work (hired with a price) only needs the villager not to dislike the player.",
                        "For free work like other addons' villagers (Townstead's Order Sheets): favourHearts -1000, favourMinutes 240, favourDays 0.")
                .defineInRange("favourHearts", 75, -1000, 1000);
        POLICY_FAVOUR_MINUTES = b.comment("Longest chore a villager does as a favour, in minutes (village leaders and hired mercenaries: up to 240).")
                .defineInRange("favourMinutes", 20, 5, 240);
        POLICY_FAVOUR_DAYS = b.comment("In-game days before the same villager does another favour for the same player (0 = no wait).")
                .defineInRange("favourDays", 3, 0, 30);
        POLICY_NIGHT_WORK_HEARTS = b.comment("Work stops at night (except for guards). Hearts needed before a villager may agree to keep working through the night.")
                .defineInRange("nightWorkHearts", 75, -1000, 1000);
        POLICY_PATROL_RANK = b.comment("Village rank that may set or change a guard's patrol route without enough hearts (outlaw, peasant, merchant, noble, mayor, monarch).")
                .define("patrolRank", "noble");
        POLICY_PATROL_HEARTS = b.comment("Hearts with a guard needed to set or change its patrol route without that rank (directing the village's guards should take real trust).")
                .defineInRange("patrolHearts", 75, -1000, 1000);
        POLICY_INVENTORY_HEARTS = b.comment("Hearts needed to open a villager's inventory from MCA's menu, for anyone who is not family or the player's own",
                "mercenary (what a villager carries is its own: gifts, earnings, things held for deals). Other addons that show the button to everyone",
                "(Townstead) still need this.").defineInRange("inventoryHearts", 75, -1000, 1000);
        POLICY_GUARD_FREE_MINUTES = b.comment("Minutes a guard or archer follows or guards for a player as a favour; after that its personality decides:",
                        "carry on for free, ask for payment, or go back to duty. Mayors and monarchs command guards for free.")
                .defineInRange("guardFreeMinutes", 10, 1, 1440);
        POLICY_BED_RANK = b.comment("Village rank that may give a villager a bed that already belongs to someone else (that villager loses it).")
                .define("bedReplaceRank", "noble");
        POLICY_GIFT_BACK_HEARTS = b.comment("Gifts become the villager's own. Hearts needed to get a gifted item back = this base",
                        "+ giftBackPerValue for every heart the gift earned when it was given (how much MCA judged the villager valued it),",
                        "+20 for greedy villagers, capped at 100. A loaf of bread comes back easily, a prized sword does not.")
                .defineInRange("giftBackHearts", 10, -1000, 1000);
        POLICY_GIFT_BACK_PER_VALUE = b.comment("Extra hearts needed per heart the gift was worth.")
                .defineInRange("giftBackPerValue", 5, 0, 100);
        POLICY_ROMANCE = b.comment("Villagers may flirt, court, have crushes and be loving partners (never explicit). false = no romance in their talk:",
                "a spouse is a close, caring partner; marriage (MCA's rings) and having children still work.").define("romance", false);
        POLICY_CRUSHES = b.comment("With romance on: about half of single villagers have a crush, on their best match in the village (or, rarely, a player",
                "they like), worked out from their data when needed; village weddings only happen between mutual crushes.").define("crushes", true);
        POLICY_CRUSH_MATCH = b.comment("How good a match has to be before a single villager gets a crush (an average match is about 10; lower = more crushes).")
                .defineInRange("crushMatch", 12.0, 0.0, 40.0);
        POLICY_MIN_SINGLE_SHARE = b.comment("Village weddings stop when one more would leave less than this share of the village's adults single (0.4 = 40%).",
                        "Crushes and heartache carry on; players can still marry whoever they like.").defineInRange("minSingleShare", 0.4, 0.0, 1.0);
        POLICY_CRUSH_RETURN = b.comment("A single villager with no crush can slowly come to like someone whose crush on them has run its course (a small chance per in-game day,",
                        "by compatibility and personality). Weddings need a mutual crush, so without this few couples form.").define("crushReturn", true);
        POLICY_CRUSH_DRIFT = b.comment("Some of a villager's idle walks go to stand near its crush: more often and closer for bold personalities, rarely and from a distance for shy ones.")
                .define("crushDrift", true);
        POLICY_SECRET_ROMANCE = b.comment("With romance on: a player and an adult villager can have a secret relationship by talking, even alongside a marriage. It can become official,",
                        "spouses can find out and turn cold, and a found-out secret becomes a village scandal. Never explicit, never with family.").define("secretRomance", true);
        POLICY_SPOUSE_AFFAIRS = b.comment("A villager married to a player can start a secret affair with another villager, more likely the lower their hearts with that player",
                        "(one roll per in-game day). Villagers not married to a player never do.").define("spouseAffairs", true);
        POLICY_SECRET_HEARTS = b.comment("Hearts before a villager starts a secret relationship (10 more for shy personalities and for anyone taken, 10 fewer for flirty ones).")
                .defineInRange("secretHearts", 40, 0, 1000);
        POLICY_SECRET_CHILD_HEARTS = b.comment("Hearts before a secret couple can have a child.").defineInRange("secretChildHearts", 80, 0, 1000);
        POLICY_LEAVE_SPOUSE_HEARTS = b.comment("Hearts before a villager would leave their villager spouse for a player.").defineInRange("leaveSpouseHearts", 90, 0, 1000);
        POLICY_JOB_CHANGES = b.comment("Players can give, switch or take away a villager's job by talking to them. Needs the work hearts (guards and archers: the patrol rank or hearts);",
                        "a trade needs a free workstation nearby, and a villager with experience asks first, since it is lost.").define("jobChanges", true);
        POLICY_VILLAGE_DEFENCE = b.comment("A mob going for any villager calls out that village's guards and archers from all over the village, shared out between",
                        "the mobs (swordsmen and archers each on their own, closest first). Mobs are chased until killed, gone or out of reach.",
                        "They get out of bed for it, and marches, posts, patrols and work wait until the village has been safe for 30 seconds.").define("villageDefence", true);
        POLICY_DEFEND_PLAYERS_RANK = b.comment("The village's own players are defended the same way: a mob going for a player of at least this rank in the village",
                        "(peasant, merchant, noble, mayor, monarch; MCA's ranks from the town planner) calls out the guards and archers too.",
                        "The village's mayor and monarch get twice the defenders when the guards are shared out. \"none\" = villagers only.")
                .define("defendPlayersFromRank", "peasant");
        POLICY_DEFEND_AGAINST_PLAYERS = b.comment("Also against players: someone hitting one of the village's own players (above) is chased like a mob until they",
                        "have not hit one for 30 seconds. Never against the village's mayor or monarch, nor by a guard against its own family.",
                        "Only where PvP is on.").define("defendAgainstPlayers", true);
        POLICY_CRUSH_WILD_CHANCE = b.comment("Percent of single villagers of the crushing type who fall for someone at random instead of their best match",
                        "(never family, nor a truly bad match; crushMatch does not apply). Fixed per villager. More = more one-sided crushes and love triangles.")
                .defineInRange("crushWildChance", 40, 0, 100);
        POLICY_CRUSH_COURT_MIN_DAYS = b.comment("Shortest time, in in-game days, a crush lasts before MCA's village weddings may marry that villager:",
                        "for two bold people who like each other a lot. The real wait is between this and crushCourtMaxDays, by personalities, fondness and chance.")
                .defineInRange("crushCourtMinDays", 4, 0, 120);
        POLICY_CRUSH_COURT_MAX_DAYS = b.comment("Longest time a crush lasts before a wedding: for two shy people with a mild liking.")
                .defineInRange("crushCourtMaxDays", 24, 0, 120);
        POLICY_MAYOR_OVERRIDES = b.comment("Mayors and monarchs of the villager's home village skip the hearts checks.")
                .define("mayorOverrides", true);
        POLICY_OUTLAWS_REFUSED = b.comment("Villagers refuse every order from outlaws of their home village.")
                .define("outlawsRefused", true);
        POLICY_SULK_MOOD = b.comment("At or below this mood (-15..15) a villager refuses orders from anyone below mayor rank.")
                .defineInRange("sulkMood", -12, -16, 15);
        POLICY_FIGHT_MOBS_HEARTS = b.comment("Hearts needed before a villager will fight monsters or animals because a player asked.")
                .defineInRange("fightMobsHearts", 0, -1000, 1000);
        POLICY_ATTACK_PLAYERS = b.comment("Villagers may attack players: when they hate them (hateHearts) and their personality fits, in self-defence,",
                        "or when someone they are very loyal to (loyalHearts, or a mayor) asks. false = never.")
                .define("attackPlayers", true);
        POLICY_ORDERED_PLAYER_ATTACKS = b.comment("Villagers may attack a player because another player ordered it (\"attack MrWhacker on sight\", marching on a",
                "player). Also needs the server's pvp on. false = they still defend themselves and act on their own hatred, but never fight players for someone else.")
                .define("orderedPlayerAttacks", false);
        POLICY_HATE_HEARTS = b.comment("At or below these hearts a villager hates a player enough to attack them on its own.")
                .defineInRange("hateHearts", -50, -1000, 1000);
        POLICY_LOYAL_HEARTS = b.comment("Hearts with the asker needed before a villager attacks another player or villager for them.")
                .defineInRange("loyalHearts", 75, -1000, 1000);
        POLICY_SHARE_HEARTS = b.comment("Everything a villager holds is its own (harvest, loot, what it was given). Hearts with the asker needed before it",
                        "gives something away for nothing, plus sharePerEmerald for every emerald it is worth (its own trade price, else an estimate).",
                        "Greedy villagers want half as much again. Gifts need more on top, see giftBackHearts.")
                .defineInRange("shareHearts", 5, -1000, 1000);
        POLICY_SHARE_PER_EMERALD = b.comment("Extra hearts per emerald of worth (a stack of wheat ~3 emeralds, an iron sword ~3, a diamond sword ~11).")
                .defineInRange("sharePerEmerald", 4.0, 0.0, 100.0);
        POLICY_SHARE_RANK_WORTH = b.comment("Village rank whose word is enough instead of the hearts, by worth in emeralds: up to the 1st number a peasant,",
                        "up to the 2nd a merchant, up to the 3rd a noble; above that only mayors and monarchs.")
                .defineList("shareRankWorth", java.util.List.of(0.5, 4.0, 16.0), () -> 1.0, o -> o instanceof Double d && d >= 0);
        POLICY_EXCHANGE_RATIO = b.comment("A barter only goes through if what the player handed over is worth at least this share of what they get",
                        "(greedy villagers want full worth). Above that, the villager's personality decides if the deal is fair.")
                .defineInRange("exchangeRatio", 0.5, 0.0, 10.0);
        b.pop();

        b.comment("A villager's own work.").push("work");
        WORK_KEEP_HARVEST = b.comment("What a villager harvests or breaks (MCA's natural farming, chores, any mod crop) goes straight into its inventory and is its own.",
                        "Whatever doesn't fit drops as before.")
                .define("keepHarvest", true);
        WORK_KEEP_LOOT = b.comment("Loot from mobs a villager kills goes into its inventory. Players' drops are never taken.")
                .define("keepLoot", true);
        WORK_HEALER_JOBS = b.comment("Jobs that know about sickness (MCA's zombie infection and its cure) and can recognise it in others:",
                        "a job counts if its id contains one of these words (minecraft:cleric is the priest and potion maker).")
                .defineList("healerJobs", java.util.List.of("cleric", "priest", "doctor", "nurse", "medic", "physician", "healer",
                        "apothecary", "alchemist", "herbalist", "brewer", "druid", "shaman"), () -> "healer", o2 -> o2 instanceof String);
        b.pop();

        b.comment("Idle villagers explore their town now and then: a walk to a spot 12-40 blocks away at street level (never a roof or wall top),",
                "in the day, only when they have nothing else to do, without teleporting. Stops jobless villagers all gathering in one place. At night, villagers with no bed each keep to their own spot.").push("roam");
        ROAM_ENABLED = b.define("enabled", true);
        ROAM_MINUTES = b.comment("Least time between walks, in minutes (each villager waits between this and twice this).").defineInRange("minutes", 10, 1, 240);
        ROAM_LOG = b.comment("Debugging: write each walk to the server log, and each villager with no bed choosing a spot for the night.").define("logWalks", false);
        b.pop();

        b.comment("Villagers feeling alive: doing what they say they will, and sometimes speaking first.").push("life");
        LIFE_PLANS = b.comment("When a villager says it will go and do something first (\"after breakfast I'll find you\") it really does, shows it beside its name, and comes back to say so.")
                .define("plans", true);
        LIFE_GREETINGS = b.comment("Villagers who know a player well sometimes speak first in chat when that player arrives nearby (one short AI request each).").define("greetings", true);
        LIFE_PROMISES = b.comment("Villagers keep what they promise: tell you when work is done, meet you at dusk, bring food, pick a flower, show you somewhere. One short AI request when each is kept.")
                .define("promises", true);
        LIFE_ASK_HELP = b.comment("A badly hurt villager eats its own food if it has any, and otherwise asks a player within 20 blocks for help or food in chat (at most every 5 minutes).")
                .define("askForHelp", true);
        LIFE_HELP_HEALTH = b.comment("Share of health at or below which a villager counts as badly hurt.").defineInRange("helpHealth", 0.35, 0.05, 0.9);
        LIFE_GOLDEN_APPLES = b.comment("A villager turning into a zombie always takes and eats any golden apple it gets (a gift, thrown to it, from another villager,",
                "or one it already has), is cured and says thank you. Off: only MCA's own cure, a plain golden apple given with the Gift button.",
                "The item tag mca_ai_expansion:infection_cures adds other items.").define("goldenAppleCures", true);
        LIFE_CURE_HEARTS = b.comment("Hearts a cured villager gains with the player who gave it the cure (within the day's limit).").defineInRange("cureHearts", 8, 0, 50);
        LIFE_INFIRMARY = b.comment("Villagers that are turning into a zombie, or are hurt and have no food, go and rest in their village's infirmary, if it has one they can walk to.")
                .define("useInfirmary", true);
        LIFE_INFIRMARY_HEALTH = b.comment("Share of health at or below which a villager with no food goes to the infirmary.").defineInRange("infirmaryHealth", 0.5, 0.05, 0.85);
        LIFE_INFIRMARY_HEAL = b.comment("Resting in the infirmary heals half a heart every this many seconds (0 = no healing). It never cures the infection.")
                .defineInRange("infirmaryHealSeconds", 10, 0, 600);
        BUILD_RETURN_LEFTOVERS = b.comment("When a build is finished, cancelled or left, its builders put the blocks left over back in the chests or village storage it used.")
                .define("returnLeftovers", true);
        LIFE_DATES = b.comment("With romance on: dates with a villager. It follows you, reacts to where you go, and the date can go wonderfully or badly from what really happens.").define("dates", true);
        LIFE_VILLAGER_DATES = b.comment("Two single villagers who fancy each other, and married villager couples, sometimes go on a date (no AI requests), and the village gossips about how it went.").define("villagerDates", true);
        LIFE_LOYALTY = b.comment("Married and engaged villagers have a loyalty score from personality, the match and what happens in their marriage. It decides how far they will go with someone else.")
                .define("loyalty", true);
        LIFE_HOME_NIGHTS = b.comment("A villager far from its home village (over 112 blocks) that no player asked to be there (following, staying, posted, marching,",
                "working, on a date...) heads home on its this-many-th night away, guards too. 0 = off.").defineInRange("homecomingNights", 2, 0, 30);
        LIFE_RESCUE_TELEPORTS = b.comment("Teleport villagers that are really stuck: closed in with no way out for three minutes (or unable to walk home for homecomingTeleportMinutes),",
                "at most once a Minecraft day each. Only to a checked safe place, found by itself: the ground by the village bell, else a village building,",
                "else beside their bed. No safe place: they are not moved. On by default.",
                "WARNING: the checks are thorough but can't know every build or modded block. A villager could still be put somewhere bad,",
                "or be taken out of a closed room you keep it in (unless it was told to stay).",
                "Off: stuck villagers stay where they are until they find a way or a player helps them. Builders still use their scaffolding, and a villager",
                "stuck inside a block still steps out of it.").define("rescueTeleports", true);
        LIFE_HOME_TELEPORT_MINUTES = b.comment("If the walk home has not got it there in this many minutes, it is brought home. Only with rescueTeleports on.").defineInRange("homecomingTeleportMinutes", 10, 1, 120);
        LIFE_HOME_MAX_BLOCKS = b.comment("A villager farther than this from its home village (taken away by a player, in a mob-catching backpack, on a ship...)",
                "counts as moved away: it does not head home, and it is never teleported more than this far (rescues included). Give it a bed where it is",
                "to make that its home. 0 = no limit.").defineInRange("homeMaxBlocks", 500, 0, 1000000);
        LIFE_VISITORS_ON_TIME = b.comment("Inn visitors (adventurers, cultists) leave when their stay is over by the world clock, even if they spent it somewhere",
                "the game was not updating (a force-loaded village with no player near). Off: MCA's own timer, which stops in those places, so",
                "visitors can pile up at an inn that is kept loaded.").define("visitorsLeaveOnTime", true);
        LIFE_UNSTICK_DAYS = b.comment("A villager seen around noon within 4 blocks of the same spot this many days running, with no player keeping it there",
                "(staying, posted, working, patrol...), may be stuck: if it really is closed in, it is rescued (see rescueTeleports, which has to be on). 0 = off.")
                .defineInRange("unstickDays", 3, 0, 30);
        LIFE_FOLLOW_CHECK = b.comment("A villager following someone for a reason (\"to get my new bed\") that has heard nothing from them for this many minutes",
                "asks itself once whether to carry on (one AI request). 0 = off; it still decides whenever they talk.").defineInRange("followCheckMinutes", 10, 0, 120);
        LIFE_QUIRKS = b.comment("Each villager gets its own quirks, rolled once: favourite colour, animal, food, flower, gem, music, time and weather, a hobby, a fear,",
                "maybe an allergy, a dream, a pet peeve, how it likes to be loved, its humour and more. Background in its talk, and real where the game can tell:",
                "gifts it loves or hates, foods it will not eat, walks, and fears, allergies and loves it notices around it.").define("quirks", true);
        LIFE_CRAFT_AT_WORKSTATION = b.comment("Villagers make what they are asked for at their own workstation: they walk there, work for a while (longer for better things:",
                "bread in seconds, diamond tools about half a minute each), then bring it over and hand it to whoever asked. false = made on the spot at once.").define("craftAtWorkstation", true);
        BUILD_AUTOCRAFT = b.comment("Builders make missing blocks themselves from what they carry and the materials chest, by crafting-table and stonecutter recipes:",
                "planks, stairs, slabs, doors, fences, trapdoors and buttons from logs; stone bricks, walls and slabs from stone. What the build still needs as it is never gets used up.")
                .define("buildersCraft", true);
        LIFE_CRAFT_AFFIXES = b.comment("With Apotheosis installed, what villagers make sometimes comes out as an affix item, more often and better the higher their trade level",
                "(novice 30% .. master 80%); mostly common or uncommon, rare from journeymen up, epic only now and then from experts and masters, never beyond epic.").define("craftAffixes", true);
        LIFE_STOCK = b.comment("Craftspeople make a few goods of their trade on their own while at their workstation (a weaponsmith a weapon now and then, a fisherman a catch,",
                "a fletcher arrows...): better with trade level, with Apotheosis sometimes affix gear. Theirs to barter or use; only a few at a time, more once some are gone.",
                "Farmers make nothing (they harvest real crops). Steps aside while Townstead's \"Work and worksites\" system is on (its villagers make real goods).")
                .define("ownGoods", true);
        LIFE_REPAIRS = b.comment("Craftspeople mend worn things of their trade for a price they name, or as a favour: weaponsmiths weapons, toolsmiths tools, armourers",
                "armour and shields, leatherworkers leather armour and elytra, fletchers bows, fishermen rods. Done at their workstation, brought back whole.").define("repairs", true);
        LIFE_REPAIR_SKILL = b.comment("Better things need a better hand: each item has a grade from novice to master, from its material (by durability, so modded gear",
                "counts too), how heavily it is enchanted (6+ levels one step up, 15+ two) and its rarity. Apotheosis rare needs a journeyman, epic an expert,",
                "mythic or ancient a master. A villager below the item's grade turns it down. Off: any craftsperson of the right trade mends anything.").define("repairSkill", true);
        LIFE_THOUGHTS = b.comment("Villagers keep a short diary of real things that happened to them (frights, rescues, gifts, things they made, promises kept, dates),",
                "and once per in-game day the AI writes a few thoughts of their own from it, so talk moves on to new things. One small request a day,",
                "only for villagers someone talks to or knows well.").define("thoughts", true);
        LIFE_QUESTS = b.comment("Asked if they need anything, villagers can give a task of their own choosing that the game checks: bring something, keep them safe a while,",
                "hunt monsters, or clear out a dangerous place they know of. Done = hearts, thanks and any reward they promised. One per villager per player a day.").define("quests", true);
        LIFE_RESCUES = b.comment("Killing a monster that was after a villager counts as saving them: hearts (within the daily limit) and thanks, on a date or not.").define("rescues", true);
        LIFE_ROLEPLAY = b.comment("Adult villagers may show actions in asterisks in conversation, good or bad, cheeky or cross (*winks*, *shoves you away*). Never sexual or graphic. false = spoken words only.").define("roleplayActions", true);
        LIFE_ACTION_EFFECTS = b.comment("Asterisk actions really happen when the game can do them: shoves, slaps, handing over or throwing their own food, eating, coming closer, backing away, storming off, hearts and anger.")
                .define("actionEffects", true);
        LIFE_IDLE_LAUGH = b.comment("MCA has happy villagers laugh now and then for no reason. Share of those idle laughs kept (0 = none, 1 = all as MCA). Villagers still laugh out loud when they laugh at something in conversation.")
                .defineInRange("idleLaughShare", 0.25, 0.0, 1.0);
        LIFE_ACTION_HITS = b.comment("A slap or punch in an action costs the player half a heart (never below 2 hearts). false = it only pushes them.").define("actionHits", true);
        LIFE_OWN_DAYS = b.comment("In-game days between promises a villager makes on its own idea (half for family and secret partners). What a player asks for has no such limit.")
                .defineInRange("ownIdeaDays", 2, 1, 60);
        LIFE_OWN_PLAYER_MINUTES = b.comment("Least minutes between any villager's own ideas aimed at the same player.").defineInRange("ownIdeaPlayerMinutes", 20, 1, 1440);
        LIFE_GREET_MINUTES = b.comment("Least minutes between one villager speaking first to the same player.").defineInRange("greetMinutes", 30, 1, 1440);
        LIFE_GREET_PLAYER_MINUTES = b.comment("Least minutes between any villager speaking first to a player.").defineInRange("greetPlayerMinutes", 6, 1, 1440);
        LIFE_GREET_HEARTS = b.comment("Hearts before a villager who is not family or a partner may speak first.").defineInRange("greetHearts", 50, -1000, 1000);
        b.pop();

        b.comment("Villagers throw out junk now and then so their own harvest and loot don't fill their inventory.",
                "Never touched: gifts, what they hold or wear, materials their build uses, named items, anything worth more than cheapEach.").push("tidy");
        TIDY_ENABLED = b.define("enabled", true);
        TIDY_MINUTES = b.comment("How often each villager tidies, in minutes.").defineInRange("minutes", 10, 1, 1440);
        TIDY_KEEP_STACK = b.comment("Cheap stackable items kept of each kind (300 seeds -> 64).").defineInRange("keepStack", 64, 1, 6400);
        TIDY_CHEAP_EACH = b.comment("Only stackables worth at most this many emeralds each are trimmed (crops, seeds, common blocks ~0.05).")
                .defineInRange("cheapEach", 0.2, 0.0, 100.0);
        TIDY_STURDY_DURABILITY = b.comment("Spare tools, weapons and armour (beyond the best of each kind) are thrown out unless they have more durability",
                        "left than this (250 = a new iron tool), are enchanted and not worn out, or are named.")
                .defineInRange("sturdyDurability", 250, 0, 100000);
        b.pop();

        b.comment("Standing orders: rules the AI sets for a villager (\"if anything attacks me, fight it\") that run on their own.").push("rules");
        RULES_ENABLED = b.comment("Let villagers keep standing orders.").define("enabled", true);
        RULES_MAX_PER_VILLAGER = b.comment("Most standing orders per villager.").defineInRange("maxPerVillager", 8, 1, 64);
        RULES_DEFAULT_MINUTES = b.comment("How long a standing order lasts unless the AI sets another time (real minutes).")
                .defineInRange("defaultMinutes", 60, 1, 10080);
        RULES_WAKE_COOLDOWN = b.comment("Seconds between AI requests a villager's own standing orders can trigger (\"think about it\" orders).")
                .defineInRange("wakeCooldownSeconds", 15, 1, 3600);
        b.pop();

        b.comment("Villagers building houses and Create schematics from real materials.").push("building");
        BUILD_ENABLED = b.comment("Let villagers build.").define("enabled", true);
        BUILD_DIG_OUT = b.comment("Builders dig out ground and plants where the design has empty space (rooms, doorways, round the outside), unless the owner says otherwise for a build.",
                "Off: they only clear what is where a block goes, so on a hillside ground stays in rooms and doorways until the owner asks for it to be dug out.",
                "Either way the outside is never dug where it would leave a pit nobody can walk out of.").define("digOutEmptySpace", false);
        BUILD_FAST_JOBS = b.comment("Jobs that build fast (profession ids without namespace).")
                .defineListAllowEmpty("fastJobs", java.util.List.of("mason"), () -> "mason", o -> o instanceof String);
        BUILD_FAST_TICKS = b.comment("Ticks per block for fast jobs (20 = 1 block a second).").defineInRange("fastTicksPerBlock", 20, 1, 1200);
        BUILD_SLOW_TICKS = b.comment("Ticks per block for everyone else (60 = 1 block every 3 seconds).").defineInRange("ticksPerBlock", 60, 1, 1200);
        BUILD_BOSS_BAR = b.comment("Show a progress bar to players near a running build.").define("progressBar", true);
        BUILD_ALLOW_CLEAR_EVERYTHING = b.comment("Let a build's owner tell builders to clear anything in the way, built blocks too (never containers).",
                "Turn off on servers where players could use it to have villagers break other people's builds.").define("allowClearEverything", true);
        b.pop();

        b.comment("Trades in the AI prompt.").push("trades");
        TRADES_IN_PROMPT = b.comment("Tell the AI the villager's real trades (and that nitwits, jobless villagers and children cannot trade).")
                .define("inPrompt", true);
        TRADES_MAX = b.comment("Most trades listed.")
                .defineInRange("max", 12, 1, 64);
        b.pop();

        b.comment("Other MCA addons (MCA Capitals, Townstead, MCA Quests...). None of them is needed; what is installed is used.").push("addons");
        ADDON_OPTIONS = b.comment("Village options: the choices other addons add to MCA's Talk dialogue (Capitals' petitions, pardons, fines...) can be asked",
                        "for in normal chat. The AI decides whether to go ahead; the addon decides what happens, exactly as if the player had clicked it.")
                .define("villageOptions", true);
        ADDON_CONFIRM = b.comment("Village options so serious that the player must say yes to them in a second message before they happen",
                        "(the option's id, as in the addon's dialogue files).")
                .defineList("confirmOptions", java.util.List.of("mcacapitals_seize_throne", "mcacapitals_declare_for_capital", "mcacapitals_declare_capital_accept",
                        "mcacapitals_surrender_warrant", "mcacapitals_pay_warrant_fine", "mcacapitals_petition_throne",
                        "mcacapitals_accuse_enemy"), () -> "mcacapitals_seize_throne", o -> o instanceof String);
        ADDON_AWARENESS = b.comment("Villagers know what other addons say about them and the player: titles, houses, the crown's view of the player,",
                "news, needs, careers, shifts, the date, quests and reputation.").define("awareness", true);
        b.pop();

        SPEC = b.build();
    }

    /** Config value, or the default if the config is not loaded yet. */
    public static <T> T get(Supplier<T> value, T fallback) {
        try {
            return SPEC.isLoaded() ? value.get() : fallback;
        } catch (Throwable t) {
            return fallback;
        }
    }

    private Config() {
    }
}
