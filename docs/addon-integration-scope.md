# Addon integration scope

This is a plan only; nothing here is built yet. Scoped on 2026-12-04 from the jars in the three test profiles.

**Goal:** every feature of the popular MCA addons can be reached through our natural chat. Villagers know each addon's items, state and events, and our features use them where it makes sense.

**Rule:** no addon is ever required. Every bridge checks that the mod is loaded and reaches it through its public API or by reflection. If the addon is missing or its API changed, the bridge switches itself off and logs one line. This is the same pattern as `ApothCompat` and `AddonInfo` today.

## 1. The shared fix: one dialogue bridge for every addon

Capitals and Townstead (and future addons) put their features into **MCA's dialogue tree**: the click-through choices behind MCA's Talk. Capitals adds about 14 choices there, such as Petition, Request a Royal Pardon and Pay the Fine. MCA decides which choices are valid for a player and villager (`Question.getValidAnswers`), and the addons hook that check to add their own. Choosing one runs `Dialogues.selectAnswer`, which is where Capitals and Townstead do their work.

So rather than writing code for each action, we build one general bridge:

- **A. Read the choices.** When a player talks to a villager, ask MCA which choices are valid right now, with their translated labels. That list already includes every addon's choices, so we get them for free, and they respect each addon's own conditions: only at a capital, only with a warrant, only if you hold the rank.
- **B. Let the AI pick.** Give the AI one tool, `dialogue_choice(id)`, with the current choices listed in the prompt. For example, the player says "I'd like to beg the crown's pardon for that business with the guard" and the AI calls `dialogue_choice("mcacapitals_request_royal_pardon")`.
- **C. Run it as a click.** We call `Dialogues.selectAnswer` on the server for that player, exactly as if they had clicked the button. All of the addon's checks, costs and results happen in the addon itself.
- **D. Answer in character.** The addon's reply is a keyed line, which our `VillagerLinesMixin` already turns into words, so it reaches the chat and the AI's memory. The AI then speaks around the outcome.
- **E. Guard rails.** Some choices are serious, such as Seize the Throne, Declare for this Capital or Surrender. Those need the player to confirm first ("Are you sure? Say yes to …"). The list of serious choices lives in config and comes with sensible defaults.
- **F. A Choices button** in our talk panel opens the normal dialogue (Townstead's RPG dialogue if it's on, otherwise MCA's). Players who prefer clicking lose nothing.

**Effort:** medium. This is the single biggest win: Capitals' petitions, requests, pardons, fines, foreign affairs and accusations, plus Townstead's "newcomer stay" choices, all work through chat without code specific to each addon.

**Risk:** MCA's dialogue API differs a little between 7.7 and 7.8, and on 1.20.1 its classes carry the `forge.` and `fabric.` prefixes. `McaCompat` and our build tools already handle that.

## 2. MCA Capitals (kingdoms, courts, nobility)

**What it adds:** capitals and sovereigns, a royal court (Hand, Lord Commander, Maester, Herald, Master of Laws, Royal Guard), noble titles (lord, duke), Houses with surnames and words, betrothals and royal marriages, crown justice (warrants, fines, prison, pardons, execution authority, asylum), diplomacy (truces, wars, trade agreements, diplomatic gifts and packages, ambassadors), war campaigns, succession and mourning, and a chronicle of events. It also adds 20 items.

**What villagers should know (added to the prompt):**
- Their own title and court office: `CapitalTitleResolver.getDisplayTitleForEntity`. A villager who is the Hand of the Crown should talk like one.
- Their House and surname: `VillagerIdentityService`.
- Which capital they belong to, who the sovereign is, and whether that capital is at war or in mourning: `CapitalManager.getCapitalForResident`, mourning and war state.
- How the crown sees the player: friend or enemy, and whether the player has a warrant (`CapitalCrownStandingService`, `CapitalPlayerWarrantService.hasWarrant`). A guard should mention the warrant, a friendly villager should warn the player, and a noble should be cold.
- Recent news: the latest chronicle entries (`CapitalChronicleService`), so villagers gossip about a coup, a royal wedding or a war in their own words. This replaces Capitals' fixed chatter lines.

**Actions through chat:** all of Capitals' dialogue choices go through the bridge in section 1. Pay the fine and surrender could also call `CapitalPlayerWarrantService.payFine` and `surrender` directly if the bridge proves unreliable for them.

**Items villagers recognise as gifts or in conversation:**
- Royal Pardon, Sealed Purse and Diplomatic Package.
- Betrothal, Legitimization, Succession and House decrees, the Royal Charter and the Book of Houses.
- The Capital Chronicle: a villager can read it out or sum it up.

A villager handed a decree knows what it means. These items are handed to Capitals' own item handlers, and we never take them over.

**Fits with our existing features:**
- **Guards and defence:** Capitals' Royal Guard and Lord Commander outrank our guard draft. We never draft or re-post them, and the guard draft respects their posts.
- **Marriage:** our `VillageMarriageMixin` and the AI's romance limits defer to Capitals' betrothals, so we never marry off a betrothed royal.
- **Rank checks:** our village-rank limits could also count Capitals nobility. A duke's request carries more weight.

**Version note:** Capitals 1.3.5 (Fabric 1.21.1) and 1.3.7 (Forge 1.20.1) target MCA 7.7.x. All calls go through reflection with checks.

## 3. Townstead (a large life and village simulation)

Townstead has a **public API** (`TownsteadAPI`, `api.v1`): villagers, villages, work, professions and skills, social, politics, chronicles, calendar, schedules and hangouts, plus about 45 events. Today we use only its needs.

**What villagers should know:**
- **Needs** (hunger, thirst, tiredness): done in 1.3.0. Add temperature and the village's needs band.
- **Profession career and skills:** their level and the skills they have learned, from `ProfessionsApi`. "I'm a journeyman baker, I only just learned rye bread."
- **Schedule and shift:** working, resting or at a meeting (`SchedulesApi`). "Ask me after my shift." Our job and chore system should leave a villager on a Townstead shift alone.
- **Calendar:** Townstead's date and season (`CalendarApi`), replacing or adding to our own day sense.
- **Village spirit and buildings:** what the village has and lacks (`VillagesApi`).
- **Politics:** factions, the seat of government, legitimacy, who governs (`PoliticsApi`). This overlaps with Capitals, and Townstead already has its own bridge to Capitals.
- **Chronicle:** the same idea as Capitals' chronicle, giving villagers news to gossip about.
- **Personality:** Townstead's personality model (`SocialApi.personality`), merged with ours so the two don't disagree.

**Actions through chat:**
- Dialogue choices such as asking a newcomer to stay go through the bridge in section 1.
- `SocialApi.adjustHearts` and `adjustMood`: so a hearts change from our gifts and conversations also counts in Townstead's own heart and mood system. Its `noteHeartChange` and `say` let Townstead react properly.
- **Work orders** (`WorkApi.orders`): when the player asks "can you make 20 bread?", the AI could place a Townstead work order instead of, or as well as, our own crafting job. This needs a closer look; it could be the cleanest way to honour Townstead's workstations.
- **Hangouts** (`HangoutsApi.visit`): "meet me at the tavern tonight" becomes a real Townstead hangout visit.

**Events to listen to:** VillagerMarried, VillagerBorn, VillagerDied, VillagerCrisis, VillagerCollapsed, Recovered, ProfessionChanged, SkillLearned, BuildingEstablished, VillageFire, CalendarRollover and others. Each becomes a diary or memory line, so the AI remembers that the bakery burned down.

**Conflicts to settle:** Townstead runs its own needs, eating, sleeping, clothing and work. Our meals, beds, tidying and chores must not fight it. When Townstead is loaded, we hand those systems over where Townstead already covers them and keep only the extras. This needs a careful pass.

## 4. MCA Quests (quests and commissions from villagers)

**What it adds:** profession quests (22 professions), commissions, reputation tiers and projects. It is compatible with FTB Quests, Townstead, Capitals and map mods, and it has a public `McaQuestsApi`.

- `notifyVillagerConversation`: tell Quests when a player talked to a villager through our chat, so "go talk to …" objectives complete with natural chat. **Small effort, high value.**
- `openCommissionMenu`: when the player asks "got any work for me?", the AI can open the villager's quest and commission menu, or give the quest in words. Our own `Quests` system should step back when MCA Quests is loaded, so there aren't two quest systems.
- `registerObjective`, `registerReward`, `registerCondition`: offer our own events as quest objectives, such as "have a villager build a house", "hire a guard" or "reach N hearts through conversation".
- Reputation: show the player's reputation with the villager's profession or village in the prompt.

## 5. Romantic Expansion (romance between players)

It doesn't touch villagers, so this is new flavour rather than a fix:
- Villagers recognise its items as meaningful gifts: bouquets, love letters (a villager could read one out or reply to one), gift boxes, rose brooches, hairpins and corsages, wedding rings, and wedding outfits.
- Villagers notice when two players are married or engaged, or sharing an umbrella, and talk about it.
- **Small effort:** mostly a list of items and a prompt line.

## 6. MCA Descendants (play on as your descendants)

**What it adds:** a phone to call or spectate your descendants, the afterlife and limbo, villager-grabber items, and players respawning as a villager descendant.
- When a player has respawned as a descendant, villagers should know the family link ("you're Erik's grandchild!").
- **Small effort.** The phone and afterlife need nothing from us.

## 7. Immersive Melodies compat (villagers play instruments)

- Ask a villager to play a song in chat, and it uses the compat's player (`VillagerMelodyManager`), if the villager holds an instrument.
- Villagers recognise instruments as gifts.
- **Small effort,** but the compat has almost no API, so this may need a small hook.

## Suggested order

| # | What | Size | Why first |
|---|------|------|-----------|
| 1 | Choices button in the talk panel | small | Fixes the access problem today (1.3.1) |
| 2 | Dialogue bridge (section 1) | medium | Brings every addon's dialogue actions into chat at once |
| 3 | Capitals awareness: titles, House, standing, warrant, news | medium | Makes villagers feel part of the kingdom |
| 4 | MCA Quests: `notifyVillagerConversation`, plus our quests stepping back | small | Cheap, and stops two quest systems clashing |
| 5 | Townstead awareness: career, shift, calendar, events into memory | medium | Uses the API Townstead already offers |
| 6 | Townstead: who owns which system (meals, beds, work) | medium–large | Needs care to avoid the two mods fighting |
| 7 | Item knowledge for all addons, Romantic, Descendants, Melodies | small each | Flavour |
| 8 | Townstead work orders and hangouts, Quests objectives | medium | Deeper features once the basics hold |

## Things to check before building

- How MCA 7.7 and 7.8 expose `Question.getValidAnswers` and `Dialogues.selectAnswer` on the server, and whether we can call them without the dialogue screen open.
- Whether choosing a Capitals choice from the server, with no screen open, behaves the same as a click. Some choices open their own screens, such as Manage Foreign Relations.
- Whether Townstead's API model classes are present in every Townstead jar. 1.20.1 has them, but an earlier look suggested the 1.21.1 jar may lack some.
- Whether MCA Quests' commission menu can be opened from the server for a given villager.
