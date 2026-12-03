package com.mcaaiexpansion.ai;

import net.conczin.mca.entity.VillagerEntityMCA;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Decides which villager a chat message is for. MCA sends a message to any nearby villager whose name appears in it,
 * so "Gerd, what do you think of Chresten?" goes to Chresten. Order here:
 * 1. a villager addressed by name at the start ("Chresten, ..." / "hey Chresten ...") or as a sign-off (", Gerd");
 * 2. a villager the player is looking at (crosshair, close, in sight);
 * 3. the villager the player is already talking to (within 16 blocks, last 2 minutes);
 * 4. a villager named anywhere in the message (starts a new conversation);
 * otherwise the message is normal chat. The brain can still hand a message over if it was meant for someone else.
 */
public final class ChatRouting {
    private static final double SEARCH_RANGE = 32.0;
    private static final double FAR_RANGE = 128.0; // named villagers further than earshot but still around
    private static final double CONVERSATION_RANGE = 32.0; // a builder or worker wanders a bit while you talk
    private static final long CONVERSATION_TICKS = 2400;
    private static final double LOOK_RANGE = 8.0;
    private static final double LOOK_COS = Math.cos(Math.toRadians(12));
    static final Set<String> LEAD_WORDS = Set.of("hey", "hay", "heya", "hiya", "hii", "hi", "hello", "oi", "oy", "yo", "ok", "okay", "so", "um", "uh",
            "and", "right", "well", "dear", "excuse", "me", "sorry", "please", "good", "morning", "evening", "afternoon", "thanks", "thank", "you");

    private record Talk(UUID villager, long time) {
    }

    private static final Map<UUID, Talk> TALKING = new ConcurrentHashMap<>();

    private static final Set<String> FAREWELLS = Set.of("bye", "goodbye", "byebye", "cya", "farewell", "goodnight", "laters", "ttyl");
    /** Ways of ending a chat without saying bye (the villager goes back to what it was doing). */
    private static final String[] WRAP_UPS = {" see you ", " see ya ", " good night ", " take care ", " talk later ", " talk to you later ",
            " speak later ", " catch you later ", " later then ", " let you get back ", " get back to it ", " get back to work ", " back to work ",
            " back to your work ", " leave you to it ", " let you go ", " let you be ", " carry on ", " gotta go ", " got to go ", " i m off ", " im off ",
            " you can leave ", " you can go ", " off you go ", " that s all ", " thats all ", " that is all ", " go about your day ",
            " be free ", " you re free ", " youre free ", " you are free ", " dismissed ", " as you were ", " never mind ", " nevermind "};

    /** Remember that this player is talking with this villager (called whenever a villager answers). */
    public static void talking(ServerPlayer player, VillagerEntityMCA villager) {
        long now = villager.level().getGameTime();
        Talk old = TALKING.put(player.getUUID(), new Talk(villager.getUUID(), now));
        int linger = com.mcaaiexpansion.Config.get(com.mcaaiexpansion.Config.CHAT_LINGER_SECONDS::get, 30);
        if (linger > 0 && !MenuTalk.talking(player, villager)
                && villager.getInteractions().getInteractingPlayer().filter(o -> !o.getUUID().equals(player.getUUID())).isEmpty()) { // face to face in the menu it is already with them; someone else's open menu wins
            Attention.start(villager.getUUID(), player.getUUID(), now + linger * 20L);
        }
        boolean changed = old == null || !old.villager().equals(villager.getUUID())
                || villager.level().getGameTime() - old.time() > CONVERSATION_TICKS;
        if (changed) {
            actionBar(player, net.minecraft.network.chat.Component.translatable("mca_ai_expansion.talk.start", villager.getName()));
        }
    }

    /** "bye", "see you", "goodbye Gerd"...: the villager answers, then the conversation ends. */
    public static boolean isFarewell(String message) {
        String n = " " + norm(message) + " ";
        for (String w : FAREWELLS) {
            if (n.contains(" " + w + " ")) {
                return true;
            }
        }
        for (String p : WRAP_UPS) {
            if (n.contains(p)) {
                return true;
            }
        }
        return false;
    }

    public static void endTalk(ServerPlayer player, VillagerEntityMCA villager) {
        Attention.stop(villager.getUUID());
        Talk t = TALKING.get(player.getUUID());
        if (t != null && t.villager().equals(villager.getUUID())) {
            TALKING.remove(player.getUUID());
            actionBar(player, net.minecraft.network.chat.Component.translatable("mca_ai_expansion.talk.end", villager.getName()));
        }
    }

    private static void actionBar(ServerPlayer player, net.minecraft.network.chat.MutableComponent text) {
        player.server.execute(() -> player.displayClientMessage(text.withStyle(net.minecraft.ChatFormatting.GOLD), true));
    }

    public static Optional<VillagerEntityMCA> route(ServerPlayer player, String message) {
        ServerLevel level = player.serverLevel();
        List<VillagerEntityMCA> near = level.getEntitiesOfClass(VillagerEntityMCA.class,
                new AABB(player.blockPosition()).inflate(SEARCH_RANGE), v -> v.isAlive() && v.distanceTo(player) <= SEARCH_RANGE);
        if (near.isEmpty()) {
            return Optional.empty();
        }
        String[] commaParts = message.split(",");
        String[] words = norm(message).split(" ");

        // 1. addressed by name: first real word(s), or a trailing ", Name"
        int i = 0;
        while (i < words.length && LEAD_WORDS.contains(words[i])) {
            i++;
        }
        if (i < words.length) {
            String first = words[i];
            String firstTwo = i + 1 < words.length ? first + " " + words[i + 1] : first;
            for (VillagerEntityMCA v : near) {
                if (namedAs(v, player, firstTwo) || namedAs(v, player, first)) {
                    return Optional.of(v);
                }
            }
            // a typo in the name ("merie" for Marie): one letter off, names of 4+ letters, closest villager wins
            if (first.length() >= 4) {
                VillagerEntityMCA typo = null;
                for (VillagerEntityMCA v : near) {
                    for (String n : names(v, player)) {
                        if (n.length() >= 4 && !n.contains(" ") && oneOff(n, first) && (typo == null || v.distanceToSqr(player) < typo.distanceToSqr(player))) {
                            typo = v;
                        }
                    }
                }
                if (typo != null) {
                    return Optional.of(typo);
                }
            }
        }
        if (commaParts.length > 1) {
            String tail = norm(commaParts[commaParts.length - 1]);
            if (!tail.isEmpty() && tail.split(" ").length <= 2) {
                for (VillagerEntityMCA v : near) {
                    if (namedAs(v, player, tail)) {
                        return Optional.of(v);
                    }
                }
            }
        }

        // "Gerd, ..." / "..., Gerd" for a villager out of earshot: say so instead of someone else answering for them
        String addressed = commaParts.length > 1 ? stripLead(norm(commaParts[0])) : "";
        String tailName = commaParts.length > 1 ? norm(commaParts[commaParts.length - 1]) : "";
        for (String n : new String[]{addressed, tailName}) {
            if (n.isEmpty() || n.split(" ").length > 2) {
                continue;
            }
            Optional<VillagerEntityMCA> far = level.getEntitiesOfClass(VillagerEntityMCA.class, new AABB(player.blockPosition()).inflate(FAR_RANGE),
                    v -> v.isAlive() && namedAs(v, player, n)).stream().findFirst();
            if (far.isPresent()) {
                actionBar(player, net.minecraft.network.chat.Component.translatable("mca_ai_expansion.talk.far", far.get().getName()));
                return Optional.empty();
            }
        }

        // group orders ("everyone follow me", "guards, with me"): routed to the nearest member, answered by GroupBrain
        if (com.mcaaiexpansion.Config.get(com.mcaaiexpansion.Config.GROUP_ENABLED::get, true)) {
            List<VillagerEntityMCA> group = GroupBrain.detect(player, message, near);
            if (group != null) {
                group.sort(java.util.Comparator.comparingDouble(v -> v.distanceToSqr(player)));
                return Optional.of(group.get(0));
            }
        }

        // 2. looked at
        Vec3 eye = player.getEyePosition();
        Vec3 view = player.getViewVector(1.0F);
        VillagerEntityMCA looked = null;
        double best = LOOK_COS;
        for (VillagerEntityMCA v : near) {
            Vec3 to = v.getEyePosition().subtract(eye);
            double dist = to.length();
            if (dist > LOOK_RANGE || dist < 0.01) {
                continue;
            }
            double cos = to.normalize().dot(view);
            if (cos > best && player.hasLineOfSight(v)) {
                best = cos;
                looked = v;
            }
        }
        if (looked != null) {
            return Optional.of(looked);
        }

        // 3. already talking
        Talk t = TALKING.get(player.getUUID());
        if (t != null && level.getGameTime() - t.time() <= CONVERSATION_TICKS) {
            for (VillagerEntityMCA v : near) {
                if (v.getUUID().equals(t.villager()) && v.distanceTo(player) <= CONVERSATION_RANGE) {
                    return Optional.of(v);
                }
            }
        }

        // 4. named anywhere
        String all = " " + String.join(" ", words) + " ";
        for (VillagerEntityMCA v : near) {
            for (String n : names(v, player)) {
                if (!n.isEmpty() && all.contains(" " + n + " ")) {
                    return Optional.of(v);
                }
            }
        }
        if (t != null && level.getGameTime() - t.time() <= CONVERSATION_TICKS) {
            // was talking with someone just now, but this message went to normal chat: log why (for tuning)
            net.minecraft.world.entity.Entity e = level.getEntity(t.villager());
            com.mcaaiexpansion.McaAiExpansion.LOG.info("[villager chat] not for a villager: <{}> {} (last partner {} {})", player.getScoreboardName(), message,
                    e == null ? "?" : e.getName().getString(), e == null ? "not loaded here" : "is " + Math.round(e.distanceTo(player)) + " blocks away");
        }
        return Optional.empty();
    }

    /** Same length with one letter different, or one letter more/less. */
    static boolean oneOff(String a, String b) {
        if (a.equals(b) || Math.abs(a.length() - b.length()) > 1) {
            return false;
        }
        int i = 0, j = 0, diff = 0;
        while (i < a.length() && j < b.length()) {
            if (a.charAt(i) == b.charAt(j)) {
                i++;
                j++;
                continue;
            }
            if (++diff > 1) {
                return false;
            }
            if (a.length() > b.length()) {
                i++;
            } else if (b.length() > a.length()) {
                j++;
            } else {
                i++;
                j++;
            }
        }
        return diff + (a.length() - i) + (b.length() - j) <= 1;
    }

    /** Is this player in a conversation with this villager right now? */
    public static boolean talkingWith(ServerPlayer p, VillagerEntityMCA v) {
        Talk t = TALKING.get(p.getUUID());
        return t != null && t.villager().equals(v.getUUID()) && v.level().getGameTime() - t.time() <= CONVERSATION_TICKS;
    }

    /** "hey gerd" -> "gerd" (leading greetings dropped). */
    private static String stripLead(String n) {
        String[] w = n.split(" ");
        int i = 0;
        while (i < w.length && LEAD_WORDS.contains(w[i])) {
            i++;
        }
        return String.join(" ", java.util.Arrays.copyOfRange(w, i, w.length)).trim();
    }

    /** A villager near the speaker by (first, full or nick) name, for hand-overs. */
    public static Optional<VillagerEntityMCA> byName(ServerPlayer player, String name) {
        String n = norm(name);
        if (n.isEmpty()) {
            return Optional.empty();
        }
        return player.serverLevel().getEntitiesOfClass(VillagerEntityMCA.class, new AABB(player.blockPosition()).inflate(SEARCH_RANGE),
                        v -> v.isAlive() && v.distanceTo(player) <= SEARCH_RANGE).stream()
                .filter(v -> namedAs(v, player, n) || names(v, player).stream().anyMatch(x -> x.equals(n.split(" ")[0])))
                .findFirst();
    }

    private static boolean namedAs(VillagerEntityMCA v, ServerPlayer p, String candidate) {
        if (candidate.isEmpty()) {
            return false;
        }
        for (String n : names(v, p)) {
            if (n.equals(candidate)) {
                return true;
            }
        }
        return false;
    }

    private static List<String> names(VillagerEntityMCA v, ServerPlayer p) {
        String full = norm(v.getName().getString());
        String first = full.contains(" ") ? full.substring(0, full.indexOf(' ')) : full;
        String nick = "";
        try {
            nick = norm(v.getNickname(p.getUUID()));
        } catch (Throwable ignored) {
            // MCA changed
        }
        return List.of(full, first, nick);
    }

    /** Lower case, no accents ("Pål" and "pal", "Līvija" and "livija" match), punctuation as spaces. */
    static String norm(String s) {
        if (s == null) {
            return "";
        }
        String t = s.toLowerCase(Locale.ROOT).replace("\u00f8", "o").replace("\u00e6", "ae").replace("\u0153", "oe").replace("\u00df", "ss")
                .replace("\u0142", "l").replace("\u0111", "d").replace("\u00f0", "d").replace("\u00fe", "th").replace("\u0131", "i");
        t = java.text.Normalizer.normalize(t, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        return t.replaceAll("[^\\p{L}\\p{N} ]", " ").replaceAll("\\s+", " ").trim();
    }

    /** World closed: forget per-villager state. */
    public static void reset() {
        TALKING.clear();
    }

    /** A villager died or was removed: forget its state. */
    public static void forgetVillager(java.util.UUID id) {
    }

    private ChatRouting() {
    }
}
