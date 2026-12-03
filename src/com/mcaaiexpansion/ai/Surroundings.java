package com.mcaaiexpansion.ai;

import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.server.world.data.FamilyTree;
import net.conczin.mca.server.world.data.FamilyTreeNode;
import net.conczin.mca.server.world.data.Village;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Things a villager knows without asking, for the prompt (server thread): what the player is pointing at ("this tree",
 * "this chest"), where the villager lives, and the people of its village.
 */
public final class Surroundings {
    private static final double VIEW = 24;
    private static final int MAX_NEIGHBOURS = 16, MAX_CLOSE = 24;

    /** "Master_Nut is looking at: an oak log, 6 blocks north of you." or "" when looking at nothing near. */
    public static String playerView(ServerPlayer p, VillagerEntityMCA v) {
        if (p.level() != v.level()) {
            return "";
        }
        Vec3 eye = p.getEyePosition();
        Vec3 look = p.getViewVector(1.0F);
        Vec3 end = eye.add(look.scale(VIEW));
        BlockHitResult block = p.level().clip(new ClipContext(eye, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, p));
        double reach = block.getType() == HitResult.Type.MISS ? VIEW : block.getLocation().distanceTo(eye);
        AABB box = p.getBoundingBox().expandTowards(look.scale(reach)).inflate(1.0);
        EntityHitResult ent = ProjectileUtil.getEntityHitResult(p, eye, eye.add(look.scale(reach)), box,
                e -> !e.isSpectator() && (e.isPickable() || e instanceof ItemEntity), reach * reach);
        String who = p.getScoreboardName();
        if (ent != null) {
            Entity e = ent.getEntity();
            if (e == v) {
                return who + " is looking at you.";
            }
            String what = e instanceof ItemEntity it ? it.getItem().getCount() + " " + it.getItem().getHoverName().getString() + " lying on the ground"
                    : e instanceof VillagerEntityMCA o ? o.getName().getString() + " (" + Tools.job(o) + ")"
                    : e instanceof ServerPlayer op ? op.getScoreboardName()
                    : e.getName().getString() + (e.hasCustomName() ? " (" + e.getType().getDescription().getString() + ")" : "");
            return who + " is looking at " + what + ", " + where(v, e.position()) + ".";
        }
        if (block.getType() != HitResult.Type.BLOCK) {
            return "";
        }
        BlockPos pos = block.getBlockPos();
        BlockState state = p.level().getBlockState(pos);
        String what = state.getBlock().getName().getString();
        if (state.getBlock() instanceof CropBlock crop) {
            what += crop.isMaxAge(state) ? " (ripe)" : " (still growing)";
        }
        return who + " is looking at a block of " + what + ", " + where(v, Vec3.atCenterOf(pos)) + ".";
    }

    /** "Your home (your bed) is 23 blocks north-east of here, in the village of X." or "" when homeless. */
    public static String home(VillagerEntityMCA v) {
        if (Beds.homeless(v)) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        Optional<GlobalPos> home = v.getBrain().getMemory(MemoryModuleType.HOME);
        if (home.isPresent()) {
            if (home.get().dimension().equals(v.level().dimension())) {
                sb.append("Your home (your bed) is ").append(where(v, Vec3.atCenterOf(home.get().pos()))).append(".");
            } else {
                sb.append("Your home (your bed) is in another world from here (").append(home.get().dimension().location().getPath()).append(").");
            }
        }
        Relations.home(v).map(Village::getName).filter(n -> n != null && !n.isBlank())
                .ifPresent(n -> sb.append(sb.isEmpty() ? "" : " ").append("You live in the village of ").append(n).append("."));
        return sb.toString();
    }

    /**
     * "People of your village: Gerd (cleric), Gunilla (toolsmith), ..." (the living), or "". Anyone just mentioned, family,
     * the villager's crush and coworkers always make the list (up to MAX_CLOSE); the rest fill it up to 16.
     */
    public static String neighbours(VillagerEntityMCA v, String said) {
        Optional<Village> village = Relations.home(v);
        if (village.isEmpty()) {
            return "";
        }
        FamilyTree tree = FamilyTree.get((ServerLevel) v.level());
        List<String> mentioned = new ArrayList<>(), close = new ArrayList<>(), others = new ArrayList<>();
        String myJob = Tools.job(v);
        boolean hasTrade = !myJob.equals("no job") && !myJob.equals("nitwit") && !myJob.equals("unknown");
        Crushes.Crush crush = Crushes.resolve(v);
        for (UUID id : (Iterable<UUID>) village.get().getResidentsUUIDs()::iterator) {
            if (id.equals(v.getUUID())) {
                continue;
            }
            Optional<FamilyTreeNode> n = tree.getOrEmpty(id);
            if (n.isEmpty() || n.get().isDeceased() || n.get().getName() == null || n.get().getName().isBlank()) {
                continue;
            }
            String job = "";
            try {
                job = n.get().getProfessionId().getPath();
            } catch (Throwable ignored) {
            }
            String entry = n.get().getName() + (job.isEmpty() || job.equals("none") ? "" : " (" + job + ")");
            if (named(said, n.get().getName())) {
                mentioned.add(entry);
            } else if (crush != null && crush.target.equals(id.toString()) || hasTrade && job.equals(myJob) || relatedTo(v, id)) {
                close.add(entry);
            } else {
                others.add(entry);
            }
        }
        List<String> names = new ArrayList<>(mentioned);
        for (String e : close) {
            if (names.size() < MAX_CLOSE) {
                names.add(e);
            }
        }
        int closeLeft = mentioned.size() + close.size() - names.size();
        for (String e : others) {
            if (names.size() < MAX_NEIGHBOURS) {
                names.add(e);
            }
        }
        int more = closeLeft + mentioned.size() + close.size() + others.size() - closeLeft - names.size();
        if (names.isEmpty()) {
            return "";
        }
        return "People of your village, whom you know: " + String.join(", ", names) + (more > 0 ? " and " + more + " more" : "") + ".";
    }

    private static boolean named(String said, String name) {
        if (said == null || said.isEmpty()) {
            return false;
        }
        return java.util.regex.Pattern.compile("(?<![\\p{L}])" + java.util.regex.Pattern.quote(name) + "(?![\\p{L}])",
                java.util.regex.Pattern.CASE_INSENSITIVE | java.util.regex.Pattern.UNICODE_CASE).matcher(said).find();
    }

    private static boolean relatedTo(VillagerEntityMCA v, UUID id) {
        try {
            return v.getRelationships().getFamilyEntry().isRelative(id) || v.getRelationships().getPartnerUUID().filter(id::equals).isPresent();
        } catch (Throwable t) {
            return false;
        }
    }

    /** "6 blocks north of you" / "right by you". */
    public static String where(VillagerEntityMCA v, Vec3 to) {
        double dx = to.x - v.getX(), dz = to.z - v.getZ();
        double d = Math.sqrt(dx * dx + dz * dz + (to.y - v.getY()) * (to.y - v.getY()));
        if (d < 2) {
            return "right by you";
        }
        String[] names = {"south", "south-west", "west", "north-west", "north", "north-east", "east", "south-east"};
        int i = (int) Math.round(((Math.toDegrees(Math.atan2(-dx, dz)) + 360) % 360) / 45.0) % 8;
        return (int) Math.round(d) + " blocks " + names[i] + " of you";
    }

    private Surroundings() {
    }
}
