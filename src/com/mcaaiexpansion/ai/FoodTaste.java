package com.mcaaiexpansion.ai;

import com.mcaaiexpansion.McaAiExpansion;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Taste from the installed recipes. Every food is traced back to its base ingredients (wheat, beef, onion, milk...): one
 * step conversions like cooking or chopping count as the same base, so a steak is beef and onion slices are onion. A
 * villager loves one base and dislikes another, and so loves or dislikes every dish made with it; a diet (vegetarian,
 * coeliac...) rules out whole groups. Dislikes lean to divisive things (beetroot, onion, mushroom) rather than plain ones.
 */
final class FoodTaste {
    static final String[] DIETS = {"vegetarian", "vegan", "pescatarian (fish but no meat)", "coeliac (no wheat or gluten)", "lactose intolerant", "diabetic (no sweets)"};
    private static final Pattern SUGAR = Pattern.compile(".*(sugar|honey|cake|cookie|candy|sweet|chocolate|jam|syrup|ice_cream|donut|muffin|tart|pudding|caramel|toffee|"
            + "lollipop|marshmallow|fudge|pie|cupcake|brownie).*");
    private static final Pattern MEAT = Pattern.compile(".*(beef|pork|porkchop|chicken|mutton|rabbit|meat|bacon|ham|sausage|steak|chop|rib|patty|jerky|venison|hoglin|"
            + "duck|turkey|goat|lamb|veal|liver|heart|wing|drumstick|nugget|meatball|brisket|barbecue|bbq).*");
    private static final Pattern FISH = Pattern.compile(".*(cod|salmon|fish|tuna|squid|crab|shrimp|prawn|sushi|tropical|calamari|eel|clam|lobster|oyster|mussel|caviar|roe).*");
    private static final Pattern GLUTEN = Pattern.compile(".*(wheat|bread|dough|flour|pasta|noodle|cake|cookie|pie|bun|toast|pizza|dumpling|baguette|barley|rye|"
            + "waffle|pancake|cracker|biscuit|croissant|bagel|tortilla|spaghetti|lasagna|macaroni|ravioli|crust|donut|muffin|sandwich|burger|wrap).*");
    private static final Pattern DAIRY = Pattern.compile(".*(milk|cheese|butter|cream|yogurt|yoghurt|custard|ice_cream).*");
    private static final Pattern EGG = Pattern.compile(".*(egg|omelet|omelette|mayo|meringue).*");
    private static final Pattern DIVISIVE = Pattern.compile(".*(beetroot|onion|mushroom|kelp|cabbage|tomato|garlic|chili|chilli|pepper|eggplant|aubergine|olive|spinach|"
            + "radish|cucumber|ginger|celery|leek|seaweed|anchovy|liver|sprout|turnip|pumpkin|lemon|coffee|tofu|bean).*");
    private static final Pattern PLAIN = Pattern.compile(".*(wheat|potato|rice|sugar|apple|bread|carrot|honey|cocoa|corn|melon|berry|berries|egg|milk).*");
    private static final Pattern NOT_FOOD = Pattern.compile(".*(bowl|bottle|bucket|stick|paper|string|knife|salt|water|ice|snow|dust|powder|leaf|leaves|seed|sapling|"
            + "log|planks|stone|glass|iron|gold|nugget_of|coal|charcoal|book|feather|bone|slime|gunpowder|tag|clay).*");

    private static final Pattern STORAGE = Pattern.compile(".*(block|bale|crate|bag|sack|barrel|bundle|bin|basket|_box).*");
    private static Map<Item, Set<Item>> roots; // food -> its base ingredients
    private static Map<Item, Integer> bases;   // base -> how many foods use it

    /** Build the index from the server's recipes (once). */
    static synchronized void index(MinecraftServer server) {
        if (roots != null || server == null) {
            return;
        }
        Map<Item, Set<Item>> direct = new HashMap<>();
        Map<Item, Item> oneStep = new HashMap<>();
        try {
            for (RecipeHolder<?> h : server.getRecipeManager().getRecipes()) {
                Recipe<?> r = h.value();
                ItemStack out;
                try {
                    out = r.getResultItem(server.registryAccess());
                } catch (Throwable t) {
                    continue;
                }
                if (out == null || out.isEmpty()) {
                    continue;
                }
                Set<Item> in = new LinkedHashSet<>();
                for (Ingredient ing : r.getIngredients()) {
                    ItemStack[] opts = ing.getItems();
                    if (opts.length == 0 || opts.length > 4) {
                        continue; // "any meat" style tags: too broad to say it is one thing
                    }
                    for (ItemStack o : opts) {
                        if (!o.isEmpty() && !NOT_FOOD.matcher(path(o.getItem())).matches()) {
                            in.add(o.getItem());
                        }
                    }
                }
                in.remove(out.getItem());
                if (in.isEmpty()) {
                    continue;
                }
                if (in.size() == 1 && !STORAGE.matcher(path(in.iterator().next())).matches()) {
                    oneStep.putIfAbsent(out.getItem(), in.iterator().next()); // cooking, chopping, juicing: still the same base (not unpacking a block or crate)
                }
                direct.computeIfAbsent(out.getItem(), k -> new LinkedHashSet<>()).addAll(in);
            }
        } catch (Throwable t) {
            McaAiExpansion.LOG.warn("Could not read the food recipes for villager tastes", t);
        }
        Map<Item, Set<Item>> rs = new HashMap<>();
        Map<Item, Integer> count = new HashMap<>();
        for (Item it : BuiltInRegistries.ITEM) {
            if (!new ItemStack(it).has(DataComponents.FOOD)) {
                continue;
            }
            Set<Item> r = new HashSet<>();
            collect(it, direct, oneStep, r, new HashSet<>(), 0);
            rs.put(it, r);
            for (Item b : r) {
                count.merge(b, 1, Integer::sum);
            }
        }
        roots = rs;
        Map<Item, Integer> bs = new HashMap<>();
        count.forEach((b, n) -> {
            if (n >= 2 && !NOT_FOOD.matcher(path(b)).matches() && foodLike(b)) {
                bs.put(b, n);
            }
        });
        bases = bs;
        McaAiExpansion.LOG.info("Villager tastes: {} foods traced to {} base ingredients", rs.size(), bs.size());
    }

    private static Item root(Item it, Map<Item, Item> oneStep) {
        Item at = it;
        Set<Item> seen = new HashSet<>();
        while (oneStep.containsKey(at) && seen.add(at) && seen.size() < 6) {
            at = oneStep.get(at);
        }
        return at;
    }

    /** A dish: the bases of its ingredients; a one-step product (cooked, chopped): its source; else itself. */
    private static void collect(Item it, Map<Item, Set<Item>> direct, Map<Item, Item> oneStep, Set<Item> out, Set<Item> seen, int depth) {
        if (!seen.add(it) || depth > 5) {
            return;
        }
        Set<Item> in = direct.get(it);
        if (in != null && in.size() > 1) {
            for (Item i : in) {
                collect(i, direct, oneStep, out, seen, depth + 1);
            }
            return;
        }
        Item r = root(it, oneStep);
        if (r != it) {
            collect(r, direct, oneStep, out, seen, depth + 1);
            return;
        }
        out.add(it);
    }

    /** The bases in this food (itself if it is a base). */
    static Set<Item> of(Item food) {
        if (roots == null) {
            return Set.of(food);
        }
        Set<Item> r = roots.get(food);
        return r == null ? Set.of(food) : r;
    }

    /** A base it loves (any, but one its diet allows), or null. */
    static Item pickLiked(Random r, String diet) {
        return pickBase(r, diet, null, false);
    }

    /** A base it dislikes: divisive ones much more likely than plain ones. */
    static Item pickDisliked(Random r, String diet, Item not) {
        return pickBase(r, diet, not, true);
    }

    private static Item pickBase(Random r, String diet, Item not, boolean dislike) {
        if (bases == null || bases.isEmpty()) {
            return null;
        }
        List<Item> items = new ArrayList<>(bases.keySet());
        items.sort((a, b) -> path(a).compareTo(path(b))); // the same roll every time for the same villager
        double total = 0;
        double[] w = new double[items.size()];
        for (int i = 0; i < items.size(); i++) {
            Item it = items.get(i);
            if (it == not || !allowed(diet, it)) {
                continue;
            }
            String p = path(it);
            double weight = Math.min(4, Math.sqrt(bases.get(it))) * (BuiltInRegistries.ITEM.getKey(it).getNamespace().equals("minecraft") ? 3 : 1); // mostly familiar foods
            if (dislike) {
                weight *= DIVISIVE.matcher(p).matches() ? 6 : PLAIN.matcher(p).matches() ? 0.2 : 1;
            }
            w[i] = weight;
            total += weight;
        }
        if (total <= 0) {
            return null;
        }
        double x = r.nextDouble() * total;
        for (int i = 0; i < items.size(); i++) {
            x -= w[i];
            if (x <= 0 && w[i] > 0) {
                return items.get(i);
            }
        }
        return null;
    }

    /** Does its diet allow this food (all its bases, and the food's own name)? */
    static boolean allowed(String diet, Item food) {
        if (diet == null || diet.isEmpty()) {
            return true;
        }
        List<String> names = new ArrayList<>();
        names.add(path(food));
        for (Item b : of(food)) {
            names.add(path(b));
        }
        for (String n : names) {
            boolean meat = MEAT.matcher(n).matches(), fish = FISH.matcher(n).matches();
            if (diet.contains("vegetarian") && (meat || fish) || diet.contains("pescatarian") && meat
                    || diet.contains("vegan") && (meat || fish || DAIRY.matcher(n).matches() || EGG.matcher(n).matches() || n.contains("honey"))
                    || diet.contains("coeliac") && GLUTEN.matcher(n).matches() || diet.contains("lactose") && DAIRY.matcher(n).matches()
                    || diet.contains("diabetic") && SUGAR.matcher(n).matches()) {
                return false;
            }
        }
        return true;
    }

    /** Up to n foods made with this base, for the prompt ("bread, cake, cookies"). */
    static List<String> dishesWith(Item base, int n) {
        List<String> out = new ArrayList<>();
        if (roots == null || base == null) {
            return out;
        }
        List<Map.Entry<Item, Set<Item>>> all = new ArrayList<>(roots.entrySet());
        all.sort((a, b) -> path(a.getKey()).compareTo(path(b.getKey())));
        for (Map.Entry<Item, Set<Item>> e : all) {
            if (e.getKey() != base && e.getValue().contains(base) && e.getValue().size() > 1) {
                out.add(name(e.getKey()));
                if (out.size() >= n) {
                    break;
                }
            }
        }
        return out;
    }

    static String path(Item it) {
        return BuiltInRegistries.ITEM.getKey(it).getPath();
    }

    static String name(Item it) {
        return new ItemStack(it).getHoverName().getString().toLowerCase(Locale.ROOT).replaceFirst("^raw ", "");
    }

    /** Something you would call a food or an ingredient: edible, or tagged as a crop, food, egg, milk or the like. */
    private static boolean foodLike(Item it) {
        if (new ItemStack(it).has(DataComponents.FOOD)) {
            return true;
        }
        if (path(it).matches(".*(wheat|milk|egg|sugar|cocoa|honey|flour|rice|onion|tomato|cabbage|garlic|pepper|corn|bean|grape|lemon|olive|nut|spice|salt|butter|cheese).*")) {
            return true;
        }
        return it.builtInRegistryHolder().tags().anyMatch(t -> t.location().getNamespace().equals("c")
                && t.location().getPath().matches("(crops|foods|eggs|milks|vegetables|fruits|grains|seeds/food)(/.*)?"));
    }

    static void reset() {
        roots = null;
        bases = null;
    }

    private FoodTaste() {
    }
}
