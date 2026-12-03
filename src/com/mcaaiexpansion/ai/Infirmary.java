package com.mcaaiexpansion.ai;

import com.mcaaiexpansion.Config;
import com.mcaaiexpansion.McaAiExpansion;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.server.world.data.Building;
import net.conczin.mca.server.world.data.Village;
import net.conczin.mca.server.world.data.VillageManager;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.pathfinder.Path;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A villager that is turning into a zombie, or is hurt and has no food, goes to the infirmary of its village and stays
 * there until it is well (MCA's infirmary only makes infection less likely: nobody ever goes there). Resting there
 * slowly heals wounds; the infection still needs a golden apple. Only to a spot inside the room that is safe to stand
 * on and can be left again, on foot. At night a villager with a bed sleeps in it as usual. Work for a player,
 * fights and the like come first (Errands), but a builder stops building meanwhile. Server thread only.
 */
public final class Infirmary {
    private static final class Stay {
        final ResourceKey<Level> dimension;
        final BlockPos spot;
        final boolean sick;
        boolean arrived;
        long walking; // ticks spent on the way
        long healed;

        Stay(ResourceKey<Level> dimension, BlockPos spot, boolean sick, long now) {
            this.dimension = dimension;
            this.spot = spot;
            this.sick = sick;
            this.healed = now;
        }
    }

    private static final Map<UUID, Stay> STAYS = new ConcurrentHashMap<>();
    private static final Map<UUID, Long> RETRY = new ConcurrentHashMap<>();
    private static final int EVERY = 20, MAX_DIST = 160, MAX_ROOM = 8000, TRIES = 3;
    private static final long GIVE_UP = 3600, AGAIN = 6000;
    private static final double WELL = 0.9;
    private static long lastSearch = -1; // at most one villager looks for a way there per tick

    private static boolean sick(VillagerEntityMCA v) {
        return Relations.infection(v) >= 0;
    }

    private static boolean hurt(VillagerEntityMCA v) {
        return v.getHealth() <= v.getMaxHealth() * Config.get(Config.LIFE_INFIRMARY_HEALTH::get, 0.5) && Meals.spareSlot(v, "") < 0;
    }

    /** On its way to the infirmary or resting there. */
    public static boolean resting(VillagerEntityMCA v) {
        return STAYS.containsKey(v.getUUID());
    }

    /** Every 20 ticks per villager. */
    public static void tick(VillagerEntityMCA v) {
        Stay s = STAYS.get(v.getUUID());
        if (!Config.get(Config.LIFE_INFIRMARY::get, true) || !(v.level() instanceof ServerLevel level)) {
            if (s != null) {
                STAYS.remove(v.getUUID());
            }
            return;
        }
        if (s == null && !sick(v) && !hurt(v)) {
            return;
        }
        long now = level.getGameTime();
        boolean inBed = v.isSleeping() || Rest.night(level) && v.getResidency().getHome().filter(h -> h.dimension().equals(level.dimension())).isPresent();
        if (s != null) {
            if (inBed || !s.dimension.equals(level.dimension()) || well(v, s)) {
                STAYS.remove(v.getUUID());
                Travel.forget(v);
                return;
            }
            stay(v, level, s, now);
            return;
        }
        if (inBed || now < RETRY.getOrDefault(v.getUUID(), 0L) || lastSearch == now || !Errands.free(v)
                || Sickness.treating(v) || Seats.sitting(v)) {
            return;
        }
        lastSearch = now;
        BlockPos spot = find(v, level);
        if (spot == null) {
            RETRY.put(v.getUUID(), now + AGAIN + v.getRandom().nextInt((int) AGAIN / 2)); // none, or no way there: not again for a while
            return;
        }
        RETRY.remove(v.getUUID());
        boolean sick = sick(v);
        STAYS.put(v.getUUID(), new Stay(level.dimension(), spot, sick, now));
        McaAiExpansion.LOG.info("[sick] {} goes to the infirmary at {} ({})", v.getName().getString(), spot.toShortString(),
                sick ? "infected" : (int) v.getHealth() + " health and no food");
        Speech.say(v, Component.translatable(sick ? "mca_ai_expansion.infirmary.sick" : "mca_ai_expansion.infirmary.hurt"));
    }

    /** Cured; or its wounds have healed, or it has food again (then it can look after itself). */
    private static boolean well(VillagerEntityMCA v, Stay s) {
        if (sick(v)) {
            return false;
        }
        if (s.sick && !hurt(v) || v.getHealth() >= v.getMaxHealth() * WELL) {
            return true;
        }
        if (Meals.spareSlot(v, "") >= 0) {
            Meals.start(v, "");
            return true;
        }
        return false;
    }

    private static void stay(VillagerEntityMCA v, ServerLevel level, Stay s, long now) {
        double dist = Math.sqrt(v.blockPosition().distSqr(s.spot));
        if (s.arrived && dist <= 8 && Math.abs(v.getBlockY() - s.spot.getY()) <= 3) {
            int every = Config.get(Config.LIFE_INFIRMARY_HEAL::get, 10) * 20;
            if (every > 0 && now - s.healed >= every) {
                s.healed = now;
                if (v.getHealth() < v.getMaxHealth()) {
                    v.heal(1.0F);
                }
            }
            return; // it can move about the room
        }
        s.healed = now; // only time spent there heals
        if (!Errands.free(v) || Seats.sitting(v)) {
            return;
        }
        if (s.arrived) {
            s.arrived = false; // something took it out: back again
            s.walking = 0;
        }
        s.walking += EVERY;
        if (Travel.walk(v, s.spot, 0.5F, 2)) {
            s.arrived = true;
        } else if (s.walking > GIVE_UP) {
            STAYS.remove(v.getUUID());
            Travel.forget(v);
            RETRY.put(v.getUUID(), now + 2 * AGAIN);
            McaAiExpansion.LOG.info("[sick] {} could not get to the infirmary at {} from {}", v.getName().getString(), s.spot.toShortString(),
                    v.blockPosition().toShortString());
        }
    }

    /** A safe place to stand in the nearest infirmary of its own village that it can walk to and leave again, or null. */
    private static BlockPos find(VillagerEntityMCA v, ServerLevel level) {
        Optional<Village> home = Relations.home(v);
        // the village has to be in this world: its coordinates mean nothing in another one
        if (home.isEmpty() || VillageManager.get(level).getOrEmpty(home.get().getId()).filter(x -> x == home.get()).isEmpty()) {
            return null;
        }
        List<Building> rooms = new ArrayList<>();
        for (Building b : home.get().getBuildings().values()) {
            if (b.getType().equalsIgnoreCase("infirmary") && b.getCenter().closerThan(v.blockPosition(), MAX_DIST)
                    && level.hasChunksAt(b.getPos0(), b.getPos1())) {
                rooms.add(b);
            }
        }
        rooms.sort(Comparator.comparingDouble(b -> b.getCenter().distSqr(v.blockPosition())));
        int tries = TRIES;
        for (Building b : rooms) {
            List<BlockPos> spots = spots(level, b);
            Collections.shuffle(spots, new Random(v.getRandom().nextLong()));
            for (BlockPos p : spots) {
                if (taken(level, p)) {
                    continue;
                }
                if (tries-- <= 0) {
                    return null;
                }
                double dist = Math.sqrt(v.blockPosition().distSqr(p));
                if (Pocket.closed(level, p)) {
                    break; // the whole room is shut: the next one
                }
                Travel.widen(v, dist);
                Path path = v.getNavigation().createPath(p, 1);
                // further off than one search reaches, it is walked in stretches: then the room itself has to be open
                if (path != null && path.canReach() || dist > 48 && Pocket.open(level, p)) {
                    return p;
                }
            }
        }
        return null;
    }

    private static List<BlockPos> spots(ServerLevel level, Building b) {
        BlockPos a = b.getPos0(), z = b.getPos1();
        BlockPos lo = new BlockPos(Math.min(a.getX(), z.getX()), Math.min(a.getY(), z.getY()), Math.min(a.getZ(), z.getZ()));
        BlockPos hi = new BlockPos(Math.max(a.getX(), z.getX()), Math.max(a.getY(), z.getY()), Math.max(a.getZ(), z.getZ()));
        List<BlockPos> out = new ArrayList<>();
        long volume = (long) (hi.getX() - lo.getX() + 1) * (hi.getY() - lo.getY() + 1) * (hi.getZ() - lo.getZ() + 1);
        if (volume > MAX_ROOM) {
            return out; // not a room
        }
        for (BlockPos p : BlockPos.betweenClosed(lo, hi)) {
            if (b.containsPos(p) && !level.canSeeSky(p) && Roam.standable(level, p) && SafeSpot.firm(level, p)) {
                out.add(p.immutable());
            }
        }
        return out;
    }

    private static boolean taken(ServerLevel level, BlockPos p) {
        for (Stay s : STAYS.values()) {
            if (s.dimension.equals(level.dimension()) && s.spot.distSqr(p) < 2) {
                return true;
            }
        }
        return false;
    }

    /** For the prompt: why it is there (or on its way), or "". */
    static String describe(VillagerEntityMCA v) {
        Stay s = STAYS.get(v.getUUID());
        if (s == null) {
            return "";
        }
        return (s.arrived ? "You are resting in the village infirmary" : "You are on your way to the village infirmary to rest")
                + (sick(v) ? " because you are ill. Rest alone does not cure you." : " because you are hurt and have no food. Resting there slowly heals you.");
    }

    public static void forgetVillager(UUID id) {
        STAYS.remove(id);
        RETRY.remove(id);
    }

    public static void reset() {
        STAYS.clear();
        RETRY.clear();
        lastSearch = -1;
    }

    private Infirmary() {
    }
}
