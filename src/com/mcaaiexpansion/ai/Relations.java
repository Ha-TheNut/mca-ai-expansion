package com.mcaaiexpansion.ai;

import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.Relationship;
import net.conczin.mca.resources.Rank;
import net.conczin.mca.resources.Tasks;
import net.conczin.mca.server.world.data.Village;
import net.minecraft.server.level.ServerPlayer;

import java.util.Optional;

/** Hearts, rank, mood and family lookups (server thread). family() describes the player from the villager's side. */
public final class Relations {
    public static int hearts(VillagerEntityMCA v, ServerPlayer p) {
        try {
            return v.getVillagerBrain().getMemoriesForPlayer(p).getHearts();
        } catch (Throwable t) {
            return 0;
        }
    }

    public static Optional<Village> home(VillagerEntityMCA v) {
        try {
            return v.getResidency().getHomeVillage();
        } catch (Throwable t) {
            return Optional.empty();
        }
    }

    /** The player's rank in the villager's home village, or null when the villager has no village. */
    public static Rank rank(VillagerEntityMCA v, ServerPlayer p) {
        try {
            return home(v).map(village -> Tasks.getRank(village, p)).orElse(null);
        } catch (Throwable t) {
            return null;
        }
    }

    public static int mood(VillagerEntityMCA v) {
        try {
            return v.getVillagerBrain().getMoodValue();
        } catch (Throwable t) {
            return 0;
        }
    }

    /**
     * What the speaker's rank in the villager's village means, for the prompt: background for the villager to weigh in
     * its own way, not an instruction. "" without a rank.
     */
    static String rankMeaning(net.conczin.mca.resources.Rank rank, String who) {
        if (rank == null) {
            return "";
        }
        return switch (rank) {
            case OUTLAW -> who + " is an outlaw of your village: people here, taken together, think badly of them (the village's goodwill toward them "
                    + "adds up to below zero), so they are distrusted and not welcome.";
            case PEASANT -> who + " is a peasant here: an ordinary newcomer with no standing in the village yet.";
            case MERCHANT -> who + " is a merchant of your village: a known face who trades and has done the village some good; people deal with them readily.";
            case NOBLE -> who + " is a noble of your village: respected for what they have done for it; most villagers listen when they speak.";
            case MAYOR -> who + " is the mayor of your village: they run it, settle disputes and organise its work and defence, and the village looks to them to lead.";
            case MONARCH -> who + " is the monarch who rules your village and the lands around it: the highest authority there is, whose word is law for its people, "
                    + "who commands its guards and its work. How you feel about being ruled is your own.";
        };
    }

    /**
     * Why the speaker is an outlaw: the village's total goodwill and the people who dislike them most, so the villager
     * can tell them plainly when asked ("" if not an outlaw or nothing is known). Server thread.
     */
    static String outlawWhy(VillagerEntityMCA v, net.minecraft.server.level.ServerPlayer p) {
        try {
            Village village = home(v).orElse(null);
            if (village == null) {
                return "";
            }
            int total = village.getReputation(p);
            java.util.List<String> worst = new java.util.ArrayList<>();
            village.getResidents((net.minecraft.server.level.ServerLevel) v.level()).stream()
                    .map(r -> java.util.Map.entry(r, r.getVillagerBrain().getMemoriesForPlayer(p).getHearts()))
                    .filter(e -> e.getValue() < 0)
                    .sorted(java.util.Map.Entry.comparingByValue())
                    .limit(4)
                    .forEach(e -> worst.add((e.getKey() == v ? "you" : e.getKey().getName().getString()) + " (" + e.getValue() + " hearts)"));
            String s = "The village's goodwill toward " + p.getScoreboardName() + " adds up to " + total + ".";
            if (!worst.isEmpty()) {
                s += " Those who dislike them most: " + String.join(", ", worst) + ".";
            }
            return s + " If they ask why they are unwelcome, you may tell them plainly what you know of this (and what you remember them doing);"
                    + " winning people over again (kindness, gifts, help) is how an outlaw becomes welcome.";
        } catch (Throwable t) {
            return "";
        }
    }

    public static String personality(VillagerEntityMCA v) {
        try {
            return v.getVillagerBrain().getPersonalityId().getPath();
        } catch (Throwable t) {
            return "unknown";
        }
    }

    public static String heartsWords(int h) {
        if (h <= -50) return "hate them";
        if (h <= -15) return "dislike them";
        if (h < 10) return "barely know them (a stranger or acquaintance)";
        if (h < 40) return "know them and are friendly";
        if (h < 75) return "like them";
        if (h < 100) return "like them a lot (a close friend)";
        return "love them dearly";
    }

    public static String moodWords(int m) {
        if (m <= -11) return "miserable";
        if (m <= -6) return "upset";
        if (m <= -2) return "a bit down";
        if (m <= 2) return "fine";
        if (m <= 6) return "content";
        if (m <= 10) return "happy";
        return "overjoyed";
    }

    public static String family(VillagerEntityMCA v, ServerPlayer p) {
        try {
            if (Relationship.IS_MARRIED.test(v, p)) return "your spouse";
            if (Relationship.IS_ENGAGED.test(v, p)) return "your fiance(e)";
            if (Relationship.IS_PARENT.test(v, p)) {
                var g = net.conczin.mca.server.world.data.FamilyTree.get(p.serverLevel()).getOrEmpty(p.getUUID()).map(n -> n.gender()).orElse(null);
                return g == net.conczin.mca.entity.ai.relationship.Gender.MALE ? "your father" : g == net.conczin.mca.entity.ai.relationship.Gender.FEMALE ? "your mother" : "your parent";
            }
            if (Relationship.IS_KID.test(v, p)) return "your child";
            if (Relationship.IS_RELATIVE.test(v, p)) return "your relative";
        } catch (Throwable ignored) {
            // MCA changed
        }
        return null;
    }

    /**
     * The villager's own family by name, players and villagers alike, and whether they are close by: "Your family: father
     * Master_Nut (a player, the one talking to you now); mother Marie (here, 1 block away)." Empty without family.
     */
    static String familyLine(VillagerEntityMCA v, ServerPlayer speaker) {
        try {
            if (!(v.level() instanceof net.minecraft.server.level.ServerLevel level)) {
                return "";
            }
            var tree = net.conczin.mca.server.world.data.FamilyTree.get(level);
            var me = tree.getOrEmpty(v.getUUID()).orElse(null);
            if (me == null) {
                return "";
            }
            java.util.List<String> parts = new java.util.ArrayList<>();
            kin(parts, tree, level, v, speaker, me.father(), "father", "father", "father");
            kin(parts, tree, level, v, speaker, me.mother(), "mother", "mother", "mother");
            kin(parts, tree, level, v, speaker, me.partner(), "husband", "wife", "spouse");
            int n = 0;
            for (java.util.UUID c : me.children()) {
                if (n++ < 6) {
                    kin(parts, tree, level, v, speaker, c, "son", "daughter", "child");
                }
            }
            n = 0;
            for (java.util.UUID s : me.siblings()) {
                if (n++ < 6) {
                    kin(parts, tree, level, v, speaker, s, "brother", "sister", "sibling");
                }
            }
            return parts.isEmpty() ? "" : "Your " + (speaker == null ? "" : "other ") + "family: " + String.join("; ", parts) + ".";
        } catch (Throwable t) {
            return ""; // MCA changed
        }
    }

    private static void kin(java.util.List<String> parts, net.conczin.mca.server.world.data.FamilyTree tree, net.minecraft.server.level.ServerLevel level,
                            VillagerEntityMCA v, ServerPlayer speaker, java.util.UUID id, String male, String female, String neutral) {
        if (!net.conczin.mca.server.world.data.FamilyTreeNode.isValid(id) || id.equals(v.getUUID()) || speaker != null && id.equals(speaker.getUUID())) {
            return;
        }
        var node = tree.getOrEmpty(id).orElse(null);
        if (node == null || node.getName() == null || node.getName().isBlank()) {
            return;
        }
        var g = node.gender();
        String what = g == net.conczin.mca.entity.ai.relationship.Gender.MALE ? male : g == net.conczin.mca.entity.ai.relationship.Gender.FEMALE ? female : neutral;
        StringBuilder sb = new StringBuilder(what).append(" ").append(node.getName());
        java.util.List<String> notes = new java.util.ArrayList<>();
        if (node.isPlayer()) {
            notes.add(speaker != null && id.equals(speaker.getUUID()) ? "a player, the one talking to you now" : "a player");
        }
        if (node.isDeceased()) {
            String how = "";
            try {
                how = Graves.about(v, id, node.getName());
            } catch (Throwable t) {
                // MCA changed
            }
            notes.add(how.isEmpty() ? "died" : "died: " + how);
        } else if (level.getEntity(id) instanceof net.minecraft.world.entity.LivingEntity e && e.isAlive() && e.distanceTo(v) <= 32) {
            if (speaker == null || !id.equals(speaker.getUUID())) {
                notes.add("here, " + Math.round(e.distanceTo(v)) + " blocks away");
            }
        }
        if (!notes.isEmpty()) {
            sb.append(" (").append(String.join(", ", notes)).append(")");
        }
        parts.add(sb.toString());
    }

    /**
     * Where it stands, for the prompt: under a roof (dry whatever the weather), out in the rain or snow, or outdoors.
     * MCA only says what the weather is, so villagers standing indoors complained about getting soaked.
     */
    static String shelter(VillagerEntityMCA v) {
        try {
            net.minecraft.world.level.Level level = v.level();
            net.minecraft.core.BlockPos head = v.blockPosition().above();
            boolean roof = false;
            net.minecraft.core.BlockPos.MutableBlockPos p = head.mutable();
            for (int i = 1; i <= 24 && !roof; i++) {
                p.move(net.minecraft.core.Direction.UP);
                var st = level.getBlockState(p);
                roof = !st.isAir() && !(st.getBlock() instanceof net.minecraft.world.level.block.LeavesBlock) && st.isSolidRender(level, p);
            }
            if (roof) {
                return "You are indoors, under a roof" + (level.isRaining() ? ": dry, whatever the weather outside." : ".");
            }
            if (level.isRainingAt(head)) {
                return level.isThundering() ? "You are outside in a thunderstorm, getting soaked." : "You are outside in the rain.";
            }
            return level.isRaining() && !level.canSeeSky(head) ? "You are outside but sheltered under trees." : "You are outdoors.";
        } catch (Throwable t) {
            return "";
        }
    }

    /** MCA's zombie infection progress 0..1, or -1 if healthy. */
    public static float infection(net.conczin.mca.entity.VillagerEntityMCA v) {
        try {
            return v.isInfected() ? v.getInfectionProgress() : -1;
        } catch (Throwable t) {
            return -1;
        }
    }

    /**
     * How the villager feels when it has MCA's zombie infection (coughing and sneezing, fever from 20%, babbling nonsense
     * from 60%, a zombie villager at 100%), or "". Ordinary villagers don't know what it is; healers do.
     */
    public static String sickness(net.conczin.mca.entity.VillagerEntityMCA v) {
        float p = infection(v);
        if (p < 0) {
            return "";
        }
        String feel = p >= net.conczin.mca.entity.Infectable.BABBLING_THRESHOLD
                ? "very ill: burning with fever, your head swims and nonsense comes out of your mouth without you meaning it"
                : p >= net.conczin.mca.entity.Infectable.FEVER_THRESHOLD ? "ill with a fever, coughing and aching all over"
                : "unwell: coughing, sneezing, a headache";
        if (healer(v)) {
            return "You are " + feel + ". As a healer you know it: the zombie sickness, from a zombie's bite, about " + Math.min(99, Math.round(p * 100))
                    + "% of the way to turning you into a zombie villager. Only a golden apple cures it: take one from anyone who offers, and thank them. You eat it as soon as you have it.";
        }
        return "You are " + feel + ". You don't know what it is or how to cure it (a healer like the cleric might). If anyone offers you a golden apple, always take it and thank them: you eat it as soon as you have it.";
    }

    /** What the observer can tell about another villager's health, or "": anyone sees the symptoms, a healer knows the sickness. */
    public static String looksSick(net.conczin.mca.entity.VillagerEntityMCA other, net.conczin.mca.entity.VillagerEntityMCA observer) {
        float p = infection(other);
        if (p < 0) {
            return "";
        }
        if (healer(observer)) {
            return "has the zombie sickness, about " + Math.min(99, Math.round(p * 100)) + "% gone; needs a golden apple";
        }
        return p >= net.conczin.mca.entity.Infectable.BABBLING_THRESHOLD ? "looks very ill and is talking nonsense"
                : p >= net.conczin.mca.entity.Infectable.FEVER_THRESHOLD ? "looks feverish and coughs a lot" : "is coughing and sneezing";
    }

    /** Clerics (priest, potion maker) and any job whose name sounds like a healer (config work.healerJobs). */
    public static boolean healer(net.conczin.mca.entity.VillagerEntityMCA v) {
        String job;
        try {
            job = net.minecraft.core.registries.BuiltInRegistries.VILLAGER_PROFESSION.getKey(v.getVillagerData().getProfession()).toString();
        } catch (Throwable t) {
            return false;
        }
        for (String w : com.mcaaiexpansion.Config.get(com.mcaaiexpansion.Config.WORK_HEALER_JOBS::get, java.util.List.of("cleric"))) {
            if (!w.isBlank() && job.contains(w.trim().toLowerCase(java.util.Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    /** What a healer knows, for its prompt. */
    public static final String HEALER_KNOWLEDGE = "As a healer you know the zombie sickness: a zombie's bite infects villagers; first coughing and sneezing, "
            + "then fever, then babbling nonsense, and in the end they turn into a zombie villager. Only a golden apple cures it, however "
            + "the sick villager gets it. If you have one, you can cure them yourself: give_item with the sick villager's name as player. "
            + "You can tell people this when they ask, and recognise it in others.";

    private Relations() {
    }
}
