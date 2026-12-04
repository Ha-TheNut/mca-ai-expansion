package com.mcaaiexpansion.ai;

import com.mcaaiexpansion.net.PreviewPayload;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * The area of paid work: a box around a spot (radius blocks out, a few down and up to tree height), shown to the hirer
 * as an outline (the same client preview as builds) before they pay and on request, movable like a build preview.
 * While a villager works under contract, MCA's chores only look for trees, crops and water inside it.
 */
public final class WorkArea {
    static final int DOWN = 8;  // slopes: the bottom of a tree may be well below where the area was pointed at
    static final int UP = 20;

    static BlockPos min(BlockPos a, int r) {
        return a.offset(-r, -DOWN, -r);
    }

    static BlockPos max(BlockPos a, int r) {
        return a.offset(r, UP, r);
    }

    /**
     * Where a chopping or harvesting area should go. Players often point at the wrong spot (the sky, a path, a far hill),
     * so when the area around the pointed spot has nothing to work on, it moves to the thickest trees (or ripe crops)
     * within 32 blocks of the player. Returns the pointed spot when it is fine or nothing better is near.
     */
    static BlockPos snap(ServerPlayer p, BlockPos at, int radius, net.conczin.mca.entity.ai.Chore chore) {
        java.util.function.Predicate<net.minecraft.world.level.block.state.BlockState> what;
        if (chore == net.conczin.mca.entity.ai.Chore.CHOP) {
            what = s -> s.is(net.minecraft.tags.BlockTags.LOGS);
        } else if (chore == net.conczin.mca.entity.ai.Chore.HARVEST) {
            what = s -> s.getBlock() instanceof net.minecraft.world.level.block.CropBlock crop && crop.isMaxAge(s);
        } else {
            return at;
        }
        Level level = p.level();
        int here = 0;
        for (BlockPos bp : BlockPos.betweenClosed(min(at, radius), max(at, radius))) {
            if (level.isLoaded(bp) && what.test(level.getBlockState(bp)) && ++here >= 4) {
                return at; // enough to do where they pointed
            }
        }
        // count matches in 8x8 columns around the player and centre on the busiest one
        BlockPos me = p.blockPosition();
        java.util.Map<Long, Integer> cells = new java.util.HashMap<>(), lowest = new java.util.HashMap<>();
        for (BlockPos bp : BlockPos.betweenClosed(me.offset(-32, -DOWN, -32), me.offset(32, UP, 32))) {
            if (level.isLoaded(bp) && what.test(level.getBlockState(bp))) {
                long cell = ((long) (bp.getX() >> 3) << 32) ^ ((bp.getZ() >> 3) & 0xffffffffL);
                cells.merge(cell, 1, Integer::sum);
                lowest.merge(cell, bp.getY(), Math::min); // the bottom of the trunks (or the crop row)
            }
        }
        long best = 0;
        int bestN = 0;
        for (java.util.Map.Entry<Long, Integer> e : cells.entrySet()) {
            if (e.getValue() > bestN) {
                bestN = e.getValue();
                best = e.getKey();
            }
        }
        if (bestN < 4) {
            return at;
        }
        int x = ((int) (best >> 32) << 3) + 4, z = ((int) best << 3) + 4;
        return new BlockPos(x, lowest.getOrDefault(best, me.getY()), z);
    }

    /** Show the outline of an area to the player for some ticks (replacing the same id). */
    static void show(ServerPlayer p, String id, BlockPos anchor, int radius, int ticks) {
        com.mcaaiexpansion.Platform.sendToPlayer(p, new PreviewPayload(id, p.level().dimension().location().toString(), ticks,
                min(anchor, radius).asLong(), max(anchor, radius).asLong(), new long[0], new int[0]));
    }

    static void hide(ServerPlayer p, String id) {
        com.mcaaiexpansion.Platform.sendToPlayer(p, PreviewPayload.clear(id));
    }

    /** Move an area like a build preview: here = where the player points; the rest relative to how they face, or by compass. */
    static BlockPos moved(ServerPlayer p, BlockPos anchor, boolean here, int up, int forward, int right, int north, int east, int south, int west) {
        BlockPos a = anchor;
        if (here) {
            BlockPos t = com.mcaaiexpansion.build.Builds.lookedGround(p);
            a = t != null ? t : p.blockPosition();
        }
        Direction f = p.getDirection();
        Direction r = f.getClockWise();
        int dx = f.getStepX() * forward + r.getStepX() * right + east - west;
        int dz = f.getStepZ() * forward + r.getStepZ() * right + south - north;
        return a.offset(dx, up, dz);
    }

    /** The chest the player looks at, else the nearest container within 10 blocks of them, or null. */
    static BlockPos findChest(ServerPlayer p) {
        ServerLevel level = p.serverLevel();
        var hit = p.pick(16.0, 1.0F, false);
        if (hit instanceof net.minecraft.world.phys.BlockHitResult bh && com.mcaaiexpansion.build.Builds.container(level, bh.getBlockPos()) != null) {
            return bh.getBlockPos().immutable();
        }
        BlockPos best = null;
        double bd = 200;
        for (BlockPos bp : BlockPos.betweenClosed(p.blockPosition().offset(-10, -4, -10), p.blockPosition().offset(10, 4, 10))) {
            if (level.getBlockEntity(bp) instanceof net.minecraft.world.Container) {
                double d = bp.distSqr(p.blockPosition());
                if (d < bd) {
                    bd = d;
                    best = bp.immutable();
                }
            }
        }
        return best;
    }

    // ---- chores only inside the area ----

    private static final ThreadLocal<VillagerEntityMCA> CHORE = new ThreadLocal<>();

    /** A chore task of this villager is running (mixin around MCA's chore tasks). */
    public static void enter(VillagerEntityMCA v) {
        CHORE.set(v);
    }

    public static void leave() {
        CHORE.remove();
    }

    /** The villager whose chore task is running on this thread, or null. */
    public static VillagerEntityMCA current() {
        return CHORE.get();
    }

    /** Is a chore task of this villager running right now (this thread)? */
    public static boolean choreRunning(VillagerEntityMCA v) {
        return CHORE.get() == v;
    }

    /**
     * MCA's chore looks for blocks around the villager: under contract, look inside the work area instead (all of it,
     * wherever the villager stands in it). Returns null to let MCA search as usual.
     */
    /** search() inside the work area if this is such a chore, else MCA's own search around the villager. */
    public static List<BlockPos> searchOrNearby(BlockPos origin, Level level, Predicate<BlockState> what, int rx, int ry) {
        try {
            List<BlockPos> inArea = search(origin, level, what);
            if (inArea != null) {
                return inArea;
            }
        } catch (Throwable ignored) {
            // MCA's own search
        }
        return net.conczin.mca.entity.ai.TaskUtils.getNearbyBlocks(origin, level, what, rx, ry);
    }

    /** Where this villager's chore searches from: its work area under contract, its unpaid chore spot, else null. */
    public static BlockPos centre(VillagerEntityMCA v) {
        Contracts.Contract k = Contracts.working(v);
        if (k != null) {
            return BlockPos.of(k.anchor);
        }
        return Rest.choreSpot(v);
    }

    public static List<BlockPos> search(BlockPos origin, Level level, Predicate<BlockState> what) {
        VillagerEntityMCA v = CHORE.get();
        if (v == null || v.level() != level || origin.distManhattan(v.blockPosition()) > 3) {
            return null; // not this villager's chore search (never apply a stale marker elsewhere)
        }
        Contracts.Contract k = Contracts.working(v);
        BlockPos a;
        int r;
        if (k != null) {
            a = BlockPos.of(k.anchor);
            r = k.radius;
        } else {
            // an unpaid chore: around where it was given (MCA alone only looks 15 blocks round wherever the villager wandered to,
            // so it would stand about with nothing found, drawing and putting away its axe)
            a = Rest.choreSpot(v);
            r = UNPAID_RADIUS;
            if (a == null) {
                return null;
            }
        }
        List<BlockPos> out = new ArrayList<>();
        for (BlockPos bp : BlockPos.betweenClosed(min(a, r), max(a, r))) {
            if (level.isLoaded(bp) && what.test(level.getBlockState(bp))) {
                out.add(bp.immutable());
            }
        }
        nothingLeft(v, k, out.isEmpty());
        return out;
    }

    private static final int UNPAID_RADIUS = 20;
    private static final long GIVE_UP_TICKS = 800; // 40 s of finding nothing
    private static final java.util.Map<java.util.UUID, Long> EMPTY = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Map<java.util.UUID, Long> TOLD = new java.util.concurrent.ConcurrentHashMap<>();

    /** Nothing left to do in the area for a while: an unpaid chore ends (said so), a hirer is told to move the area. */
    private static void nothingLeft(VillagerEntityMCA v, Contracts.Contract k, boolean empty) {
        if (!empty) {
            EMPTY.remove(v.getUUID());
            return;
        }
        long since = EMPTY.computeIfAbsent(v.getUUID(), x -> v.level().getGameTime());
        if (v.level().getGameTime() - since < GIVE_UP_TICKS) {
            return;
        }
        EMPTY.remove(v.getUUID());
        if (k == null) {
            net.minecraft.world.entity.player.Player assigner = v.getVillagerBrain().getJobAssigner().orElse(null);
            v.getVillagerBrain().abandonJob();
            Rest.forgetChore(v);
            Speech.say(v, net.minecraft.network.chat.Component.translatable("mca_ai_expansion.chore.nothing_left"));
            com.mcaaiexpansion.McaAiExpansion.LOG.info("[work] {} found nothing more to do around the chore spot and stopped{}", v.getName().getString(),
                    assigner == null ? "" : " (for " + assigner.getScoreboardName() + ")");
            return;
        }
        long now = v.level().getGameTime();
        Long told = TOLD.get(v.getUUID());
        if (told != null && now - told < 2400) {
            return;
        }
        TOLD.put(v.getUUID(), now);
        net.minecraft.server.level.ServerPlayer hirer = v.getServer() == null ? null : v.getServer().getPlayerList().getPlayer(java.util.UUID.fromString(k.player));
        if (hirer != null) {
            hirer.sendSystemMessage(net.minecraft.network.chat.Component.translatable("mca_ai_expansion.work.nothing_left", v.getName())
                    .withStyle(net.minecraft.ChatFormatting.GOLD));
        }
    }

    private WorkArea() {
    }
}
