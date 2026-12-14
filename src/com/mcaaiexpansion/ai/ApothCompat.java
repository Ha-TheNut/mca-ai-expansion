package com.mcaaiexpansion.ai;

import com.mcaaiexpansion.Config;
import com.mcaaiexpansion.McaAiExpansion;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

import java.lang.reflect.Method;

/**
 * With Apotheosis installed, what a skilled villager makes sometimes comes out special: an affix item of a rarity that
 * depends on its trade level (novice to master), the same way Apotheosis rolls loot. Common or uncommon mostly; rare
 * from journeymen up; epic only now and then, and only from experts and masters; never beyond epic. Items Apotheosis
 * does not give affixes to (by its own loot categories, including the pack's "none" overrides) are left as they are.
 * Reflection only, so the mod still runs without Apotheosis.
 */
public final class ApothCompat {
    private static final double[] CHANCE = {0.30, 0.42, 0.55, 0.67, 0.80};
    // common, uncommon, rare, epic, per trade level 1..5
    private static final int[][] WEIGHTS = {{80, 20, 0, 0}, {60, 32, 8, 0}, {45, 38, 16, 1}, {35, 40, 22, 3}, {28, 40, 27, 5}};
    private static final String[] RARITIES = {"common", "uncommon", "rare", "epic"};

    private static boolean tried, ok;
    private static Method forItem, isNone, forPlayer, dummy, getValue, create;
    private static Object registry;

    private static synchronized boolean ready() {
        if (tried) {
            return ok;
        }
        tried = true;
        try {
            if (!com.mcaaiexpansion.Platform.isModLoaded("apotheosis")) {
                return false;
            }
            //#if MC>=12100
            Class<?> cat = Class.forName("dev.shadowsoffire.apotheosis.loot.LootCategory");
            Class<?> gen = Class.forName("dev.shadowsoffire.apotheosis.tiers.GenContext");
            Class<?> rar = Class.forName("dev.shadowsoffire.apotheosis.loot.LootRarity");
            Class<?> reg = Class.forName("dev.shadowsoffire.apotheosis.loot.RarityRegistry");
            Class<?> ctl = Class.forName("dev.shadowsoffire.apotheosis.loot.LootController");
            forPlayer = gen.getMethod("forPlayer", RandomSource.class, Player.class);
            dummy = gen.getMethod("dummy", RandomSource.class);
            create = ctl.getMethod("createLootItem", ItemStack.class, rar, gen);
            //#else
            //$$ // Apotheosis 7 (1.20.1): the same classes under "adventure", and the roll takes the random source itself
            //$$ Class<?> cat = Class.forName("dev.shadowsoffire.apotheosis.adventure.loot.LootCategory");
            //$$ Class<?> rar = Class.forName("dev.shadowsoffire.apotheosis.adventure.loot.LootRarity");
            //$$ Class<?> reg = Class.forName("dev.shadowsoffire.apotheosis.adventure.loot.RarityRegistry");
            //$$ Class<?> ctl = Class.forName("dev.shadowsoffire.apotheosis.adventure.loot.LootController");
            //$$ create = ctl.getMethod("createLootItem", ItemStack.class, rar, RandomSource.class);
            //#endif
            forItem = cat.getMethod("forItem", ItemStack.class);
            isNone = cat.getMethod("isNone");
            registry = reg.getField("INSTANCE").get(null);
            getValue = registry.getClass().getMethod("getValue", ResourceLocation.class);
            ok = true;
            McaAiExpansion.LOG.info("Apotheosis found: villagers' crafts can come out with affixes");
        } catch (Throwable t) {
            McaAiExpansion.LOG.warn("Apotheosis is installed but its loot API was not found; crafted items stay plain", t);
        }
        return ok;
    }

    /** Maybe turn a freshly made item into an affix item. Server thread. */
    public static ItemStack maybe(VillagerEntityMCA v, ItemStack s, ServerPlayer forWho) {
        if (s.isEmpty() || s.getCount() != 1 || !Config.get(Config.LIFE_CRAFT_AFFIXES::get, true) || !ready()) {
            return s;
        }
        int level = Math.max(1, Math.min(5, v.getVillagerData().getLevel()));
        RandomSource rand = v.getRandom();
        if (rand.nextDouble() >= CHANCE[level - 1]) {
            return s;
        }
        try {
            Object c = forItem.invoke(null, s);
            if (c == null || (Boolean) isNone.invoke(c)) {
                return s;
            }
            int[] w = WEIGHTS[level - 1];
            int total = 0;
            for (int x : w) {
                total += x;
            }
            int roll = rand.nextInt(total), pick = 0;
            while (roll >= w[pick]) {
                roll -= w[pick];
                pick++;
            }
            Object rarity = getValue.invoke(registry, ResourceLocation.fromNamespaceAndPath("apotheosis", RARITIES[pick]));
            if (rarity == null) {
                return s;
            }
            //#if MC>=12100
            Player p = forWho != null ? forWho : v.level().getNearestPlayer(v, 64);
            Object ctx = p != null ? forPlayer.invoke(null, rand, p) : dummy.invoke(null, rand);
            Object out = create.invoke(null, s.copy(), rarity, ctx);
            //#else
            //$$ Object out = create.invoke(null, s.copy(), rarity, rand);
            //#endif
            if (out instanceof ItemStack r && !r.isEmpty()) {
                McaAiExpansion.LOG.info("[craft] {} (trade level {}) made a {} {}", v.getName().getString(), level, RARITIES[pick], r.getHoverName().getString());
                return r;
            }
        } catch (Throwable t) {
            McaAiExpansion.LOG.debug("Apotheosis affix roll failed", t);
        }
        return s;
    }

    //#if MC>=12100
    private static boolean triedType;
    private static net.minecraft.core.component.DataComponentType<?> rarityType;
    //#endif

    /** How much more an Apotheosis affix item is worth than a plain one: 1 for plain items (or without Apotheosis). */
    public static double worthFactor(ItemStack s) {
        String r = rarity(s);
        if (r == null) {
            return 1;
        }
        return switch (r) {
            case "common" -> 1.5;
            case "uncommon" -> 2.5;
            case "rare" -> 4;
            case "epic" -> 7;
            case "mythic" -> 12;
            case "ancient" -> 20;
            default -> 2;
        };
    }

    /** The Apotheosis rarity of an affix item ("common" .. "mythic", "ancient", or a pack's own), "?" if unreadable, null for plain items. */
    public static String rarity(ItemStack s) {
        if (s.isEmpty() || s.getMaxStackSize() > 1) {
            return null;
        }
        //#if MC>=12100
        if (!triedType) {
            triedType = true;
            rarityType = net.minecraft.core.registries.BuiltInRegistries.DATA_COMPONENT_TYPE.get(ResourceLocation.fromNamespaceAndPath("apotheosis", "rarity"));
        }
        if (rarityType == null) {
            return null;
        }
        Object h = s.get(rarityType);
        if (h == null) {
            return null;
        }
        //#else
        //$$ net.minecraft.nbt.CompoundTag affix = s.getTagElement("affix_data");
        //$$ if (affix == null || !affix.contains("rarity")) {
        //$$     return null;
        //$$ }
        //$$ Object h = affix.getString("rarity");
        //#endif
        try {
            //#if MC>=12100
            Object id = h.getClass().getMethod("getId").invoke(h);
            //#else
            //$$ Object id = ResourceLocation.tryParse((String) h);
            //#endif
            return id instanceof ResourceLocation rl ? rl.getPath() : String.valueOf(id);
        } catch (Throwable t) {
            return "?";
        }
    }

    private ApothCompat() {
    }
}
