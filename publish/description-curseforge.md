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

**[See all features](https://github.com/Ha-TheNut/mca-ai-expansion#talking)**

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
