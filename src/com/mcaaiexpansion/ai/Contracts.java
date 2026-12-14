package com.mcaaiexpansion.ai;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import com.mcaaiexpansion.McaAiExpansion;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.Chore;
import net.conczin.mca.entity.ai.MoveState;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.LevelResource;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Paid work: a villager hired (Offers, one click) to do a chore in an area for some minutes. It works there (walked
 * back if it strays), the paid time only runs while it is actually working (not asleep at night), and everything it
 * gathers meanwhile belongs to the hirer: kept apart from its own things (never tidied, never "its own" to bargain
 * with) and handed over whenever the hirer comes close. Saved in world/data/mca_ai_expansion_contracts.json.
 */
public final class Contracts {
    public static final class Contract {
        public String player;
        public String playerName;
        public String chore;
        public long anchor;
        public int radius;
        public long ticksLeft;
        public boolean working = true;
        public Map<String, Integer> owed = new LinkedHashMap<>(); // item id -> count still to hand over
        public Long chest;         // where the goods go, if chosen
        public java.util.List<Long> moreChests; // more chests after it, used when the ones before are full
        public boolean noTool;     // the tool wore out: the paid time waits until they have another
        transient boolean resumed;
        transient boolean delivering;
        transient boolean toolTold;
        transient long chestFullWarned;
        transient long fullWarned;
    }

    /** The work this player hired this villager for (running or finished with goods still owed), or null. */
    public static Contract of(VillagerEntityMCA v, ServerPlayer p) {
        Contract k = CONTRACTS.get(v.getUUID().toString());
        return k != null && k.player.equals(p.getUUID().toString()) ? k : null;
    }

    public static boolean has(VillagerEntityMCA v) {
        return CONTRACTS.containsKey(v.getUUID().toString());
    }

    /** The hirer moves or resizes the area while the work goes on, or null when they did not hire this villager. */
    public static String adjust(VillagerEntityMCA v, ServerPlayer p, boolean here, int up, int forward, int right, int north, int east, int south, int west, int size) {
        Contract k = CONTRACTS.get(v.getUUID().toString());
        if (k == null || !k.working || !k.player.equals(p.getUUID().toString())) {
            return null;
        }
        BlockPos a = WorkArea.moved(p, BlockPos.of(k.anchor), here, up, forward, right, north, east, south, west);
        k.anchor = a.asLong();
        if (size > 0) {
            k.radius = Math.max(4, Math.min(24, size));
        }
        dirty = true;
        Rest.choreGivenAt(v, a);
        WorkArea.show(p, "work-c-" + v.getUUID(), a, k.radius, 2400);
        return "moved the work area: now " + (2 * k.radius + 1) + " x " + (2 * k.radius + 1) + " blocks around " + a.toShortString() + "; you work there now";
    }

    /** The hirer chooses the chest for the goods (during the work), or null when they did not hire this villager. */
    public static String chest(VillagerEntityMCA v, ServerPlayer p, BlockPos chest, String mode) {
        Contract k = CONTRACTS.get(v.getUUID().toString());
        if (k == null || !k.player.equals(p.getUUID().toString())) {
            return null;
        }
        java.util.List<Long> list = spots(k);
        String r = Chests.change(list, chest, mode);
        if (r != null) {
            return r;
        }
        setSpots(k, list);
        dirty = true;
        return list.isEmpty() ? "no chest for " + k.playerName + "'s goods any more: you hand them over in person"
                : "you will put " + k.playerName + "'s goods into " + Chests.words((net.minecraft.server.level.ServerLevel) v.level(), list)
                + (list.size() > 1 ? " (the first with room, then the next)" : "") + " when you have a good load, and at the end";
    }

    /** All the chests for the goods, the main one first. */
    public static java.util.List<Long> spots(Contract k) {
        java.util.List<Long> out = new java.util.ArrayList<>();
        if (k.chest != null) {
            out.add(k.chest);
        }
        if (k.moreChests != null) {
            k.moreChests.stream().filter(l -> l != null && !out.contains(l)).forEach(out::add);
        }
        return out;
    }

    static void setSpots(Contract k, java.util.List<Long> list) {
        k.chest = list.isEmpty() ? null : list.get(0);
        k.moreChests = list.size() < 2 ? null : new java.util.ArrayList<>(list.subList(1, list.size()));
    }

    public static boolean show(VillagerEntityMCA v, ServerPlayer p) {
        Contract k = CONTRACTS.get(v.getUUID().toString());
        if (k == null || !k.player.equals(p.getUUID().toString())) {
            return false;
        }
        WorkArea.show(p, "work-c-" + v.getUUID(), BlockPos.of(k.anchor), k.radius, 2400);
        return true;
    }

    /** The hirer (or a village leader) called the work off: no more working; what was gathered is still theirs. */
    public static boolean cancel(VillagerEntityMCA v) {
        Contract k = working(v);
        if (k == null) {
            return false;
        }
        k.working = false;
        dirty = true;
        com.mcaaiexpansion.McaAiExpansion.LOG.info("[work] {} stopped its paid work (called off)", v.getName().getString());
        return true;
    }

    private static final Map<String, Contract> CONTRACTS = new ConcurrentHashMap<>();
    private static Path file;
    private static volatile boolean dirty;

    public static Chore chore(String name) {
        return switch (name == null ? "" : name.toLowerCase(java.util.Locale.ROOT)) {
            case "chop", "chopping", "wood", "lumber", "trees" -> Chore.CHOP;
            case "harvest", "harvesting", "farm", "farming", "crops" -> Chore.HARVEST;
            case "fish", "fishing" -> Chore.FISH;
            case "hunt", "hunting" -> Chore.HUNT;
            case "mine", "mining", "prospect", "prospecting" -> Chore.PROSPECT;
            default -> null;
        };
    }

    /** The tool a chore needs, if the villager has none: "an axe", or "" when it has one. */
    public static String missingTool(VillagerEntityMCA v, Chore c) {
        var inv = v.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            Item it = inv.getItem(i).getItem();
            boolean ok = switch (c) {
                case CHOP -> it instanceof net.minecraft.world.item.AxeItem;
                case HARVEST -> it instanceof net.minecraft.world.item.HoeItem;
                case FISH -> it instanceof net.minecraft.world.item.FishingRodItem;
                case HUNT -> it instanceof net.minecraft.world.item.SwordItem;
                case PROSPECT -> it instanceof net.minecraft.world.item.PickaxeItem;
                default -> true;
            };
            if (ok) {
                return "";
            }
        }
        return switch (c) {
            case CHOP -> "an axe";
            case HARVEST -> "a hoe";
            case FISH -> "a fishing rod";
            case HUNT -> "a sword";
            case PROSPECT -> "a pickaxe";
            default -> "";
        };
    }

    /** Paid: start the work (server thread). */
    public static void start(VillagerEntityMCA v, ServerPlayer p, Chore c, BlockPos anchor, int radius, int minutes, java.util.List<Long> chests) {
        Contract old = CONTRACTS.get(v.getUUID().toString());
        Contract k = new Contract();
        k.player = p.getUUID().toString();
        k.playerName = p.getScoreboardName();
        k.chore = c.name();
        k.anchor = anchor.asLong();
        k.radius = radius;
        k.ticksLeft = minutes * 1200L;
        if (old != null && old.player.equals(k.player)) {
            k.owed = old.owed; // still owed from before
            k.chest = old.chest;
            k.moreChests = old.moreChests;
        }
        if (chests != null && !chests.isEmpty()) {
            setSpots(k, chests);
        }
        CONTRACTS.put(v.getUUID().toString(), k);
        dirty = true;
        Duties.stopAll(v);
        v.getVillagerBrain().setMoveState(MoveState.MOVE, p);
        v.getVillagerBrain().assignJob(c, p);
        Rest.choreGivenAt(v, anchor);
        Travel.walk(v, anchor, 0.6F, 3);
    }

    /** A build ended: what this player lent for it (unused materials, the schematic) goes back, by the chest or in person. */
    public static void returnHeld(VillagerEntityMCA v, UUID player, String playerName, Long chest) {
        Contract k = CONTRACTS.get(v.getUUID().toString());
        if (k != null && (k.working || !k.player.equals(player.toString()))) {
            return; // busy with other paid work: still recorded as theirs, and they can ask for it
        }
        Map<String, Integer> back = Deals.takeAll(v, player);
        if (back.isEmpty()) {
            return;
        }
        if (k == null) {
            k = new Contract();
            k.player = player.toString();
            k.playerName = playerName;
            k.chore = "BUILD";
            k.anchor = v.blockPosition().asLong();
            k.radius = 1;
            k.ticksLeft = 0;
            k.working = false;
            CONTRACTS.put(v.getUUID().toString(), k);
        }
        final Contract c = k;
        back.forEach((id, n) -> c.owed.merge(id, n, Integer::sum));
        if (k.chest == null) {
            k.chest = chest;
        }
        dirty = true;
    }

    /** Is this villager doing paid work right now? */
    public static Contract working(VillagerEntityMCA v) {
        Contract k = CONTRACTS.get(v.getUUID().toString());
        return k != null && k.working ? k : null;
    }

    /** Harvest: these were gathered during paid work, so they are the hirer's. */
    public static void gathered(VillagerEntityMCA v, ItemStack stack, int count) {
        Contract k = working(v);
        if (k == null || count <= 0) {
            return;
        }
        k.owed.merge(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString(), count, Integer::sum);
        dirty = true;
    }

    /** A chore's yield going into the villager's inventory: under paid work it is the hirer's, and what does not fit is dropped, not lost. */
    public static ItemStack addYield(VillagerEntityMCA v, net.minecraft.world.SimpleContainer inventory, ItemStack stack) {
        ItemStack before = stack.copy();
        ItemStack rest = inventory.addItem(stack);
        if (v == null || working(v) == null) {
            return rest;
        }
        gathered(v, before, before.getCount() - rest.getCount());
        if (!rest.isEmpty()) {
            v.spawnAtLocation(rest.copy());
            return ItemStack.EMPTY;
        }
        return rest;
    }

    /** How many of this item in the villager's inventory belong to a hirer (Tidy and bargaining leave them alone). */
    public static int owed(VillagerEntityMCA v, ItemStack stack) {
        Contract k = CONTRACTS.get(v.getUUID().toString());
        if (k == null || stack.isEmpty()) {
            return 0;
        }
        return k.owed.getOrDefault(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString(), 0);
    }

    /** Every 2 seconds per villager (server thread): time, staying in the area, handing over, finishing. */
    public static void tick(VillagerEntityMCA v) {
        Contract k = CONTRACTS.get(v.getUUID().toString());
        if (k == null) {
            return;
        }
        ServerPlayer hirer = v.getServer() == null ? null : v.getServer().getPlayerList().getPlayer(UUID.fromString(k.player));
        if (k.working && !k.resumed) {
            k.resumed = true;
            resume(v); // after a restart MCA has forgotten the chore
        }
        if (k.working) {
            String tool = missingTool(v, Chore.valueOf(k.chore));
            if (!tool.isEmpty()) {
                if (!k.noTool) {
                    k.noTool = true;
                    dirty = true;
                    Deals.forgetGone(v, UUID.fromString(k.player));
                }
                if (v.getVillagerBrain().getCurrentJob() != Chore.NONE) {
                    v.getVillagerBrain().abandonJob();
                }
                if (hirer != null && !k.toolTold) {
                    k.toolTold = true;
                    hirer.sendSystemMessage(Component.translatable("mca_ai_expansion.work.no_tool", v.getName(), tool, Math.max(1, k.ticksLeft / 1200))
                            .withStyle(ChatFormatting.GOLD));
                }
            } else if (k.noTool && hirer != null) {
                k.noTool = false;
                k.toolTold = false;
                dirty = true;
                resume(v);
                hirer.sendSystemMessage(Component.translatable("mca_ai_expansion.work.tool_back", v.getName()).withStyle(ChatFormatting.GREEN));
            }
            boolean active = !k.noTool && v.getVillagerBrain().getCurrentJob() != Chore.NONE && !Rest.resting(v) && !v.isSleeping();
            if (active) {
                k.ticksLeft -= 40; // the paid time runs only while it works
                BlockPos a = BlockPos.of(k.anchor);
                if (!k.delivering && !v.blockPosition().closerThan(a, k.radius + 4)) {
                    Travel.walk(v, a, 0.6F, 3); // strayed: back to the area
                }
            }
            if (k.ticksLeft <= 0) {
                k.working = false;
                dirty = true;
                v.getVillagerBrain().abandonJob();
                Rest.forgetChore(v);
                Deals.takeAll(v, UUID.fromString(k.player)).forEach((id, n) -> k.owed.merge(id, n, Integer::sum)); // lent tool, change: back too
                int items = k.owed.values().stream().mapToInt(Integer::intValue).sum();
                if (hirer != null) {
                    hirer.sendSystemMessage(Component.translatable(items > 0 ? "mca_ai_expansion.work.done.items" : "mca_ai_expansion.work.done",
                            v.getName(), items).withStyle(ChatFormatting.GOLD));
                }
                McaAiExpansion.LOG.info("[work] {} finished paid work for {} ({} items to hand over)", v.getName().getString(), k.playerName, items);
            }
        }
        if (k.chest != null && !k.owed.isEmpty()) {
            toChest(v, k, hirer);
        }
        if (hirer != null && hirer.level() == v.level() && hirer.distanceTo(v) <= 5 && !k.owed.isEmpty()) {
            handOver(v, hirer, k);
        }
        if (!k.working && k.owed.isEmpty()) {
            CONTRACTS.remove(v.getUUID().toString());
            dirty = true;
        }
    }

    /** With a good load, a nearly full inventory, or at the end: take the hirer's goods to their chest. */
    private static void toChest(VillagerEntityMCA v, Contract k, ServerPlayer hirer) {
        int load = k.owed.values().stream().mapToInt(Integer::intValue).sum();
        int free = 0;
        for (int i = 0; i < v.getInventory().getContainerSize(); i++) {
            if (v.getInventory().getItem(i).isEmpty()) {
                free++;
            }
        }
        if (!k.delivering && load < 32 && free > 2 && k.working) {
            return;
        }
        net.minecraft.server.level.ServerLevel lv = (net.minecraft.server.level.ServerLevel) v.level();
        java.util.List<Long> spots = spots(k);
        // chests that are gone are dropped (none left: hand things over in person); unloaded ones are kept for later
        if (spots.removeIf(l -> lv.isLoaded(BlockPos.of(l)) && com.mcaaiexpansion.build.Builds.container(lv, BlockPos.of(l)) == null)) {
            setSpots(k, spots);
            dirty = true;
            if (spots.isEmpty()) {
                k.delivering = false;
                return;
            }
        }
        // the first chest (in order) with room for something owed
        Chests.Source to = null;
        for (Chests.Source s : Chests.sources(lv, spots)) {
            boolean room = false;
            for (String id : k.owed.keySet()) {
                if (Chests.room(s.c(), new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse(id))))) {
                    room = true;
                    break;
                }
            }
            if (room) {
                to = s;
                break;
            }
        }
        if (to == null) {
            long now0 = v.level().getGameTime();
            if (hirer != null && now0 - k.chestFullWarned > 6000 && !Chests.sources(lv, spots).isEmpty()) {
                k.chestFullWarned = now0;
                hirer.sendSystemMessage(Component.translatable("mca_ai_expansion.work.chest.full", v.getName()).withStyle(ChatFormatting.GOLD));
            }
            k.delivering = false;
            return; // all full (or not loaded): keep it for now
        }
        BlockPos c = to.at();
        net.minecraft.world.Container chest = to.c();
        k.delivering = true;
        boolean there = v.blockPosition().closerThan(c, 3);
        if (!there && to.room()) {
            there = VillageStorage.at(lv, c).map(st -> st.containers().stream().anyMatch(q -> v.blockPosition().closerThan(q, 3))).orElse(false);
        }
        if (!there) {
            Travel.walk(v, c, 0.6F, 2);
            return;
        }
        var inv = v.getInventory();
        boolean full = false;
        for (Map.Entry<String, Integer> e : new ArrayList<>(k.owed.entrySet())) {
            Item item = BuiltInRegistries.ITEM.get(ResourceLocation.parse(e.getKey()));
            int left = e.getValue();
            for (int i = 0; i < inv.getContainerSize() && left > 0; i++) {
                ItemStack s = inv.getItem(i);
                if (!s.is(item)) {
                    continue;
                }
                ItemStack part = s.split(Math.min(left, s.getCount()));
                int n = part.getCount();
                ItemStack rest = addTo(chest, part);
                if (!rest.isEmpty()) {
                    s.grow(rest.getCount()); // no room: keep it
                    full = true;
                }
                left -= n - rest.getCount();
                if (!rest.isEmpty()) {
                    break;
                }
            }
            int stillOwed = Math.min(left, countOf(inv, item));
            if (stillOwed <= 0) {
                k.owed.remove(e.getKey());
            } else {
                k.owed.put(e.getKey(), stillOwed);
            }
        }
        chest.setChanged();
        v.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
        // this one is full: carry on to the next chest with room (all full: warned above on the next look)
        k.delivering = full && !k.owed.isEmpty();
        dirty = true;
    }

    private static int countOf(net.minecraft.world.Container c, Item item) {
        int n = 0;
        for (int i = 0; i < c.getContainerSize(); i++) {
            if (c.getItem(i).is(item)) {
                n += c.getItem(i).getCount();
            }
        }
        return n;
    }

    private static ItemStack addTo(net.minecraft.world.Container c, ItemStack s) {
        for (int i = 0; i < c.getContainerSize() && !s.isEmpty(); i++) {
            ItemStack here = c.getItem(i);
            if (here.isEmpty()) {
                c.setItem(i, s.copy());
                return ItemStack.EMPTY;
            }
            if (ItemStack.isSameItemSameComponents(here, s) && here.getCount() < here.getMaxStackSize()) {
                int t = Math.min(s.getCount(), here.getMaxStackSize() - here.getCount());
                here.grow(t);
                s.shrink(t);
            }
        }
        return s;
    }

    private static void handOver(VillagerEntityMCA v, ServerPlayer p, Contract k) {
        var inv = v.getInventory();
        List<String> given = new ArrayList<>();
        for (Map.Entry<String, Integer> e : new ArrayList<>(k.owed.entrySet())) {
            Item item = BuiltInRegistries.ITEM.get(ResourceLocation.parse(e.getKey()));
            int left = e.getValue(), moved = 0;
            boolean noRoom = false;
            for (int i = 0; i < inv.getContainerSize() && left > 0 && !noRoom; i++) {
                ItemStack s = inv.getItem(i);
                if (s.is(item)) {
                    int want = Math.min(left, s.getCount());
                    int fit = Math.min(want, Tools.roomFor(p.getInventory(), s)); // never rely on add(): in creative it deletes what does not fit
                    if (fit > 0) {
                        p.getInventory().add(s.split(fit));
                        left -= fit;
                        moved += fit;
                    }
                    if (fit < want) {
                        noRoom = true; // the rest stays with the villager, still theirs
                    }
                }
            }
            int stillOwed = Math.min(left, countOf(inv, item)); // what is gone (eaten, lost) is not owed forever
            if (stillOwed <= 0) {
                k.owed.remove(e.getKey());
            } else {
                k.owed.put(e.getKey(), stillOwed);
            }
            if (moved > 0) {
                given.add(moved + " " + new ItemStack(item).getHoverName().getString());
            }
            if (noRoom) {
                long now = v.level().getGameTime();
                if (now - k.fullWarned > 1200) {
                    k.fullWarned = now;
                    p.displayClientMessage(Component.translatable("mca_ai_expansion.work.full", v.getName()).withStyle(ChatFormatting.GOLD), false);
                }
                break;
            }
        }
        dirty = true;
        if (!given.isEmpty()) {
            v.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
            p.displayClientMessage(Component.translatable("mca_ai_expansion.work.handed", v.getName(), String.join(", ", given)).withStyle(ChatFormatting.GREEN), true);
        }
    }

    /** For the prompt: the paid work the villager is doing, or "". */
    public static String describe(VillagerEntityMCA v) {
        Contract k = CONTRACTS.get(v.getUUID().toString());
        if (k == null) {
            return "";
        }
        int items = k.owed.values().stream().mapToInt(Integer::intValue).sum();
        String what = k.chore.toLowerCase(java.util.Locale.ROOT).replace("prospect", "mining").replace("chop", "chopping").replace("harvest", "harvesting")
                .replace("fish", "fishing").replace("hunt", "hunting");
        return (k.working ? "You were hired by " + k.playerName + " (paid) for " + what + " around " + BlockPos.of(k.anchor).toShortString() + ", about "
                + Math.max(1, k.ticksLeft / 1200) + " minutes of work left. "
                + (k.noTool ? "Your tool wore out, so you stopped; the time left waits until they give you another (" + missingTool(v, Chore.valueOf(k.chore)) + "). " : "") : "You finished paid work for " + k.playerName + ". ")
                + (items > 0 ? "What you gathered for them (" + items + " items) is theirs, not yours; " : "")
                + (k.chest != null ? "their goods go into " + Chests.words((net.minecraft.server.level.ServerLevel) v.level(), spots(k)) + "." : items > 0 ? "you hand it over when they come close." : "");
    }

    // ---- saving ----

    public static synchronized void load(MinecraftServer server) {
        if (file != null) {
            return;
        }
        file = server.getWorldPath(LevelResource.ROOT).resolve("data").resolve("mca_ai_expansion_contracts.json");
        if (!Files.exists(file)) {
            return;
        }
        try {
            Map<String, Contract> data = new Gson().fromJson(Files.readString(file, StandardCharsets.UTF_8), new TypeToken<HashMap<String, Contract>>() { }.getType());
            if (data != null) {
                data.forEach((k, c) -> {
                    if (c != null && c.player != null && c.chore != null) {
                        if (c.owed == null) {
                            c.owed = new LinkedHashMap<>();
                        }
                        CONTRACTS.put(k, c);
                    }
                });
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
        try {
            com.mcaaiexpansion.Persist.write(file, new Gson().toJson(CONTRACTS));
        } catch (Exception ex) {
            McaAiExpansion.LOG.warn("Could not save paid work", ex);
        }
    }

    /** Work started again after a restart (MCA does not keep chores across restarts). */
    public static void resume(VillagerEntityMCA v) {
        Contract k = working(v);
        if (k != null && v.getVillagerBrain().getCurrentJob() == Chore.NONE && !Rest.resting(v) && v.getServer() != null
                && missingTool(v, Chore.valueOf(k.chore)).isEmpty()) {
            ServerPlayer p = v.getServer().getPlayerList().getPlayer(UUID.fromString(k.player));
            Chore c = Chore.valueOf(k.chore);
            if (p != null) {
                v.getVillagerBrain().assignJob(c, p);
                Rest.choreGivenAt(v, BlockPos.of(k.anchor));
            }
        }
    }

    /** Every contract by villager (a copy), for the town planner's Work page. */
    public static Map<UUID, Contract> all() {
        Map<UUID, Contract> out = new LinkedHashMap<>();
        CONTRACTS.forEach((k, c) -> {
            try {
                out.put(UUID.fromString(k), c);
            } catch (IllegalArgumentException ignored) {
            }
        });
        return out;
    }

    /** Called off from the town planner (the villager may not be loaded): it stops; what was gathered is still the hirer's. */
    public static boolean stop(UUID villager, String villagerName, String by) {
        Contract k = CONTRACTS.get(villager.toString());
        if (k == null || !k.working) {
            return false;
        }
        k.working = false;
        dirty = true;
        com.mcaaiexpansion.McaAiExpansion.LOG.info("[work] {} stopped its paid work for {} (called off by {} in the town planner)", villagerName, k.playerName, by);
        return true;
    }

    /** The work area's outline, for anyone who asks in the town planner. */
    public static boolean showTo(UUID villager, ServerPlayer p) {
        Contract k = CONTRACTS.get(villager.toString());
        if (k == null) {
            return false;
        }
        WorkArea.show(p, "work-c-" + villager, BlockPos.of(k.anchor), k.radius, 2400);
        return true;
    }

    public static java.util.Set<UUID> ids() {
        java.util.Set<UUID> out = new java.util.HashSet<>();
        for (String s : CONTRACTS.keySet()) {
            try {
                out.add(UUID.fromString(s));
            } catch (IllegalArgumentException ignored) {
            }
        }
        return out;
    }

    public static void forgetVillager(UUID id) {
        if (CONTRACTS.remove(id.toString()) != null) {
            dirty = true;
        }
    }

    public static synchronized void reset() {
        CONTRACTS.clear();
        file = null;
        dirty = false;
    }

    private Contracts() {
    }
}
