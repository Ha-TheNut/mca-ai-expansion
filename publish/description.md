**MCA AI Expansion** is an addon for [MCA Reborn](https://modrinth.com/mod/minecraft-comes-alive-reborn) that uses large language models (LLMs) to bring its villagers to life. Talk to them in normal chat or in MCA's Talk menu, and the LLM answers as that villager, in character, and then decides what they do about it: follow you, fight beside you, work, guard, trade, build and remember.

Every action goes through hearts, village rank, mood and personality, so a villager who barely knows you won't drop everything because you asked nicely. The LLM chooses what to do, but the mod checks every action against those limits, so it can't be talked past them.

## What villagers can do

**Talk**
- Real conversations in chat or in MCA's Talk menu, with memory that lasts across restarts.
- Hearts move with what you say, judged by each villager's personality, mood and how well they already know you.
- Talk to one villager by name, or to "everyone" or "guards" at once.
- They know their trades, job, health, mood, gear and your rank in their village, and they tell rumours and legends of real places nearby.
- Optional romance (off by default), crushes and village weddings, always tasteful.

**Act**
- Follow, stay, go home, sit, fight, guard a spot, patrol and defend the village and its players.
- Lead the way: "take me to the inn", or somewhere nice on a date. They walk ahead and wait for you.
- Obey their mayor or monarch, and forgive an accidental hit in a fight.
- Standing orders they keep without asking the AI again: "follow me and fight anything that attacks me".
- Paid work and favours: chopping, farming, fishing, hunting and mining inside an area you mark.
- Make things of their own trade at their workstation, give and keep gifts, barter, claim beds, change jobs.
- Look after themselves: eat, rest in the village infirmary when hurt, and take a golden apple when turning into a zombie.

**Build**
- Houses and other designs from real materials they fetch from chests or ask you for, shown first as a ghost preview.
- With Create installed, hand a builder a Create schematic and they build it exactly where it's deployed.
- Builds are safe to stop and resume, and leftovers go back into the chests.

**Run the village from MCA's town planner**
- A new **Work** page lists every build and paid work area: how far along it is, what it's waiting for, who ordered it and who is working on it.
- **Show** draws the outline in the world, **Cancel** stops a build or job, and **Dismiss** takes one builder off a build. What's built stays, and unused materials go back.
- Builds and work areas are outlined on the planner's map. Hover over one for details, or click it to open it on the Work page.

<details>
<summary><b>See all features</b></summary>

### Talking

- **Face to face in MCA's menu:** right-click a villager as usual; **Talk** opens your conversation with them instead of MCA's scripted lines. The speech box shows what you have said to each other (the same conversation as in chat), and you type under the line. Their answers stay in the menu, not in game chat. A fresh conversation starts with them greeting you in their own words. Page Up/Down or the mouse wheel scrolls back, Esc returns to the menu.
- **Feelings:** what you say and do moves their hearts with you, judged by each villager as itself: personality, traits, mood, health, job, family ties and how close you already are (a joke has to be funny to *them*). Gains come with heart particles and a better mood and never tire them out; there is a daily cap on gains. Losses use MCA's own hearts (angry particles, sensitive villagers hurt twice as much). Pestering them with request after request wears down their patience (MCA's own interaction fatigue, which recovers over time); plain talk never does. Asking them to like you doesn't work.
- **MCA's customs:** when you are talking face to face, the villager can start MCA's own hire, ask to stay, child, adoption, divorce, rumours and rock paper scissors if you ask and they agree; MCA's rules and confirm prompts apply as always.
- **Who you're talking to (chat):** naming a villager first or last ("Gerd, ..." / "..., Gerd") picks them, so does looking at them, and otherwise you keep talking to the same villager. A mention mid-sentence ("what do you think of Gerd?") stays with the current villager. If the message was really meant for someone else, the AI can hand it over.
- **Group messages:** "everyone ...", "all of you ...", "guards, ..." reach every villager in range with **one** AI request. Each villager still decides for itself.
- **Instant replies:** heard within 20 blocks, even through walls. After answering, the villager walks up to you like MCA's own message delivery, greets you, then stands still facing you until the conversation ends (30 s after your last message, "bye", or you walk off). Work and patrols wait meanwhile; following, "stay", seats and fights win.
- **Privacy:** messages to villagers are only shown to players nearby.
- **Memory:** villagers remember conversations across restarts (configurable length and age), and remember gifts.
- **Lasting memories:** spouses, family and people a villager talks with a lot get a few lines it keeps for good: key moments, promises, what you told each other, running jokes. The AI rewrites them every few exchanges (one small extra request) and they are only ever used when that person talks to the villager.
- **Love and family:** villagers can court, flirt and be loving partners, keeping intimate moments tasteful and in character (a kiss, then the moment fades; never explicit). Romance is **off by default** (`policy.romance`): villagers then never flirt, a spouse is a close and caring partner, and marriage (MCA's rings) and having children still work.
- **Crushes (romance on):** about half of single adults are the type. 40% of them fall for someone at random, as long as it is not family or a truly bad match, so hearts cross and love triangles form (`crushWildChance`). For the rest, the crush is their best sensible match among the adults of their village: the same job, an introvert with an extrovert (two of a kind less so), other personality pairs; never relatives, and only who MCA says they can be attracted to. The one they like may be married or engaged (to a villager or a player): that happens a little less often, and they know it is complicated. A few married villagers have a wandering eye (about 1 in 8) and can have a crush of their own: a guilty secret. Villagers can also fall for a player: of those MCA says could be attracted to you, about 1 in 10 at 10 hearts, 3 in 10 at 50 and 5 in 10 at 100 (fixed per villager, so it does not flicker). Crushes are worked out from the villagers' data only when needed (nothing runs in the background, no AI requests). Once a villager has one it stays until something real ends it: they marry, or the one they like dies or moves away. A villager admits their own crush to people they trust, from 0 hearts for the flirty to 30 for introverts. Ask around about love or gossip and villagers tell what they have heard: family and coworkers know most, each outgoing person among the three (teller, admirer, admired) makes it more likely and more detailed, each shy one less. Village weddings only happen between two villagers with a crush on each other, never someone seeing a player in secret, and a crush runs for 4 to 24 in-game days first: sooner for bold people who like each other a lot, longer for shy ones with a mild liking, with some chance (`crushCourtMinDays`, `crushCourtMaxDays`; how good a match must be is `crushMatch`). Once a crush has run its course, the one they like may slowly come to like them back, if single and without a crush of their own: more likely for a good match, unlikely for a poor one (`crushReturn`). Village weddings stop when one more would leave under 40% of a village's adults single (`minSingleShare`). Flirty villagers always have a crush when single. Some of their idle walks take them to stand near their crush, often and close for the bold, rarely and from a distance for the shy (`crushDrift`).
- **Personalities that matter:** MCA's personality tooltips are made true, and the AI is told what each one means. Greedy villagers charge 20% more for paid work and guarding and find less on unpaid chores. Relaxed ones work and build at three quarters speed and love food gifts (half as much again). Anxious ones need 25 more hearts for night work and run from a fight when badly hurt. Peaceful ones defend themselves and help against monsters, but only attack anything else for someone they are utterly loyal to. Friendly villagers warm to you a quarter faster in conversation, crabby ones a quarter slower. Introverts run out of patience a third faster, extroverts a third slower. Sensitive (losses hurt twice as much) and the rest work as in MCA.
- **Rumours and legends:** ask about rumours, legends or places around here and villagers tell of real structures near their village (inside the world border), with directions, not coordinates (close friends at 40 hearts and cartographers give exact ones). Each village finds a few places once, with a slow search the first time someone there talks, and keeps them. The legends are made up by the villagers, and the first one told about a place is kept, so the whole village tells the same story in its own words. Cartographers, adventurers and mercenaries know places farther away; children only know tales.
- **What they know:** their real trades, their job, health, mood, gear, hearts with you and your rank in their village.
- **Readable chat:** villager lines are coloured; you can change the colours.

### Doing

- **Moving:** follow, stay, move along, go home, sit and stand up.
- **Standing orders** the AI writes for itself, which then run instantly without AI calls. For example: "follow me and fight anything that attacks me", "warn me about zombies", "run home if you get hurt". It changes them when you change your mind ("keep following but don't fight").
- **Woodcutters know real trees:** MCA alone only chops trees standing on grass or dirt that reach leaves within 8 logs; here any tree on dirt-like ground (podzol, moss, mud, sand, snow...) up to 40 logs tall with leaves above or around its top counts, so tall and modded trees get chopped too.
- **Chores as a favour:** a villager who likes you a lot (75 hearts) may do a chore for you without pay: up to 20 minutes, once every 3 days (all three configurable), in a work area just like paid work (outline where you point, move it, optional chest, one click to agree), and what it gathers is yours. Family members skip the hearts; mercenaries and village leaders' orders skip the limits. When nothing is left in the area the villager says so.
- **Hearts from talk:** every reply is judged as that villager, at no extra AI cost: small kindness +1, a compliment that lands +2, something they love +3 or +4, a big moment +5, plain small talk nothing. MCA's personality hints count: upbeat villagers love jokes, playful ones games and teasing, flirty ones flirting and compliments, relaxed ones food, extroverts a good chat; odd villagers like you less for being too forward. Limited per villager per day (`heartsDailyGain`). Told a joke, they ask for the punchline, take a wrong guess, or say they know it.
- **Secret relationships (romance on, adults only, never explicit):** a player and a villager can see each other in secret, even alongside a marriage. Shy villagers are the slowest to open up, but theirs stay hidden the longest: fewer people notice, they resist going public, and they are hard to break off with. It usually begins unspoken: flirting the villager returns, over more than one day, is enough, and it then shows only between the lines. It gets named when you say it, when a bold villager says it first, after meeting on five different days (ten for shy villagers), or when it goes as far as a child. It can become official, a villager can leave their villager spouse for you at very high hearts, and a close couple can have a child in secret. A spouse who finds out turns cold and it becomes a village scandal. Villagers married to a player can have an affair of their own, more likely at low hearts, and a child from it officially counts as the player's. Settings: `secretRomance`, `spouseAffairs`, `secretHearts`, `secretChildHearts`, `leaveSpouseHearts`.
- **Doing what they say:** when a villager says it will go and do something first ("after breakfast I'll come and find you"), it really does: it goes, shows it beside its name like "(Following)", eats some of its own spare food if it has any, then walks back and tells you in chat (`plans`).
- **Promises:** ask a villager to tell you when the job's done, meet you at dusk, or let you know when the wheat is ripe, and if they agree they really will. They can also have the odd idea of their own. The AI writes its own short plan around what is really nearby, chaining a few real abilities: go to a person, place or block, gather a plant, wait, eat, come back, give you what it gathered or its spare food, and speak. They come and say it in chat, in words written from what actually happened, and if it became impossible they tell you (`promises`, `ownIdeaDays`, `ownIdeaPlayerMinutes`).
- **Eating:** villagers can eat whenever the AI decides they would, with MCA's real eating animation, using only their own spare food. A planned meal finds food (picking ripe berries or crops if their pockets are empty), goes to a nearby table, chair, bench or campfire, eats, and comes back if they said they would.
- **Food and getting hurt:** villagers know what food they really have, and ask before eating anything they are holding for you. A badly hurt villager eats if it can, and otherwise asks a player nearby for help or food, even if you were not talking (`askForHelp`, `helpHealth`).
- **Dates (romance on):** a villager who agrees to a date comes along with you or leads you somewhere nice, shows "(On a date)" and reacts to where you are. It lasts as long as you both want. It is judged from what really happens: how your talk lands, long silences, leaving them behind, the dark, rain, flirting with someone else, their spouse walking in, or them getting badly hurt. It can end wonderfully or with them storming off, and hearts move with it. Two single villagers who fancy each other, and married villager couples, also go on the odd date of their own, at no AI cost, and the village gossips about it (`dates`, `villagerDates`).
- **Saving villagers:** kill a monster that is after a villager and they like you more, the closer the call the more, on a date or not, and they thank you (`rescues`).
- **Actions in asterisks:** adult villagers can answer with actions, good or bad, sweet, saucy or cross, like *takes your hand* or *shoves you away*, as their personality and mood decide. Never sexual or graphic (`roleplayActions`). What the game can do really happens: a shove pushes you, a slap costs half a heart at most, they hand over or throw their own food, eat, come closer, back away, or storm off and end a date; the rest stays roleplay (`actionEffects`, `actionHits`).
- **Leading the way:** ask to be taken somewhere ("take me to the inn", "lead the way") and the villager walks ahead, waits when you fall behind and says something once you are there. They know their village's buildings, their own home, and nice spots nearby. If there is no way to walk there, they say so.
- **Following with a purpose:** a villager can follow you for a reason ("to get my new bed") and stops by itself once that is done. "You can both stop following" stops everyone following you, and a villager that says it stopped really does. One that followed for a reason in silence asks itself once whether to carry on (`followCheckMinutes`).
- **Slow warmth:** nice words earn at most 5 hearts at a time (`heartsTalkMax`) and about 20 a day per villager (`heartsDailyGain`); past half of it gains slow to 1, and near it the villager warmly says it has to get on with its day. Finished tasks and dates (wonderful 8, good 4) go past the limit but count toward it. Gifts give hearts on a curve, at most 5 each (`heartsGiftMax`); MCA's Interact actions give half, at most 4, inside the limit (`heartsInteractionMax`).
- **After a chat:** in game chat the villager stays near you a little while (`lingerSeconds`), but not after a goodbye from either side, and never for the talk menu.
- **Marching orders and raids:** tell a villager or a group ("everyone, march to Oakvale and attack") to march somewhere: they draw their best weapons, walk there however far (up to 600 blocks), then hold it or attack on sight there: monsters, a player, or the villagers of a rival village ("villagers of Oakvale" also works in standing orders). Each villager decides from its loyalty and personality. Attacks on players for someone else need `orderedPlayerAttacks` and the server's pvp on.
- **Rescue teleports (on by default):** with `rescueTeleports` on, the mod teleports villagers that are closed in with no way out for three minutes (or can't walk home), at most once a Minecraft day each. They only go to a checked safe place, found by itself: the ground by the village bell, else a village building, else beside their bed. With no safe place they are not moved. **Warning:** the checks can't know every build or modded block, so a villager could still be put somewhere bad, or be taken out of a closed room you keep it in (unless it was told to stay). With it off, stuck villagers stay where they are until they find a way out or a player helps them.
- **Homecoming:** a villager far from its home village that no player asked to be there heads home on its second night away (guards too), and, with `rescueTeleports` on, is brought home if the walk has not got it there in 10 minutes (`homecomingNights`, `homecomingTeleportMinutes`).
- **Unsticking (only with `rescueTeleports` on):** a villager found around noon in the same few blocks 3 days running (walled in, up a tower, in a hole), with no player keeping it there, is moved to the village's safe place if it really is closed in (`unstickDays`).
- **Quirks:** every villager is its own person: favourite colour, animal, a base ingredient it loves and one it dislikes (traced through every installed recipe, so a villager who hates onion dislikes every dish made with onion; dislikes lean to divisive things like beetroot or mushrooms), a diet from MCA's own traits (vegetarian, coeliac, lactose intolerant, diabetic; a rare vegan or pescatarian otherwise), MCA's athletic/weak/colour-blind traits respected, flower, gem and music disc, a hobby, a biggest fear, maybe an allergy, morning person or night owl, favourite weather, indoors or outdoors, keeps fit or not, party-lover or homebody, a dream, a pet peeve, a superstition, how it likes to be loved, its humour, whether it swims, tidy or messy, a secret talent, what it collects. Rolled once from what is installed, never contradicting each other or its personality. Background in its talk, and real where the game can tell: gifts it loves (+hearts) or hates, foods it will not eat, the kind of moment that wins it over, more or fewer walks, indoor or outdoor spots, and fears (fleeing a spider, backing off a drop), sneezing near cats, joy at its favourite animal, crowds, noticed by one small look every 10 seconds only while a player is near (`quirks`).
- **Inner life:** each villager keeps a short diary of real things that happened to it in the last two days (frights and joys its quirks noticed, being rescued, gifts, things it made or brewed, promises kept or broken, quests done, dates, mourning at the graveyard), and once per in-game day the AI writes four thoughts of its own from that diary, its quirks, job, family and village: something noticed, a small plan, a feeling about someone, an opinion or bit of news. They bring one up now and then, so talk moves on instead of circling the same topics. One small request a day, only for villagers someone talks to or knows well (`thoughts`).
- **Crafting:** villagers make things of their own trade from what they carry, by the game's recipes: toolsmiths tools, weaponsmiths weapons, armourers armour, fletchers bows and arrows, clerics potions (real brewing paths), farmers, butchers and fishermen food, masons stone blocks, shepherds wool things, librarians books, cartographers maps, leatherworkers leather goods. They make sticks and planks on the way if they have the wood, say what is missing, never use what they hold for someone else, and can promise to make something and bring it over.
- **With Apotheosis (optional):** what a skilled villager makes sometimes comes out as an Apotheosis affix item, rolled the way Apotheosis rolls loot, with a rarity that depends on their trade level: mostly common or uncommon, rare from journeymen up, and epic only now and then from experts and masters (never higher). Such items are worth more in deals. Items Apotheosis gives no affixes to stay as they are.
- **Tasks:** ask a villager if they need anything and they may give you a task of their own choosing, in their own words: bring them something, keep them safe for a while, hunt monsters, or clear out a dangerous place they have heard of. The game checks it (items handed over, time spent close by, kills, monsters killed at the place), shows progress, and on completion they give hearts, their thanks and any reward they promised. One per villager per player a day, up to 3 open at once (`quests`).
- **Ideas of their own:** at quiet moments (they speak first, you ask how they are or whether they need anything) villagers offer an idea of their own that they then really carry out; mid-conversation they stay on topic. Limited by `ownIdeaDays` and `ownIdeaPlayerMinutes`.
- **Where is someone?** Asked about a person, a villager looks them up in the village register (everyone who lives there, loaded or not): family, spouses and people of the same trade know where they are, anyone in sight is seen, other neighbours only sometimes have a rough idea and may say who would know.
- **Family:** villagers know their own family by name (parents, spouse, children, siblings, players included) and whether they are close by.
- **Ages:** babies never use the AI: in chat or the talk menu they answer with MCA's baby words, the same as when you interact with them. Toddlers and children talk like children and can only play, follow, eat and ask for food (`ageSpeech`).
- **One conversation:** MCA's own villager lines in chat (a guard's battle cry, answers to interactions, baby noises) also show in the talk menu, and the AI knows it said them (`mirrorVillagerLines`).
- **Loyalty:** married and engaged villagers have a loyalty score from their personality, the match and a little chance. Dates and time with their spouse, children, kind words and being saved by them raise it; returned flirting and dates with someone else, neglect and bad dates lower it. Each line needs it lower than the last: a date, a secret, a kiss, a child, leaving. Very loyal villagers end a secret themselves (`loyalty`).
- **Speaking first:** family, partners and villagers who like you sometimes say something in the main chat when you arrive nearby: only on arrival, at most once per villager every 30 minutes and once per player every 6 (`greetings`, `greetMinutes`, `greetPlayerMinutes`, `greetHearts`).
- **Changing jobs by talking:** ask a villager to become a farmer, switch trade, quit, or find their own work. A trade needs a free workstation (the one you look at, else the nearest within 24 blocks). Guards and archers need the patrol rank or hearts. Villagers with experience warn you first, because it and their trades are lost. Someone told to have no job stays jobless until given one, and is not drafted as a guard. Swordsman and knight mean guard. Dismissing a guard lowers that village's guard quota so MCA does not draft a replacement, and appointing one gives the place back (`jobChanges`).
- **Exploring the town:** idle villagers take a walk every 10-20 minutes to somewhere 12-40 blocks away at street level, so jobless villagers no longer all end up gathered on the same tower or wall. At dusk, villagers with no bed each pick their own spot for the night, under a roof if they can and away from anyone else's (`logWalks` writes all of this to the server log). Only in the day, only with nothing else to do, never teleporting (configurable).
- **Fighting** on top of MCA's own combat: guards use MCA's guard fighting, and others use MCA's attack with their best weapon. Who a villager will fight for, and against, is limited by hearts, rank and personality; attacking players is a server option.
- **Chores** (MCA's own): chop, harvest, fish, hunt, mine. They are resumed at the same spot after the night.
- **Guarding a spot,** and **patrol routes** for MCA guards: "where are your positions?", "add this spot, call it the gate", "don't guard the well any more". Setting or editing patrols needs 75 hearts or Noble rank.
- **Hiring guards:** a guard or archer follows or guards for you as a favour for 10 minutes. After that its personality decides: it carries on for free, names a price, or goes back to duty. Payment is whatever you really hand it. Mayors and monarchs command guards for free.
- **Guards for your players too:** village defence also covers the village's own players (peasant rank or above), the mayor and monarch first. An accidental hit on a villager in a fight is forgiven.
- **Obeying the mayor:** villagers follow their mayor's or monarch's order to fight, unless the target is their own family.
- **Repairs by skill:** a craftsperson mends gear up to their own trade level; better material, heavy enchantments and rarity need a better smith (`repairSkill`).
- **Moving away:** a villager you take more than 500 blocks from its home village stays there (`homeMaxBlocks`). Give it a bed to make that its home.
- **Work page in the town planner:** MCA's blueprint gets a Work page with every build and paid work area: how far along, who works on it, and buttons to show, cancel or dismiss a worker. They are outlined on the map as well.
- **Their own things:** what a villager harvests (MCA's natural farming, chores, mod crops), breaks or loots from mobs it kills goes into its inventory and is its own. The more it is worth (its own trade price, else an estimate from the item), the more hearts or village rank you need to get it for nothing: a few seeds from almost anyone, a stack of wheat from a friend, a diamond sword only from someone close or a noble.
- **Tidying:** every 10 minutes villagers throw out overflow: cheap stackables beyond one stack of each kind (300 seeds -> 64), and worn-out spare gear (they keep the best of each kind, plus spares that are sturdier than a new iron tool, enchanted, or named). Gifts, what they hold or wear, build materials and anything valuable are never touched.
- **Bartering:** hand a villager something and ask for something back. It only goes through if what you gave is really worth enough (checked by the server); above that the villager's personality decides if it's fair. Greedy villagers want more.
- **Items:** villagers give and pick up items. Gifts become the villager's own, and getting one back depends on how much it was valued.
- **Beds:** "here's your bed". Someone else's bed is refused unless your village rank is high enough and you insist.
- **The day:** work stops at night and villagers head back to the village to sleep. Guards keep watch, and others may agree to work through the night if you can convince them, but they run home if attacked.

### Building

- **Designs:** every village house the server knows (including mod replacements like Better Village) and, when **Create** is installed, your Create schematics.
- **Hand over a schematic:** upload a schematic at a Schematic Table, deploy it with the schematic tool, then hold it (or give it to the builder) and ask them to build it. They build it exactly where Create's outline shows it, rotation and mirroring included. An undeployed schematic goes where you point.
- **Proposal first:** the build starts as a proposal with a **ghost preview**, see-through blocks drawn by the client, sent once. Adjust it with "move it 2 down", "5 to the left", "7 south" or "turn it around", then confirm.
- **A fixed price:** the builder names its price when it proposes the build: 6 to 32 emeralds by the design's size (greedy villagers 20% more, still at most 32), no haggling. You pay with one click on the offer, or hand the emeralds over first and say go ahead. Once paid, the builders keep at it until it is finished; the emeralds are theirs, also if you call the build off.
- **Out of materials:** when nobody has anything left to place for 30 seconds, the builders say so, leave the site and go back to normal life in the village. Fill the chest and ask them to carry on, or hand them something the build uses and they go back by themselves. They don't need everything first: they place what they have. Materials you hand a builder stay yours (no hearts, not payment), and what is left comes back when the build ends.
- **Real materials:** builders only use real items from their inventory or an assigned chest (double chests count). They ask for what's missing, and can send you the full list in chat. With Create, they write it on a **clipboard** using Create's own schematicannon checklist and throw it back to you.
- **Safe and resumable:** by default builders only clear natural ground, stone and plants, never player-made blocks. Doors and beds go in whole. Several villagers can build together, and masons build fastest. Each takes one spot at a time. Once there are no free spots, a builder with the block can take over from one who is far off or getting nowhere. A spot nobody could get to is still built if any builder can place it from where they are, and the server log says why each spot was skipped (up to 100 per build). Progress is read from the world, so builds survive restarts.
- **Digging out:** builders only clear what is where a block goes. They don't dig out a design's empty space unless its owner asks (or `digOutEmptySpace` is on). When a build would have ground in its rooms or doorways, they say so first. They never dig the outside where it would leave a pit nobody can walk out of, and they dig from the top down.
- **Clearing rules:** the build's owner can say what may be broken: nothing, natural ground (default), or everything in the way. "Everything" never breaks chests or other containers, and broken blocks go into the materials chest or stay on the ground for you. Server owners can turn "everything" off (`allowClearEverything`).
- **Tall builds:** villagers can't climb, so for high parts a builder puts up a column of real **scaffolding** (from its inventory or the chest), builds from the top and takes it down as soon as nobody is on it. It only goes outside the build, never by a door or gate or where it would block a gap or path. From the top they reach half the build's longest side, so they don't need it indoors. Without scaffolding they reach up to about 10 blocks and ask for some.
- **Progress:** players near a running build see a progress bar with what's happening (building, waiting for materials, resting for the night). The owner is told at each quarter and when it's finished, and "how's the build going?" gives each builder's task and the time left.
- **Light on the server:** progress is counted a slice at a time, nothing loads a far-away build's chunks, and builders waiting for materials check back every few seconds instead of constantly.

### Deals with one click

Like MCA's own hiring, deals are made with a button: the villager names its terms, you get a button in the talk menu (and a link in chat), and only your click moves anything. An offer lasts 2 minutes.
- **Bartering:** "an emerald for a stack of your flax seeds?" The villager offers a swap if it suits it (fair for its personality and the items' worth); one click swaps both sides.
- **Paid work:** hire a villager to chop, harvest, fish, hunt or mine for some minutes in an area: it shows as an outline (like a build preview) before you pay, and you can move or resize it ("move it here", "make it bigger"). They only look for trees, crops and water inside it. Choose a chest and they take your goods there when they have a good load and at the end. Name an area ("remember this as the north woodlot") to hire anyone for it again just by its name, chest included (up to 20 per player). Paid work only needs them not to dislike you (-10 hearts). The time only runs while they actually work (not at night), they stay in the area, and **everything they gather is yours**: kept apart from their own things and handed to you whenever you come close. Working for free is a big favour (75 hearts).
- **Village defence:** when a mob goes for any villager, that village's guards and archers come from anywhere in it, shared out between the mobs. They get out of bed for it, and marches, posts, patrols, builds and chores wait. They stand ready where they are until there has been no mob to chase for 30 seconds, then go back to what they were doing. Guards who are badly hurt, outside the village, already in another fight or told to stay don't come, and the server log says why. Turn it off with `policy.villageDefence`.
- **Guards:** the village's guards and archers follow or guard for you as a favour for a while (`policy.guardFreeMinutes`), then may name a price for more time.
- **Mercenaries:** MCA's adventurers can be hired through conversation (MCA's own 3-day or week hire) and then follow and work for you without needing hearts.

Handing things over or throwing them at their feet still works too.

### Ownership

- **Gifts or deals:** what you hand a villager while you are talking about pay, a job or a trade (or while an offer is open) is part of the deal, not a gift, so it gives no hearts. Payment handed over first (emeralds for a job) is theirs at once and counts toward the price, so the offer does not charge you again. A tool you hand over for the job is only lent: it stays yours and comes back with the goods, or when you ask. Say it is a gift and it is a gift: theirs for good, with hearts. When the price is already paid, the villager starts on your word ("go ahead"); the button only starts it.
What a player sets up belongs to them. Only that player, or a mayor or monarch of the villager's village, can change it:
- a build (move, confirm, pause, cancel, its materials chest);
- a guard post or a chore;
- standing orders.

"You're free" from someone else only ends what *they* asked for; the villager says what it is still busy with. A builder only takes from a chest that the build's owner shows it in person. Villagers only pick up items the speaker dropped, and never attack someone's tamed animals or the village golem. Standing orders wait while their owner is offline.

### Safety and cost

- **Hard limits:** every action is checked server-side against hearts, village rank, mood and personality (all configurable). Mayors and monarchs skip hearts checks. Items are never created: villagers only use what they really have. The only thing ever thrown away is junk from a villager's own inventory (see Tidying).
- **Tokens:** each villager only gets the tools and instructions that fit its situation and message (a plain chat sends about a dozen tools). Plain replies are a single request, and token use is logged per reply and in total.

</details>

## Setting up the AI

The chat AI is **MCA Reborn's own setting**. This mod uses whatever AI you set up there, and until you do, villagers act as plain MCA. An operator sets it up once, in one of two ways.

**With your own API key or a local LLM,** using MCA's command ([MCA's documentation](https://github.com/Luke100000/minecraft-comes-alive/wiki/GPT3-based-conversations#custom-endpoints)):

```
/mca chatAI <model> "<endpoint>" "<api key>"
/mca chatAI claude-haiku-5-5 "https://api.anthropic.com/v1/chat/completions" "sk-ant-your-key-here"
```

Any LLM with an OpenAI-compatible chat endpoint that supports tool calls works, for example Claude (Anthropic), GPT (OpenAI) or models through OpenRouter, or a local LLM running in Ollama or LM Studio (which needs no key). MCA's shortcuts without a key, such as `/mca chatAI default`, only run MCA's own chat and don't switch this mod on.

**With a Player2 account,** using this mod's command:

```
/mcaai player2 login
```

It gives you a link to approve in your browser. No API key and no app needed, and it works on servers. Your login is kept on your own computer, so a server gets it back when you join after a restart. `/mcaai player2 status` shows how much AI power is left, and `/mcaai player2 logout` ends it. The free daily power goes a long way with a cheap model: pick yours under AI Selection on [Player2's site](https://player2.game) (Claude Haiku 5.5 worked best for us).

## Privacy and cost

When the chat AI is on, what players say to villagers, along with details about the villager, the player and the area around them, is sent to the LLM service the server owner chose. Nothing is sent anywhere until it's set up. The server owner pays for their own AI use, and the mod logs how many tokens each answer used. For a sense of scale: on our own server, with Claude Haiku 5.5 and a handful of players, two weeks of building, testing and play cost $3.26 in total. Our busiest days, with over 700 villager replies, cost about $1.10, and an ordinary day costs a few cents. That works out at roughly 0.2 cents per reply, counting the villagers' background thoughts. A local LLM keeps everything on your own machine.

## Requirements

- Minecraft 1.21.1 with NeoForge or Fabric, or Minecraft 1.20.1 with Forge or Fabric. On Fabric you also need Fabric API (Forge Config API Port, which handles the settings, is built in).
- MCA Reborn 7.7 or 7.8 on 1.21.1; MCA Reborn 7.7.1-beta.6 or later on 1.20.1.
- Install on both the server and every client, at the same version.
- Optional mods and addons: see below.

## Addons and other mods

None of these are needed. Each part switches itself on when the mod is installed and stays out of the way when it isn't. Nothing in the other mods is changed.

**Townstead** (Forge 1.20.1, NeoForge 1.21.1). The addon we have tested the most.
- **Dialogue screen:** with Townstead's RPG dialogue on, Talk opens Townstead's screen, with its frame, its camera on the villager and its voice, and a text box underneath for talking freely. Their reply types out in the frame, with Townstead's text effects (sad, angry, whisper, yell...) when a feeling is strong. Beside the box are a history button and a back button to MCA's menu. Without an AI set up, Townstead's dialogue works exactly as before.
- **Stories:** when a villager has a story for you (Townstead's "!" over its head), a "Hear them out" button with the same mark starts it, and the talk carries on afterwards. The villager remembers calling you over, so answering in chat makes sense to it.
- **Work hours:** work you ask for (paid jobs, favours, builds, guard posts) pauses outside a villager's shifts and on its days off, unless it agrees to overtime.
- **Work system:** with Townstead's work system on, villagers make real goods at Townstead's worksites instead of this mod's goods on the side, so there is only one work system.
- **What villagers know:** the date, their age and birthday, culture, stage of life, the skills they have learned at their trade, and their hunger, thirst and tiredness.
- **Sleep:** villagers in bed, resting, napping, sleeping rough or collapsed from exhaustion don't talk.
- Townstead's scripted chatter on a timer stays out of the chat, and the villager brings it up in its own words when you talk. Villagers with a job stay out of the guard draft.

**MCA Capitals** (Forge 1.20.1, NeoForge 1.21.1)
- Ask in chat for its Talk menu choices: petition the crown, request a royal pardon, pay a fine, ask about foreign affairs, make an accusation and more. The villager decides whether to go along with it, then Capitals decides the outcome as if you had clicked. Choices that can't be undone, like seizing the throne, need a second yes.
- Villagers know their title, House, office at court, who rules their capital and whether it is in mourning, whether you are a friend or an enemy of the crown and whether you are wanted, and they gossip about the latest news from the capital's chronicle.
- They know what decrees, pardons, seals and chronicles are, and notice when you are holding one.

**MCA Quests** (Forge 1.20.1, NeoForge 1.21.1)
- Villagers know the jobs you have taken on. Chats through the AI count for "talk to" quests, and asking a villager for work opens its quest list. This mod's own quests step aside, so you never get two quest systems.

**MCA: Romantic Expansion** (Forge 1.20.1, NeoForge 1.21.1)
- Villagers know what rings, bouquets, gift boxes, veils and love letters mean, notice when you are holding one, and can read a love letter you give them.

**MCA Descendants** (Forge 1.20.1, NeoForge 1.21.1)
- Villagers understand its lines and dialogue, and its scripted lines are said in the villager's own words.

**Immersive Melodies** (all loaders)
- Ask a villager carrying an instrument to play a song from the mod's song list, or to stop. Tested with the MCA 'n' Immersive Melodies compat on NeoForge 1.21.1.

**Create 6** (NeoForge 1.21.1, Forge and Fabric 1.20.1)
- Hand a builder a Create schematic and they build it exactly where it is deployed, and write their material list on a clipboard using Create's schematicannon checklist.

**Apotheosis** (NeoForge 1.21.1, Forge 1.20.1)
- What a skilled villager makes sometimes comes out as an Apotheosis affix item, with a rarity that depends on their trade level.

**Any other MCA addon:** choices it adds to MCA's Talk menu can be asked for in normal chat, and its scripted lines are said in the villager's own words.

## Configuration

Hearts and rank limits, romance, work, building speed, chat colours and much more are in `config/mca_ai_expansion-common.toml`. With Cloth Config installed, the in-game settings screen has a tab per section with the everyday settings on top and the rest folded under "Advanced". Open it from the Mods list (on Fabric, through Mod Menu). The AI's instructions are plain text files in `config/mca_ai_expansion/prompts/` that you can edit or translate (restart after editing), with a shorter "condensed" set to save tokens.

## Source and issues

GPL-3.0, like MCA Reborn. Source code and bug reports: [github.com/Ha-TheNut/mca-ai-expansion](https://github.com/Ha-TheNut/mca-ai-expansion).
