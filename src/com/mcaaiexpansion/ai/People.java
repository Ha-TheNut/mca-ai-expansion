package com.mcaaiexpansion.ai;

import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.server.world.data.FamilyTree;
import net.conczin.mca.server.world.data.FamilyTreeNode;
import net.conczin.mca.server.world.data.Village;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * "Do you know where Marie is?" The villager looks the person up in its village's register (everyone who lives there,
 * loaded or not, so the prompt never has to list them) and knows as much as it plausibly would: family, its spouse and
 * people in the same trade know where they are; anyone in sight is seen; the rest of the village only sometimes has a
 * rough idea, and otherwise it can say who would know. Nothing is made up: positions are real.
 */
public final class People {
    private static final int SEEN = 48, HOME_NEAR = 6, WORK_NEAR = 8, ROUGH_CHANCE = 40;

    static String find(VillagerEntityMCA v, ServerPlayer speaker, String query) {
        String q = ChatRouting.norm(query == null ? "" : query).trim();
        if (q.isEmpty()) {
            return "refused: say who you mean";
        }
        ServerLevel level = (ServerLevel) v.level();
        if (ChatRouting.norm(v.getName().getString()).startsWith(q)) {
            return "that is you";
        }
        // a player?
        for (ServerPlayer p : level.getServer().getPlayerList().getPlayers()) {
            if (ChatRouting.norm(p.getScoreboardName()).startsWith(q) && p != speaker) {
                return player(v, p, level);
            }
        }
        // someone from its village (the register knows the unloaded ones too), or family anywhere
        Optional<Village> home = Relations.home(v);
        FamilyTree tree = FamilyTree.get(level);
        UUID id = null;
        String name = null;
        if (home.isPresent()) {
            for (Map.Entry<UUID, String> e : home.get().getResidentNames().entrySet()) {
                if (!e.getKey().equals(v.getUUID()) && matches(e.getValue(), q)) {
                    id = e.getKey();
                    name = e.getValue();
                    break;
                }
            }
        }
        FamilyTreeNode me = tree.getOrEmpty(v.getUUID()).orElse(null);
        if (id == null && me != null) {
            for (UUID k : kin(me)) {
                FamilyTreeNode n = tree.getOrEmpty(k).orElse(null);
                if (n != null && !n.isPlayer() && matches(n.getName(), q)) {
                    id = k;
                    name = n.getName();
                    break;
                }
            }
        }
        if (id == null) {
            return "you do not know anyone called " + query.trim() + " in your village";
        }
        FamilyTreeNode node = tree.getOrEmpty(id).orElse(null);
        String tie = tie(v, me, id, level);
        if (node != null && node.isDeceased()) {
            return name + " has died" + (tie.isEmpty() ? "" : " (" + tie + ")");
        }
        boolean close = !tie.isEmpty();
        if (!(level.getEntity(id) instanceof VillagerEntityMCA o) || !o.isAlive()) {
            return close ? name + " (" + tie + ") is somewhere far off, out of the village: you have not seen them lately"
                    : "you do not know where " + name + " is; you have not seen them around lately";
        }
        double d = o.distanceTo(v);
        String where = Math.round(d) + " blocks " + Tools.dir(v, o) + place(o);
        String what = Tools.doing(o);
        if (d <= SEEN && v.hasLineOfSight(o)) {
            return "you can see " + name + " from here: " + where + ", " + what + (close ? " (" + tie + ")" : "");
        }
        if (close) {
            return "you know where " + name + " (" + tie + ") is: " + where + ", " + what;
        }
        long hour = level.getGameTime() / 1000; // the same answer for an in-game hour
        if (Math.floorMod((v.getUUID().hashCode() * 31 + id.hashCode()) * 31 + Long.hashCode(hour), 100) < ROUGH_CHANCE) {
            String rough = d < 40 ? "close by" : d < 100 ? "not far" : "a good way off";
            return "you have a rough idea: you saw " + name + " " + rough + ", to the " + Tools.dir(v, o) + place(o) + ". Not exact";
        }
        String ask = whoWouldKnow(o, tree, level);
        return "you do not know where " + name + " is right now" + (ask.isEmpty() ? "" : "; " + ask + " would probably know");
    }

    private static String player(VillagerEntityMCA v, ServerPlayer p, ServerLevel level) {
        if (p.level() != level || p.isSpectator()) {
            return "you have not seen " + p.getScoreboardName() + " around lately";
        }
        double d = p.distanceTo(v);
        boolean close = Relations.family(v, p) != null;
        if (d <= SEEN && v.hasLineOfSight(p)) {
            return "you can see " + p.getScoreboardName() + " from here: " + Math.round(d) + " blocks " + Tools.dir(v, p);
        }
        if (close && d <= 400) {
            return "you know roughly where " + p.getScoreboardName() + " is: " + Math.round(d / 10) * 10 + " blocks or so to the " + Tools.dir(v, p);
        }
        return "you do not know where " + p.getScoreboardName() + " is";
    }

    /** "at home", "at work" or "". */
    private static String place(VillagerEntityMCA o) {
        try {
            var home = o.getResidency().getHome();
            if (home.isPresent() && home.get().dimension().equals(o.level().dimension()) && home.get().pos().closerThan(o.blockPosition(), HOME_NEAR)) {
                return ", at home";
            }
            BlockPos work = o.getResidency().getWorkplace();
            if (work != null && !work.equals(BlockPos.ZERO) && work.closerThan(o.blockPosition(), WORK_NEAR)) {
                return ", at work";
            }
        } catch (Throwable ignored) {
            // MCA changed
        }
        return "";
    }

    /** How the asker knows them closely, or "" for just a neighbour. */
    private static String tie(VillagerEntityMCA v, FamilyTreeNode me, UUID id, ServerLevel level) {
        if (me != null) {
            if (id.equals(me.partner())) {
                return "your spouse";
            }
            if (id.equals(me.father()) || id.equals(me.mother())) {
                return "your parent";
            }
            if (me.children().contains(id)) {
                return "your child";
            }
            if (me.siblings().contains(id)) {
                return "your sibling";
            }
            if (me.isRelative(id)) {
                return "family";
            }
        }
        if (level.getEntity(id) instanceof VillagerEntityMCA o) {
            String job = Tools.job(v);
            if (!job.equals("no job") && !job.equals("nitwit") && job.equals(Tools.job(o))) {
                return "you share a trade";
            }
        }
        return "";
    }

    /** Someone close to them who is around: their spouse, family or a workmate. */
    private static String whoWouldKnow(VillagerEntityMCA o, FamilyTree tree, ServerLevel level) {
        FamilyTreeNode n = tree.getOrEmpty(o.getUUID()).orElse(null);
        if (n == null) {
            return "";
        }
        for (UUID k : kin(n)) {
            FamilyTreeNode kn = tree.getOrEmpty(k).orElse(null);
            if (kn != null && !kn.isDeceased() && !kn.isPlayer() && level.getEntity(k) instanceof VillagerEntityMCA) {
                return kn.getName() + " (their family)";
            }
        }
        return "";
    }

    private static List<UUID> kin(FamilyTreeNode n) {
        List<UUID> out = new ArrayList<>();
        for (UUID u : new UUID[]{n.partner(), n.father(), n.mother()}) {
            if (FamilyTreeNode.isValid(u)) {
                out.add(u);
            }
        }
        out.addAll(n.children());
        out.addAll(n.siblings());
        return out;
    }

    private static boolean matches(String name, String q) {
        if (name == null) {
            return false;
        }
        String n = ChatRouting.norm(name);
        return n.equals(q) || n.startsWith(q + " ") || n.split(" ")[0].equals(q);
    }

    private People() {
    }
}
