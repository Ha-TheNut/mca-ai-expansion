package com.mcaaiexpansion;

import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.alchemy.Potion;
import net.minecraft.world.item.crafting.Recipe;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
//#if MC>=12100
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.alchemy.PotionContents;
//#else
//$$ import net.minecraft.world.item.alchemy.PotionBrewing;
//$$ import net.minecraft.world.item.alchemy.PotionUtils;
//$$ import net.minecraft.world.item.alchemy.Potions;
//#endif

/**
 * Minecraft calls that differ between 1.21.1 and 1.20.1 (item data components against NBT, potions, attribute
 * modifiers), so the rest of the code is the same for both. The 1.20.1 side is filled in by the build's preprocessor.
 */
public final class V {
    // ---- food ----

    /** The item's food, or null if it is not food. */
    public static FoodProperties food(ItemStack s) {
        if (s.isEmpty()) {
            return null;
        }
        //#if MC>=12100
        return s.get(DataComponents.FOOD);
        //#else
        //$$ return s.getItem().getFoodProperties();
        //#endif
    }

    public static boolean isFood(ItemStack s) {
        return food(s) != null;
    }

    public static int nutrition(FoodProperties f) {
        //#if MC>=12100
        return f.nutrition();
        //#else
        //$$ return f.getNutrition();
        //#endif
    }

    /** Food with effects (raw chicken, golden apples, suspicious stew): never eaten as a plain meal. */
    public static boolean hasEffects(FoodProperties f) {
        //#if MC>=12100
        return !f.effects().isEmpty();
        //#else
        //$$ return !f.getEffects().isEmpty();
        //#endif
    }

    // ---- item data ----

    /** Renamed in an anvil (or named by a mod). */
    public static boolean named(ItemStack s) {
        //#if MC>=12100
        return s.has(DataComponents.CUSTOM_NAME);
        //#else
        //$$ return s.hasCustomHoverName();
        //#endif
    }

    /** No extra data at all (no damage, name, enchantments, contents...). */
    public static boolean plain(ItemStack s) {
        //#if MC>=12100
        return s.getComponentsPatch().isEmpty();
        //#else
        //$$ return !s.hasTag();
        //#endif
    }

    /** The extra data as text, to tell stacks of the same item apart. */
    public static String dataKey(ItemStack s) {
        //#if MC>=12100
        return String.valueOf(s.getComponentsPatch());
        //#else
        //$$ return String.valueOf(s.getTag());
        //#endif
    }

    /** A music disc. */
    public static boolean isMusicDisc(ItemStack s) {
        //#if MC>=12100
        return s.has(DataComponents.JUKEBOX_PLAYABLE);
        //#else
        //$$ return s.getItem() instanceof net.minecraft.world.item.RecordItem;
        //#endif
    }

    /** All enchantment levels added up (stored ones on books included). */
    public static int enchantLevels(ItemStack s) {
        int levels = 0;
        //#if MC>=12100
        for (var e : s.getOrDefault(DataComponents.ENCHANTMENTS, net.minecraft.world.item.enchantment.ItemEnchantments.EMPTY).entrySet()) {
            levels += e.getIntValue();
        }
        for (var e : s.getOrDefault(DataComponents.STORED_ENCHANTMENTS, net.minecraft.world.item.enchantment.ItemEnchantments.EMPTY).entrySet()) {
            levels += e.getIntValue();
        }
        //#else
        //$$ for (int l : net.minecraft.world.item.enchantment.EnchantmentHelper.getEnchantments(s).values()) {
        //$$     levels += l;
        //$$ }
        //#endif
        return levels;
    }

    /** The attack damage the item adds in the main hand. */
    public static double attackDamage(ItemStack s) {
        double sum = 0;
        //#if MC>=12100
        var mods = s.getOrDefault(DataComponents.ATTRIBUTE_MODIFIERS, net.minecraft.world.item.component.ItemAttributeModifiers.EMPTY);
        for (var e : mods.modifiers()) {
            if (e.attribute().equals(net.minecraft.world.entity.ai.attributes.Attributes.ATTACK_DAMAGE)) {
                sum += e.modifier().amount();
            }
        }
        //#else
        //$$ for (AttributeModifier m : s.getAttributeModifiers(net.minecraft.world.entity.EquipmentSlot.MAINHAND)
        //$$         .get(net.minecraft.world.entity.ai.attributes.Attributes.ATTACK_DAMAGE)) {
        //$$     sum += m.getAmount();
        //$$ }
        //#endif
        return sum;
    }

    // ---- potions ----

    /** A potion item (potion, splash or lingering) of this kind. */
    public static ItemStack potion(Item kind, Holder<Potion> p) {
        //#if MC>=12100
        return PotionContents.createItemStack(kind, p);
        //#else
        //$$ return PotionUtils.setPotion(new ItemStack(kind), p.value());
        //#endif
    }

    /** The potion in a potion item, or null. */
    public static Holder<Potion> potionOf(ItemStack s) {
        //#if MC>=12100
        PotionContents pc = s.get(DataComponents.POTION_CONTENTS);
        return pc == null ? null : pc.potion().orElse(null);
        //#else
        //$$ Potion p = PotionUtils.getPotion(s);
        //$$ return p == Potions.EMPTY ? null : BuiltInRegistries.POTION.wrapAsHolder(p);
        //#endif
    }

    public static boolean isWaterBottle(ItemStack s) {
        Holder<Potion> p = potionOf(s);
        return s.is(net.minecraft.world.item.Items.POTION) && p != null && p.value() == waterPotion().value();
    }

    public static Holder<Potion> waterPotion() {
        //#if MC>=12100
        return net.minecraft.world.item.alchemy.Potions.WATER;
        //#else
        //$$ return BuiltInRegistries.POTION.wrapAsHolder(Potions.WATER);
        //#endif
    }

    public static String potionId(Holder<Potion> p) {
        return String.valueOf(BuiltInRegistries.POTION.getKey(p.value()));
    }

    public static boolean isBrewingIngredient(ServerLevel level, ItemStack s) {
        //#if MC>=12100
        return level.potionBrewing().isIngredient(s);
        //#else
        //$$ return PotionBrewing.isIngredient(s);
        //#endif
    }

    public static boolean hasMix(ServerLevel level, ItemStack potion, ItemStack ingredient) {
        //#if MC>=12100
        return level.potionBrewing().hasMix(potion, ingredient);
        //#else
        //$$ return PotionBrewing.hasMix(potion, ingredient);
        //#endif
    }

    public static ItemStack mix(ServerLevel level, ItemStack ingredient, ItemStack potion) {
        //#if MC>=12100
        return level.potionBrewing().mix(ingredient, potion);
        //#else
        //$$ return PotionBrewing.mix(ingredient, potion);
        //#endif
    }

    // ---- recipes ----

    /** Every recipe the server knows. */
    public static List<Recipe<?>> recipes(MinecraftServer server) {
        List<Recipe<?>> out = new ArrayList<>();
        //#if MC>=12100
        for (var h : server.getRecipeManager().getRecipes()) {
            out.add(h.value());
        }
        //#else
        //$$ out.addAll(server.getRecipeManager().getRecipes());
        //#endif
        return out;
    }

    // ---- attribute modifiers (named by a key: ids on 1.21, UUIDs made from the key on 1.20) ----

    //#if MC>=12100
    private static net.minecraft.resources.ResourceLocation modId(String key) {
        return net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(McaAiExpansion.MOD_ID, key);
    }
    //#else
    //$$ private static java.util.UUID modId(String key) {
    //$$     return java.util.UUID.nameUUIDFromBytes((McaAiExpansion.MOD_ID + ":" + key).getBytes(java.nio.charset.StandardCharsets.UTF_8));
    //$$ }
    //#endif

    /** Our modifier's amount on this attribute, or NaN if it has none. */
    public static double modifier(AttributeInstance a, String key) {
        AttributeModifier m = a.getModifier(modId(key));
        //#if MC>=12100
        return m == null ? Double.NaN : m.amount();
        //#else
        //$$ return m == null ? Double.NaN : m.getAmount();
        //#endif
    }

    /** Adds (or replaces) a temporary modifier; multiplyTotal: amount is a fraction of the total, else added as is. */
    public static void setModifier(AttributeInstance a, String key, double amount, boolean multiplyTotal) {
        a.removeModifier(modId(key));
        //#if MC>=12100
        a.addTransientModifier(new AttributeModifier(modId(key), amount,
                multiplyTotal ? AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL : AttributeModifier.Operation.ADD_VALUE));
        //#else
        //$$ a.addTransientModifier(new AttributeModifier(modId(key), McaAiExpansion.MOD_ID + ":" + key, amount,
        //$$         multiplyTotal ? AttributeModifier.Operation.MULTIPLY_TOTAL : AttributeModifier.Operation.ADDITION));
        //#endif
    }

    public static void removeModifier(AttributeInstance a, String key) {
        a.removeModifier(modId(key));
    }

    // ---- players and server ----

    /** The player's game language ("en_us"). */
    public static String language(ServerPlayer p) {
        //#if MC>=12100
        return p.clientInformation().language();
        //#else
        //$$ return ((com.mcaaiexpansion.v120.ServerPlayerLanguageAccess) p).mcaai$language();
        //#endif
    }

    /** Creative players use up nothing. */
    public static boolean infinite(net.minecraft.world.entity.player.Player p) {
        //#if MC>=12100
        return p.hasInfiniteMaterials();
        //#else
        //$$ return p.getAbilities().instabuild;
        //#endif
    }

    public static Path serverDir(MinecraftServer server) {
        //#if MC>=12100
        return server.getServerDirectory();
        //#else
        //$$ return server.getServerDirectory().toPath();
        //#endif
    }

    /**
     * Asleep: in a bed (MCA), or lying down some other way: Townstead's resting (the sleeping pose), its bed rest, or
     * collapsed from exhaustion. Client and server.
     */
    public static boolean asleep(net.minecraft.world.entity.LivingEntity e) {
        return e.isSleeping() || e.getPose() == net.minecraft.world.entity.Pose.SLEEPING || townsteadDown(e);
    }

    private static java.lang.reflect.Method tsBedRest, tsGet, tsClientCollapsed, tsLyingDown, tsClientLyingDown;
    private static boolean tsLooked;

    private static boolean townsteadDown(net.minecraft.world.entity.LivingEntity e) {
        if (!Platform.isModLoaded("townstead")) {
            return false;
        }
        if (!tsLooked) {
            tsLooked = true;
            try {
                tsBedRest = Class.forName("com.aetherianartificer.townstead.fatigue.BedRest").getMethod("active", net.minecraft.world.entity.LivingEntity.class);
            } catch (Throwable ignored) {
                // older Townstead
            }
            try {
                tsGet = Class.forName("com.aetherianartificer.townstead.villager.TownsteadVillagers").getMethod("get", net.conczin.mca.entity.VillagerEntityMCA.class);
            } catch (Throwable ignored) {
                // older Townstead
            }
            try { // lying down asleep (in a bed by Townstead's rest, sleeping rough, collapsed): its "collapse" performance
                tsLyingDown = Class.forName("com.aetherianartificer.townstead.performance.CollapsePlayback").getMethod("active", net.conczin.mca.entity.VillagerEntityMCA.class);
            } catch (Throwable ignored) {
                // older Townstead
            }
            try {
                tsClientLyingDown = Class.forName("com.aetherianartificer.townstead.client.animation.nativeclip.NativePlaybackRegistry").getMethod("hasCollapse", int.class, long.class);
            } catch (Throwable ignored) {
                // older Townstead, or the server
            }
            try {
                tsClientCollapsed = Class.forName("com.aetherianartificer.townstead.fatigue.FatigueClientStore").getMethod("isCollapsed", int.class);
            } catch (Throwable ignored) {
                // older Townstead
            }
        }
        try {
            if (tsBedRest != null && Boolean.TRUE.equals(tsBedRest.invoke(null, e))) {
                return true;
            }
            if (e.level().isClientSide()) {
                return tsClientCollapsed != null && Boolean.TRUE.equals(tsClientCollapsed.invoke(null, e.getId()))
                        || tsClientLyingDown != null && Boolean.TRUE.equals(tsClientLyingDown.invoke(null, e.getId(), e.level().getGameTime()));
            }
            if (tsLyingDown != null && e instanceof net.conczin.mca.entity.VillagerEntityMCA lv && Boolean.TRUE.equals(tsLyingDown.invoke(null, lv))) {
                return true;
            }
            if (tsGet != null && e instanceof net.conczin.mca.entity.VillagerEntityMCA v) {
                Object tv = tsGet.invoke(null, v);
                Object needs = tv == null ? null : tv.getClass().getMethod("needs").invoke(tv);
                return needs != null && Boolean.TRUE.equals(needs.getClass().getMethod("collapsed").invoke(needs));
            }
        } catch (Throwable ignored) {
            // not known: awake
        }
        return false;
    }

    /** One point of wear on the main-hand tool. */
    public static void wearMainHand(ItemStack tool, net.minecraft.world.entity.LivingEntity user) {
        //#if MC>=12100
        tool.hurtAndBreak(1, user, net.minecraft.world.entity.EquipmentSlot.MAINHAND);
        //#else
        //$$ tool.hurtAndBreak(1, user, e -> e.broadcastBreakEvent(net.minecraft.world.entity.EquipmentSlot.MAINHAND));
        //#endif
    }

    private V() {
    }
}
