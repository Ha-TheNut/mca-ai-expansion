package com.mcaaiexpansion;

import com.mcaaiexpansion.ai.Rules;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Mod(McaAiExpansion.MOD_ID)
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

    public McaAiExpansion(IEventBus modBus, ModContainer container) {
        container.registerConfig(ModConfig.Type.COMMON, Config.SPEC);
        container.registerConfig(ModConfig.Type.CLIENT, ClientConfig.SPEC);
        modBus.addListener((net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent e) -> {
            // the mod's own version: a client with a different build of the mod is turned away at login (NeoForge names the mod),
            // so client and server always run the same villager code
            var r = e.registrar(container.getModInfo().getVersion().toString());
            r.playToClient(com.mcaaiexpansion.net.PreviewPayload.TYPE, com.mcaaiexpansion.net.PreviewPayload.CODEC,
                    (payload, ctx) -> ctx.enqueueWork(() -> com.mcaaiexpansion.client.ClientPreview.accept(payload)));
            r.playToClient(com.mcaaiexpansion.net.TalkPayloads.History.TYPE, com.mcaaiexpansion.net.TalkPayloads.History.CODEC,
                    (payload, ctx) -> ctx.enqueueWork(() -> com.mcaaiexpansion.client.ClientTalk.accept(payload)));
            r.playToClient(com.mcaaiexpansion.net.TalkPayloads.Activity.TYPE, com.mcaaiexpansion.net.TalkPayloads.Activity.CODEC,
                    (payload, ctx) -> ctx.enqueueWork(() -> com.mcaaiexpansion.ai.Activities.set(payload.villager(), payload.text())));
            r.playToServer(com.mcaaiexpansion.net.TalkPayloads.Open.TYPE, com.mcaaiexpansion.net.TalkPayloads.Open.CODEC,
                    (payload, ctx) -> ctx.enqueueWork(() -> {
                        if (ctx.player() instanceof net.minecraft.server.level.ServerPlayer sp) {
                            com.mcaaiexpansion.ai.MenuTalk.open(sp, payload.villager());
                        }
                    }));
            r.playToServer(com.mcaaiexpansion.net.TalkPayloads.Say.TYPE, com.mcaaiexpansion.net.TalkPayloads.Say.CODEC,
                    (payload, ctx) -> ctx.enqueueWork(() -> {
                        if (ctx.player() instanceof net.minecraft.server.level.ServerPlayer sp) {
                            com.mcaaiexpansion.ai.MenuTalk.say(sp, payload.villager(), payload.text());
                        }
                    }));
            r.playToServer(com.mcaaiexpansion.net.TalkPayloads.Close.TYPE, com.mcaaiexpansion.net.TalkPayloads.Close.CODEC,
                    (payload, ctx) -> ctx.enqueueWork(() -> {
                        if (ctx.player() instanceof net.minecraft.server.level.ServerPlayer sp) {
                            com.mcaaiexpansion.ai.MenuTalk.close(sp);
                        }
                    }));
        });
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerLoggedOutEvent e) -> {
            com.mcaaiexpansion.ai.MenuTalk.forgetPlayer(e.getEntity().getUUID());
            com.mcaaiexpansion.ai.Offers.forgetPlayer(e.getEntity().getUUID());
        });
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.RegisterCommandsEvent e) -> com.mcaaiexpansion.ai.Offers.register(e.getDispatcher()));
        if (net.neoforged.fml.loading.FMLEnvironment.dist.isClient()) {
            com.mcaaiexpansion.client.ClientSetup.init(container);
        }
        NeoForge.EVENT_BUS.addListener(McaAiExpansion::onServerStarted);
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.server.ServerStoppingEvent e) -> {
            com.mcaaiexpansion.ai.CraftJobs.flush(e.getServer()); // things still being made go into the makers' inventories
            flushAll(e.getServer());
        });
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.server.ServerStoppedEvent e) -> {
            resetAll();
            if (net.neoforged.fml.loading.FMLEnvironment.dist.isDedicatedServer()) {
                // MCA runs some work (rumour locations, destiny spawn search) on a plain single-thread executor whose thread is not
                // a daemon: once used, it keeps the JVM alive after a dedicated server has stopped and saved, so the process never
                // exits (a restart script waits forever). Shut it down here; a dedicated server is going away anyway.
                try {
                    net.conczin.mca.MCA.executorService.shutdown();
                } catch (Throwable ignored) {
                    // an MCA without it
                }
            }
        });
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.entity.living.LivingDeathEvent e) -> {
            if (e.getEntity() instanceof net.conczin.mca.entity.VillagerEntityMCA v && !v.level().isClientSide()) {
                try {
                    com.mcaaiexpansion.ai.Graves.died(v, e.getSource()); // how it died, kept; its family hears of it
                } catch (Throwable t) {
                    LOG.debug("Could not record a death", t);
                }
                forgetVillager(v.getUUID());
            }
            if (!e.getEntity().level().isClientSide()) {
                try {
                    com.mcaaiexpansion.ai.Rescues.killed(e);
                    com.mcaaiexpansion.ai.Quests.killed(e);
                } catch (Throwable t) {
                    LOG.debug("Rescue check failed", t);
                }
            }
        });
        modBus.addListener((net.neoforged.fml.event.config.ModConfigEvent.Reloading e) -> com.mcaaiexpansion.ai.Brain.reset());
        NeoForge.EVENT_BUS.addListener(McaAiExpansion::onDamage);
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.entity.player.PlayerEvent.StartTracking e) -> {
            if (e.getTarget() instanceof net.conczin.mca.entity.VillagerEntityMCA v && e.getEntity() instanceof net.minecraft.server.level.ServerPlayer p) {
                com.mcaaiexpansion.ai.Plans.tracking(v, p);
                com.mcaaiexpansion.ai.Promises.tracking(v, p);
            }
        });
        NeoForge.EVENT_BUS.addListener(com.mcaaiexpansion.ai.Harvest::onBlockDrops);
        NeoForge.EVENT_BUS.addListener(com.mcaaiexpansion.ai.Harvest::onLivingDrops);
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.tick.ServerTickEvent.Post e) -> {
            try {
                com.mcaaiexpansion.build.Builds.tickPreviews(e.getServer());
                com.mcaaiexpansion.build.Progress.tick(e.getServer());
                com.mcaaiexpansion.ai.Rumours.tick(e.getServer());
                com.mcaaiexpansion.ai.Defence.tick(e.getServer());
                if (e.getServer().getTickCount() % 600 == 0) {
                    flushAll(e.getServer());
                }
            } catch (Throwable t) {
                warnOnce("preview:" + t, "Build preview failed", t);
            }
        });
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
        com.mcaaiexpansion.ai.Crushes.reset();
        com.mcaaiexpansion.ai.Contracts.reset();
        com.mcaaiexpansion.ai.SavedAreas.reset();
        com.mcaaiexpansion.ai.Rumours.reset();
        com.mcaaiexpansion.ai.Deals.reset();
        com.mcaaiexpansion.ai.Jobs.reset();
        com.mcaaiexpansion.ai.Secrets.reset();
        com.mcaaiexpansion.ai.Plans.reset();
        com.mcaaiexpansion.ai.Promises.reset();
        com.mcaaiexpansion.ai.Dates.reset();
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

    private static void forgetVillager(java.util.UUID id) {
        com.mcaaiexpansion.ai.Bonds.forgetVillager(id);
        com.mcaaiexpansion.ai.Crushes.forgetVillager(id);
        com.mcaaiexpansion.ai.Contracts.forgetVillager(id);
        com.mcaaiexpansion.ai.Deals.forgetVillager(id);
        com.mcaaiexpansion.ai.Jobs.forgetVillager(id);
        com.mcaaiexpansion.ai.Secrets.forgetVillager(id);
        com.mcaaiexpansion.ai.Plans.forgetVillager(id);
        com.mcaaiexpansion.ai.Promises.forgetVillager(id);
        com.mcaaiexpansion.ai.Dates.forgetVillager(id);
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

    private static void onServerStarted(ServerStartedEvent e) {
        Rules.load(e.getServer());
        com.mcaaiexpansion.ai.Gifts.load(e.getServer());
        com.mcaaiexpansion.build.Builds.load(e.getServer());
        com.mcaaiexpansion.ai.Patrols.load(e.getServer());
        com.mcaaiexpansion.ai.Bonds.load(e.getServer());
        com.mcaaiexpansion.ai.Crushes.load(e.getServer());
        com.mcaaiexpansion.ai.Contracts.load(e.getServer());
        com.mcaaiexpansion.ai.SavedAreas.load(e.getServer());
        com.mcaaiexpansion.ai.Rumours.load(e.getServer());
        com.mcaaiexpansion.ai.Deals.load(e.getServer());
        com.mcaaiexpansion.ai.Jobs.load(e.getServer());
        com.mcaaiexpansion.ai.Secrets.load(e.getServer());
        com.mcaaiexpansion.ai.Plans.load(e.getServer());
        com.mcaaiexpansion.ai.Promises.load(e.getServer());
        com.mcaaiexpansion.ai.Dates.load(e.getServer());
        com.mcaaiexpansion.ai.Loyalty.load(e.getServer());
        com.mcaaiexpansion.ai.Quests.load(e.getServer());
        com.mcaaiexpansion.ai.Quirks.load(e.getServer());
        com.mcaaiexpansion.ai.Diary.load(e.getServer());
        com.mcaaiexpansion.ai.Prompts.load(e.getServer());
        com.mcaaiexpansion.ai.Leftovers.load(e.getServer());
        forgetTheDead(e.getServer());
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

    private static void onDamage(LivingDamageEvent.Post e) {
        if (e.getEntity().level().isClientSide()) {
            return;
        }
        try {
            Rules.onHurt(e.getEntity(), e.getSource().getEntity());
            if (e.getEntity() instanceof net.conczin.mca.entity.VillagerEntityMCA v) {
                com.mcaaiexpansion.ai.Rest.onHurt(v, e.getSource().getEntity());
                com.mcaaiexpansion.ai.Rescues.hurt(v, e.getSource().getEntity());
                com.mcaaiexpansion.ai.Dates.onHurt(v, e.getSource().getEntity());
            }
        } catch (Throwable t) {
            LOG.debug("Standing order damage hook failed", t);
        }
    }
}
