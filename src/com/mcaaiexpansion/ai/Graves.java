package com.mcaaiexpansion.ai;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import com.mcaaiexpansion.McaAiExpansion;
import net.conczin.mca.block.TombstoneBlock;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.relationship.Gender;
import net.conczin.mca.server.world.data.FamilyTree;
import net.conczin.mca.server.world.data.FamilyTreeNode;
import net.conczin.mca.server.world.data.GraveyardManager;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The truth about the dead, so villagers do not make it up: how and when a villager died (kept for good), whether it lies
 * in a grave and where, whose grave a mourner is standing at (MCA lets villagers mourn at any filled tombstone in the
 * graveyard, not only their own family's), and word of a death goes to the family's diaries.
 */
public final class Graves {
    static final class Death {
        String name;
        String cause;
        long day;
        int x, y, z;
        String dim;
    }

    private static final Map<String, Death> DEATHS = new ConcurrentHashMap<>();
    private static Path file;
    private static volatile boolean dirty;

    /** A villager died (server thread, before it is forgotten): remember how, and tell its family. */
    public static void died(VillagerEntityMCA v, DamageSource source) {
        if (!(v.level() instanceof ServerLevel level)) {
            return;
        }
        load(level.getServer());
        Death d = new Death();
        d.name = v.getName().getString();
        String msg = source.getLocalizedDeathMessage(v).getString();
        d.cause = msg.startsWith(d.name + " ") ? msg.substring(d.name.length() + 1) : msg; // "was slain by Zombie"
        d.day = level.getDayTime() / 24000L;
        d.x = v.getBlockX();
        d.y = v.getBlockY();
        d.z = v.getBlockZ();
        d.dim = level.dimension().location().toString();
        DEATHS.put(v.getUUID().toString(), d);
        dirty = true;
        try {
            FamilyTree tree = FamilyTree.get(level);
            FamilyTreeNode me = tree.getOrEmpty(v.getUUID()).orElse(null);
            if (me == null) {
                return;
            }
            List<UUID> kin = new java.util.ArrayList<>();
            kin.add(me.father());
            kin.add(me.mother());
            kin.add(me.partner());
            kin.addAll(me.children());
            kin.addAll(me.siblings());
            for (UUID id : kin) {
                if (FamilyTreeNode.isValid(id) && level.getEntity(id) instanceof VillagerEntityMCA rel && rel.isAlive()) {
                    String role = role(tree, rel.getUUID(), v.getUUID(), me.gender());
                    Diary.add(rel, "your " + role + " " + d.name + " died: " + d.cause.toLowerCase(java.util.Locale.ROOT)
                            + " (" + Surroundings.where(rel, Vec3.atCenterOf(new BlockPos(d.x, d.y, d.z))) + ")");
                }
            }
        } catch (Throwable t) {
            McaAiExpansion.LOG.debug("Could not tell the family about a death", t);
        }
    }

    /** What the dead one was to this villager: "mother", "son", ... */
    private static String role(FamilyTree tree, UUID me, UUID dead, Gender g) {
        FamilyTreeNode n = tree.getOrEmpty(me).orElse(null);
        boolean m = g == Gender.MALE, f = g == Gender.FEMALE;
        if (n == null) {
            return "relative";
        }
        if (dead.equals(n.father()) || dead.equals(n.mother())) {
            return m ? "father" : f ? "mother" : "parent";
        }
        if (dead.equals(n.partner())) {
            return m ? "husband" : f ? "wife" : "spouse";
        }
        if (n.children().contains(dead)) {
            return m ? "son" : f ? "daughter" : "child";
        }
        return m ? "brother" : f ? "sister" : "sibling";
    }

    /** For the family line: "slain by a zombie 2 days ago; no grave" / "...; buried at the graveyard, 30 blocks west". */
    static String about(VillagerEntityMCA v, UUID dead, String name) {
        StringBuilder sb = new StringBuilder();
        if (v.getServer() != null) {
            load(v.getServer());
        }
        Death d = DEATHS.get(dead.toString());
        if (d != null) {
            long ago = v.level().getDayTime() / 24000L - d.day;
            sb.append(d.cause.replace("was slain by", "killed by").replace("was ", "")).append(ago <= 0 ? ", today" : ago == 1 ? ", yesterday" : ", " + ago + " days ago");
        }
        BlockPos grave = graveOf(v, name);
        sb.append(sb.isEmpty() ? "" : "; ").append(grave != null ? "buried at the graveyard, " + Surroundings.where(v, Vec3.atCenterOf(grave))
                : "no grave of theirs here (not buried in the graveyard)");
        return sb.toString();
    }

    /** The tombstone holding someone of this name in the villager's village (or nearby), or null. */
    static BlockPos graveOf(VillagerEntityMCA v, String name) {
        if (!(v.level() instanceof ServerLevel level) || name == null) {
            return null;
        }
        AABB box = Relations.home(v).map(vil -> {
            var b = vil.getBox();
            return new AABB(b.minX(), b.minY(), b.minZ(), b.maxX() + 1, b.maxY() + 1, b.maxZ() + 1).inflate(16);
        }).orElse(new AABB(v.blockPosition()).inflate(96));
        for (BlockPos p : GraveyardManager.get(level).findAll(box, true, true)) {
            if (name.equals(buried(level, p))) {
                return p;
            }
        }
        return null;
    }

    private static String buried(ServerLevel level, BlockPos p) {
        if (!level.isLoaded(p)) {
            return null;
        }
        //#if MC>=12100
        return TombstoneBlock.Data.of(level.getBlockEntity(p)).filter(TombstoneBlock.Data::hasEntity).flatMap(TombstoneBlock.Data::getEntityName).orElse(null);
        //#else
        //$$ return TombstoneBlock.Data.of(level.getBlockEntity(p)).filter(TombstoneBlock.Data::hasEntity).flatMap(TombstoneBlock.Data::getEntityName)
        //$$         .map(net.minecraft.network.chat.Component::getString).orElse(null);
        //#endif
    }

    /** Who lies in the grave it is standing at (within 4 blocks), or null if it is at no filled grave. */
    static String graveHere(VillagerEntityMCA v) {
        if (!(v.level() instanceof ServerLevel level)) {
            return null;
        }
        BlockPos best = null;
        String who = null;
        for (BlockPos p : GraveyardManager.get(level).findAll(new AABB(v.blockPosition()).inflate(4), true, true)) {
            String n = buried(level, p);
            if (n != null && (best == null || p.distSqr(v.blockPosition()) < best.distSqr(v.blockPosition()))) {
                best = p;
                who = n;
            }
        }
        return who;
    }

    /** The memory note for a mourning line: whose grave it really was. */
    static String mourningNote(VillagerEntityMCA v, String player) {
        String who;
        try {
            who = graveHere(v);
        } catch (Throwable t) {
            who = null;
        }
        String kin = Relations.familyLine(v, null);
        if (who != null) {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\w+) " + java.util.regex.Pattern.quote(who) + " \\(").matcher(kin);
            String rel = m.find() ? "your " + m.group(1) + " " + who : who + ", a villager who is not family of yours";
            return "(You were at the graveyard, at the grave of " + rel + ", mourning, and said this aloud with " + player + " nearby.)";
        }
        return "(You were thinking of the dead and grieving, and said this aloud with " + player + " nearby.)";
    }

    // ---- saving ----

    public static synchronized void load(MinecraftServer server) {
        if (file != null) {
            return;
        }
        file = server.getWorldPath(LevelResource.ROOT).resolve("data").resolve("mca_ai_expansion_deaths.json");
        if (!Files.exists(file)) {
            return;
        }
        try {
            Map<String, Death> d = new Gson().fromJson(Files.readString(file, StandardCharsets.UTF_8), new TypeToken<HashMap<String, Death>>() { }.getType());
            if (d != null) {
                DEATHS.putAll(d);
            }
        } catch (Exception ex) {
            McaAiExpansion.LOG.warn("Could not read {}", file, ex);
        }
    }

    public static void flush(MinecraftServer server) {
        if (!dirty || server == null) {
            return;
        }
        dirty = false;
        load(server);
        com.mcaaiexpansion.Persist.write(file, new Gson().toJson(new HashMap<>(DEATHS)));
    }

    public static synchronized void reset() {
        DEATHS.clear();
        file = null;
        dirty = false;
    }

    private Graves() {
    }
}
