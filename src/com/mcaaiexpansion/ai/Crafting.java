package com.mcaaiexpansion.ai;

import com.mcaaiexpansion.McaAiExpansion;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.DiggerItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.ShearsItem;
import net.minecraft.world.item.ShieldItem;
import net.minecraft.world.item.SwordItem;
import net.minecraft.world.item.alchemy.Potion;
import net.minecraft.world.item.alchemy.PotionBrewing;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeType;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * Villagers make things of their own trade from what they carry, by the game's own recipes: a toolsmith tools, a
 * weaponsmith weapons, an armourer armour, a fletcher bows and arrows, a cleric potions (real brewing paths), a farmer,
 * butcher or fisherman food, a mason stone blocks, a shepherd wool things, a librarian books, a cartographer maps, a
 * leatherworker leather goods. Simple parts (sticks, planks) it makes on the way if it has the raw material. Nothing it
 * holds for someone else is used. What is made goes into its inventory, to give with give_item or a promise.
 */
public final class Crafting {
    public record Made(boolean ok, String item, int count, String text) {
    }

    private static final Set<String> TRADES = Set.of("toolsmith", "weaponsmith", "armorer", "fletcher", "leatherworker", "librarian", "cartographer",
            "mason", "shepherd", "farmer", "butcher", "fisherman", "cleric");
    private static final int MAX = 16, SUB_DEPTH = 2;

    public static boolean crafter(VillagerEntityMCA v) {
        return TRADES.contains(Tools.job(v)) && !v.isBaby();
    }

    /** What its trade makes, for the prompt. */
    static String tradeWords(String job) {
        return switch (job) {
            case "toolsmith" -> "tools (pickaxes, axes, shovels, hoes, shears...)";
            case "weaponsmith" -> "weapons (swords, axes, maces)";
            case "armorer" -> "armour and shields";
            case "fletcher" -> "bows, crossbows and arrows";
            case "leatherworker" -> "leather goods (leather armour, bundles, item frames)";
            case "librarian" -> "books, bookshelves and lecterns";
            case "cartographer" -> "maps, compasses and banners";
            case "mason" -> "stone blocks (bricks, polished and cut stone)";
            case "shepherd" -> "wool things (dyed wool, carpets, beds, banners)";
            case "farmer" -> "food (bread, cake, pies, cookies, stews)";
            case "butcher" -> "cooked meat and meat dishes";
            case "fisherman" -> "cooked fish, fishing rods and buckets";
            case "cleric" -> "potions (by brewing) and brewing ingredients";
            default -> "nothing";
        };
    }

    /** Crafting calls lately, villager/player -> game time: keeps the craft tool at hand while a job is under way. */
    private static final Map<String, Long> RECENT = new java.util.concurrent.ConcurrentHashMap<>();

    /** Making things came up with this player in the last 20 minutes. */
    public static boolean recent(VillagerEntityMCA v, UUID p) {
        Long at = p == null ? null : RECENT.get(v.getUUID() + "/" + p);
        return at != null && v.level().getGameTime() - at < 24000;
    }

    private static final Map<UUID, Long> MADE = new java.util.concurrent.ConcurrentHashMap<>();

    /** Something was really made by this villager since this game time. */
    public static boolean madeSince(VillagerEntityMCA v, long since) {
        Long at = MADE.get(v.getUUID());
        return at != null && at >= since;
    }

    static void mark(VillagerEntityMCA v, UUID p) {
        if (p != null) {
            if (RECENT.size() > 2048) {
                RECENT.clear();
            }
            RECENT.put(v.getUUID() + "/" + p, v.level().getGameTime());
        }
    }

    public static Made make(VillagerEntityMCA v, String what, int count) {
        return make(v, what, count, null);
    }

    /** Make count of what (server thread), for this player: what they handed over for it (materials, advance payment) may be used. */
    public static Made make(VillagerEntityMCA v, String what, int count, UUID forPlayer) {
        return make(v, what, count, forPlayer, false);
    }

    /** deliver = it brings what it made to forPlayer itself once done (asked face to face); false = it keeps it (a promise gives it). */
    public static Made make(VillagerEntityMCA v, String what, int count, UUID forPlayer, boolean deliver) {
        mark(v, forPlayer);
        if (!(v.level() instanceof ServerLevel level)) {
            return new Made(false, "", 0, "refused: not here");
        }
        String job = Tools.job(v);
        if (!crafter(v)) {
            return new Made(false, "", 0, "refused: making things is not your trade (" + job + ")");
        }
        int n = Math.max(1, Math.min(MAX, count));
        String q = ChatRouting.norm(what == null ? "" : what);
        if (job.equals("cleric") && (q.contains("potion") || potion(q) != null)) {
            return brew(v, level, q, n, forPlayer, deliver);
        }
        Item target = Quests.item(what);
        if (target == null) {
            return new Made(false, "", 0, "refused: you do not know any such thing as " + what);
        }
        List<Recipe<?>> recipes = new ArrayList<>();
        for (RecipeHolder<?> h : level.getServer().getRecipeManager().getRecipes()) {
            Recipe<?> r = h.value();
            ItemStack out = result(r, level);
            if (out.is(target) && !r.getIngredients().isEmpty() && r.getIngredients().stream().noneMatch(i -> i.test(out))) {
                recipes.add(r);
            }
        }
        recipes.sort(java.util.Comparator.comparingInt((Recipe<?> r) -> r.getType() == RecipeType.CRAFTING ? 0 : 1)); // the plain recipe first: its "missing" is the useful one
        if (recipes.isEmpty()) {
            return new Made(false, "", 0, "refused: nobody knows how to make " + name(target) + " (there is no recipe)");
        }
        Recipe<?> ofTrade = null;
        for (Recipe<?> r : recipes) {
            if (trade(job, result(r, level), r.getType())) {
                ofTrade = r;
                break;
            }
        }
        if (ofTrade == null) {
            return new Made(false, "", 0, "refused: " + name(target) + " is not your trade; you make " + tradeWords(job));
        }
        SimpleContainer inv = v.getInventory();
        List<ItemStack> sim = copy(inv);
        Map<Item, Integer> held = new java.util.HashMap<>(held(v, inv, forPlayer));
        held.put(target, Integer.MAX_VALUE); // never made from itself (planks -> vertical planks -> planks)
        int had = total(sim, target);
        List<String> missing = new ArrayList<>();
        Map<String, Integer> used = new LinkedHashMap<>();
        List<ItemStack> extra = new ArrayList<>();
        int made = 0;
        for (int i = 0; i < n; i++) {
            boolean ok = false;
            for (Recipe<?> r : recipes) {
                if (!trade(job, result(r, level), r.getType())) {
                    continue;
                }
                List<ItemStack> trial = deepCopy(sim);
                List<String> miss = new ArrayList<>();
                if (attempt(trial, held, r, level, miss, used, extra, SUB_DEPTH)) {
                    sim = trial;
                    ok = true;
                    break;
                }
                if (missing.isEmpty()) {
                    missing.addAll(miss);
                }
            }
            if (!ok) {
                break;
            }
            made = total(sim, target) + total(extra, target) - had; // what it really has more of
        }
        if (made == 0) {
            return new Made(false, "", 0, "you cannot make " + name(target) + " yet: missing " + (missing.isEmpty() ? "materials" : String.join(", ", missing))
                    + ". Tell them what you need");
        }
        commit(v, inv, sim, extra, forPlayer);
        String id = BuiltInRegistries.ITEM.getKey(target).toString();
        McaAiExpansion.LOG.info("[craft] {} made {} {} (used {})", v.getName().getString(), made, name(target), used);
        Diary.add(v, "you made " + made + " " + name(target) + " with your own hands");
        List<String> u = new ArrayList<>();
        used.forEach((k, c) -> u.add(c + " " + k));
        List<ItemStack> out = pull(inv, result(ofTrade, level), made);
        String text = CraftJobs.queue(v, forPlayer, deliver, out, made + " " + name(target) + (made < n * result(ofTrade, level).getCount() ? " (all the materials allowed)" : ""),
                "(" + String.join(", ", u) + ")");
        return new Made(true, id, made, text);
    }

    // ---- building materials ----

    /** stripped item -> the log or wood it is stripped from, from the game's own list */
    private static volatile Map<Item, Item> UNSTRIPPED;

    /** The log (or wood, stem...) this is the stripped one of; null if it is not a stripped one. */
    private static Item unstripped(Item target) {
        Map<Item, Item> m = UNSTRIPPED;
        if (m == null) {
            m = new java.util.HashMap<>();
            for (net.minecraft.world.level.block.Block b : BuiltInRegistries.BLOCK) {
                net.minecraft.world.level.block.state.BlockState st = net.minecraft.world.item.AxeItem.getAxeStrippingState(b.defaultBlockState());
                if (st != null && b.asItem() != net.minecraft.world.item.Items.AIR && st.getBlock().asItem() != net.minecraft.world.item.Items.AIR) {
                    m.putIfAbsent(st.getBlock().asItem(), b.asItem());
                }
            }
            UNSTRIPPED = m;
        }
        Item from = m.get(target);
        if (from != null) {
            return from;
        }
        // modded wood stripped in its own way: the same name without "stripped_", if both are logs
        net.minecraft.resources.ResourceLocation id = BuiltInRegistries.ITEM.getKey(target);
        if (!id.getPath().startsWith("stripped_")) {
            return null;
        }
        Item plain = BuiltInRegistries.ITEM.getOptional(id.withPath(id.getPath().substring(9))).orElse(null);
        return plain != null && new ItemStack(plain).is(net.minecraft.tags.ItemTags.LOGS) && new ItemStack(target).is(net.minecraft.tags.ItemTags.LOGS) ? plain : null;
    }

    /** item -> the crafting-table and stonecutter recipes that make it (rebuilt when the recipes reload) */
    private static final Map<Item, List<Recipe<?>>> BUILD_RECIPES = new java.util.concurrent.ConcurrentHashMap<>();
    private static Object buildRecipesOf;

    private static List<Recipe<?>> buildRecipes(ServerLevel level, Item target) {
        Object mgr = level.getServer().getRecipeManager();
        if (mgr != buildRecipesOf) {
            BUILD_RECIPES.clear();
            buildRecipesOf = mgr;
        }
        return BUILD_RECIPES.computeIfAbsent(target, t -> {
            List<Recipe<?>> out = new ArrayList<>();
            for (RecipeHolder<?> h : level.getServer().getRecipeManager().getRecipes()) {
                Recipe<?> r = h.value();
                if (r.getType() != RecipeType.CRAFTING && r.getType() != RecipeType.STONECUTTING) {
                    continue;
                }
                ItemStack res = result(r, level);
                if (res.is(t) && !r.getIngredients().isEmpty() && r.getIngredients().stream().noneMatch(i -> i.test(res))) {
                    out.add(r);
                }
            }
            // the stonecutter first: one stone makes a wall or two slabs directly, no stone bricks in between
            out.sort(java.util.Comparator.comparingInt((Recipe<?> r) -> r.getType() == RecipeType.STONECUTTING ? 0 : 1));
            return out;
        });
    }

    /**
     * Building materials made on the spot, by any builder: what a build needs (planks, stairs, slabs, doors, fences,
     * trapdoors, buttons, stone bricks, walls...) from what the builder carries and the materials chest, by the real
     * crafting-table and stonecutter recipes (planks and sticks made on the way from logs). keep: items the build still
     * needs as they are, never used up for something else. Makes up to want; commit=false only works out how many it
     * could. Made items go into the builder's pockets (then the chest, then at its feet). Returns how many (0 = can't).
     */
    public static int forBuild(VillagerEntityMCA v, net.minecraft.world.Container chest, Item target, int want, Map<Item, Integer> keep, boolean commit) {
        if (!(v.level() instanceof ServerLevel level) || want <= 0) {
            return 0;
        }
        List<Recipe<?>> recipes = buildRecipes(level, target);
        Item unstripped = unstripped(target);
        if (recipes.isEmpty() && unstripped == null) {
            return 0;
        }
        SimpleContainer inv = v.getInventory();
        int invSize = inv.getContainerSize(), chestSize = chest == null ? 0 : chest.getContainerSize();
        // everything there merged into one stack per kind (a storage room is thousands of slots; copying them all for
        // every try made building a tenth of the server's time), plus room for what gets made on the way
        List<ItemStack> sim = new ArrayList<>();
        for (int i = 0; i < invSize + chestSize; i++) {
            ItemStack st = i < invSize ? inv.getItem(i) : chest.getItem(i - invSize);
            if (st.isEmpty()) {
                continue;
            }
            boolean merged = false;
            for (ItemStack m : sim) {
                if (ItemStack.isSameItemSameComponents(m, st)) {
                    m.grow(st.getCount());
                    merged = true;
                    break;
                }
            }
            if (!merged) {
                sim.add(st.copy());
            }
        }
        List<ItemStack> before = deepCopy(sim);
        for (int i = 0; i < 64; i++) {
            sim.add(ItemStack.EMPTY);
        }
        // what the build needs as it is stays untouched, but only what is there already: planks made from logs on the
        // way to stairs are free to use even if the build also needs planks (else nothing made from logs ever gets made)
        Map<Item, Integer> have = new java.util.HashMap<>();
        for (ItemStack st : sim) {
            if (!st.isEmpty()) {
                have.merge(st.getItem(), st.getCount(), Integer::sum);
            }
        }
        Map<Item, Integer> held = new java.util.HashMap<>();
        keep.forEach((it, n) -> {
            int there = have.getOrDefault(it, 0);
            if (there > 0) {
                held.put(it, Math.min(n, there));
            }
        });
        // never made from itself: with Quark, planks -> vertical planks -> planks "made" 64 planks and gained 2
        held.put(target, Integer.MAX_VALUE);
        int had = total(sim, target);
        Map<String, Integer> used = new LinkedHashMap<>();
        List<ItemStack> extra = new ArrayList<>();
        int made = 0;
        for (int round = 0; round < 64 && made < want; round++) {
            boolean ok = false;
            if (unstripped != null && take(sim, held, st -> st.is(unstripped), used, extra)) {
                add(sim, new ItemStack(target), extra); // a log the build doesn't need as it is, stripped (no axe needed, as with dirt for paths)
                made = total(sim, target) + total(extra, target) - had;
                continue;
            }
            for (Recipe<?> r : recipes) {
                List<ItemStack> trial = deepCopy(sim);
                if (attempt(trial, held, r, level, new ArrayList<>(), used, extra, SUB_DEPTH)) {
                    sim = trial;
                    made = total(sim, target) + total(extra, target) - had; // what there really is more of
                    ok = true;
                    break;
                }
            }
            if (!ok) {
                break;
            }
        }
        if (made == 0 || !commit) {
            return made;
        }
        // the difference per kind, applied to the real slots: used up from the builder's pockets first, then the chests;
        // what was made goes into its pockets (then the chests, then at its feet)
        List<ItemStack> kinds = new ArrayList<>();
        for (ItemStack st : before) {
            kinds.add(st.copyWithCount(1));
        }
        for (ItemStack st : sim) {
            if (!st.isEmpty() && kinds.stream().noneMatch(k -> ItemStack.isSameItemSameComponents(k, st))) {
                kinds.add(st.copyWithCount(1));
            }
        }
        for (ItemStack k : kinds) {
            int was = 0, now = 0;
            for (ItemStack st : before) {
                if (ItemStack.isSameItemSameComponents(st, k)) {
                    was += st.getCount();
                }
            }
            for (ItemStack st : sim) {
                if (!st.isEmpty() && ItemStack.isSameItemSameComponents(st, k)) {
                    now += st.getCount();
                }
            }
            int left = was - now;
            for (int i = 0; i < invSize + chestSize && left > 0; i++) {
                ItemStack st = i < invSize ? inv.getItem(i) : chest.getItem(i - invSize);
                if (!st.isEmpty() && ItemStack.isSameItemSameComponents(st, k)) {
                    int n = Math.min(left, st.getCount());
                    st.shrink(n);
                    left -= n;
                    if (st.isEmpty()) {
                        if (i < invSize) {
                            inv.setItem(i, ItemStack.EMPTY);
                        } else {
                            chest.setItem(i - invSize, ItemStack.EMPTY);
                        }
                    }
                }
            }
            for (int more = now - was; more > 0; ) {
                int n = Math.min(more, k.getMaxStackSize());
                extra.add(0, k.copyWithCount(n));
                more -= n;
            }
        }
        inv.setChanged();
        if (chest != null) {
            chest.setChanged();
        }
        for (ItemStack e : extra) {
            ItemStack rest = inv.addItem(e);
            if (!rest.isEmpty() && chest != null) {
                for (int i = 0; i < chestSize && !rest.isEmpty(); i++) {
                    ItemStack here = chest.getItem(i);
                    if (here.isEmpty()) {
                        chest.setItem(i, rest.copy());
                        rest.setCount(0);
                    }
                }
            }
            if (!rest.isEmpty()) {
                v.spawnAtLocation(rest);
            }
        }
        McaAiExpansion.LOG.info("[build] {} made {} {} for the build (used {})", v.getName().getString(), made, name(target), used);
        return made;
    }

    // ---- crafting ----

    private static boolean craftOnce(List<ItemStack> sim, Map<Item, Integer> held, Recipe<?> r, ServerLevel level, List<String> missing,
                                     Map<String, Integer> used, List<ItemStack> extra, int depth) {
        for (Ingredient ing : r.getIngredients()) {
            if (ing.isEmpty()) {
                continue;
            }
            if (!take(sim, held, ing, used, extra)) {
                if (depth > 0 && sub(sim, held, ing, level, used, extra, depth - 1) && take(sim, held, ing, used, extra)) {
                    continue;
                }
                ItemStack[] opts = ing.getItems();
                missing.add(opts.length == 0 ? "something" : name(opts[0].getItem()) + (opts.length > 1 ? " (or similar)" : ""));
                return false;
            }
        }
        add(sim, result(r, level).copy(), extra);
        return true;
    }

    /** craftOnce on a copy of sim, where a try that fails leaves nothing behind in used and extra either. */
    private static boolean attempt(List<ItemStack> trial, Map<Item, Integer> held, Recipe<?> r, ServerLevel level, List<String> missing,
                                   Map<String, Integer> used, List<ItemStack> extra, int depth) {
        Map<String, Integer> u = new LinkedHashMap<>(used);
        List<ItemStack> x = new ArrayList<>(extra);
        if (!craftOnce(trial, held, r, level, missing, u, x, depth)) {
            return false;
        }
        used.clear();
        used.putAll(u);
        extra.clear();
        extra.addAll(x);
        return true;
    }

    /** Make one of an ingredient from what it has (sticks from planks, planks from logs), any trade. */
    private static boolean sub(List<ItemStack> sim, Map<Item, Integer> held, Ingredient need, ServerLevel level, Map<String, Integer> used,
                               List<ItemStack> extra, int depth) {
        java.util.Set<Recipe<?>> tried = new java.util.HashSet<>();
        for (ItemStack opt : need.getItems()) {
          for (Recipe<?> r : craftingMaking(level, opt.getItem())) {
            if (!tried.add(r)) {
                continue;
            }
            ItemStack out = result(r, level);
            if (out.isEmpty() || !need.test(out)) {
                continue;
            }
            List<ItemStack> trial = deepCopy(sim);
            if (attempt(trial, held, r, level, new ArrayList<>(), used, extra, depth)) {
                for (int i = 0; i < sim.size(); i++) {
                    sim.set(i, trial.get(i));
                }
                return true;
            }
          }
        }
        return false;
    }

    /** item -> the crafting-table recipes that make it (rebuilt when the recipes reload) */
    private static final Map<Item, List<Recipe<?>>> CRAFTING_BY_OUTPUT = new java.util.concurrent.ConcurrentHashMap<>();
    private static volatile Object craftingByOutputOf;

    private static List<Recipe<?>> craftingMaking(ServerLevel level, Item item) {
        Object mgr = level.getServer().getRecipeManager();
        if (mgr != craftingByOutputOf) {
            synchronized (CRAFTING_BY_OUTPUT) {
                if (mgr != craftingByOutputOf) {
                    CRAFTING_BY_OUTPUT.clear();
                    for (RecipeHolder<?> h : level.getServer().getRecipeManager().getRecipes()) {
                        Recipe<?> r = h.value();
                        if (r.getType() != RecipeType.CRAFTING) {
                            continue;
                        }
                        ItemStack out = result(r, level);
                        if (!out.isEmpty()) {
                            CRAFTING_BY_OUTPUT.computeIfAbsent(out.getItem(), x -> new ArrayList<>()).add(r);
                        }
                    }
                    craftingByOutputOf = mgr;
                }
            }
        }
        return CRAFTING_BY_OUTPUT.getOrDefault(item, List.of());
    }

    private static boolean take(List<ItemStack> sim, Map<Item, Integer> held, Predicate<ItemStack> ok, Map<String, Integer> used, List<ItemStack> extra) {
        for (ItemStack s : sim) {
            if (!s.isEmpty() && ok.test(s) && total(sim, s.getItem()) > held.getOrDefault(s.getItem(), 0)) {
                ItemStack one = s.copyWithCount(1);
                s.shrink(1);
                used.merge(name(one.getItem()), 1, Integer::sum);
                if (one.hasCraftingRemainingItem()) {
                    add(sim, one.getCraftingRemainingItem(), extra); // the bucket back from milk, the bottle from honey
                }
                return true;
            }
        }
        return false;
    }

    // ---- brewing ----

    private static Made brew(VillagerEntityMCA v, ServerLevel level, String q, int n, UUID forPlayer, boolean deliver) {
        Holder<Potion> want = potion(q);
        if (want == null) {
            return new Made(false, "", 0, "refused: you do not know a potion called " + q);
        }
        Item kind = q.contains("lingering") ? Items.LINGERING_POTION : q.contains("splash") ? Items.SPLASH_POTION : Items.POTION;
        PotionBrewing brewing = level.potionBrewing();
        SimpleContainer inv = v.getInventory();
        List<ItemStack> sim = copy(inv);
        Map<Item, Integer> held = held(v, inv, forPlayer);
        List<Item> have = new ArrayList<>();
        for (ItemStack s : sim) {
            if (!s.isEmpty() && brewing.isIngredient(s) && !have.contains(s.getItem())) {
                have.add(s.getItem());
            }
        }
        List<Item> path = path(brewing, have, want, kind);
        if (path == null) {
            List<Item> all = new ArrayList<>();
            for (Item it : BuiltInRegistries.ITEM) {
                if (brewing.isIngredient(new ItemStack(it))) {
                    all.add(it);
                }
            }
            List<Item> needs = path(brewing, all, want, kind);
            List<String> words = new ArrayList<>();
            if (needs != null) {
                for (Item it : needs) {
                    if (!have.contains(it)) {
                        words.add(name(it));
                    }
                }
            }
            return new Made(false, "", 0, "you cannot brew that yet" + (words.isEmpty() ? "" : ": you need " + String.join(", ", words)) + ". Tell them what you need");
        }
        int made = 0;
        Map<String, Integer> used = new LinkedHashMap<>();
        List<ItemStack> extra = new ArrayList<>();
        while (made < n) {
            int bottles = count(sim, held, s -> s.is(Items.GLASS_BOTTLE) || s.is(Items.POTION) && s.get(DataComponents.POTION_CONTENTS) != null
                    && s.get(DataComponents.POTION_CONTENTS).is(Potions.WATER));
            int batch = Math.min(3, Math.min(n - made, bottles));
            if (batch <= 0) {
                break;
            }
            List<ItemStack> trial = deepCopy(sim);
            boolean ok = true;
            for (Item it : path) {
                ok &= take(trial, held, s -> s.is(it), used, extra);
            }
            for (int b = 0; b < batch && ok; b++) {
                ok = take(trial, held, s -> s.is(Items.GLASS_BOTTLE) || s.is(Items.POTION) && s.get(DataComponents.POTION_CONTENTS) != null
                        && s.get(DataComponents.POTION_CONTENTS).is(Potions.WATER), used, extra);
            }
            if (!ok) {
                break;
            }
            add(trial, PotionContents.createItemStack(kind, want).copyWithCount(batch), extra);
            sim = trial;
            made += batch;
        }
        if (made == 0) {
            return new Made(false, "", 0, "you cannot brew that yet: you need glass bottles (or water bottles) and one of each ingredient: "
                    + String.join(", ", path.stream().map(Crafting::name).toList()) + ". Tell them what you need");
        }
        commit(v, inv, sim, extra, forPlayer);
        String pname = PotionContents.createItemStack(kind, want).getHoverName().getString();
        McaAiExpansion.LOG.info("[craft] {} brewed {} {} (used {})", v.getName().getString(), made, pname, used);
        Diary.add(v, "you brewed " + made + " " + pname);
        List<ItemStack> out = pull(inv, PotionContents.createItemStack(kind, want), made);
        return new Made(true, BuiltInRegistries.ITEM.getKey(kind).toString(), made, CraftJobs.queue(v, forPlayer, deliver, out, made + " " + pname, "(" + used + ")"));
    }

    /** The ingredients, in order, from a water bottle to the wanted potion with what is available; null if none. */
    private static List<Item> path(PotionBrewing brewing, List<Item> have, Holder<Potion> want, Item kind) {
        record Node(ItemStack stack, List<Item> path) {
        }
        ArrayDeque<Node> queue = new ArrayDeque<>();
        queue.add(new Node(PotionContents.createItemStack(Items.POTION, Potions.WATER), List.of()));
        Set<String> seen = new HashSet<>();
        while (!queue.isEmpty()) {
            Node at = queue.poll();
            PotionContents pc = at.stack().get(DataComponents.POTION_CONTENTS);
            if (pc != null && pc.is(want) && at.stack().is(kind)) {
                return at.path();
            }
            if (at.path().size() >= 5) {
                continue;
            }
            for (Item it : have) {
                ItemStack ing = new ItemStack(it);
                if (brewing.hasMix(at.stack(), ing)) {
                    ItemStack next = brewing.mix(ing, at.stack().copy());
                    PotionContents npc = next.get(DataComponents.POTION_CONTENTS);
                    String key = BuiltInRegistries.ITEM.getKey(next.getItem()) + "/" + (npc == null ? "" : npc.potion().map(h -> h.getRegisteredName()).orElse(""));
                    if (seen.add(key)) {
                        List<Item> p = new ArrayList<>(at.path());
                        p.add(it);
                        queue.add(new Node(next, p));
                    }
                }
            }
        }
        return null;
    }

    /** "healing", "strong healing", "potion of swiftness" -> the potion, or null. */
    private static Holder<Potion> potion(String q) {
        String w = q.replace("potions", "").replace("potion", "").replace(" of ", " ").replace("splash", "").replace("lingering", "").replace("a ", " ").trim()
                .replaceAll("\\s+", "_");
        if (w.isEmpty()) {
            return null;
        }
        Holder<Potion> best = null;
        for (Potion p : BuiltInRegistries.POTION) {
            String path = BuiltInRegistries.POTION.getKey(p).getPath();
            if (path.equals(w)) {
                return BuiltInRegistries.POTION.wrapAsHolder(p);
            }
            if (best == null && (path.endsWith(w) || path.contains(w))) {
                best = BuiltInRegistries.POTION.wrapAsHolder(p);
            }
        }
        return best;
    }

    // ---- what each trade makes ----

    static boolean trade(String job, ItemStack out, RecipeType<?> type) {
        Item it = out.getItem();
        String p = BuiltInRegistries.ITEM.getKey(it).getPath();
        boolean food = out.has(DataComponents.FOOD);
        return switch (job) {
            case "toolsmith" -> it instanceof DiggerItem || it instanceof ShearsItem || p.matches(".*(pickaxe|shovel|_axe|_hoe|shears|flint_and_steel|bucket|clock|compass|chain|lantern|anvil).*");
            case "weaponsmith" -> it instanceof SwordItem || p.matches(".*(sword|_axe|mace|trident|dagger|spear).*");
            case "armorer" -> it instanceof ArmorItem || it instanceof ShieldItem || p.matches(".*(helmet|chestplate|leggings|boots|shield).*");
            case "fletcher" -> p.matches(".*(arrow|bow|crossbow|target).*");
            case "leatherworker" -> p.matches(".*(leather|saddle|bundle|item_frame).*");
            case "librarian" -> p.matches(".*(book|lectern|paper|bookshelf).*");
            case "cartographer" -> p.matches(".*(map|banner|compass|item_frame|paper).*");
            case "mason" -> !food && (type == RecipeType.STONECUTTING || p.matches(".*(stone|brick|deepslate|tuff|terracotta|quartz|polished|chiseled|sandstone|prismarine|blackstone|basalt|granite|diorite|andesite|concrete|calcite|mud|slab|stairs|wall).*"));
            case "shepherd" -> p.matches(".*(wool|carpet|_bed|banner|loom).*");
            case "farmer" -> food || p.matches(".*(cake|bread|cookie|pie|stew|composter|hay_block).*");
            case "butcher" -> food && p.matches(".*(cooked|steak|porkchop|mutton|chicken|rabbit|beef|stew|meat|sausage|jerky|bacon|ham).*");
            case "fisherman" -> food && p.matches(".*(cod|salmon|fish|squid|crab|shrimp).*") || p.matches(".*(fishing_rod|bucket).*");
            case "cleric" -> p.matches(".*(potion|glistering|golden_carrot|fermented_spider_eye|magma_cream|blaze_powder|ender_eye|glass_bottle).*");
            default -> false;
        };
    }

    // ---- helpers ----

    private static ItemStack result(Recipe<?> r, ServerLevel level) {
        try {
            ItemStack s = r.getResultItem(level.registryAccess());
            return s == null ? ItemStack.EMPTY : s;
        } catch (Throwable t) {
            return ItemStack.EMPTY;
        }
    }

    private static List<ItemStack> copy(SimpleContainer inv) {
        List<ItemStack> out = new ArrayList<>();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            out.add(inv.getItem(i).copy());
        }
        return out;
    }

    private static List<ItemStack> deepCopy(List<ItemStack> sim) {
        List<ItemStack> out = new ArrayList<>();
        for (ItemStack s : sim) {
            out.add(s.copy());
        }
        return out;
    }

    /** What it holds for others (deals, builds), per item: never used up. */
    private static Map<Item, Integer> held(VillagerEntityMCA v, SimpleContainer inv, UUID forPlayer) {
        Map<Item, Integer> out = new HashMap<>();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (!s.isEmpty() && !out.containsKey(s.getItem())) {
                int theirs = forPlayer == null ? 0 : Deals.held(v, forPlayer, s.getItem()) + Deals.prepaid(v, forPlayer, s.getItem());
                out.put(s.getItem(), Math.max(0, Deals.heldTotal(v, s) - theirs));
            }
        }
        return out;
    }

    private static int total(List<ItemStack> sim, Item it) {
        int n = 0;
        for (ItemStack s : sim) {
            if (s.is(it)) {
                n += s.getCount();
            }
        }
        return n;
    }

    private static int count(List<ItemStack> sim, Map<Item, Integer> held, Predicate<ItemStack> ok) {
        Map<Item, Integer> per = new HashMap<>();
        for (ItemStack s : sim) {
            if (!s.isEmpty() && ok.test(s)) {
                per.merge(s.getItem(), s.getCount(), Integer::sum);
            }
        }
        int n = 0;
        for (Map.Entry<Item, Integer> e : per.entrySet()) {
            n += Math.max(0, e.getValue() - held.getOrDefault(e.getKey(), 0));
        }
        return n;
    }

    private static void add(List<ItemStack> sim, ItemStack stack, List<ItemStack> extra) {
        ItemStack s = stack.copy();
        for (ItemStack here : sim) {
            if (s.isEmpty()) {
                return;
            }
            if (!here.isEmpty() && ItemStack.isSameItemSameComponents(here, s) && here.getCount() < here.getMaxStackSize()) {
                int move = Math.min(s.getCount(), here.getMaxStackSize() - here.getCount());
                here.grow(move);
                s.shrink(move);
            }
        }
        for (int i = 0; i < sim.size() && !s.isEmpty(); i++) {
            if (sim.get(i).isEmpty()) {
                sim.set(i, s.copy());
                s.setCount(0);
            }
        }
        if (!s.isEmpty()) {
            extra.add(s); // no room: dropped at its feet
        }
    }

    private static void commit(VillagerEntityMCA v, SimpleContainer inv, List<ItemStack> sim, List<ItemStack> extra, UUID forPlayer) {
        MADE.put(v.getUUID(), v.level().getGameTime());
        if (forPlayer != null) {
            Map<Item, Integer> before = new HashMap<>(), after = new HashMap<>();
            for (int i = 0; i < inv.getContainerSize(); i++) {
                ItemStack s = inv.getItem(i);
                if (!s.isEmpty()) {
                    before.merge(s.getItem(), s.getCount(), Integer::sum);
                }
            }
            for (ItemStack s : sim) {
                if (!s.isEmpty()) {
                    after.merge(s.getItem(), s.getCount(), Integer::sum);
                }
            }
            before.forEach((it, was) -> {
                int gone = was - after.getOrDefault(it, 0);
                if (gone > 0) {
                    int paid = Math.min(gone, Deals.prepaid(v, forPlayer, it));
                    Deals.usePrepaid(v, forPlayer, it, paid);
                    Deals.release(v, forPlayer, it, Math.min(gone - paid, Deals.held(v, forPlayer, it)));
                }
            });
        }
        for (int i = 0; i < inv.getContainerSize(); i++) {
            inv.setItem(i, sim.get(i));
        }
        for (ItemStack s : extra) {
            v.level().addFreshEntity(new ItemEntity(v.level(), v.getX(), v.getY() + 0.5, v.getZ(), s));
        }
    }

    /** Take what was just made back out of the inventory (the same item, components and all), to finish at the workstation. */
    private static List<ItemStack> pull(SimpleContainer inv, ItemStack like, int count) {
        List<ItemStack> out = new ArrayList<>();
        int left = count;
        for (int i = inv.getContainerSize() - 1; i >= 0 && left > 0; i--) {
            ItemStack s = inv.getItem(i);
            if (!s.isEmpty() && ItemStack.isSameItemSameComponents(s, like)) {
                int take = Math.min(left, s.getCount());
                ItemStack part = s.split(take);
                inv.setItem(i, s.isEmpty() ? ItemStack.EMPTY : s);
                left -= take;
                if (part.getMaxStackSize() == 1) {
                    out.add(part);
                } else {
                    boolean merged = false;
                    for (ItemStack o : out) {
                        if (ItemStack.isSameItemSameComponents(o, part) && o.getCount() + part.getCount() <= o.getMaxStackSize()) {
                            o.grow(part.getCount());
                            merged = true;
                            break;
                        }
                    }
                    if (!merged) {
                        out.add(part);
                    }
                }
            }
        }
        return out;
    }

    static String name(Item it) {
        return new ItemStack(it).getHoverName().getString().toLowerCase(Locale.ROOT);
    }

    private Crafting() {
    }
}
