# Changelog

## 1.5.1

**Fixes**
- Fabric 1.20.1 and Forge 1.20.1: the game no longer crashes at start next to Hexalia. Both mods changed the same line where blocks drop their items. This mod now only steps in when one of its working villagers breaks a block, so Hexalia's Green Omen bonus drops work as before.

## 1.5.0

**Log in to Player2 with a link**
- `/mcaai player2 login` gives you a link to approve in your browser, and villagers then use your [Player2](https://player2.game) account. No API key, and the Player2 app isn't needed, so it works on servers too. For operators, or the owner of a single player world.
- If the Player2 app is open on the computer running your single player world, it logs in without the link.
- Your login is kept on your own computer, never on the server. After a restart the server gets it back when you join; until then villagers don't answer.
- `/mcaai player2 status` shows whether it's logged in and how much AI power is left; `/mcaai player2 logout` ends it.
- If another AI service is already set up, it asks before replacing it.
- Clear messages when the account is out of AI power or needs a new login.

**Villagers lead the way**
- Ask a villager to take you somewhere ("take me to the inn", "lead the way") and they walk ahead, wait when you fall behind, and say something once you're there. They know their village's buildings, their own home, or a nice spot nearby.
- On a date they can now really take you somewhere. Before, they said so and just followed you.

**Fixes**
- MCA 7.8: woodcutters walk up to trees again. They were sent to the top of the tree, couldn't get there, and gave up on it.
- A villager that did something right after a restart (such as ending a date) no longer forgets every earlier conversation.
- Guards no longer keep running at a mob they can't get to (stuck in a wall or a cellar). After everyone has tried, they leave it for a while, longer each time, until it moves.
- Villagers greet you and have their own thoughts with an AI that needs no key too (the Player2 app, Ollama, LM Studio). Before, they only answered.
- Fabric 1.20.1: the town planner's Work page never got its list.
- MCA 7.8: what villagers chop, harvest and fish under paid work counts as yours again.
- MCA 7.8: having a child with a secret partner works again.
- Works with MCA 7.8.2, which moved its chat memory and changed the villager inventory.

## 1.4.1

- On the town planner's map, the details of a build or work area now show above the mouse, so they no longer cover MCA's own building tooltip.

## 1.4.0

**Work page in the town planner**
- MCA's town planner (the blueprint) has a new **Work** page listing the village's builds and paid work areas: how far each build is, what it is waiting for, who ordered it, and who is working on it and what they are doing.
- Buttons on each: **Show** draws the outline in the world, **Cancel** stops the build or the work (what is built stays, unused materials go back), and **Dismiss** takes one builder off a build. Cancel and Dismiss ask "Sure?" first.
- Builds and work areas are also outlined on the planner's map (builds orange, work areas green). Hover for details; click one to open it on the Work page.
- Anyone who can open the village's planner can use the buttons.
- Works with MCA 7.7 and 7.8 on 1.21.1 and with MCA on 1.20.1. Needs the mod on both the server and the client.

**Guards protect the village's own players**
- Village defence now also covers players: a mob going for one of the village's own players (peasant rank or above in its town planner) calls out the guards and archers, just as for a villager. Set the rank with `defendPlayersFromRank` ("none" = villagers only).
- Where PvP is on, a player hitting one of the village's players is chased the same way until they have not hit one for 30 seconds. Guards never turn on the village's mayor or monarch, nor on their own family. Off with `defendAgainstPlayers`.
- The mayor and monarch come first: whatever goes for them gets about twice the defenders.

**A slip in a brawl is not a crime**
- When one of the village's own players hits a villager by accident in a fight, the guards no longer turn on them. The first 2 hits a minute are forgiven (5 for the mayor or monarch). Hitting villagers again and again still gets MCA's warnings and guards as before.

**Mayors are obeyed**
- Villagers now follow their mayor's or monarch's order to fight, players included: guards and archers at once, unless the target is their own family. Before, they often refused or asked for reasons.

**Inn visitors leave on time**
- Adventurers and other inn visitors now leave when their stay is over by the world clock. Before, their timer only counted while the game was updating them, so in a village kept loaded with nobody near, the inn kept spawning visitors while the ones that wandered to the edge of the loaded area stopped counting and never left. One server had 55 at a single inn.
- When their time is up they settle or go exactly as MCA decides: one with a partner or a friend stays and joins the village, the rest leave.
- Turn it off with `visitorsLeaveOnTime` to go back to MCA's own timer.

## 1.3.1

**Villagers you take somewhere far away stay there**
- A villager more than 500 blocks from its home village now counts as moved away. It no longer sets off home every night, and it is never teleported back. Before, a villager you carried off to start a new village could be teleported home after 10 minutes of trying to walk there.
- Rescue teleports never go farther than 500 blocks either. A villager trapped far from home waits for a player rather than vanishing back to its old village.
- Give a moved villager a bed where it is to make that its home. The limit is the new `homeMaxBlocks` setting (0 = no limit).

**Better gear needs a better smith**
- Each item now has a skill grade from novice to master, and a craftsperson only mends things at or below their own level. They turn the rest down and suggest finding someone more skilled.
- The grade comes from the material (iron is apprentice work, diamond journeyman, netherite expert; modded gear is judged by its durability), how heavily it's enchanted (6+ enchantment levels one step up, 15+ two steps), and its rarity.
- Apotheosis rarity sets a minimum: rare needs a journeyman, epic an expert, mythic or ancient a master, even on a poor item underneath.
- Turn it off with `repairSkill` to let any craftsperson of the right trade mend anything.

**Quieter log**
- No more "looks stuck" line for every villager that stands in the same spot at noon (usually just at work). A rescue is logged when a villager is really moved.
- "No safe place found" and "could not get any closer to home" are logged once, not every 30 seconds or every night.

## 1.3.0

Now on Minecraft 1.20.1 (Forge and Fabric) as well as 1.21.1 (NeoForge and Fabric), and on MCA Reborn 7.8. Works hand in hand with the popular MCA addons, none of them required, and hearts now match MCA.

**New versions**
- Minecraft 1.20.1 on Forge and on Fabric, with everything the 1.21.1 version has. Needs MCA Reborn 7.7.1-beta.6 or later for 1.20.1. On Fabric 1.20.1 you also need Fabric API (Forge Config API Port is built in, as on 1.21.1).
- MCA Reborn 7.8 on 1.21.1. The same jar works with MCA 7.7 and 7.8, so you can update MCA without updating this mod.
- On 1.20.1, Create 6 builds work too: builders follow Create schematics and write material lists on clipboards. Apotheosis works on Forge 1.20.1 as well.

**Hearts**
- MCA's own hearts are left as MCA makes them. Gifts and MCA's Interact actions (chat, joke, hug, flirt, kiss) give their usual hearts again, and so do other addons that use MCA's hearts. Before, they were halved and capped, which also slowed down other addons.
- Talking with a villager is now worth about as much as MCA's own interactions: up to 5 hearts for a good message, and up to 20 a day from conversation.
- Villagers want a little more trust before working for you (50 hearts), doing favours (75), working through the night (75) or letting you change a guard's patrol (75).
- Prefer slower relationships? Turn on "Slow MCA Hearts" to get the old behaviour.
- Existing worlds keep their current settings. The new values only apply to new config files.

**Other addons' choices in chat**
- Choices that other addons add to MCA's Talk menu can now be asked for in normal chat. With MCA Capitals that means petitioning the crown, requesting a royal pardon, paying a fine, asking about foreign affairs, making an accusation and more.
- The villager decides whether to go along with it. The addon then decides the outcome, exactly as if you had clicked the choice, so its rules and costs stay the same.
- Serious choices that can't be undone, like seizing the throne or surrendering, need you to say yes a second time. The list is in the config.

**Villagers know what the addons know**
- **MCA Capitals:** a villager knows its title, its House, its office at court, who rules its capital and whether the capital is in mourning. It also knows whether you are a friend or an enemy of the crown and whether you are wanted, and it gossips about the latest news from the capital's chronicle.
- **Townstead:** a villager knows the date, its age and birthday, its culture, its stage of life and the skills it has learned at its trade, as well as its hunger, thirst and tiredness.
- **MCA Quests:** villagers know the jobs you have taken on: the one who gave it knows how far along you are, others know what you're busy with. Talking with a villager through the AI counts for quests that ask you to talk to someone. Ask a villager for work and it opens its quest list. This mod's own quests step aside while MCA Quests is installed, so you never get two quest systems.
- **Items:** villagers know what other addons' items mean: Capitals' decrees, pardons, seals and chronicles, Romantic Expansion's rings, bouquets, gift boxes and love letters (they can read a letter you give them), and instruments. They notice when you are holding one.

**Townstead's dialogue screen**
- When Townstead's RPG dialogue is on, Talk opens Townstead's screen, with its large frame, its camera on the villager and its voice, and a text box underneath for talking freely with the villager.
- Your line shows in the frame while the villager thinks, then their reply types out. Lines that don't fit turn their pages: yours by themselves, theirs with a click.
- Only the villager's own words appear: Townstead's and MCA's scripted lines are left out. The villager may add one of Townstead's text effects (sad, angry, whisper, yell...) when a feeling is strong.
- Townstead's villager stories still work: when a villager has one for you (the "!" over its head), a "Hear them out" button with the same mark appears above the frame. Click it and Townstead tells its story with its own lines and choices, then the talk carries on.
- Beside the box: a back button to MCA's normal menu, and a history button that shows the whole conversation above the frame (scroll with the mouse wheel).
- Townstead's click choices are hidden while the box is there: just say what you want. Other addons' choices (like Capitals' petitions) work by asking for them.
- If the server has no AI set up, Townstead's dialogue works exactly as before.

**Villagers in their own words**
- Gifts: instead of MCA's scripted thanks, the villager reacts in its own words, knowing what you gave, how much it liked it and how it feels about you. A gift doesn't wipe out anger: a villager who is cross with you can stay cold.
- Other addons' scripted chatter on a timer (Townstead's "no rod in my pack", hunger and drunk lines) no longer fills the chat. The villager keeps it in mind and brings it up in its own words when you talk.
- Other addons' plain lines (like a villager calling you over) are said in the villager's own words. When Townstead calls you over for a story, the villager remembers asking you, so answering in chat makes sense to it.
- Outlaws: villagers now know what MCA's outlaw rank means (the village's goodwill toward you adds up to below zero) and who dislikes you most, so they can tell you why you're unwelcome.

**Also**
- In the talk menu the villager stands still facing you until you close it, and one who is too far away to hear says so instead of leaving you waiting.
- Sleeping villagers don't talk: in a bed, resting, napping or sleeping rough, or collapsed from exhaustion (Townstead). MCA's menu buttons and the talk box are greyed out, and chat gets a sleepy "Zzz..." with no AI request.
- Immersive Melodies: ask a villager carrying an instrument to play a song from the mod's song list, or to stop.
- A villager's inventory is its own: only family, your hired mercenary, or someone it trusts (75 hearts by default) may open it, even where another addon shows the button to everyone.
- Townstead's work schedule is respected: work you've asked for (paid jobs, favours, builds, guard posts) pauses outside a villager's shifts and on its days off, unless it agrees to overtime, and the villager knows whether it's on shift. With Townstead's work system on, villagers no longer make goods out of nothing on the side: they make real goods at Townstead's worksites. Nothing in Townstead itself is changed.
- Favours are configurable: how long one may last (favourMinutes) and how many days between them (favourDays). Set favourHearts -1000, favourMinutes 240 and favourDays 0 for free work with no trust needed.
- Townstead: villagers with a job stay out of the guard draft, the infection cure is checked before Townstead's gift reactions, and chat colours are added after Townstead has routed the line.
- Tested side by side with no conflicts: MCA Capitals, MCA Quests, Romantic Expansion, MCA Descendants and the Immersive Melodies compat.

## 1.2.1

Same version for NeoForge and Fabric.

**Fixes**
- Woodcutters now recognise and fell trees with bent trunks and branches, such as acacia, big oak and many modded trees. Before, they could stand in a work area with nothing they counted as a tree.
- A felled tree comes down whole, branches included, instead of leaving logs floating in the air. Each log still wears the axe, and on paid work the logs are still yours.
- Player-placed leaves no longer make a log wall or post count as a tree.

**Settings**
- New settings screen when Cloth Config is installed: a tab for each section, the everyday settings first and the rest folded under "Advanced". Your existing settings are kept as they are.
- On Fabric, the screen opens from Mod Menu.

**Fabric**
- Forge Config API Port is now built in, so Fabric only needs Fabric API and MCA Reborn.

## 1.2.0

First public release for Minecraft 1.21.1 (NeoForge) and MCA Reborn 7.7.x.

**Talking**
- Talk to villagers in normal chat or through MCA's Talk menu; they answer in character using the AI you set up.
- Conversations and gifts are remembered across restarts, and close friends and family keep lasting memories of you.
- Hearts change with what you say, judged by each villager's personality, mood and how well they know you.
- Talk to one villager by name, or to everyone nearby at once.

**Doing**
- Villagers can follow, stay, sit, go home, fight, guard a spot, patrol and defend their village.
- Standing orders such as "follow me and fight anything that attacks me" keep running without new AI requests.
- Hire them, or ask a favour, to chop, farm, fish, hunt or mine inside an area you mark.
- They craft things of their own trade, barter, keep gifts, claim beds and change jobs when asked.
- They look after themselves: they eat, rest in the village infirmary when hurt, and take a golden apple to cure a zombie infection.

**Building**
- Builders put up houses and other designs from real materials, shown first as a ghost preview.
- With Create installed, they can build a Create schematic exactly where it's deployed.
- Builds can be stopped and resumed, and leftover blocks go back into the chests.

**Limits and setup**
- Every action is limited by hearts, village rank, mood and personality, and the AI can't talk its way past them.
- Until the chat AI is set up with `/mca chatAI`, villagers behave as normal MCA villagers and nothing is sent to an AI.
- Works with any OpenAI-compatible AI service that supports tool calls, or a local model.
- Optional support for Create (schematics) and Apotheosis (villager-made gear can roll affixes).

### 1.2.0 for Fabric

First Fabric release, with the same features as the NeoForge 1.2.0 release.

- Needs Fabric API, MCA Reborn 7.7.x (Fabric) and Forge Config API Port.
- Create schematics and Apotheosis affixes aren't included, because neither mod exists for Fabric on 1.21.1.
- No in-game config screen yet; settings are in `config/mca_ai_expansion-common.toml` as on NeoForge.

