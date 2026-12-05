# What goes into a villager's prompt

A map of every piece of text the mod can send to the AI when a villager answers, in the order it appears, where it comes from, and when it is included. Token counts are rough (about 4 characters per token). First written for 1.1.59; the parts and their order still hold, but for the exact text of the current version use `brain.dumpPrompts` below.

To see a real prompt: set `brain.dumpPrompts = true` in `config/mca_ai_expansion-common.toml`; each reply writes `logs/mca_ai_expansion_prompts/<villager>.txt` with every part and its token estimate.

Abbreviations: **always** = every reply; **if** = only when the condition holds. `ai/` and `mixin/` paths are under `src/com/mcaaiexpansion/`.

## Editing the text (1.1.68)

Every instruction listed here now lives in text files, by key, in prompt order:
`config/mca_ai_expansion/prompts/full/` and `.../condensed/` (01-opening, 02-self, 03-rules, 04-tools, 05-group,
06-promises-quests-dates, 07-diary, 08-memories, 09-background; see the README.txt there). `brain.promptStyle`
picks `full` (default) or `condensed` (keyword lists, about a third fewer tokens). Missing condensed keys use the
full text; missing keys everywhere use the code's built-in wording (`Prompts.t(key, builtIn)` in the code).
In the repo: `res/prompts/` (the jar's copies). `scripts/extract_prompts.py` rewrites `res/prompts/full/` from the code;
`scripts/check_prompts.py` checks the files read back exactly and the condensed ones keep their `{placeholders}`.
Not in the files yet: tool results ("refused: ..."), and the data lines other parts add (quirks, gifts, deals...).

## A request is made of

| Part | Size | Notes |
|---|---|---|
| System text (sections 1-5 below) | 1,500-3,000 | built fresh for every reply |
| Conversation history | 0-1,000 | the villager's saved talk, up to `memory.characters` (4,000 chars) and `memory.forgetAfterDays` |
| The new message | small | `Name: message`, plus a one-line reminder to add the feelings mark |
| Tool definitions | 800-3,000 | only the tools that fit the message (section 6) |
| Hidden thinking | 100-400 output | Haiku 5.5 always thinks first on this endpoint; not shown, but counts as output |

## 1. Who and where (opening)

| # | Text | Source | When |
|---|---|---|---|
| 1 | Opening paragraph: in character, talk like a person, short unless needed, may remark on surroundings, not an assistant | `ai/Brain.java` `BASE_PROMPT` (or config `brain.systemPrompt`) | always |
| 2 | "Your background: ..." (MCA's random backstory and belief, saved per villager) | MCA `VillagerEntityMCA.getChatAIPrompt` | if MCA gave one |
| 3 | "About <player>: ..." / "About your village: ..." | MCA custom prompts set with MCA commands | if set |
| 4 | Village: "You live in a medium-sized, medieval village in a meadow biome." + "The village has a big house." (its real buildings) | MCA `VillageModule` (reworded) | if in a village |
| 5 | Weather: "It is raining." | MCA `EnvironmentModule` | always |
| 6 | "You are a child: never flirt..." + how a child talks and what it can do | `ai/Brain.java`, `ai/Ages.java` `limits` | if toddler or child |
| 7 | "They are family: nothing flirty or romantic, ever." | `ai/Brain.java` | if related to the speaker |
| 8 | "Reply in the language the player uses (English if unsure)." | `ai/Brain.java` | always |

## 2. The villager itself

| # | Text | Source | When |
|---|---|---|---|
| 9 | "Your name is X. Right now: health, holding, doing, mood." | `ai/Brain.java`, `Tools.doing` | always |
| 10 | "Your personality: gloomy (you tend to expect...)." + undertone rule + "keep the talk moving" (no topic it already raised) | `ai/Personalities.java` `describe` | always |
| 11 | "Also about you (background): ..." MCA traits (most just named; Sirben, struck by lightning, no aging, rainbow, infertile worded) | `ai/Quirks.java` `traits` | if it has traits |
| 12 | "Your own quirks...": colour, animal, hobby, fear, tastes, diet, allergy, flower, gem, time of day, weather, disc, indoors/outdoors, fitness, party, dream, pet peeve, superstition, love language, humour, swimming, tidiness, talent, collection; + weather/time it loves right now; + "A moment ago: ..." (a fear, allergy or joy it just noticed) | `ai/Quirks.java` `prompt` | always (not babies) |
| 13 | "You are indoors, under a roof." / "outside in the rain" / ... | `ai/Relations.java` `shelter` | always |
| 14 | Feeling ill (zombie infection) | `ai/Relations.java` `sickness` | if infected |
| 15 | What a healer knows about the sickness | `Relations.HEALER_KNOWLEDGE` | if cleric/healer |
| 16 | Guard kit (weapons, armour) | `ai/Tools.java` `guardKit` | if a guard |
| 17 | The speaker's saved work areas | `ai/SavedAreas.java` | if offer_work is sent |
| 18 | Items held for a deal, payment or build | `ai/Deals.java` `describe` | if any |
| 19 | Paid work contract in progress | `ai/Contracts.java` `describe` | if any |
| 20 | Mercenary note | `ai/Brain.java` | if MCA's hired mercenary |
| 21 | "You have no bed or home of your own..." | `ai/Brain.java`, `Beds.homeless` | if homeless |
| 22 | "Gifts you have been given... from X (4)" | `ai/Gifts.java` `summary` | if it has gifts (full list via check_self) |
| 23 | "You have just received X from Y..." | `ai/Payments.java` | if handed something in the last 2 minutes |
| 24 | Its own crush (who, how it feels) | `ai/Crushes.java` `own` | if it has a crush |
| 25 | Secret relationship with the speaker, or a spouse who knows | `ai/Secrets.java` `describe` | if any |
| 26 | Loyalty to its spouse and what it will not do | `ai/Loyalty.java` `prompt` | if married/engaged |
| 27 | "Food: you have X of your own." (and the speaker's food it holds) | `ai/Meals.java` `pantry` | always |
| 28 | "What you remember about X..." lasting memories | `ai/Bonds.java` `recall` | if it has some (rewritten every ~10 talks) |
| 28b | "Lately (things that really happened to you): - earlier today: Master_Nut gave you 3 carrots" + "On your mind today: ..." (4 daily thoughts) | `ai/Diary.java` `prompt` | if it has diary entries or thoughts (`life.thoughts`) |
| 29 | Patience wearing thin; "warmed to them enough today" / "need to get on with your day" | `ai/Feelings.java` `patience`, `warmedToday` | if so |
| 30 | "What you are willing to do..." | `ai/Policy.java` `willingness` | only if `policy.heartsLimits = true` (off by default) |

## 3. The speaker and the people around

| # | Text | Source | When |
|---|---|---|---|
| 31 | "You are talking with X, your father: you love them dearly (169 hearts); peasant in your village." | `ai/Brain.java` | always |
| 32 | "Your other family: mother Marie (here, 4 blocks away); ..." | `ai/Relations.java` `familyLine` | if it has family (speaker left out) |
| 33 | Following: "You are following X, to ... You decide when it is over..." | `ai/Follows.java` `prompt` | if following the speaker |
| 34 | Marching orders / on the way home | `ai/March.java` `describe` | if marching |
| 35 | "X has a Create schematic (build_schematic builds it)" | `build/Builds.java` | if the speaker holds one |
| 36 | What the speaker is looking at | `ai/Surroundings.java` `playerView` | always |
| 37 | "Your home (your bed) is N blocks north. You live in the village of X." | `ai/Surroundings.java` `home` | always |
| 38 | "People of your village, whom you know: ..." | `ai/Surroundings.java` `neighbours` | always |
| 39 | Building jobs nearby | `build/Builds.java` `nearbyLine` | if a build is within 48 blocks |
| 40 | Places and legends it has heard of | `ai/Rumours.java` `context` | if rumour/place talk |
| 41 | Village gossip about crushes, secrets, dates | `ai/Crushes.java`, `ai/Secrets.java`, `ai/Dates.java` `hearsay` | if love/gossip talk |
| 42 | "Your trade menu: ..." | `ai/TradeInfo.java` | if trade talk (trade, sell, buy, price...) |
| 43 | "You just offered them: ... If they say yes, make it happen now" | `ai/Plans.java` `offered` | right after it offered an idea when speaking first |
| 44 | "Around you right now: Marie, 3 sheep, a zombie (hostile)." | `ai/Brain.java` `around` | if anything is within 12 blocks |
| 45 | "The conversation below is your real memory of earlier talk (the last N minutes ago)." | `ai/Brain.java` | if it has history |
| 46 | Standing orders, fighting, current chore, guard post | `ai/Rules.java` `list`, `ai/Brain.java` | always (one line) |

## 4. How this works (rules)

All in `ai/Brain.java` `rules()` unless noted.

| # | Rule | When |
|---|---|---|
| 47 | Speaker names, use tools to act, decide yourself (say no at the start), talk like a person, a question is not an order, "this/that/here", follow with a purpose, end the conversation naturally, "you can go" = move_freely, what you carry is yours + bartering | always |
| 48 | Feelings mark `[[feel N kind]]` | normal chat (not events or greetings) |
| 49 | Jokes and riddles: don't give the punchline | if joke/riddle talk |
| 50 | Going off to do something now: `[[do ...]]` mark (`ai/Plans.java`) | normal chat |
| 51 | Actions in asterisks: short version / plain version / romantic version (flirting, never sexual) | short: family or child; plain: other adults; romantic: romance in play |
| 52 | Love: real partner, fade to black, a child via mca_action or secret_romance, ask if crude | romance in play (crush on speaker, spouse/fiance, secret partner, a date, love/baby/bed talk) |
| 53 | MCA customs (mca_action) | in the talk menu |
| 53b | Crafting: what its trade makes, never claim without craft, promise with craft: steps | if craft is sent |
| 54 | Paid work (offer_work) | if offer_work is sent |
| 55 | Standing orders (add_rule) | if add_rule is sent |
| 56 | Who it fights for | if attack is sent |
| 57 | Chores as favours | if do_chore is sent |
| 58 | Night work | if work_through_night is sent |
| 59 | Guards: favours cost after a while, ask_payment | if a guard |
| 60 | Building: designs, proposals, materials; or "a building job is nearby" | if building tools are sent |
| 61 | Clipboard | if write_material_clipboard is sent |
| 62 | Promises: `[[promise ...]]` mark, plan steps, "MUST add the mark", ideas of its own at quiet moments only (`ai/Promises.java`) | quiet moments, future talk (later, tomorrow, remind...), or promises already open with the speaker |
| 63 | Quests: its open task for the speaker, thanks owed, how to give one (`ai/Quests.java`) | if it has one, or need-anything talk |
| 64 | Dates: `[[date start]]` / `[[date end]]`, how a date goes (`ai/Dates.java`) | normal chat |

## 5. Tools sent (section 6 of a request)

Chosen per message in `ai/Tools.java` `relevant()`; children keep only `Ages.CHILD_TOOLS`.

| Tools | When |
|---|---|
| look_around, check_self, check_relationship, follow, stay_here, move_freely, go_home, open_trade_menu, hand_over, give_item, pick_up, end_conversation, offer_trade | always |
| mca_action | in the talk menu |
| eat | if it has food it could eat |
| claim_bed | if homeless or a bed is mentioned |
| stand_up | if sitting |
| attack, stop_fighting, draw_weapon, add_rule, remove_rule, list_rules, march | if danger talk, a guard, fighting, or it has standing orders |
| do_chore, stop_chore | if chore talk or doing one |
| guard_here, stop_guarding | if guard talk, a guard, or posted |
| offer_work, list_work_areas, forget_work_area | if deal or chore talk |
| adjust_work_area, set_work_chest, show_work_area, save_work_area, start_work | if a work offer or contract is open |
| building tools (list_designs, plan_build, confirm_build...) | if real building words, or it is building / near a build |
| guard patrol and payment tools | if a guard |
| work_through_night | at night or night talk |
| wear_armor | if armour talk |
| change_job | if job talk |
| give_quest / end_quest | need-anything talk / a quest is open |
| find_person | if where-is talk |
| craft | crafting trades, on making/item talk (make, craft, brew, tools, bread, potion...) |
| remember_legend | if rumour/place talk |
| secret_romance | if a secret relationship is possible or open |
| feel | only for events (normal chat uses the mark) |

## 6. Other requests (not the chat prompt)

Each is its own small request with its own short prompt; all get at least 1,200 output tokens because of hidden thinking.

| Request | Source | When |
|---|---|---|
| Greeting when the talk menu opens | `ai/Brain.java` `greet` (same prompt as chat, no tools) | fresh conversation in the menu |
| Speaking first (+ an idea of its own) | `ai/Plans.java` `greetingPrompt` | someone it knows well comes near |
| Coming back after a plan ("I'm back") | `ai/Plans.java` | after a `[[do]]` |
| Keeping a promise | `ai/Promises.java` `prompt` | when the promise is due |
| Thanks for a rescue | `ai/Rescues.java` | after a player kills its attacker |
| Calling for help when badly hurt | `ai/Meals.java` | low health, player near |
| Date lines (start, end, how it went) | `ai/Dates.java` | on a date |
| Rewriting lasting memories | `ai/Bonds.java` `rewrite` | every ~10 talks, and once for old memories |
| Event reactions (standing order "think", follow check, quest done) | `ai/Brain.java` `event` (full chat prompt) | when triggered |
| Daily thoughts (4 lines from diary, quirks, job, family, village, recent lines) | `ai/Diary.java` `think` | once per in-game day, when talked to or when someone with 10+ hearts or family comes near |
| Group orders ("everyone, ...") | `ai/GroupBrain.java` `prompt` | a group is addressed |
| Babies | none: MCA's baby words, no AI | always for babies |
