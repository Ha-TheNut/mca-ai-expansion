package com.mcaaiexpansion;

import com.mcaaiexpansion.ai.Rules;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Shared by both loaders: constants, logging, and what happens on server and entity events. */
public final class McaAiExpansion {
    public static final String MOD_ID = "mca_ai_expansion";
    public static final Logger LOG = LoggerFactory.getLogger("MCA AI Expansion");
    private static final java.util.Set<String> WARNED = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** Log a problem once (with its stack trace), not every tick. */
    public static void warnOnce(String key, String msg, Throwable t) {
        if (WARNED.size() < 200 && WARNED.add(key)) {
            LOG.warn(msg, t);
        }
    }

    // ---- called by the loader's entry point (NeoForge: neoforge/NeoForgeMod, Fabric: fabric/FabricMod) ----

    public static void playerLoggedOut(net.minecraft.world.entity.player.Player p) {
        com.mcaaiexpansion.ai.MenuTalk.forgetPlayer(p.getUUID());
        com.mcaaiexpansion.ai.Offers.forgetPlayer(p.getUUID());
        com.mcaaiexpansion.ai.Player2.forgetPlayer(p.getUUID());
        if (p instanceof net.minecraft.server.level.ServerPlayer sp) {
            com.mcaaiexpansion.ai.DialogueBridge.forget(sp);
            com.mcaaiexpansion.ai.Lead.playerLeft(sp);
        }
    }

    public static void serverStopping(net.minecraft.server.MinecraftServer server) {
        com.mcaaiexpansion.ai.CraftJobs.flush(server); // things still being made go into the makers' inventories
        flushAll(server);
    }

    public static void serverStopped(net.minecraft.server.MinecraftServer server) {
        resetAll();
        if (Platform.isDedicatedServer()) {
            // MCA runs some work (rumour locations, destiny spawn search) on a plain single-thread executor whose thread is not
            // a daemon: once used, it keeps the JVM alive after a dedicated server has stopped and saved, so the process never
            // exits (a restart script waits forever). Shut it down here; a dedicated server is going away anyway.
            McaCompat.shutdownMcaExecutor();
        }
    }

    public static void livingDied(net.minecraft.world.entity.LivingEntity dead, net.minecraft.world.damagesource.DamageSource source) {
        if (dead instanceof net.conczin.mca.entity.VillagerEntityMCA v && !v.level().isClientSide()) {
            try {
                com.mcaaiexpansion.ai.Graves.died(v, source); // how it died, kept; its family hears of it
            } catch (Throwable t) {
                LOG.debug("Could not record a death", t);
            }
            forgetVillager(v.getUUID());
        }
        if (!dead.level().isClientSide()) {
            try {
                com.mcaaiexpansion.ai.Rescues.killed(dead, source);
                com.mcaaiexpansion.ai.Quests.killed(dead, source);
            } catch (Throwable t) {
                LOG.debug("Rescue check failed", t);
            }
        }
    }

    public static void startTracking(net.minecraft.world.entity.Entity target, net.minecraft.world.entity.player.Player player) {
        if (target instanceof net.conczin.mca.entity.VillagerEntityMCA v && player instanceof net.minecraft.server.level.ServerPlayer p) {
            com.mcaaiexpansion.ai.Plans.tracking(v, p);
            com.mcaaiexpansion.ai.Promises.tracking(v, p);
        }
    }

    public static void serverTickEnd(net.minecraft.server.MinecraftServer server) {
        try {
            com.mcaaiexpansion.build.Builds.tickPreviews(server);
            com.mcaaiexpansion.build.Progress.tick(server);
            com.mcaaiexpansion.ai.Rumours.tick(server);
            com.mcaaiexpansion.ai.Defence.tick(server);
            com.mcaaiexpansion.ai.Visitors.tick(server);
            com.mcaaiexpansion.ai.Player2.tick(server);
            if (server.getTickCount() % 600 == 0) {
                flushAll(server);
            }
        } catch (Throwable t) {
            warnOnce("preview:" + t, "Build preview failed", t);
        }
    }

    public static void configReloaded() {
        com.mcaaiexpansion.ai.Brain.reset();
    }

    /** Write everything that changed (every 30 s and when the server stops). */
    public static void flushAll(net.minecraft.server.MinecraftServer server) {
        Rules.flush(server);
        com.mcaaiexpansion.ai.Gifts.flush(server);
        com.mcaaiexpansion.ai.Patrols.flush(server);
        com.mcaaiexpansion.build.Builds.flush(server);
        com.mcaaiexpansion.ai.Bonds.flush(server);
        com.mcaaiexpansion.ai.Crushes.flush(server);
        com.mcaaiexpansion.ai.Contracts.flush(server);
        com.mcaaiexpansion.ai.SavedAreas.flush(server);
        com.mcaaiexpansion.ai.Rumours.flush(server);
        com.mcaaiexpansion.ai.Deals.flush(server);
        com.mcaaiexpansion.ai.Jobs.flush(server);
        com.mcaaiexpansion.ai.Secrets.flush(server);
        com.mcaaiexpansion.ai.Plans.flush(server);
        com.mcaaiexpansion.ai.Promises.flush(server);
        com.mcaaiexpansion.ai.Dates.flush(server);
        com.mcaaiexpansion.ai.Loyalty.flush(server);
        com.mcaaiexpansion.ai.Quests.flush(server);
        com.mcaaiexpansion.ai.Quirks.flush(server);
        com.mcaaiexpansion.ai.Diary.flush(server);
        com.mcaaiexpansion.ai.Graves.flush(server);
        com.mcaaiexpansion.ai.Leftovers.flush(server);
    }

    private static void resetAll() {
        Persist.drain();
        Rules.reset();
        com.mcaaiexpansion.ai.Policy.reset();
        com.mcaaiexpansion.ai.MenuTalk.reset();
        com.mcaaiexpansion.ai.Feelings.reset();
        com.mcaaiexpansion.ai.Bonds.reset();
        com.mcaaiexpansion.ai.Offers.reset();
        com.mcaaiexpansion.ai.Player2.reset();
        com.mcaaiexpansion.ai.Crushes.reset();
        com.mcaaiexpansion.ai.Contracts.reset();
        com.mcaaiexpansion.ai.SavedAreas.reset();
        com.mcaaiexpansion.ai.Rumours.reset();
        com.mcaaiexpansion.ai.Deals.reset();
        com.mcaaiexpansion.ai.Jobs.reset();
        com.mcaaiexpansion.ai.Visitors.reset();
        com.mcaaiexpansion.ai.Secrets.reset();
        com.mcaaiexpansion.ai.Plans.reset();
        com.mcaaiexpansion.ai.Promises.reset();
        com.mcaaiexpansion.ai.Dates.reset();
        com.mcaaiexpansion.ai.Lead.reset();
        com.mcaaiexpansion.ai.Trees.reset();
        com.mcaaiexpansion.ai.Loyalty.reset();
        com.mcaaiexpansion.ai.Quests.reset();
        com.mcaaiexpansion.ai.Quirks.reset();
        com.mcaaiexpansion.ai.Diary.reset();
        com.mcaaiexpansion.ai.Prompts.reset();
        com.mcaaiexpansion.ai.VillageStorage.reset();
        com.mcaaiexpansion.ai.Graves.reset();
        com.mcaaiexpansion.ai.Rescues.reset();
        com.mcaaiexpansion.ai.Ages.reset();
        com.mcaaiexpansion.ai.Follows.reset();
        com.mcaaiexpansion.ai.March.reset();
        com.mcaaiexpansion.ai.Mounts.reset();
        com.mcaaiexpansion.ai.CraftJobs.reset();
        com.mcaaiexpansion.ai.Mirror.reset();
        com.mcaaiexpansion.ai.ActionEffects.reset();
        com.mcaaiexpansion.ai.Meals.reset();
        com.mcaaiexpansion.ai.Sickness.reset();
        com.mcaaiexpansion.ai.Infirmary.reset();
        com.mcaaiexpansion.ai.Leftovers.reset();
        com.mcaaiexpansion.ai.Roam.reset();
        com.mcaaiexpansion.ai.Gifts.reset();
        com.mcaaiexpansion.ai.Patrols.reset();
        com.mcaaiexpansion.build.Builds.reset();
        ChatMemoryStore.reset();
        com.mcaaiexpansion.ai.Brain.reset();
        com.mcaaiexpansion.ai.Attention.reset();
        com.mcaaiexpansion.ai.ChatRouting.reset();
        com.mcaaiexpansion.ai.Combat.reset();
        com.mcaaiexpansion.ai.Defence.reset();
        com.mcaaiexpansion.ai.Duties.reset();
        com.mcaaiexpansion.ai.GroupBrain.reset();
        com.mcaaiexpansion.ai.Rest.reset();
        com.mcaaiexpansion.ai.Seats.reset();
        com.mcaaiexpansion.ai.Travel.reset();
        com.mcaaiexpansion.ai.Rescue.reset();
        com.mcaaiexpansion.ai.SafeSpot.reset();
        com.mcaaiexpansion.ai.Beds.reset();
        com.mcaaiexpansion.ai.Service.reset();
        com.mcaaiexpansion.ai.Payments.reset();
    }

    public static void forgetVillager(java.util.UUID id) {
        com.mcaaiexpansion.ai.Bonds.forgetVillager(id);
        com.mcaaiexpansion.ai.Crushes.forgetVillager(id);
        com.mcaaiexpansion.ai.Contracts.forgetVillager(id);
        com.mcaaiexpansion.ai.Deals.forgetVillager(id);
        com.mcaaiexpansion.ai.Jobs.forgetVillager(id);
        com.mcaaiexpansion.ai.Secrets.forgetVillager(id);
        com.mcaaiexpansion.ai.Plans.forgetVillager(id);
        com.mcaaiexpansion.ai.Promises.forgetVillager(id);
        com.mcaaiexpansion.ai.Dates.forgetVillager(id);
        com.mcaaiexpansion.ai.Lead.forgetVillager(id);
        com.mcaaiexpansion.ai.Trees.forgetVillager(id);
        com.mcaaiexpansion.ai.Loyalty.forgetVillager(id);
        com.mcaaiexpansion.ai.Quests.forgetVillager(id);
        com.mcaaiexpansion.ai.Quirks.forgetVillager(id);
        com.mcaaiexpansion.ai.Diary.forgetVillager(id);
        com.mcaaiexpansion.ai.Rescues.forgetVillager(id);
        com.mcaaiexpansion.ai.Ages.forgetVillager(id);
        com.mcaaiexpansion.ai.Follows.forgetVillager(id);
        com.mcaaiexpansion.ai.March.forgetVillager(id);
        com.mcaaiexpansion.ai.Mounts.forgetVillager(id);
        com.mcaaiexpansion.ai.CraftJobs.forgetVillager(id);
        com.mcaaiexpansion.ai.Mirror.forgetVillager(id);
        com.mcaaiexpansion.ai.ActionEffects.forgetVillager(id);
        com.mcaaiexpansion.ai.Meals.forgetVillager(id);
        com.mcaaiexpansion.ai.Sickness.forgetVillager(id);
        com.mcaaiexpansion.ai.Infirmary.forgetVillager(id);
        com.mcaaiexpansion.ai.Leftovers.forgetVillager(id);
        com.mcaaiexpansion.ai.Roam.forgetVillager(id);
        Rules.forgetVillager(id);
        com.mcaaiexpansion.ai.Gifts.forgetVillager(id);
        com.mcaaiexpansion.ai.Patrols.forgetVillager(id);
        com.mcaaiexpansion.build.Builds.forgetVillager(id);
        com.mcaaiexpansion.ai.Attention.forgetVillager(id);
        com.mcaaiexpansion.ai.Combat.forgetVillager(id);
        com.mcaaiexpansion.ai.Defence.forgetVillager(id);
        com.mcaaiexpansion.ai.Rescue.forgetVillager(id);
        com.mcaaiexpansion.ai.Duties.forgetVillager(id);
        com.mcaaiexpansion.ai.Rest.forgetVillager(id);
        com.mcaaiexpansion.ai.Seats.forgetVillager(id);
        com.mcaaiexpansion.ai.Travel.forgetVillager(id);
        com.mcaaiexpansion.ai.Beds.forgetVillager(id);
        com.mcaaiexpansion.ai.Service.forgetVillager(id);
        com.mcaaiexpansion.ai.Payments.forgetVillager(id);
    }

    public static void serverStarted(net.minecraft.server.MinecraftServer server) {
        ChatMemoryStore.load(server); // first: the others may already write a line into it
        Rules.load(server);
        com.mcaaiexpansion.ai.Gifts.load(server);
        com.mcaaiexpansion.build.Builds.load(server);
        com.mcaaiexpansion.ai.Patrols.load(server);
        com.mcaaiexpansion.ai.Bonds.load(server);
        com.mcaaiexpansion.ai.Crushes.load(server);
        com.mcaaiexpansion.ai.Contracts.load(server);
        com.mcaaiexpansion.ai.SavedAreas.load(server);
        com.mcaaiexpansion.ai.Rumours.load(server);
        com.mcaaiexpansion.ai.Deals.load(server);
        com.mcaaiexpansion.ai.Jobs.load(server);
        com.mcaaiexpansion.ai.Secrets.load(server);
        com.mcaaiexpansion.ai.Plans.load(server);
        com.mcaaiexpansion.ai.Promises.load(server);
        com.mcaaiexpansion.ai.Dates.load(server);
        com.mcaaiexpansion.ai.Loyalty.load(server);
        com.mcaaiexpansion.ai.Quests.load(server);
        com.mcaaiexpansion.ai.Quirks.load(server);
        com.mcaaiexpansion.ai.Diary.load(server);
        com.mcaaiexpansion.ai.Prompts.load(server);
        com.mcaaiexpansion.ai.Leftovers.load(server);
        forgetTheDead(server);
        SelfTest.run();
    }

    /**
     * Villagers that died while our data wasn't saved yet (crash, killed server) are still listed as builders, patrol
     * guards and so on: MCA's family tree knows who is deceased, so clear them out at start.
     */
    private static void forgetTheDead(net.minecraft.server.MinecraftServer server) {
        try {
            net.conczin.mca.server.world.data.FamilyTree tree = net.conczin.mca.server.world.data.FamilyTree.get(server.overworld());
            java.util.Set<java.util.UUID> ids = new java.util.HashSet<>();
            ids.addAll(Rules.ids());
            ids.addAll(com.mcaaiexpansion.ai.Gifts.ids());
            ids.addAll(com.mcaaiexpansion.ai.Patrols.ids());
            ids.addAll(com.mcaaiexpansion.build.Builds.ids());
            ids.addAll(com.mcaaiexpansion.ai.Bonds.ids());
            ids.addAll(com.mcaaiexpansion.ai.Crushes.ids());
            ids.addAll(com.mcaaiexpansion.ai.Contracts.ids());
            ids.addAll(com.mcaaiexpansion.ai.Jobs.ids());
            ids.addAll(com.mcaaiexpansion.ai.Secrets.ids());
            ids.addAll(com.mcaaiexpansion.ai.Plans.ids());
            ids.addAll(com.mcaaiexpansion.ai.Promises.ids());
            ids.addAll(com.mcaaiexpansion.ai.Dates.ids());
            ids.addAll(com.mcaaiexpansion.ai.Loyalty.ids());
            ids.addAll(com.mcaaiexpansion.ai.Quests.ids());
            ids.addAll(com.mcaaiexpansion.ai.Quirks.ids());
            ids.addAll(com.mcaaiexpansion.ai.Diary.ids());
            ids.addAll(com.mcaaiexpansion.ai.Leftovers.ids());
            int n = 0;
            for (java.util.UUID id : ids) {
                if (tree.getOrEmpty(id).map(net.conczin.mca.server.world.data.FamilyTreeNode::isDeceased).orElse(false)) {
                    forgetVillager(id);
                    n++;
                }
            }
            if (n > 0) {
                LOG.info("Forgot {} villagers that have died", n);
            }
        } catch (Throwable t) {
            warnOnce("dead", "could not check MCA's family tree for dead villagers", t);
        }
    }

    /** After an entity took damage. */
    public static void livingDamaged(net.minecraft.world.entity.LivingEntity hurt, net.minecraft.world.damagesource.DamageSource source) {
        if (hurt.level().isClientSide()) {
            return;
        }
        try {
            Rules.onHurt(hurt, source.getEntity());
            if (hurt instanceof net.minecraft.world.entity.player.Player victim) {
                com.mcaaiexpansion.ai.Defence.playerHit(victim, source.getEntity());
            }
            if (hurt instanceof net.conczin.mca.entity.VillagerEntityMCA v) {
                com.mcaaiexpansion.ai.Defence.villagerHit(v, source.getEntity());
                com.mcaaiexpansion.ai.Rest.onHurt(v, source.getEntity());
                com.mcaaiexpansion.ai.Rescues.hurt(v, source.getEntity());
                com.mcaaiexpansion.ai.Dates.onHurt(v, source.getEntity());
            }
        } catch (Throwable t) {
            LOG.debug("Standing order damage hook failed", t);
        }
    }
}
