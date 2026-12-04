package com.mcaaiexpansion;

import java.util.Set;

/**
 * Which settings the settings screen shows straight away; every other setting of a section sits in its folded
 * "Advanced" group. Only the screen uses this: the config files keep their layout, so nobody's settings move.
 */
public final class ConfigLayout {
    private static final Set<String> EVERYDAY = Set.of(
            "brain.enabled", "brain.endpoint", "brain.model", "brain.token", "brain.promptStyle",
            "chat.range", "chat.instantReplies", "chat.menuTalk", "chat.menuGreeting", "chat.heartsFromTalk", "chat.slowMcaHearts", "chat.groupOrders",
            "memory.persist", "memory.forgetAfterDays", "memory.lastingMemories",
            "policy.heartsLimits", "policy.followHearts", "policy.workHearts", "policy.romance", "policy.secretRomance",
            "policy.jobChanges", "policy.villageDefence", "policy.attackPlayers",
            "work.keepHarvest", "work.keepLoot",
            "roam.enabled",
            "life.plans", "life.greetings", "life.promises", "life.askForHelp", "life.goldenAppleCures", "life.useInfirmary",
            "life.returnLeftovers", "life.dates", "life.quirks", "life.thoughts", "life.quests", "life.rescueTeleports",
            "tidy.enabled",
            "rules.enabled",
            "building.enabled", "building.progressBar", "building.allowClearEverything",
            "trades.inPrompt",
            "addons.villageOptions", "addons.awareness",
            // client settings: all of them (there are only a few)
            "chat.colour", "chat.nameColour", "chat.speechColour", "menu.talk");

    /** Shown without opening "Advanced"? path = section.key */
    public static boolean everyday(String path) {
        return EVERYDAY.contains(path);
    }

    private ConfigLayout() {
    }
}
