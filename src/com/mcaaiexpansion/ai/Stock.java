package com.mcaaiexpansion.ai;

import com.mcaaiexpansion.Config;
import com.mcaaiexpansion.McaAiExpansion;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.Potions;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Craftspeople make a few things of their trade on their own while at work, as if from their own stock and storeroom:
 * a weaponsmith now and then a weapon, an armourer a piece of armour, a fletcher bows and arrows, a fisherman a catch of
 * fish, a librarian books, and so on. Better materials the higher their trade level; with Apotheosis, gear may come out
 * with an affix (ApothCompat). What they make is theirs: to barter, give away or use. Only a few at a time: once their
 * shelf is full they make nothing more until something is sold, given away or lost. Farmers make nothing (they harvest
 * real crops), nor do jobs without goods of their own.
 */
public final class Stock {
    private static final long EVERY = 1200; // checked once a minute while it works

    /** Kinds of thing a trade keeps in stock. */
    private enum Kind { GEAR, STACK }

    private record Good(Kind kind, String id, int count) {
    }

    static boolean enabled() {
        // Townstead's work system has its villagers make real goods at their worksites: no second economy beside it
        return Config.get(Config.LIFE_STOCK::get, true) && !AddonInfo.townsteadWork();
    }

    private static int level(VillagerEntityMCA v) {
        return Math.max(1, Math.min(5, v.getVillagerData().getLevel()));
    }

    /** Material for gear by trade level: stone/chain at first, iron soon, gold now and then, diamond for the best. */
    private static String material(RandomSource r, int level, boolean armour) {
        int[][] w = {{70, 30, 0, 0}, {35, 60, 5, 0}, {10, 72, 10, 8}, {0, 70, 12, 18}, {0, 58, 12, 30}}; // low, iron, gold, diamond
        int[] lw = w[level - 1];
        int roll = r.nextInt(100), i = 0;
        while (roll >= lw[i]) {
            roll -= lw[i];
            i++;
        }
        return switch (i) {
            case 0 -> armour ? "chainmail" : "stone";
            case 1 -> "iron";
            case 2 -> "golden";
            default -> "diamond";
        };
    }

    private static Good pick(String job, RandomSource r, int level) {
        switch (job) {
            case "weaponsmith" -> {
                String m = material(r, level, false);
                String[] kinds = {"sword", "sword", "axe"};
                if (level >= 4 && r.nextInt(10) == 0) {
                    return new Good(Kind.GEAR, "minecraft:mace", 1);
                }
                return new Good(Kind.GEAR, "minecraft:" + m + "_" + kinds[r.nextInt(kinds.length)], 1);
            }
            case "toolsmith" -> {
                String m = material(r, level, false);
                String[] kinds = {"pickaxe", "pickaxe", "axe", "shovel", "hoe"};
                if (r.nextInt(8) == 0) {
                    return new Good(Kind.GEAR, "minecraft:shears", 1);
                }
                return new Good(Kind.GEAR, "minecraft:" + m + "_" + kinds[r.nextInt(kinds.length)], 1);
            }
            case "armorer" -> {
                if (r.nextInt(7) == 0) {
                    return new Good(Kind.GEAR, "minecraft:shield", 1);
                }
                String m = material(r, level, true);
                String[] kinds = {"helmet", "chestplate", "leggings", "boots"};
                return new Good(Kind.GEAR, "minecraft:" + m + "_" + kinds[r.nextInt(kinds.length)], 1);
            }
            case "fletcher" -> {
                int roll = r.nextInt(10);
                if (roll < 6) {
                    return new Good(Kind.STACK, "minecraft:arrow", 8 + r.nextInt(9));
                }
                return new Good(Kind.GEAR, roll < 9 || level < 3 ? "minecraft:bow" : "minecraft:crossbow", 1);
            }
            case "leatherworker" -> {
                if (level >= 3 && r.nextInt(8) == 0) {
                    return new Good(Kind.GEAR, "minecraft:saddle", 1);
                }
                String[] kinds = {"helmet", "chestplate", "leggings", "boots"};
                return r.nextInt(4) == 0 ? new Good(Kind.STACK, "minecraft:leather", 3 + r.nextInt(4))
                        : new Good(Kind.GEAR, "minecraft:leather_" + kinds[r.nextInt(kinds.length)], 1);
            }
            case "fisherman" -> {
                int roll = r.nextInt(10);
                return new Good(Kind.STACK, roll < 5 ? "minecraft:cod" : roll < 8 ? "minecraft:salmon" : roll < 9 ? "minecraft:cooked_cod" : "minecraft:tropical_fish",
                        2 + r.nextInt(4));
            }
            case "butcher" -> {
                String[] meat = {"minecraft:cooked_beef", "minecraft:cooked_porkchop", "minecraft:cooked_chicken", "minecraft:cooked_mutton", "minecraft:rabbit_stew"};
                String id = meat[r.nextInt(meat.length)];
                return new Good(Kind.STACK, id, id.endsWith("stew") ? 1 : 2 + r.nextInt(3));
            }
            case "librarian" -> {
                return r.nextInt(5) == 0 ? new Good(Kind.GEAR, "minecraft:writable_book", 1) : new Good(Kind.STACK, "minecraft:book", 1 + r.nextInt(3));
            }
            case "cartographer" -> {
                int roll = r.nextInt(6);
                return new Good(roll == 0 ? Kind.GEAR : Kind.STACK, roll == 0 ? "minecraft:compass" : roll < 3 ? "minecraft:paper" : "minecraft:map", roll < 3 && roll > 0 ? 4 + r.nextInt(5) : 1);
            }
            case "mason" -> {
                String[] blocks = {"minecraft:stone_bricks", "minecraft:bricks", "minecraft:polished_andesite", "minecraft:polished_granite", "minecraft:polished_diorite",
                        "minecraft:chiseled_stone_bricks", "minecraft:mud_bricks"};
                return new Good(Kind.STACK, blocks[r.nextInt(blocks.length)], 8 + r.nextInt(9));
            }
            case "shepherd" -> {
                String[] colours = {"white", "light_gray", "gray", "brown", "red", "yellow", "green", "blue", "light_blue", "orange", "pink", "purple", "black", "cyan", "lime", "magenta"};
                String c = colours[r.nextInt(colours.length)];
                int roll = r.nextInt(10);
                return roll < 5 ? new Good(Kind.STACK, "minecraft:" + c + "_wool", 4 + r.nextInt(5))
                        : roll < 8 ? new Good(Kind.STACK, "minecraft:" + c + "_carpet", 3 + r.nextInt(4)) : new Good(Kind.GEAR, "minecraft:" + c + "_bed", 1);
            }
            case "cleric" -> {
                return new Good(Kind.GEAR, "potion", 1); // a potion, picked below
            }
            default -> {
                return null; // farmers harvest real crops; other jobs have no goods of their own
            }
        }
    }

    /** Is this one of its own trade's goods (for the shelf limit and so the tidy-up leaves it alone)? */
    public static boolean ofTrade(VillagerEntityMCA v, ItemStack s) {
        if (s.isEmpty()) {
            return false;
        }
        String id = BuiltInRegistries.ITEM.getKey(s.getItem()).getPath();
        return switch (Tools.job(v)) {
            case "weaponsmith" -> id.endsWith("_sword") || id.endsWith("_axe") || id.equals("mace");
            case "toolsmith" -> id.endsWith("_pickaxe") || id.endsWith("_axe") || id.endsWith("_shovel") || id.endsWith("_hoe") || id.equals("shears");
            case "armorer" -> s.getItem() instanceof ArmorItem && !id.startsWith("leather") || id.equals("shield");
            case "fletcher" -> id.equals("arrow") || id.equals("bow") || id.equals("crossbow");
            case "leatherworker" -> id.startsWith("leather") || id.equals("saddle");
            case "fisherman" -> id.equals("cod") || id.equals("salmon") || id.equals("cooked_cod") || id.equals("cooked_salmon") || id.equals("tropical_fish");
            case "butcher" -> id.startsWith("cooked_") || id.equals("rabbit_stew");
            case "librarian" -> id.equals("book") || id.equals("writable_book");
            case "cartographer" -> id.equals("map") || id.equals("paper") || id.equals("compass");
            case "mason" -> id.endsWith("bricks") || id.startsWith("polished_");
            case "shepherd" -> id.endsWith("_wool") || id.endsWith("_carpet") || id.endsWith("_bed");
            case "cleric" -> s.is(Items.POTION) || s.is(Items.SPLASH_POTION);
            default -> false;
        };
    }

    /** Its shelf: gear pieces and stacks of its trade it has spare (not held for anyone). */
    private static int[] shelf(VillagerEntityMCA v) {
        SimpleContainer inv = v.getInventory();
        int gear = 0, kinds = 0, free = 0;
        java.util.Set<Item> seen = new java.util.HashSet<>();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (s.isEmpty()) {
                free++;
                continue;
            }
            if (!ofTrade(v, s) || Deals.heldTotal(v, s) >= s.getCount()) {
                continue;
            }
            if (s.getMaxStackSize() == 1) {
                gear++;
            } else if (seen.add(s.getItem())) {
                kinds++;
            }
        }
        return new int[]{gear, kinds, free};
    }

    /** Every minute per villager (server thread): at work, now and then something new for its shelf. */
    public static void tick(VillagerEntityMCA v) {
        if (!enabled() || v.isBaby() || v.isSleeping() || !v.isAlive() || v.getTarget() != null || CraftJobs.busy(v)
                || v.getVillagerBrain().getMoveState() != net.conczin.mca.entity.ai.MoveState.MOVE) {
            return;
        }
        long day = v.level().getDayTime() % 24000;
        if (day > 11000) {
            return; // work hours only
        }
        Optional<GlobalPos> site = v.getBrain().getMemory(MemoryModuleType.JOB_SITE);
        if (site.isEmpty() || !site.get().dimension().equals(v.level().dimension()) || site.get().pos().distSqr(v.blockPosition()) > 100) {
            return; // only at its own workstation
        }
        RandomSource r = v.getRandom();
        if (r.nextInt(100) >= 18) {
            return; // about two things a working day
        }
        String job = Tools.job(v);
        int level = level(v);
        Good g = pick(job, r, level);
        if (g == null) {
            return;
        }
        int[] sh = shelf(v);
        int maxGear = 1 + (level + 1) / 2; // 2 to 4 pieces
        if (sh[2] < 2 || g.kind() == Kind.GEAR && sh[0] >= maxGear || g.kind() == Kind.STACK && sh[1] >= 3) {
            return; // shelf full: waits until something goes
        }
        ItemStack s;
        if (g.id().equals("potion")) {
            var kinds = List.of(Potions.HEALING, Potions.REGENERATION, Potions.SWIFTNESS, Potions.FIRE_RESISTANCE, Potions.NIGHT_VISION, Potions.STRENGTH,
                    Potions.WATER_BREATHING, Potions.LEAPING);
            //#if MC>=12100
            var kind = kinds.get(r.nextInt(Math.min(kinds.size(), 3 + level)));
            //#else
            //$$ var kind = BuiltInRegistries.POTION.wrapAsHolder(kinds.get(r.nextInt(Math.min(kinds.size(), 3 + level))));
            //#endif
            s = com.mcaaiexpansion.V.potion(level >= 3 && r.nextInt(3) == 0 ? Items.SPLASH_POTION : Items.POTION, kind);
        } else {
            Item item = BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse(g.id())).orElse(null);
            if (item == null || item == Items.AIR) {
                return;
            }
            s = new ItemStack(item, g.count());
            if (s.getMaxStackSize() > 1) {
                int have = 0;
                for (int i = 0; i < v.getInventory().getContainerSize(); i++) {
                    if (v.getInventory().getItem(i).is(item)) {
                        have += v.getInventory().getItem(i).getCount();
                    }
                }
                if (have >= 32) {
                    return; // plenty of this one already
                }
            }
        }
        if (s.getMaxStackSize() == 1) {
            s = ApothCompat.maybe(v, s, null);
        }
        String name = (s.getCount() > 1 ? s.getCount() + " " : "") + s.getHoverName().getString();
        ItemStack left = v.getInventory().addItem(s);
        if (!left.isEmpty()) {
            return; // no room after all (the copy that fit stays)
        }
        McaAiExpansion.LOG.info("[stock] {} ({} level {}) made {} for its shelf", v.getName().getString(), job, level, name);
        Diary.add(v, "you made " + name + " at your workstation, to sell or keep");
    }

    /** For the prompt (trade talk): the goods on its shelf, or "". */
    public static String describe(VillagerEntityMCA v) {
        if (!Config.get(Config.LIFE_STOCK::get, true)) { // with Townstead's work on: what it made there and carries is still its to barter
            return "";
        }
        List<String> out = new ArrayList<>();
        SimpleContainer inv = v.getInventory();
        for (int i = 0; i < inv.getContainerSize() && out.size() < 8; i++) {
            ItemStack s = inv.getItem(i);
            if (ofTrade(v, s) && Deals.heldTotal(v, s) < s.getCount()) {
                out.add((s.getCount() > 1 ? s.getCount() + " " : "") + s.getHoverName().getString() + " (worth " + Worth.words(Worth.of(v, s, s.getCount())) + ")");
            }
        }
        return out.isEmpty() ? "" : "Your own goods, made by you, yours to barter, give or use (offer_trade sells them; a finer one is worth more): " + String.join(", ", out) + ".";
    }

    private Stock() {
    }
}
