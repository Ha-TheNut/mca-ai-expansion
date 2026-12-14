package com.mcaaiexpansion.ai;

import com.mcaaiexpansion.Config;
import com.mcaaiexpansion.McaAiExpansion;
import com.mcaaiexpansion.Platform;
import com.mcaaiexpansion.net.Player2Payloads;
import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Logging in to Player2 with a link: /mcaai player2 login. It points MCA's chat AI settings at Player2's online service;
 * the key itself is never written on the server. Player2 wants a login kept only on its owner's own device, so the
 * player's client keeps it (client.Player2Login) and the server holds it in memory, asking for it again after a restart.
 */
public final class Player2 {
    /** This mod's game ID from https://player2.game/profile/developer (public, not a secret). Empty: no logging in yet. */
    static final String GAME_ID = "01a27185-d1a9-7e3d-b65a-06ae9e0500ab";

    private static volatile String key;
    /** Goes up with every new login, logout and world stop: an older login still waiting then gives up. */
    private static final AtomicInteger ATTEMPT = new AtomicInteger();
    /** Players whose client was asked for a saved login since they joined. */
    private static final Set<UUID> ASKED = ConcurrentHashMap.newKeySet();
    /** Players told since they joined why villagers don't answer. */
    private static final Set<UUID> TOLD = ConcurrentHashMap.newKeySet();

    private static final ExecutorService WORK = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "MCA AI Expansion Player2 login");
        t.setDaemon(true);
        return t;
    });

    private static net.conczin.mca.Config mca() {
        return net.conczin.mca.Config.getInstance();
    }

    /** Is Player2's online service the chat AI in use? */
    private static boolean chosen() {
        return mca().enableVillagerChatAI && Player2Api.online(Brain.pick(Config.BRAIN_ENDPOINT, mca().villagerChatAIEndpoint));
    }

    /** The key of the login, or null. */
    static String key() {
        return key;
    }

    /** Player2 is chosen, but nobody's login is here (a restart, and its owner has not joined yet). */
    public static boolean waiting() {
        return chosen() && Brain.token().isBlank();
    }

    private static boolean may(ServerPlayer p) {
        return p.hasPermissions(2) || p.server.isSingleplayerOwner(p.getGameProfile());
    }

    private static boolean may(CommandSourceStack s) {
        return s.getEntity() instanceof ServerPlayer p ? may(p) : s.hasPermission(2);
    }

    // ---- commands ----

    public static void register(CommandDispatcher<CommandSourceStack> d) {
        d.register(Commands.literal("mcaai").then(Commands.literal("player2").requires(Player2::may)
                .executes(c -> status(c.getSource()))
                .then(Commands.literal("login").executes(c -> login(c.getSource(), false))
                        .then(Commands.literal("replace").executes(c -> login(c.getSource(), true))))
                .then(Commands.literal("logout").executes(c -> logout(c.getSource())))
                .then(Commands.literal("status").executes(c -> status(c.getSource())))));
    }

    private static int login(CommandSourceStack s, boolean replace) {
        if (GAME_ID.isEmpty()) {
            return no(s, "mca_ai_expansion.player2.unavailable");
        }
        if (!Config.get(Config.BRAIN_ENABLED::get, true)) {
            return no(s, "mca_ai_expansion.player2.brain_off");
        }
        if (overridden()) {
            return no(s, "mca_ai_expansion.player2.override");
        }
        String old = mca().villagerChatAIToken;
        if (!replace && old != null && !old.isBlank() && !Player2Api.online(mca().villagerChatAIEndpoint)) {
            s.sendFailure(Component.translatable("mca_ai_expansion.player2.replace", mca().villagerChatAIEndpoint)
                    .append(" ").append(button("mca_ai_expansion.player2.replace.button", "/mcaai player2 login replace")));
            return 0;
        }
        MinecraftServer server = s.getServer();
        UUID who = s.getEntity() instanceof ServerPlayer p ? p.getUUID() : null;
        int attempt = ATTEMPT.incrementAndGet();
        s.sendSuccess(() -> Component.translatable("mca_ai_expansion.player2.starting").withStyle(ChatFormatting.GRAY), false);
        WORK.execute(() -> {
            try {
                // the world runs on the player's own computer: its Player2 app, if it is open, can log in without a link
                String got = server.isDedicatedServer() ? null : Player2Api.fromApp(Player2Api.APP, GAME_ID);
                if (got == null) {
                    got = byLink(server, s, attempt);
                }
                if (got != null) {
                    String fresh = got;
                    server.execute(() -> loggedIn(server, s, who, attempt, fresh));
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                McaAiExpansion.LOG.warn("Player2 login failed: {}", e.toString());
                server.execute(() -> {
                    if (ATTEMPT.get() == attempt) {
                        s.sendFailure(Component.translatable("mca_ai_expansion.player2.failed", String.valueOf(e.getMessage())));
                    }
                });
            }
        });
        return 1;
    }

    /** Show the link and wait for the player to approve it. Null: given up (expired, a newer login, the world closed). */
    private static String byLink(MinecraftServer server, CommandSourceStack s, int attempt) throws Exception {
        Player2Api.Device d = Player2Api.start(Player2Api.WEB, GAME_ID);
        server.execute(() -> s.sendSuccess(() -> Component.translatable("mca_ai_expansion.player2.link", link(d.link()), d.userCode()), false));
        long until = System.currentTimeMillis() + d.expiresIn() * 1000L;
        int trouble = 0;
        while (true) {
            Thread.sleep(d.interval() * 1000L + 250);
            if (ATTEMPT.get() != attempt) {
                return null;
            }
            if (System.currentTimeMillis() > until) {
                server.execute(() -> no(s, "mca_ai_expansion.player2.expired"));
                return null;
            }
            try {
                String got = Player2Api.poll(Player2Api.WEB, GAME_ID, d);
                if (got != null) {
                    return got;
                }
                trouble = 0;
            } catch (Player2Api.Refused e) {
                throw e;
            } catch (java.io.IOException e) {
                if (++trouble >= 5) { // a hiccup or two in the connection is fine
                    throw e;
                }
            }
        }
    }

    private static void loggedIn(MinecraftServer server, CommandSourceStack s, UUID who, int attempt, String fresh) {
        if (ATTEMPT.get() != attempt) {
            return;
        }
        key = fresh;
        mca().enableVillagerChatAI = true;
        mca().villagerChatAIModel = "player2";
        mca().villagerChatAIEndpoint = Player2Api.CHAT;
        mca().villagerChatAIToken = ""; // another service's key must not go to Player2, and Player2's is not kept here
        mca().save();
        TOLD.clear();
        Brain.reset();
        ServerPlayer p = who == null ? null : server.getPlayerList().getPlayer(who);
        if (p != null) {
            ASKED.add(who);
            Platform.sendToPlayer(p, new Player2Payloads.ToClient(Player2Payloads.KEEP, fresh));
        }
        McaAiExpansion.LOG.info("Logged in to Player2 ({})", p == null ? "until the server restarts" : "kept by " + p.getScoreboardName() + "'s client");
        s.sendSuccess(() -> Component.translatable(p == null ? "mca_ai_expansion.player2.done.console"
                : server.isDedicatedServer() ? "mca_ai_expansion.player2.done.server" : "mca_ai_expansion.player2.done").withStyle(ChatFormatting.GREEN), false);
        power(server, s);
    }

    private static int logout(CommandSourceStack s) {
        ATTEMPT.incrementAndGet();
        key = null;
        if (s.getEntity() instanceof ServerPlayer p) {
            Platform.sendToPlayer(p, new Player2Payloads.ToClient(Player2Payloads.FORGET, ""));
        }
        if (!Player2Api.online(mca().villagerChatAIEndpoint)) { // another service is set up: it stays
            s.sendSuccess(() -> Component.translatable("mca_ai_expansion.player2.logout.other"), false);
            return 1;
        }
        mca().enableVillagerChatAI = false;
        mca().save();
        McaAiExpansion.LOG.info("Logged out of Player2");
        s.sendSuccess(() -> Component.translatable("mca_ai_expansion.player2.logout"), false);
        return 1;
    }

    private static int status(CommandSourceStack s) {
        if (chosen() && key != null) {
            s.sendSuccess(() -> Component.translatable("mca_ai_expansion.player2.status.in"), false);
            power(s.getServer(), s);
        } else {
            s.sendSuccess(() -> Component.translatable(waiting() ? "mca_ai_expansion.player2.status.waiting" : "mca_ai_expansion.player2.status.out")
                    .append(" ").append(button("mca_ai_expansion.player2.login.button", "/mcaai player2 login")), false);
        }
        return 1;
    }

    /** Tell them how much AI power the account has left. */
    private static void power(MinecraftServer server, CommandSourceStack s) {
        String k = key;
        WORK.execute(() -> {
            try {
                long left = Player2Api.power(Player2Api.WEB, GAME_ID, k);
                server.execute(() -> s.sendSuccess(() -> Component.translatable("mca_ai_expansion.player2.power", String.valueOf(left)), false));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                McaAiExpansion.LOG.info("Could not read the Player2 balance: {}", e.getMessage());
            }
        });
    }

    /** This mod's own brain.endpoint goes before MCA's setting: a login would change nothing. */
    private static boolean overridden() {
        String own = Config.get(Config.BRAIN_ENDPOINT::get, "");
        return own != null && !own.isBlank() && !Player2Api.online(own);
    }

    private static int no(CommandSourceStack s, String text) {
        s.sendFailure(Component.translatable(text));
        return 0;
    }

    private static Component button(String text, String command) {
        return Component.translatable(text).withStyle(st -> st.withColor(ChatFormatting.AQUA).withUnderlined(true)
                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, command))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal(command))));
    }

    private static Component link(String url) {
        return Component.translatable("mca_ai_expansion.player2.link.button").withStyle(st -> st.withColor(ChatFormatting.AQUA).withUnderlined(true)
                .withClickEvent(new ClickEvent(ClickEvent.Action.OPEN_URL, url))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal(url))));
    }

    // ---- after a restart: ask an operator's client for the login it kept ----

    public static void tick(MinecraftServer server) {
        if (server.getTickCount() % 100 != 0 || GAME_ID.isEmpty() || !waiting()) {
            return;
        }
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            if (may(p) && ASKED.add(p.getUUID())) {
                Platform.sendToPlayer(p, new Player2Payloads.ToClient(Player2Payloads.ASK, ""));
            }
        }
    }

    /** The client's answer ("" = it has none). Only listened to from someone who could log in, and who was asked. */
    public static void answered(ServerPlayer p, String saved) {
        if (!may(p) || !ASKED.contains(p.getUUID()) || !waiting()) {
            return;
        }
        if (!Player2Api.validKey(saved)) {
            explain(p);
            return;
        }
        key = saved;
        TOLD.clear();
        Brain.reset();
        McaAiExpansion.LOG.info("Player2 login picked up from {}'s client", p.getScoreboardName());
    }

    /** Why villagers don't answer, once per visit. */
    public static void explain(ServerPlayer p) {
        if (!TOLD.add(p.getUUID())) {
            return;
        }
        Component c = may(p) ? Component.translatable("mca_ai_expansion.player2.status.waiting").append(" ")
                .append(button("mca_ai_expansion.player2.login.button", "/mcaai player2 login"))
                : Component.translatable("mca_ai_expansion.player2.waiting.players");
        p.server.execute(() -> p.displayClientMessage(c, false));
    }

    /** What an operator reads when Player2 turns a request down, or null for the usual line. */
    static String failure(int status) {
        if (!chosen()) {
            return null;
        }
        return switch (status) {
            case 401, 403 -> "mca_ai_expansion.error.player2.login";
            case 402 -> "mca_ai_expansion.error.player2.power";
            case 429 -> "mca_ai_expansion.error.player2.busy";
            default -> null;
        };
    }

    public static void forgetPlayer(UUID id) {
        ASKED.remove(id);
        TOLD.remove(id);
    }

    public static void reset() {
        ATTEMPT.incrementAndGet();
        key = null;
        ASKED.clear();
        TOLD.clear();
    }

    private Player2() {
    }
}
