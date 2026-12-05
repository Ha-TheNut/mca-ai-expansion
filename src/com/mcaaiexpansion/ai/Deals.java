package com.mcaaiexpansion.ai;

import com.mcaaiexpansion.McaAiExpansion;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Things handed to a villager for a deal are not gifts, so they give no hearts. Payment handed over in advance (emeralds
 * for a job) is the villager's own at once and counts toward the price of the deal, so the player is not charged again.
 * A tool handed over for the job (anything with durability) is only lent: it stays the player's and goes back with the
 * goods when paid work ends, or whenever the player asks. A real gift (nothing being negotiated, or the player says it is
 * a gift) is the villager's own and earns hearts as before.
 */
public final class Deals {
    private static final long EXPECT_TICKS = 6000;  // 5 minutes after deal talk
    private static final long GIFT_SAID_TICKS = 2400;
    private static final Pattern PAY_TALK = Pattern.compile(".*\\b(pay|pays|paid|paying|payment|wages?|price|cost|costs|hire|hiring|job|work|chop\\w*|harvest\\w*"
            + "|farm\\w*|fish\\w*|mine|mining|deal|trade|barter|swap|exchange|in return|for the (job|work)|borrow|lend|lent|use this|so you can|need (a|an|the)"
            + "|here s your|heres your|here is your|here you go|emeralds?|diamonds?)\\b.*");
    private static final Pattern GIFT_TALK = Pattern.compile(".*\\b(gift|gifts|present|presents|keep it|keep them|yours to keep|for you to keep|no strings|free of charge"
            + "|nothing in return|dont need anything|don t need anything)\\b.*");

    private static final Map<String, Long> EXPECT = new ConcurrentHashMap<>();
    private static final Map<String, Long> GIFT_SAID = new ConcurrentHashMap<>();
    /** villager|player -> item id -> count lent by that player (tools) */
    private static final Map<String, Map<String, Integer>> HELD = new ConcurrentHashMap<>();
    /** villager|player -> item id -> count paid in advance by that player, not yet used up by a deal */
    private static final Map<String, Map<String, Integer>> PREPAID = new ConcurrentHashMap<>();

    /** Tools, weapons and armour handed over for a job are lent; everything else is payment. */
    public static boolean lends(ItemStack stack) {
        return stack.isDamageableItem();
    }

    private static String key(VillagerEntityMCA v, UUID p) {
        return v.getUUID() + "|" + p;
    }

    /** A player message to this villager: deal talk opens a window in which handed items are part of the deal. */
    public static void heard(VillagerEntityMCA v, ServerPlayer p, String msg) {
        String m = " " + ChatRouting.norm(msg) + " ";
        long now = v.level().getGameTime();
        if (GIFT_TALK.matcher(m).matches()) {
            GIFT_SAID.put(key(v, p.getUUID()), now);
            EXPECT.remove(key(v, p.getUUID()));
        } else if (PAY_TALK.matcher(m).matches()) {
            expect(v, p.getUUID());
        }
        if (!GIFT_TALK.matcher(m).matches() && MONEY_TALK.matcher(m).matches()) {
            payIntent(v, p.getUUID());
        }
    }

    /** Something is being negotiated with this player (an offer, a missing tool or price). */
    public static void expect(VillagerEntityMCA v, UUID p) {
        EXPECT.put(key(v, p), v.level().getGameTime() + EXPECT_TICKS);
    }

    /** Would something this player hands over now be part of a deal rather than a gift? */
    public static boolean expecting(VillagerEntityMCA v, ServerPlayer p) {
        String k = key(v, p.getUUID());
        long now = v.level().getGameTime();
        Long said = GIFT_SAID.get(k);
        if (said != null && now - said < GIFT_SAID_TICKS) {
            return false;
        }
        Long until = EXPECT.get(k);
        return until != null && until > now || Offers.open(p, v) != null || Contracts.of(v, p) != null;
    }

    private static com.mcaaiexpansion.build.Builds.Job ownBuild(VillagerEntityMCA v, UUID p) {
        return com.mcaaiexpansion.build.Builds.jobOf(v).filter(j -> p.toString().equals(j.owner)).orElse(null);
    }

    /** Handed to the builder of this player's own build: it is for the build and stays theirs (emeralds are the one exception: they are the price). */
    public static boolean forBuild(VillagerEntityMCA v, UUID p, ItemStack stack) {
        return !stack.isEmpty() && !stack.is(net.minecraft.world.item.Items.EMERALD) && ownBuild(v, p) != null;
    }

    /** Does this player's build use this item (or is it the schematic)? Then handing it over needs no talk to count as materials. */
    private static boolean buildNeeds(VillagerEntityMCA v, UUID p, ItemStack stack) {
        if (!forBuild(v, p, stack) || !(v.level() instanceof net.minecraft.server.level.ServerLevel level)) {
            return false;
        }
        return "create:schematic".equals(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString())
                || com.mcaaiexpansion.build.Builds.planItems(ownBuild(v, p), level).containsKey(stack.getItem());
    }

    /** expecting, and also true for materials the player's own build uses (unless they just said it is a gift). */
    public static boolean expecting(VillagerEntityMCA v, ServerPlayer p, ItemStack stack) {
        Long said = GIFT_SAID.get(key(v, p.getUUID()));
        if (said != null && v.level().getGameTime() - said < GIFT_SAID_TICKS) {
            return false;
        }
        return expecting(v, p) || buildNeeds(v, p.getUUID(), stack);
    }

    /** Items recorded as advance payment before materials were told apart: for the player's own build they are lent. */
    private static void materialsFromPrepaid(VillagerEntityMCA v, UUID p) {
        if (ownBuild(v, p) == null) {
            return;
        }
        Map<String, Integer> m = PREPAID.get(key(v, p));
        if (m == null) {
            return;
        }
        for (Map.Entry<String, Integer> e : new ArrayList<>(m.entrySet())) {
            if (!e.getKey().equals("minecraft:emerald")) {
                HELD.computeIfAbsent(key(v, p), k -> new LinkedHashMap<>()).merge(e.getKey(), e.getValue(), Integer::sum);
                m.remove(e.getKey());
                dirty = true;
            }
        }
        if (m.isEmpty()) {
            PREPAID.remove(key(v, p));
        }
    }

    /** Handed over for a deal: a tool or build material is lent (still the player's), anything else is payment in advance (the villager's, counted toward the price). */
    public static void hold(VillagerEntityMCA v, UUID p, ItemStack stack, int count) {
        if (count <= 0 || stack.isEmpty()) {
            return;
        }
        dirty = true;
        boolean build = forBuild(v, p, stack);
        boolean lent = build || lends(stack);
        (lent ? HELD : PREPAID).computeIfAbsent(key(v, p), k -> new LinkedHashMap<>())
                .merge(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString(), count, Integer::sum);
        expect(v, p); // the deal is clearly on
        McaAiExpansion.LOG.info("[deal] {} {} {} {} (not a gift)", v.getName().getString(), build ? "holds for the build" : lent ? "borrows" : "was paid in advance", count,
                stack.getHoverName().getString());
        if (build) {
            com.mcaaiexpansion.build.Builds.materialsArrived(v); // stopped for lack of materials: this may be what it was waiting for
        }
    }

    /** How many of this item this player paid in advance and no deal has used yet. */
    public static int prepaid(VillagerEntityMCA v, UUID p, Item item) {
        Map<String, Integer> m = PREPAID.get(key(v, p));
        return m == null ? 0 : m.getOrDefault(BuiltInRegistries.ITEM.getKey(item).toString(), 0);
    }

    /** Has this player paid in advance for something not yet agreed? */
    public static boolean prepaidAny(VillagerEntityMCA v, UUID p) {
        Map<String, Integer> m = PREPAID.get(key(v, p));
        return m != null && !m.isEmpty();
    }

    private static final Pattern MONEY_TALK = Pattern.compile(".*\\b(pay|pays|paid|paying|payment|wages?|price|cost|costs|hire|hiring|emeralds?|diamonds?"
            + "|gold|coins?|reward|in return|for a fee|how much|charge)\\b.*");
    private static final Map<String, Long> PAY_SAID = new ConcurrentHashMap<>();

    /** The player talked about paying (or a paid offer was tried): a chore now is paid work. */
    public static void payIntent(VillagerEntityMCA v, UUID p) {
        PAY_SAID.put(key(v, p), v.level().getGameTime());
    }

    /** Did this player just talk about paying, or pay in advance? A chore then is paid work, not a favour. */
    public static boolean paying(VillagerEntityMCA v, UUID p) {
        Long said = PAY_SAID.get(key(v, p));
        return prepaidAny(v, p) || said != null && v.level().getGameTime() - said < EXPECT_TICKS;
    }

    /** A prepaid item kind whose name matches (for prices named by the AI), or EMPTY. */
    public static ItemStack prepaidKind(VillagerEntityMCA v, UUID p, String name) {
        return kindIn(PREPAID.get(key(v, p)), name);
    }

    /** Advance payment used up by a deal. */
    public static void usePrepaid(VillagerEntityMCA v, UUID p, Item item, int count) {
        take(PREPAID, key(v, p), item, count);
    }

    private static ItemStack kindIn(Map<String, Integer> m, String name) {
        String want = Tools.singular(ChatRouting.norm(name));
        if (m == null || want.isEmpty()) {
            return ItemStack.EMPTY;
        }
        for (String id : m.keySet()) {
            ItemStack s = new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse(id)));
            if (Tools.singular(ChatRouting.norm(s.getHoverName().getString())).equals(want)) {
                return s;
            }
        }
        return ItemStack.EMPTY;
    }

    private static void take(Map<String, Map<String, Integer>> map, String k, Item item, int count) {
        Map<String, Integer> m = map.get(k);
        if (m == null || count <= 0) {
            return;
        }
        dirty = true;
        String id = BuiltInRegistries.ITEM.getKey(item).toString();
        int left = m.getOrDefault(id, 0) - count;
        if (left > 0) {
            m.put(id, left);
        } else {
            m.remove(id);
        }
        if (m.isEmpty()) {
            map.remove(k);
        }
    }

    /** How many of this item the villager holds for this player. */
    public static int held(VillagerEntityMCA v, UUID p, Item item) {
        Map<String, Integer> m = HELD.get(key(v, p));
        return m == null ? 0 : m.getOrDefault(BuiltInRegistries.ITEM.getKey(item).toString(), 0);
    }

    /** All the villager holds of this item for anyone (Tidy leaves them alone). */
    public static int heldTotal(VillagerEntityMCA v, ItemStack like) {
        String id = BuiltInRegistries.ITEM.getKey(like.getItem()).toString();
        String pre = v.getUUID() + "|";
        int n = 0;
        for (Map<String, Map<String, Integer>> map : List.of(HELD, PREPAID)) {
            for (Map.Entry<String, Map<String, Integer>> e : map.entrySet()) {
                if (e.getKey().startsWith(pre)) {
                    n += e.getValue().getOrDefault(id, 0);
                }
            }
        }
        return n;
    }

    /** A held item kind whose name matches (for prices named by the AI), or EMPTY. */
    public static ItemStack heldKind(VillagerEntityMCA v, UUID p, String name) {
        Map<String, Integer> m = HELD.get(key(v, p));
        String want = Tools.singular(ChatRouting.norm(name));
        if (m == null || want.isEmpty()) {
            return ItemStack.EMPTY;
        }
        for (String id : m.keySet()) {
            ItemStack s = new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse(id)));
            if (Tools.singular(ChatRouting.norm(s.getHoverName().getString())).equals(want)) {
                return s;
            }
        }
        return ItemStack.EMPTY;
    }

    /** Only 'left' of this item are still with it (the rest was eaten or used): no more than that can be held for anyone. */
    static void gone(VillagerEntityMCA v, ItemStack like, int left) {
        Item item = like.getItem();
        String id = BuiltInRegistries.ITEM.getKey(item).toString();
        String pre = v.getUUID() + "|";
        for (Map<String, Map<String, Integer>> map : List.of(PREPAID, HELD)) { // its own payment first, then what is lent
            for (String k : new ArrayList<>(map.keySet())) {
                Map<String, Integer> m = map.get(k);
                int over = heldTotal(v, like) - left;
                if (over <= 0) {
                    return;
                }
                if (k.startsWith(pre) && m != null) {
                    take(map, k, item, Math.min(over, m.getOrDefault(id, 0)));
                }
            }
        }
    }

    /** A lent thing given back. */
    public static void release(VillagerEntityMCA v, UUID p, Item item, int count) {
        take(HELD, key(v, p), item, count);
    }

    /** Everything lent by this player, emptied (at the end of paid work it goes back with the goods). */
    public static Map<String, Integer> takeAll(VillagerEntityMCA v, UUID p) {
        Map<String, Integer> m = HELD.remove(key(v, p));
        dirty = true;
        return m == null ? Map.of() : m;
    }

    /** A lent tool wore out: it is no longer the villager's to give back. */
    public static void forgetGone(VillagerEntityMCA v, UUID p) {
        Map<String, Integer> m = HELD.get(key(v, p));
        if (m == null) {
            return;
        }
        boolean changed = m.entrySet().removeIf(e -> {
            Item item = BuiltInRegistries.ITEM.get(ResourceLocation.parse(e.getKey()));
            if (v.getMainHandItem().is(item) || v.getOffhandItem().is(item)) {
                return false;
            }
            for (int i = 0; i < v.getInventory().getContainerSize(); i++) {
                if (v.getInventory().getItem(i).is(item)) {
                    return false;
                }
            }
            return true;
        });
        if (m.isEmpty()) {
            HELD.remove(key(v, p));
        }
        dirty |= changed;
    }

    /** For the prompt: advance payment and lent things from this player. */
    public static String describe(VillagerEntityMCA v, ServerPlayer p) {
        materialsFromPrepaid(v, p.getUUID());
        String who = p.getScoreboardName();
        StringBuilder sb = new StringBuilder();
        String paid = list(PREPAID.get(key(v, p.getUUID())));
        if (!paid.isEmpty()) {
            sb.append(who).append(" paid you in advance for the deal you talked about: ").append(paid)
                    .append(". It is yours, but it is their payment, not a gift: offer the agreed work or trade now (offer_work / offer_trade), or if it was for things of your trade, make them with craft (it may use what they gave); "
                            + "the price is taken from this, so they are not charged twice.");
        }
        String lent = list(HELD.get(key(v, p.getUUID())));
        if (!lent.isEmpty()) {
            sb.append(sb.length() > 0 ? " " : "").append(who).append(" lent you for the job: ").append(lent)
                    .append(". Still theirs: building materials go into their build and what is left goes back when it ends; anything else goes back when "
                            + "the paid work is done, or when they ask (give_item).");
        }
        return sb.toString();
    }

    private static String list(Map<String, Integer> m) {
        if (m == null || m.isEmpty()) {
            return "";
        }
        List<String> parts = new ArrayList<>();
        m.forEach((id, n) -> parts.add(n + " " + new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse(id))).getHoverName().getString()));
        return String.join(", ", parts);
    }

    public static void forgetVillager(UUID id) {
        String pre = id + "|";
        dirty |= HELD.keySet().removeIf(k -> k.startsWith(pre)) | PREPAID.keySet().removeIf(k -> k.startsWith(pre));
        EXPECT.keySet().removeIf(k -> k.startsWith(pre));
        GIFT_SAID.keySet().removeIf(k -> k.startsWith(pre));
    }

    // ---- saving (what is held is the player's, so it must survive a restart) ----

    private static java.nio.file.Path file;
    private static volatile boolean dirty;

    public static synchronized void load(net.minecraft.server.MinecraftServer server) {
        if (file != null) {
            return;
        }
        file = server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).resolve("data").resolve("mca_ai_expansion_deals.json");
        loadFavours();
        if (!java.nio.file.Files.exists(file)) {
            return;
        }
        try {
            Map<String, Map<String, LinkedHashMap<String, Integer>>> d = new com.google.gson.Gson().fromJson(
                    java.nio.file.Files.readString(file, java.nio.charset.StandardCharsets.UTF_8),
                    new com.google.gson.reflect.TypeToken<java.util.HashMap<String, java.util.HashMap<String, LinkedHashMap<String, Integer>>>>() { }.getType());
            if (d != null) {
                if (d.get("lent") != null) {
                    HELD.putAll(d.get("lent"));
                }
                if (d.get("prepaid") != null) {
                    PREPAID.putAll(d.get("prepaid"));
                }
            }
        } catch (Exception ex) {
            McaAiExpansion.LOG.warn("Could not read {}", file, ex);
        }
    }

    // ---- favours: unpaid chores, once every 3 days per villager and player ----

    private static final Map<String, Long> FAVOURS = new ConcurrentHashMap<>();

    /** Ticks until this villager does this player another favour (0 = may now). */
    public static long favourWait(VillagerEntityMCA v, UUID p) {
        Long at = FAVOURS.get(key(v, p));
        return at == null ? 0 : Math.max(0, at + 24000L * com.mcaaiexpansion.Config.get(com.mcaaiexpansion.Config.POLICY_FAVOUR_DAYS::get, 3) - v.level().getGameTime());
    }

    public static void favourDone(VillagerEntityMCA v, UUID p) {
        FAVOURS.put(key(v, p), v.level().getGameTime());
        dirty = true;
    }

    private static java.nio.file.Path favourFile() {
        return file == null ? null : file.resolveSibling("mca_ai_expansion_favours.json");
    }

    private static void loadFavours() {
        java.nio.file.Path f = favourFile();
        if (f == null || !java.nio.file.Files.exists(f)) {
            return;
        }
        try {
            Map<String, Long> d = new com.google.gson.Gson().fromJson(java.nio.file.Files.readString(f, java.nio.charset.StandardCharsets.UTF_8),
                    new com.google.gson.reflect.TypeToken<java.util.HashMap<String, Long>>() { }.getType());
            if (d != null) {
                FAVOURS.putAll(d);
            }
        } catch (Exception ex) {
            McaAiExpansion.LOG.warn("Could not read {}", f, ex);
        }
    }

    public static void flush(net.minecraft.server.MinecraftServer server) {
        if (!dirty || server == null) {
            return;
        }
        dirty = false;
        load(server);
        try {
            com.mcaaiexpansion.Persist.write(file, new com.google.gson.Gson().toJson(Map.of("lent", HELD, "prepaid", PREPAID)));
            com.mcaaiexpansion.Persist.write(favourFile(), new com.google.gson.Gson().toJson(FAVOURS));
        } catch (Exception ex) {
            McaAiExpansion.LOG.warn("Could not save deals", ex);
        }
    }

    public static synchronized void reset() {
        HELD.clear();
        PREPAID.clear();
        FAVOURS.clear();
        PAY_SAID.clear();
        EXPECT.clear();
        GIFT_SAID.clear();
        file = null;
        dirty = false;
    }

    private Deals() {
    }
}
