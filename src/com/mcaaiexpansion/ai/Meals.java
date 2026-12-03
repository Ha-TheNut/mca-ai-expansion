package com.mcaaiexpansion.ai;

import com.mcaaiexpansion.McaAiExpansion;
import com.mcaaiexpansion.mixin.VillagerFoodInvoker;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.pathfinder.Path;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Eating, for anything: the eat tool, a step in a plan, breakfast. Uses MCA's own eating (food in hand, animation, crumbs,
 * healing, then back to what it was holding), but this class chooses the food, so a villager only ever eats its own spare
 * food: nothing harmful, nothing named, and something it holds for a player only after that player has said yes. A badly
 * hurt villager eats if it can, and otherwise asks a player nearby for help in chat, rarely (a cooldown per villager and player).
 */
public final class Meals {
    private static final int RANGE = 16, MAX_PATHS = 5, HELP_RANGE = 20;
    private static final long ASK_FOR = 6000, YES_FOR = 2400, HELP_VILLAGER = 6000, HELP_PLAYER = 2400;
    private static final java.util.regex.Pattern YES = java.util.regex.Pattern.compile(".*\\b(yes|yeah|yep|yup|sure|ok|okay|of course|course|go ahead|go on|help yourself|eat it|have it|take it|fine|please do)\\b.*");
    private static final java.util.regex.Pattern NO = java.util.regex.Pattern.compile(".*\\b(no|nope|nah|dont|do not|not|never|leave it|stop)\\b.*");
    private record Ask(long at, boolean urgent) {
    }
    private static final java.util.Map<String, Ask> ASKED = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Map<String, Long> ALLOWED = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Map<java.util.UUID, Long> HELP_V = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Map<java.util.UUID, Long> HELP_P = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.concurrent.ThreadPoolExecutor WORK = new java.util.concurrent.ThreadPoolExecutor(1, 1, 30,
            java.util.concurrent.TimeUnit.SECONDS, new java.util.concurrent.LinkedBlockingQueue<>(4), r -> {
        Thread t = new Thread(r, "MCA AI Expansion calls for help");
        t.setDaemon(true);
        return t;
    }, new java.util.concurrent.ThreadPoolExecutor.DiscardOldestPolicy());

    private static boolean edible(VillagerEntityMCA v, ItemStack s) {
        FoodProperties f = s.isEmpty() ? null : s.get(DataComponents.FOOD);
        return f != null && f.nutrition() > 0 && f.effects().isEmpty() && !s.has(DataComponents.CUSTOM_NAME) && s.getCount() > Deals.heldTotal(v, s)
                && !Quirks.wontEat(v, s);
    }

    /** Slot of spare food, the kind asked for if it has that, or -1. */
    public static int spareSlot(VillagerEntityMCA v, String query) {
        SimpleContainer inv = v.getInventory();
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT).replace(' ', '_');
        int any = -1;
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (edible(v, s)) {
                if (any < 0) {
                    any = i;
                }
                if (!q.isEmpty() && BuiltInRegistries.ITEM.getKey(s.getItem()).getPath().contains(q)) {
                    return i;
                }
            }
        }
        return any;
    }

    public static boolean eating(VillagerEntityMCA v) {
        return v.isUsingRecoveryFood();
    }

    /** Starts eating one of its own foods; the name of what it is eating, or empty. If it is interrupted, MCA puts the food back. */
    public static Optional<String> start(VillagerEntityMCA v, String query) {
        return startSlot(v, spareSlot(v, query));
    }

    private static Optional<String> startSlot(VillagerEntityMCA v, int slot) {
        if (slot < 0 || !v.isAlive() || v.isSleeping() || v.isUsingItem() || eating(v) || Combat.fighting(v)) {
            return Optional.empty();
        }
        SimpleContainer inv = v.getInventory();
        ItemStack stored = inv.getItem(slot);
        FoodProperties food = stored.get(DataComponents.FOOD);
        String name = stored.getHoverName().getString();
        InteractionHand hand = v.getDominantHand();
        ItemStack before = v.getMainHandItem().copy();
        ItemStack bite = stored.split(1);
        inv.setChanged();
        v.setItemInHand(hand, bite);
        try {
            if (((VillagerFoodInvoker) v).mcaai$startFood(food, true, before)) {
                return Optional.of(name);
            }
            return Optional.empty(); // MCA already put it back
        } catch (Throwable t) {
            v.setItemInHand(hand, before);
            ItemStack left = inv.addItem(bite);
            if (!left.isEmpty()) {
                v.spawnAtLocation(left);
            }
            McaAiExpansion.warnOnce("meal:" + t.getClass().getName(), "Could not use MCA's eating", t);
            return Optional.empty();
        }
    }

    // ---- food that belongs to a player ----

    private static String key(VillagerEntityMCA v, java.util.UUID player) {
        return v.getUUID() + "/" + player;
    }

    /** Slot of food it is holding for this player (lent, build materials or paid in advance), or -1. */
    public static int theirFoodSlot(VillagerEntityMCA v, java.util.UUID player) {
        SimpleContainer inv = v.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            FoodProperties f = s.isEmpty() ? null : s.get(DataComponents.FOOD);
            if (f != null && f.nutrition() > 0 && f.effects().isEmpty() && !s.has(DataComponents.CUSTOM_NAME)
                    && Deals.held(v, player, s.getItem()) + Deals.prepaid(v, player, s.getItem()) > 0) {
                return i;
            }
        }
        return -1;
    }

    /** Has this player just said it may eat their food? */
    public static boolean allowed(VillagerEntityMCA v, java.util.UUID player) {
        Long until = ALLOWED.get(key(v, player));
        return until != null && v.level().getGameTime() < until && theirFoodSlot(v, player) >= 0;
    }

    /** Eats one of the player's foods, only with their yes; it stops being held for them. */
    public static Optional<String> startTheirs(VillagerEntityMCA v, java.util.UUID player) {
        if (!allowed(v, player)) {
            return Optional.empty();
        }
        int slot = theirFoodSlot(v, player);
        var item = v.getInventory().getItem(slot).getItem();
        Optional<String> name = startSlot(v, slot);
        if (name.isPresent()) {
            if (Deals.held(v, player, item) > 0) {
                Deals.release(v, player, item, 1);
            } else {
                Deals.usePrepaid(v, player, item, 1);
            }
            ALLOWED.remove(key(v, player));
        }
        return name;
    }

    /** The player said something: was it the answer to "may I eat your food?" (server thread) */
    public static void heard(VillagerEntityMCA v, net.minecraft.server.level.ServerPlayer p, String msg) {
        String k = key(v, p.getUUID());
        Ask ask = ASKED.get(k);
        if (ask == null) {
            return;
        }
        long now = v.level().getGameTime();
        String said = " " + ChatRouting.norm(msg) + " ";
        if (now - ask.at() > ASK_FOR || NO.matcher(said).matches()) {
            ASKED.remove(k);
        } else if (YES.matcher(said).matches()) {
            ASKED.remove(k);
            ALLOWED.put(k, now + YES_FOR);
            if (ask.urgent()) {
                startTheirs(v, p.getUUID());
            }
        }
    }

    /** The eat tool. */
    public static String tool(VillagerEntityMCA v, net.minecraft.server.level.ServerPlayer p, String food, boolean theirs) {
        if (eating(v)) {
            return "you are already eating";
        }
        if (Combat.fighting(v)) {
            return "refused: you are in the middle of a fight";
        }
        if (!theirs && spareSlot(v, food) >= 0) {
            return start(v, food).map(n -> "you are eating " + n + " now").orElse("refused: you cannot eat right now");
        }
        if (theirFoodSlot(v, p.getUUID()) < 0) {
            return "refused: you have no food to eat";
        }
        if (allowed(v, p.getUUID())) {
            return startTheirs(v, p.getUUID()).map(n -> "they said you could: you are eating their " + n + " now").orElse("refused: you cannot eat right now");
        }
        ASKED.put(key(v, p.getUUID()), new Ask(v.level().getGameTime(), false));
        return "not yet: that food belongs to " + p.getScoreboardName() + ". Ask them if you may have some, and wait for their answer";
    }

    /** For the prompt: what it really has to eat, so it never says it will eat food it does not have. */
    public static String pantry(VillagerEntityMCA v, net.minecraft.server.level.ServerPlayer p) {
        StringBuilder sb = new StringBuilder();
        int mine = spareSlot(v, "");
        int theirs = theirFoodSlot(v, p.getUUID());
        if (mine >= 0) {
            sb.append("Food: you have ").append(v.getInventory().getItem(mine).getHoverName().getString()).append(" of your own.");
        } else if (Promises.hasFoodNearby(v)) {
            sb.append("Food: none in your pockets, but something ripe is growing close by that you could pick for a meal.");
        } else {
            sb.append("Food: you have none of your own, so do not say you will eat or have a meal; go without, or ask for some.");
        }
        if (theirs >= 0) {
            String name = v.getInventory().getItem(theirs).getHoverName().getString();
            sb.append(allowed(v, p.getUUID()) ? " " + p.getScoreboardName() + " said you may eat their " + name + "."
                    : " You are also holding " + name + " that belongs to " + p.getScoreboardName() + ": ask them before eating it or going off to eat it (eat with theirs=true records that you asked).");
        }
        if (v.getHealth() <= v.getMaxHealth() * 0.35F) {
            sb.append(" You are badly hurt.");
        }
        return sb.toString();
    }

    // ---- badly hurt ----

    /** Every 100 ticks per villager (server thread); does nothing unless it is badly hurt. */
    public static void hurtTick(VillagerEntityMCA v) {
        if (!com.mcaaiexpansion.Config.get(com.mcaaiexpansion.Config.LIFE_ASK_HELP::get, true) || !v.isAlive() || v.isSleeping() || eating(v)
                || v.getHealth() > v.getMaxHealth() * com.mcaaiexpansion.Config.get(com.mcaaiexpansion.Config.LIFE_HELP_HEALTH::get, 0.35)
                || !(v.level() instanceof ServerLevel level)) {
            return;
        }
        if (Ages.babbles(v)) {
            return; // babies cannot ask
        }
        if (!Combat.fighting(v) && start(v, "").isPresent()) {
            return; // it has food of its own
        }
        if (!(level.getNearestPlayer(v, HELP_RANGE) instanceof net.minecraft.server.level.ServerPlayer p) || p.isSpectator() || Policy.outlaw(v, p)
                || ChatRouting.talkingWith(p, v)) {
            return;
        }
        long now = level.getGameTime();
        Long lastV = HELP_V.get(v.getUUID()), lastP = HELP_P.get(p.getUUID());
        if (lastV != null && now - lastV < HELP_VILLAGER || lastP != null && now - lastP < HELP_PLAYER) {
            return;
        }
        HELP_V.put(v.getUUID(), now);
        HELP_P.put(p.getUUID(), now);
        boolean theirs = theirFoodSlot(v, p.getUUID()) >= 0;
        if (theirs) {
            ASKED.put(key(v, p.getUUID()), new Ask(now, true));
        }
        boolean danger = Combat.fighting(v) || v.getVillagerBrain().isPanicking();
        String hold = theirs ? v.getInventory().getItem(theirFoodSlot(v, p.getUUID())).getHoverName().getString() : "";
        String system = "You are " + v.getName().getString() + ", a villager, personality " + Personalities.describe(v) + ". You are badly hurt (" + (int) v.getHealth() + " of "
                + (int) v.getMaxHealth() + " health)" + (danger ? " and in danger right now" : "") + ". " + p.getScoreboardName() + " is close by, and you " + Relations.heartsWords(Relations.hearts(v, p)) + ". "
                + (theirs ? "You are holding " + hold + " that belongs to them: ask if you may eat it. " : "You have no food: ask them for help or something to eat. ")
                + Ages.voice(v) + Prompts.t("bg.hurt_ask_line", " Say ONE short natural line, at most 18 words, in your own way. Reply with only your spoken words: no quotes, name, narration or brackets.");
        String fallback = theirs ? "Please, I'm hurt. Could I have some of your " + hold + "?" : "Please, I'm hurt. Do you have anything to eat?";
        String user = Plans.recent(v, p);
        net.minecraft.server.MinecraftServer server = level.getServer();
        WORK.execute(() -> {
            String line = null;
            try {
                String raw = Brain.complete(server, system, user, 60);
                line = raw == null ? null : Brain.cleanup(raw, v.getName().getString());
            } catch (Exception e) {
                McaAiExpansion.LOG.debug("Call for help failed", e);
            }
            String said = line == null || line.isBlank() || line.length() > 200 ? fallback : line;
            server.execute(() -> {
                if (!v.isAlive() || p.hasDisconnected() || p.level() != v.level() || p.distanceTo(v) > 32) {
                    return;
                }
                v.getLookControl().setLookAt(p, 30.0F, 30.0F);
                Speech.tell(v, net.minecraft.network.chat.Component.literal(said).withStyle(net.minecraft.ChatFormatting.WHITE), p);
                Brain.rememberOwn(server, v, "(You were badly hurt and called out to " + p.getScoreboardName() + " for help.)", said);
                if (!Combat.fighting(v)) {
                    ChatRouting.talking(p, v);
                }
                McaAiExpansion.LOG.info("[help] {} asked {} for help ({} health)", v.getName().getString(), p.getScoreboardName(), (int) v.getHealth());
            });
        });
    }

    public static void forgetVillager(java.util.UUID id) {
        String pre = id + "/";
        ASKED.keySet().removeIf(k -> k.startsWith(pre));
        ALLOWED.keySet().removeIf(k -> k.startsWith(pre));
        HELP_V.remove(id);
    }

    public static void reset() {
        ASKED.clear();
        ALLOWED.clear();
        HELP_V.clear();
        HELP_P.clear();
    }

    /** Something you would eat at or sit on. Workstations are not. */
    public static boolean furniture(BlockState s) {
        if (s.isAir()) {
            return false;
        }
        String path = BuiltInRegistries.BLOCK.getKey(s.getBlock()).getPath();
        if (path.contains("crafting") || path.contains("enchanting") || path.contains("smithing") || path.contains("cartography") || path.contains("fletching")
                || path.contains("workbench") || path.contains("loom")) {
            return false;
        }
        return path.endsWith("table") || path.contains("_table_") || path.contains("chair") || path.contains("stool") || path.contains("bench") || path.contains("sofa")
                || path.contains("couch") || path.endsWith("campfire") || path.contains("dining");
    }

    /** A nearby table, chair, bench or campfire it can really walk to, the ones nearest its bed first; or null. */
    public static BlockPos spot(VillagerEntityMCA v, ServerLevel level) {
        BlockPos at = v.blockPosition();
        Optional<GlobalPos> home = v.getResidency().getHome().filter(h -> h.dimension().equals(level.dimension()));
        BlockPos from = home.map(GlobalPos::pos).filter(h -> h.distSqr(at) <= 48 * 48).orElse(at);
        List<BlockPos> found = new ArrayList<>();
        for (BlockPos b : BlockPos.betweenClosed(from.offset(-RANGE, -4, -RANGE), from.offset(RANGE, 4, RANGE))) {
            if (level.isLoaded(b) && furniture(level.getBlockState(b))) {
                found.add(b.immutable());
            }
        }
        found.sort(Comparator.comparingDouble(b -> b.distSqr(from)));
        for (int i = 0; i < Math.min(MAX_PATHS, found.size()); i++) {
            Path path = v.getNavigation().createPath(found.get(i), 2);
            if (path != null && path.canReach()) {
                return found.get(i);
            }
        }
        return null;
    }

    private Meals() {
    }
}
