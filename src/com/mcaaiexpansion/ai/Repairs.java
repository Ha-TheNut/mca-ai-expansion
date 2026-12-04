package com.mcaaiexpansion.ai;

import com.mcaaiexpansion.Config;
import com.mcaaiexpansion.McaAiExpansion;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ArmorMaterials;
import net.minecraft.world.item.AxeItem;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.DiggerItem;
import net.minecraft.world.item.FishingRodItem;
import net.minecraft.world.item.FlintAndSteelItem;
import net.minecraft.world.item.FoodOnAStickItem;
import net.minecraft.world.item.ItemStack;
//#if MC>=12100
import net.minecraft.world.item.MaceItem;
//#endif
import net.minecraft.world.item.ShearsItem;
import net.minecraft.world.item.ShieldItem;
import net.minecraft.world.item.SwordItem;
import net.minecraft.world.item.TridentItem;

/**
 * Craftspeople mend worn things of their own trade, for a price they name or as a favour: a weaponsmith swords, axes,
 * maces and tridents, a toolsmith tools, an armourer metal armour and shields, a leatherworker leather armour (and
 * elytra), a fletcher bows and crossbows, a fisherman fishing rods. The item goes with them to the workstation, is
 * mended there (longer for better and more worn things) and comes back whole, enchantments and affixes untouched.
 * Modded items count by what they are (a modded sword is a sword).
 */
public final class Repairs {
    static boolean enabled() {
        return Config.get(Config.LIFE_REPAIRS::get, true);
    }

    /** What this trade mends, for the prompt, or null. */
    static String mends(String job) {
        return switch (job) {
            case "weaponsmith" -> "weapons (swords, axes, maces, tridents)";
            case "toolsmith" -> "tools (pickaxes, axes, shovels, hoes, shears, flint and steel)";
            case "armorer" -> "metal armour and shields";
            case "leatherworker" -> "leather armour and elytra";
            case "fletcher" -> "bows and crossbows";
            case "fisherman" -> "fishing rods";
            default -> null;
        };
    }

    public static boolean repairer(VillagerEntityMCA v) {
        return enabled() && !v.isBaby() && !Ages.child(v) && mends(Tools.job(v)) != null;
    }

    static boolean canMend(String job, ItemStack s) {
        if (s.isEmpty() || !s.isDamageableItem()) {
            return false;
        }
        var it = s.getItem();
        String id = BuiltInRegistries.ITEM.getKey(it).getPath();
        //#if MC>=12100
        boolean leather = it instanceof ArmorItem a && a.getMaterial().is(ArmorMaterials.LEATHER);
        //#else
        //$$ boolean leather = it instanceof ArmorItem a && a.getMaterial() == ArmorMaterials.LEATHER;
        //#endif
        return switch (job) {
            //#if MC>=12100
            case "weaponsmith" -> it instanceof SwordItem || it instanceof AxeItem || it instanceof MaceItem || it instanceof TridentItem;
            //#else
            //$$ case "weaponsmith" -> it instanceof SwordItem || it instanceof AxeItem || it instanceof TridentItem;
            //#endif
            case "toolsmith" -> it instanceof DiggerItem || it instanceof ShearsItem || it instanceof FlintAndSteelItem;
            case "armorer" -> it instanceof ArmorItem && !leather || it instanceof ShieldItem;
            case "leatherworker" -> leather || id.equals("elytra");
            case "fletcher" -> it instanceof BowItem || it instanceof CrossbowItem;
            case "fisherman" -> it instanceof FishingRodItem || it instanceof FoodOnAStickItem<?>;
            default -> false;
        };
    }

    private static ItemStack held(ServerPlayer p, String job) {
        for (InteractionHand h : InteractionHand.values()) {
            ItemStack s = p.getItemInHand(h);
            if (canMend(job, s)) {
                return s;
            }
        }
        return ItemStack.EMPTY;
    }

    /** A fair price in emeralds: a share of what it is worth, by how worn it is; at least 1. */
    static int fairPrice(VillagerEntityMCA v, ItemStack s) {
        double worn = s.getMaxDamage() <= 0 ? 0.5 : (double) s.getDamageValue() / s.getMaxDamage();
        return (int) Math.max(1, Math.round(Worth.each(v, s) * worn * 0.35));
    }

    /** For the prompt: what the speaker holds that it could mend, with a fair price, or "". */
    public static String describe(VillagerEntityMCA v, ServerPlayer p) {
        if (!repairer(v) || p == null) {
            return "";
        }
        String job = Tools.job(v);
        ItemStack s = held(p, job);
        String base = "You can mend " + mends(job) + " (repair: they must be holding it; it goes with you to your workstation and you bring it back whole). "
                + "You ask a price you think fair, paid first (or after, if you trust them), or do it as a favour for someone you like.";
        if (s.isEmpty()) {
            return base;
        }
        int pct = s.getMaxDamage() <= 0 ? 100 : 100 - (int) Math.round(100.0 * s.getDamageValue() / s.getMaxDamage());
        return base + " " + p.getScoreboardName() + " is holding " + s.getHoverName().getString() + " at " + pct + "% condition"
                + (pct >= 98 ? " (it hardly needs mending)" : "; a fair price would be about " + fairPrice(v, s) + " emerald" + (fairPrice(v, s) == 1 ? "" : "s")) + ".";
    }

    /** Take the speaker's worn item to the workstation to mend it (server thread). */
    public static String repair(VillagerEntityMCA v, ServerPlayer p) {
        if (!repairer(v)) {
            return "refused: mending things is not your trade";
        }
        String job = Tools.job(v);
        if (p == null || p.distanceTo(v) > 5) {
            return "refused: they need to come close and hold out the thing to mend";
        }
        ItemStack s = held(p, job);
        if (s.isEmpty()) {
            return "refused: they are not holding anything you can mend (you mend " + mends(job) + "). Ask them to hold it";
        }
        if (s.getDamageValue() == 0) {
            return "refused: their " + s.getHoverName().getString() + " is not worn at all";
        }
        ItemStack taken = s.copy();
        String said = CraftJobs.queueRepair(v, p, taken);
        if (said == null) {
            return "refused: you are busy with someone else's work right now; tell them to come back later";
        }
        s.setCount(0); // out of their hand, onto your bench
        p.containerMenu.broadcastChanges();
        McaAiExpansion.LOG.info("[repair] {} takes {}'s {} ({}/{} worn) to mend", v.getName().getString(), p.getScoreboardName(), taken.getHoverName().getString(),
                taken.getDamageValue(), taken.getMaxDamage());
        return said;
    }

    private Repairs() {
    }
}
