package com.mcaaiexpansion.ai;

import com.mcaaiexpansion.Config;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.resources.Rank;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;

import java.util.Locale;
import java.util.Optional;

/**
 * Giving a villager a bed by chat ("here's your bed"). A villager's home is the bed it has claimed (a home POI, MCA's
 * HOME memory). Someone else's bed is refused ("this is Gerd's bed") unless a player of high enough rank in the
 * villager's village insists, in which case the old owner loses it.
 */
public final class Beds {
    /** The bed the player is looking at, else the nearest bed within 4 blocks of them; as its head position. */
    static Optional<BlockPos> bedFor(ServerPlayer p) {
        ServerLevel level = p.serverLevel();
        if (p.pick(6.0, 1.0F, false) instanceof BlockHitResult hit && level.getBlockState(hit.getBlockPos()).getBlock() instanceof BedBlock) {
            return Optional.of(head(level, hit.getBlockPos()));
        }
        BlockPos best = null;
        double bestD = 100;
        for (BlockPos bp : BlockPos.betweenClosed(p.blockPosition().offset(-4, -2, -4), p.blockPosition().offset(4, 2, 4))) {
            if (level.getBlockState(bp).getBlock() instanceof BedBlock) {
                double d = bp.distSqr(p.blockPosition());
                if (d < bestD) {
                    bestD = d;
                    best = bp.immutable();
                }
            }
        }
        return best == null ? Optional.empty() : Optional.of(head(level, best));
    }

    static BlockPos head(ServerLevel level, BlockPos pos) {
        BlockState st = level.getBlockState(pos);
        if (st.getBlock() instanceof BedBlock && st.getValue(BlockStateProperties.BED_PART) == BedPart.FOOT) {
            return pos.relative(st.getValue(BlockStateProperties.HORIZONTAL_FACING));
        }
        return pos;
    }

    /** A loaded villager whose home is this bed. */
    static Optional<VillagerEntityMCA> owner(ServerLevel level, BlockPos head, VillagerEntityMCA except) {
        return level.getEntitiesOfClass(VillagerEntityMCA.class, new AABB(head).inflate(160), v -> v != except && v.isAlive()).stream()
                .filter(v -> v.getResidency().getHome().map(h -> h.dimension().equals(level.dimension()) && h.pos().equals(head)).orElse(false))
                .findFirst();
    }

    static boolean mayReplace(VillagerEntityMCA v, ServerPlayer p) {
        Rank rank = Relations.rank(v, p);
        Rank need;
        try {
            need = Rank.valueOf(Config.get(Config.POLICY_BED_RANK::get, "noble").trim().toUpperCase(Locale.ROOT));
        } catch (Exception e) {
            need = Rank.NOBLE;
        }
        return rank != null && rank != Rank.OUTLAW && rank.isAtLeast(need);
    }

    public static String claim(VillagerEntityMCA v, ServerPlayer p, boolean replace) {
        ServerLevel level = (ServerLevel) v.level();
        Optional<BlockPos> ob = bedFor(p);
        if (ob.isEmpty()) {
            return "refused: there is no bed where the player is looking or standing";
        }
        BlockPos head = ob.get();
        var mine = v.getResidency().getHome();
        if (mine.isPresent() && mine.get().pos().equals(head) && mine.get().dimension().equals(level.dimension())) {
            return "that is already your bed";
        }
        PoiManager poi = level.getPoiManager();
        Optional<VillagerEntityMCA> owner = owner(level, head, v);
        boolean free = poi.existsAtPosition(PoiTypes.HOME, head) && owner.isEmpty();
        if (!free) {
            String whose = owner.map(o -> o.getName().getString() + "'s bed").orElse("someone else's bed");
            if (!mayReplace(v, p)) {
                return "refused: this is " + whose + "; you will not take it";
            }
            if (!replace) {
                return "refused for now: this is " + whose + ". " + p.getScoreboardName()
                        + " ranks high enough in your village to give it to you anyway if they insist (then call claim_bed with replace=true)";
            }
            owner.ifPresent(o -> {
                com.mcaaiexpansion.McaCompat.leaveHome(o);
                o.getBrain().eraseMemory(MemoryModuleType.HOME);
            });
            poi.release(head);
        }
        // take this exact bed first; only then leave the old home (a failed claim must not leave the villager homeless)
        Optional<BlockPos> got = poi.take(h -> h.is(PoiTypes.HOME), (h, pos) -> pos.equals(head), head, 2);
        if (got.isEmpty()) {
            return "refused: you cannot claim that bed (it may be blocked or not a proper bed spot)";
        }
        if (mine.isPresent()) {
            com.mcaaiexpansion.McaCompat.leaveHome(v);
            if (mine.get().dimension().equals(level.dimension())) {
                poi.release(mine.get().pos());
            }
        }
        v.getBrain().setMemory(MemoryModuleType.HOME, GlobalPos.of(level.dimension(), head));
        String took = owner.isPresent() && !free ? " (" + owner.get().getName().getString() + " has lost it and is homeless now)" : "";
        return "this bed at " + head.toShortString() + " is your home now" + took;
    }

    public static boolean homeless(VillagerEntityMCA v) {
        return v.getResidency().getHome().isEmpty();
    }

    /** villager -> the bed it had at the last check (absent = none) */
    private static final java.util.Map<java.util.UUID, GlobalPos> LAST_HOME = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Set<java.util.UUID> SEEN = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /**
     * Every 2 seconds per villager: log when it loses its bed, gets one or swaps, and what the bed looked like at that
     * moment (gone, someone else asleep in it, no longer a bed spot, or far away), so lost beds can be traced.
     */
    public static void watch(VillagerEntityMCA v) {
        if (!(v.level() instanceof ServerLevel level)) {
            return;
        }
        java.util.UUID id = v.getUUID();
        GlobalPos now = v.getResidency().getHome().orElse(null);
        // a former adventurer that settled (bed, ordinary trade) but still has its wanderer's despawn timer: it would
        // never join the village and would vanish when the timer ran out
        if (now != null && v.getDespawnDelay() > 0 && !net.conczin.mca.registry.ProfessionsMCA.NEEDS_NO_HOME.contains(v.getProfession())) {
            v.setDespawnDelay(0);
            com.mcaaiexpansion.McaCompat.seekHome(v);
            com.mcaaiexpansion.McaAiExpansion.LOG.info("[jobs] {} had settled but still had a wanderer's despawn timer: cleared, joined {}",
                    v.getName().getString(), v.getResidency().getHomeVillage().map(vi -> vi.getName()).orElse("no village yet"));
        }
        GlobalPos was = LAST_HOME.get(id);
        boolean first = SEEN.add(id);
        if (now == null) {
            LAST_HOME.remove(id);
        } else {
            LAST_HOME.put(id, now);
        }
        if (first || java.util.Objects.equals(now, was)) {
            return; // first look after loading, or nothing changed
        }
        String name = v.getName().getString();
        if (now == null) {
            com.mcaaiexpansion.McaAiExpansion.LOG.info("[bed] {} lost their bed at {} ({}); they are at {}, {} blocks away", name, was.pos().toShortString(),
                    bedState(level, was), v.blockPosition().toShortString(),
                    was.dimension().equals(level.dimension()) ? String.valueOf((int) Math.sqrt(was.pos().distSqr(v.blockPosition()))) : "another dimension,");
        } else if (was == null) {
            com.mcaaiexpansion.McaAiExpansion.LOG.info("[bed] {} got a bed at {} (they are at {})", name, now.pos().toShortString(), v.blockPosition().toShortString());
        } else {
            com.mcaaiexpansion.McaAiExpansion.LOG.info("[bed] {} moved from the bed at {} ({}) to one at {}", name, was.pos().toShortString(), bedState(level, was),
                    now.pos().toShortString());
        }
    }

    /** What the bed at that spot is like now, in words. */
    private static String bedState(ServerLevel level, GlobalPos at) {
        if (!at.dimension().equals(level.dimension())) {
            return "in another dimension";
        }
        BlockPos pos = at.pos();
        if (!level.isLoaded(pos)) {
            return "not loaded";
        }
        BlockState s = level.getBlockState(pos);
        if (!(s.getBlock() instanceof BedBlock)) {
            return "no bed there any more (" + net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(s.getBlock()).getPath() + ")";
        }
        java.util.List<String> sleepers = new java.util.ArrayList<>();
        for (net.minecraft.world.entity.LivingEntity e : level.getEntitiesOfClass(net.minecraft.world.entity.LivingEntity.class, new AABB(pos).inflate(2),
                e -> e.getSleepingPos().map(sp -> sp.closerThan(pos, 1.5)).orElse(false))) {
            sleepers.add(e.getName().getString());
        }
        if (!sleepers.isEmpty()) {
            return "bed still there, " + String.join(" and ", sleepers) + " asleep in it";
        }
        boolean poi = level.getPoiManager().existsAtPosition(PoiTypes.HOME, pos);
        Optional<VillagerEntityMCA> other = owner(level, pos, null);
        return "bed still there" + (s.getValue(BedBlock.OCCUPIED) ? ", marked occupied" : "") + (poi ? "" : ", not a bed spot for villagers any more")
                + other.map(o -> ", now " + o.getName().getString() + "'s").orElse("");
    }

    public static void forgetVillager(java.util.UUID id) {
        LAST_HOME.remove(id);
        SEEN.remove(id);
    }

    public static void reset() {
        LAST_HOME.clear();
        SEEN.clear();
    }

    private Beds() {
    }
}
