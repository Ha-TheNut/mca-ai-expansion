package com.mcaaiexpansion.ai;

import com.mcaaiexpansion.McaAiExpansion;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.Chore;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Tuple;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * One-click deals, like MCA's hire: the villager names its terms with a tool, the player gets a button in the talk menu
 * (and a link in chat), and only that click moves anything. Three kinds:
 * - service: a guard's time (ask_payment);
 * - trade: something the villager carries for something the player carries (offer_trade), swapped at once;
 * - work: paid work in an area for some minutes (offer_work, see Contracts); the yields are the hirer's.
 * Offers last 2 minutes; one open offer per player and villager.
 */
public final class Offers {
    public record Offer(String id, String kind, UUID player, UUID villager, Item price, int priceCount, String priceLabel,
                        Item give, int giveCount, String giveLabel, int minutes, String chore, BlockPos anchor, int radius, long expires, java.util.List<Long> chests) {
        Offer withArea(BlockPos a, int r) {
            return new Offer(id, kind, player, villager, price, priceCount, priceLabel, give, giveCount, giveLabel, minutes, chore, a, r, expires, chests);
        }

        Offer withChests(java.util.List<Long> c) {
            return new Offer(id, kind, player, villager, price, priceCount, priceLabel, give, giveCount, giveLabel, minutes, chore, anchor, radius, expires, c);
        }
    }

    private static final long WORK_VALID = 6000; // 5 minutes: time to look at the area and move it

    private static final long VALID = 2400;
    private static final Map<String, Offer> OFFERS = new ConcurrentHashMap<>();

    /** The matching kind of item in a container, by its name (plurals allowed), with how many there are. */
    private record Found(ItemStack kind, int count) {
    }

    private static Found find(Container inv, String name) {
        String want = Tools.singular(ChatRouting.norm(name));
        ItemStack kind = ItemStack.EMPTY;
        int n = 0;
        if (want.isEmpty()) {
            return new Found(kind, 0);
        }
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (s.isEmpty()) {
                continue;
            }
            if (kind.isEmpty() ? Tools.singular(ChatRouting.norm(s.getHoverName().getString())).equals(want) : ItemStack.isSameItem(s, kind)) {
                if (kind.isEmpty()) {
                    kind = s.copy();
                }
                n += s.getCount();
            }
        }
        return new Found(kind, n);
    }

    private static int count(Container inv, Item item) {
        int n = 0;
        for (int i = 0; i < inv.getContainerSize(); i++) {
            if (inv.getItem(i).is(item)) {
                n += inv.getItem(i).getCount();
            }
        }
        return n;
    }

    /** The price, checked against the player's pockets: null + a refusal in why[0] if it does not work. */
    private static Found price(ServerPlayer p, String item, int count, String[] why) {
        return price(p, null, item, count, why);
    }

    /** The price from the player's pockets plus what the villager already holds for them (handed over for this deal). */
    private static Found price(ServerPlayer p, VillagerEntityMCA v, String item, int count, String[] why) {
        Found f = find(p.getInventory(), item);
        if (v != null) {
            ItemStack heldKind = f.kind().isEmpty() ? Deals.prepaidKind(v, p.getUUID(), item) : f.kind();
            int held = heldKind.isEmpty() ? 0 : Deals.prepaid(v, p.getUUID(), heldKind.getItem());
            if (held > 0) {
                f = new Found(heldKind.copy(), f.count() + held);
            }
        }
        if (f.kind().isEmpty()) {
            why[0] = "refused: " + p.getScoreboardName() + " has no " + item + " on them; ask for something they carry";
            return null;
        }
        if (f.count() < count) {
            why[0] = "refused: " + p.getScoreboardName() + " only has " + f.count() + " " + f.kind().getHoverName().getString() + "; ask for that many or less";
            return null;
        }
        return f;
    }

    // ---- making offers (tools, server thread) ----

    /** ask_payment: a guard's price for more of its time. */
    public static String askService(VillagerEntityMCA v, ServerPlayer p, String item, int count, int minutes) {
        if (!v.isGuard()) {
            return "refused: only guards and archers are paid for their time this way; for other work use offer_work";
        }
        count = Math.max(1, Math.min(64, count));
        String[] why = new String[1];
        Found f = price(p, item, count, why);
        if (f == null) {
            return why[0];
        }
        double worth = Worth.of(v, f.kind(), count);
        int most = (int) Math.max(1, Math.floor(worth * Personalities.minutesPerEmerald(v)));
        minutes = Math.max(1, Math.min(240, minutes));
        if (minutes > most) {
            return "refused: " + count + " " + f.kind().getHoverName().getString() + " is worth " + Worth.words(worth) + ", which buys at most " + most
                    + " minutes; ask for more or offer fewer minutes";
        }
        int least = Personalities.leastMinutes(worth, Personalities.minutesPerEmerald(v));
        if (minutes < least && minutes < 240) {
            return "refused: too dear: the usual price is an emerald for about " + (int) Math.round(Personalities.minutesPerEmerald(v))
                    + " minutes, so " + count + " " + f.kind().getHoverName().getString() + " should buy at least " + least + " minutes; offer more time or ask for less";
        }
        Offer o = new Offer(newId(v), "service", p.getUUID(), v.getUUID(), f.kind().getItem(), count, count + " " + f.kind().getHoverName().getString(),
                null, 0, "", minutes, "", null, 0, v.level().getGameTime() + VALID, null);
        put(o, v, p, Component.translatable("mca_ai_expansion.offer.chat", v.getName(), o.priceLabel(), minutes));
        return "offer made: " + p.getScoreboardName() + " can pay " + o.priceLabel() + " for " + minutes
                + " more minutes with one click (not paid yet). Tell them your price in your own words.";
    }

    /** offer_trade: something you carry for something they carry, swapped on their click. */
    public static String offerTrade(VillagerEntityMCA v, ServerPlayer p, String giveItem, int giveCount, String priceItem, int priceCount) {
        giveCount = Math.max(1, Math.min(64, giveCount));
        priceCount = Math.max(1, Math.min(64, priceCount));
        Found g = find(v.getInventory(), giveItem);
        if (g.kind().isEmpty()) {
            return "refused: you do not have any " + giveItem;
        }
        if (g.count() < giveCount) {
            return "refused: you only have " + g.count() + " " + g.kind().getHoverName().getString();
        }
        int owed = Contracts.owed(v, g.kind());
        if (g.count() - owed < giveCount) {
            return "refused: " + Math.min(g.count(), owed) + " of your " + g.kind().getHoverName().getString() + " belong to someone who hired you; you cannot sell those";
        }
        String[] why = new String[1];
        Found f = price(p, priceItem, priceCount, why);
        if (f == null) {
            return why[0];
        }
        double give = Worth.of(v, g.kind(), giveCount), pay = Worth.of(v, f.kind(), priceCount);
        if (pay < Policy.fairPayment(v, give)) {
            return "refused: " + priceCount + " " + f.kind().getHoverName().getString() + " (worth " + Worth.words(pay) + ") is too little for " + giveCount + " "
                    + g.kind().getHoverName().getString() + " (worth " + Worth.words(give) + "); ask for more";
        }
        Offer o = new Offer(newId(v), "trade", p.getUUID(), v.getUUID(), f.kind().getItem(), priceCount, priceCount + " " + f.kind().getHoverName().getString(),
                g.kind().getItem(), giveCount, giveCount + " " + g.kind().getHoverName().getString(), 0, "", null, 0, v.level().getGameTime() + VALID, null);
        put(o, v, p, Component.translatable("mca_ai_expansion.offer.trade.chat", v.getName(), o.giveLabel(), o.priceLabel()));
        return "offer made: " + p.getScoreboardName() + " can take your " + o.giveLabel() + " for their " + o.priceLabel()
                + " with one click (nothing swapped yet). Tell them the deal in your own words.";
    }

    /** offer_work: paid work in the area the player points at or stands in; what you gather is theirs. */
    public static String offerWork(VillagerEntityMCA v, ServerPlayer p, String choreName, int minutes, String priceItem, int priceCount, int radius, String areaName) {
        if (v.isBaby()) {
            return "refused: you are a child";
        }
        String no = Policy.check(Policy.Order.SMALL, v, p); // paid work is a job, not a favour: anyone who is not disliked
        if (no != null) {
            return "refused: " + no;
        }
        Chore c = Contracts.chore(choreName);
        if (c == null) {
            return "refused: the work is chop, harvest, fish, hunt or mine";
        }
        String tool = Contracts.missingTool(v, c);
        if (!tool.isEmpty()) {
            Deals.expect(v, p.getUUID()); // the tool they hand over next is lent for this job, not a gift
            return "refused: you need " + tool + " for that and have none; they could give you one first";
        }
        Deals.payIntent(v, p.getUUID()); // a paid offer was tried: this job is paid work
        priceCount = Math.max(1, Math.min(64, priceCount));
        String[] why = new String[1];
        Found f = price(p, v, priceItem, priceCount, why);
        if (f == null) {
            Deals.expect(v, p.getUUID());
            return why[0];
        }
        double worth = Worth.of(v, f.kind(), priceCount);
        int most = (int) Math.max(1, Math.floor(worth * Personalities.workMinutesPerEmerald(v)));
        minutes = Math.max(5, Math.min(240, minutes));
        int least = Personalities.leastMinutes(worth, Personalities.workMinutesPerEmerald(v));
        if (minutes < least && minutes < 240) {
            Deals.expect(v, p.getUUID());
            return "refused: too dear: the usual price for work is an emerald for about " + (int) Math.round(Personalities.workMinutesPerEmerald(v))
                    + " minutes, so " + priceCount + " " + f.kind().getHoverName().getString() + " should pay for at least " + least + " minutes; offer more time or ask for less";
        }
        if (minutes > most) {
            return "refused: " + priceCount + " " + f.kind().getHoverName().getString() + " is worth " + Worth.words(worth) + ", which pays for at most " + most
                    + " minutes of work; ask for more or offer fewer minutes";
        }
        BlockPos at;
        boolean snapped = false;
        java.util.List<Long> chest = new java.util.ArrayList<>();
        if (areaName != null && !areaName.isBlank()) {
            SavedAreas.Area saved = SavedAreas.get(p, areaName);
            if (saved == null) {
                String known = SavedAreas.names(p);
                return "refused: " + p.getScoreboardName() + " has no saved work area called \"" + areaName + "\" here"
                        + (known.isEmpty() ? "" : " (they have: " + known + ")");
            }
            at = BlockPos.of(saved.anchor);
            radius = saved.radius;
            chest = SavedAreas.spots(saved);
        } else {
            at = com.mcaaiexpansion.build.Builds.lookedGround(p);
            if (at == null || !at.closerThan(p.blockPosition(), 48)) {
                at = p.blockPosition();
            }
            BlockPos pointed = at;
            at = WorkArea.snap(p, at, Math.max(4, Math.min(24, radius <= 0 ? 12 : radius)), c);
            snapped = !at.equals(pointed);
        }
        radius = Math.max(4, Math.min(24, radius <= 0 ? 12 : radius));
        Offer o = new Offer(newId(v), "work", p.getUUID(), v.getUUID(), f.kind().getItem(), priceCount, priceCount + " " + f.kind().getHoverName().getString(),
                null, 0, "", minutes, c.name(), at, radius, v.level().getGameTime() + WORK_VALID, chest);
        put(o, v, p, settled(v, o)
                ? Component.translatable("mca_ai_expansion.offer.work.paid.chat", v.getName(), minutes, choreWord(c.name()), o.priceLabel())
                : Component.translatable("mca_ai_expansion.offer.work.chat", v.getName(), o.priceLabel(), minutes, choreWord(c.name())));
        WorkArea.show(p, "work-" + o.id(), at, radius, (int) WORK_VALID);
        if (settled(v, o)) {
            return "offer made: " + minutes + " minutes of " + choreWord(c.name()) + " around " + at.toShortString() + (snapped ? " (moved to the nearest trees or ripe crops, as there were none where they pointed; an outline of the " : " (where they are pointing; an outline of the ")
                    + "area is showing). " + p.getScoreboardName() + " ALREADY PAID you " + o.priceLabel() + " in advance, so do not ask them to pay again: once they are "
                    + "happy with the area (they can move or resize it with adjust_work_area and pick a chest with set_work_chest), start with start_work when they say so. "
                    + "What you gather is theirs. Tell them in your own words.";
        }
        return "offer made: " + p.getScoreboardName() + " can hire you for " + minutes + " minutes of " + choreWord(c.name()) + " around " + at.toShortString()
                + (snapped ? " (moved to the nearest trees or ripe crops, as there were none where they pointed; an outline of the area is showing)" : " (where they are pointing; an outline of the area is showing)") + " for " + o.priceLabel() + ", with one click. What you gather then is theirs. "
                + "They can move or resize the area (adjust_work_area) and choose a chest for the goods (set_work_chest) before paying. Tell them the deal in your own words.";
    }

    /**
     * do_chore: a chore for the player as a favour (no pay), through the same work area as paid work: an outline where they
     * point that they can move, a chest if they like, one click to agree, and what is gathered is theirs. Needs
     * policy.favourHearts, at most 20 minutes, once every 3 days per villager and player (a mercenary is paid already,
     * a village leader commands).
     */
    public static String offerFavour(VillagerEntityMCA v, ServerPlayer p, String choreName, int minutes, int radius, String areaName) {
        if (v.isBaby()) {
            return "refused: you are a child";
        }
        if (Deals.paying(v, p.getUUID())) {
            return "refused: " + p.getScoreboardName() + " wants to pay for this work, so it is not a favour: agree a price and use offer_work"
                    + (Deals.prepaidAny(v, p.getUUID()) ? " (what they already paid you in advance counts toward it)" : "");
        }
        String no = Policy.check(Policy.Order.WORK, v, p);
        if (no != null) {
            return "refused: " + no;
        }
        net.conczin.mca.resources.Rank rank = Relations.rank(v, p);
        boolean leader = rank != null && rank.isAtLeast(net.conczin.mca.resources.Rank.MAYOR)
                && com.mcaaiexpansion.Config.get(com.mcaaiexpansion.Config.POLICY_MAYOR_OVERRIDES::get, true);
        boolean mercenary = "mercenary".equals(Tools.job(v));
        boolean family = Relations.family(v, p) != null;
        int need = com.mcaaiexpansion.Config.get(com.mcaaiexpansion.Config.POLICY_FAVOUR_HEARTS::get, 75);
        int have = Relations.hearts(v, p);
        if (!leader && !mercenary && !family && have < need) {
            return "refused: you only do chores for nothing for people you are close to (" + have + " hearts, need " + need
                    + "); they could pay you for the work instead (offer_work)";
        }
        long wait = leader || mercenary ? 0 : Deals.favourWait(v, p.getUUID());
        if (wait > 0) {
            long hours = Math.max(1, wait / 1000); // an in-game hour is 1000 ticks
            return "refused: you already did a chore for " + p.getScoreboardName() + " as a favour lately; not again for about "
                    + (hours >= 24 ? (hours / 24) + " more days" : hours + " more hours") + ". They could pay you for the work instead (offer_work)";
        }
        Chore c = Contracts.chore(choreName);
        if (c == null) {
            return "refused: the work is chop, harvest, fish, hunt or mine";
        }
        String tool = Contracts.missingTool(v, c);
        if (!tool.isEmpty()) {
            Deals.expect(v, p.getUUID()); // the tool they hand over next is lent for this job
            return "refused: you need " + tool + " for that and have none; they could lend you one";
        }
        minutes = Math.max(5, Math.min(mercenary || leader ? 240 : com.mcaaiexpansion.Config.get(com.mcaaiexpansion.Config.POLICY_FAVOUR_MINUTES::get, 20), minutes <= 0 ? 20 : minutes));
        BlockPos at;
        boolean snapped = false;
        java.util.List<Long> chest = new java.util.ArrayList<>();
        if (areaName != null && !areaName.isBlank()) {
            SavedAreas.Area saved = SavedAreas.get(p, areaName);
            if (saved == null) {
                String known = SavedAreas.names(p);
                return "refused: " + p.getScoreboardName() + " has no saved work area called \"" + areaName + "\" here"
                        + (known.isEmpty() ? "" : " (they have: " + known + ")");
            }
            at = BlockPos.of(saved.anchor);
            radius = saved.radius;
            chest = SavedAreas.spots(saved);
        } else {
            at = com.mcaaiexpansion.build.Builds.lookedGround(p);
            if (at == null || !at.closerThan(p.blockPosition(), 48)) {
                at = p.blockPosition();
            }
            BlockPos pointed = at;
            at = WorkArea.snap(p, at, Math.max(4, Math.min(24, radius <= 0 ? 12 : radius)), c);
            snapped = !at.equals(pointed);
        }
        radius = Math.max(4, Math.min(24, radius <= 0 ? 12 : radius));
        Offer o = new Offer(newId(v), "work", p.getUUID(), v.getUUID(), null, 0, "",
                null, 0, "", minutes, c.name(), at, radius, v.level().getGameTime() + WORK_VALID, chest);
        put(o, v, p, Component.translatable("mca_ai_expansion.offer.favour.chat", v.getName(), minutes, choreWord(c.name())));
        WorkArea.show(p, "work-" + o.id(), at, radius, (int) WORK_VALID);
        return "offer made: " + minutes + " minutes of " + choreWord(c.name()) + " for " + p.getScoreboardName() + " as a favour, around " + at.toShortString()
                + (snapped ? " (moved to the nearest trees or ripe crops, as there were none where they pointed; an outline of the area is showing)" : " (where they are pointing; an outline of the area is showing)") + ". They can move or resize the area (adjust_work_area) and choose a chest for the "
                + "goods (set_work_chest) first; then they click to agree, or you start with start_work when they say go ahead. What you gather is theirs. "
                + "A favour like this happens once every few days at most. Tell them in your own words.";
    }

    /**
     * The builder's fixed price for a proposed build, as a one-click offer (emeralds handed over first count). Returns
     * whether it is already paid in advance.
     */
    public static boolean offerBuild(VillagerEntityMCA v, ServerPlayer p, com.mcaaiexpansion.build.Builds.Job j) {
        int price = j.price == null ? 6 : j.price;
        Offer o = new Offer(newId(v), "build", p.getUUID(), v.getUUID(), net.minecraft.world.item.Items.EMERALD, price,
                price + " " + new ItemStack(net.minecraft.world.item.Items.EMERALD).getHoverName().getString(),
                null, 0, j.name, 0, j.id, null, 0, v.level().getGameTime() + WORK_VALID, null);
        Deals.payIntent(v, p.getUUID());
        boolean paid = settled(v, o);
        put(o, v, p, paid ? Component.translatable("mca_ai_expansion.offer.build.paid.chat", v.getName(), j.name, o.priceLabel())
                : Component.translatable("mca_ai_expansion.offer.build.chat", v.getName(), o.priceLabel(), j.name));
        return paid;
    }

    /** confirm_build: start the proposed build if it is paid for (in advance, or now from what was handed over); otherwise show the offer again. */
    public static String confirmBuild(VillagerEntityMCA v, ServerPlayer p, com.mcaaiexpansion.build.Builds.Job j) {
        if (!j.proposed) {
            return "build " + j.id + " (" + j.name + ") is already under way";
        }
        if (j.paid) {
            return com.mcaaiexpansion.build.Builds.confirm(j, v.getServer());
        }
        if (j.price == null) {
            j.price = com.mcaaiexpansion.build.Builds.priceFor(j, (net.minecraft.server.level.ServerLevel) v.level(), v);
        }
        Offer o = open(p, v);
        if (o == null || !"build".equals(o.kind()) || !j.id.equals(o.chore())) {
            offerBuild(v, p, j);
            o = open(p, v);
        }
        if (o != null && settled(v, o)) {
            return pay(p, o.id()) > 0 ? "confirmed and paid (" + o.priceLabel() + " from what they gave you); building starts now"
                    : "refused: it could not be started (you are too far apart)";
        }
        return "refused: " + p.getScoreboardName() + " has not paid your price yet (" + j.price + " emeralds); the offer is showing again: they pay with one "
                + "click, or hand you the emeralds";
    }

    static String choreWord(String chore) {
        return switch (chore) {
            case "CHOP" -> "chopping trees";
            case "HARVEST" -> "harvesting";
            case "FISH" -> "fishing";
            case "HUNT" -> "hunting";
            case "PROSPECT" -> "mining";
            default -> chore.toLowerCase(java.util.Locale.ROOT);
        };
    }

    private static String newId(VillagerEntityMCA v) {
        return Long.toString(Math.abs(v.getRandom().nextLong()) % 1_000_000_000L, 36);
    }

    private static void put(Offer o, VillagerEntityMCA v, ServerPlayer p, Component what) {
        OFFERS.values().removeIf(x -> {
            boolean old = x.player().equals(p.getUUID()) && x.villager().equals(v.getUUID());
            if (old && "work".equals(x.kind())) {
                WorkArea.hide(p, "work-" + x.id());
            }
            return old;
        });
        OFFERS.put(o.id(), o);
        p.sendSystemMessage(what.copy().withStyle(ChatFormatting.GOLD).append(" ")
                .append(Component.translatable("mca_ai_expansion.offer.accept").withStyle(s -> s.withColor(ChatFormatting.GREEN).withUnderlined(true)
                        .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/mcaai pay " + o.id()))
                        .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, o.price() == null
                                ? Component.translatable("mca_ai_expansion.offer.favour.hover", v.getName())
                                : Component.translatable("mca_ai_expansion.offer.hover", o.priceLabel(), v.getName()))))));
        MenuTalk.refresh(p, v);
    }

    /** Move or resize the open work offer's area (the hirer only), or null when there is none. */
    public static String adjustWork(VillagerEntityMCA v, ServerPlayer p, boolean here, int up, int forward, int right, int north, int east, int south, int west, int size) {
        Offer o = open(p, v);
        if (o == null || !"work".equals(o.kind())) {
            return null;
        }
        BlockPos a = WorkArea.moved(p, o.anchor(), here, up, forward, right, north, east, south, west);
        int r = size > 0 ? Math.max(4, Math.min(24, size)) : o.radius();
        Offer n = o.withArea(a, r);
        OFFERS.put(o.id(), n);
        WorkArea.show(p, "work-" + o.id(), a, r, (int) Math.max(20, o.expires() - v.level().getGameTime()));
        return "moved the work area: now " + (2 * r + 1) + " x " + (2 * r + 1) + " blocks around " + a.toShortString() + "; the outline shows it (not paid yet)";
    }

    /** Choose the chest for the goods on the open work offer, or null when there is none. */
    public static String chestForWork(VillagerEntityMCA v, ServerPlayer p, BlockPos chest, String mode) {
        Offer o = open(p, v);
        if (o == null || !"work".equals(o.kind())) {
            return null;
        }
        java.util.List<Long> list = new java.util.ArrayList<>(o.chests() == null ? java.util.List.of() : o.chests());
        String r = Chests.change(list, chest, mode);
        if (r != null) {
            return r;
        }
        OFFERS.put(o.id(), o.withChests(list));
        return list.isEmpty() ? "no chest for the goods from this job any more: you hand them over in person (not paid yet)"
                : "the goods from this job will go into " + Chests.words((net.minecraft.server.level.ServerLevel) v.level(), list)
                + (list.size() > 1 ? ", the first with room first" : "") + " (not paid yet)";
    }

    /** Show the open work offer's outline again. */
    public static boolean showWork(VillagerEntityMCA v, ServerPlayer p) {
        Offer o = open(p, v);
        if (o == null || !"work".equals(o.kind())) {
            return false;
        }
        WorkArea.show(p, "work-" + o.id(), o.anchor(), o.radius(), (int) Math.max(20, o.expires() - v.level().getGameTime()));
        return true;
    }

    /** The open work offer of this villager to this player, or null. */
    public static Offer workOffer(VillagerEntityMCA v, ServerPlayer p) {
        Offer o = open(p, v);
        return o != null && "work".equals(o.kind()) ? o : null;
    }

    /** Does this villager have an open work offer to anyone? (tool relevance) */
    public static boolean hasWorkOffer(VillagerEntityMCA v) {
        long now = v.level().getGameTime();
        return OFFERS.values().stream().anyMatch(o -> o.villager().equals(v.getUUID()) && "work".equals(o.kind()) && o.expires() > now);
    }

    /** The open offer of this villager to this player, for the talk menu, or null. */
    public static Offer open(ServerPlayer p, VillagerEntityMCA v) {
        long now = v.level().getGameTime();
        for (Offer o : OFFERS.values()) {
            if (o.player().equals(p.getUUID()) && o.villager().equals(v.getUUID()) && o.expires() > now) {
                return o;
            }
        }
        return null;
    }

    /** "p|id|kind|..." for the talk menu's button. */
    /** Is nothing left to pay for this offer (a favour, or a work price already paid in advance)? */
    public static boolean settled(VillagerEntityMCA v, Offer o) {
        return o.price() == null || ("work".equals(o.kind()) || "build".equals(o.kind())) && Deals.prepaid(v, o.player(), o.price()) >= o.priceCount();
    }

    /** start_work: the player is happy with the area and has nothing left to pay, so the villager starts on their word. */
    public static String start(VillagerEntityMCA v, ServerPlayer p) {
        Offer o = open(p, v);
        if (o == null || !"work".equals(o.kind())) {
            return "refused: there is no work offer between you to start";
        }
        if (!settled(v, o)) {
            return "refused: " + p.getScoreboardName() + " has not paid yet (" + o.priceLabel() + "); they agree and pay with one click on the offer";
        }
        return pay(p, o.id()) > 0 ? "started: you are at work in the area now" : "refused: the offer could not be started (it ran out, or you are too far apart)";
    }

    static String line(Offer o, VillagerEntityMCA v) {
        if ("build".equals(o.kind())) {
            return "p|" + o.id() + "|build|" + (v != null && settled(v, o) ? "paid:" : "") + o.priceLabel() + "|" + o.giveLabel();
        }
        if ("work".equals(o.kind()) && o.price() != null && v != null && settled(v, o)) {
            return "p|" + o.id() + "|work|paid:" + o.priceLabel() + "|" + o.minutes() + "|" + choreWord(o.chore()); // already paid: the button only starts it
        }
        return line(o);
    }

    static String line(Offer o) {
        return switch (o.kind()) {
            case "trade" -> "p|" + o.id() + "|trade|" + o.giveLabel() + "|" + o.priceLabel();
            case "work" -> "p|" + o.id() + "|work|" + o.priceLabel() + "|" + o.minutes() + "|" + choreWord(o.chore());
            case "build" -> "p|" + o.id() + "|build|" + o.priceLabel() + "|" + o.giveLabel();
            default -> "p|" + o.id() + "|service|" + o.priceLabel() + "|" + o.minutes();
        };
    }

    // ---- accepting (the click) ----

    public static int pay(ServerPlayer p, String id) {
        Offer o = OFFERS.get(id);
        if (o == null || !o.player().equals(p.getUUID())) {
            p.displayClientMessage(Component.translatable("mca_ai_expansion.offer.gone").withStyle(ChatFormatting.GRAY), true);
            return 0;
        }
        if (!(p.serverLevel().getEntity(o.villager()) instanceof VillagerEntityMCA v) || !v.isAlive() || v.distanceTo(p) > 16
                || v.level().getGameTime() > o.expires()) {
            OFFERS.remove(id);
            p.displayClientMessage(Component.translatable("mca_ai_expansion.offer.gone").withStyle(ChatFormatting.GRAY), true);
            return 0;
        }
        Inventory inv = p.getInventory();
        boolean favour = o.price() == null;
        int fromHeld = favour ? 0 : Math.min(o.priceCount(), Deals.prepaid(v, p.getUUID(), o.price()));
        if (!favour && count(inv, o.price()) + fromHeld < o.priceCount()) {
            p.displayClientMessage(Component.translatable("mca_ai_expansion.offer.short", o.priceLabel()).withStyle(ChatFormatting.RED), true);
            return 0;
        }
        com.mcaaiexpansion.build.Builds.Job buildJob = o.kind().equals("build") ? com.mcaaiexpansion.build.Builds.byId(o.chore()) : null;
        if (o.kind().equals("build") && (buildJob == null || !buildJob.proposed || buildJob.paid || !buildJob.builders.contains(v.getUUID().toString()))) {
            OFFERS.remove(id);
            p.displayClientMessage(Component.translatable("mca_ai_expansion.offer.gone").withStyle(ChatFormatting.GRAY), true);
            return 0;
        }
        if (o.kind().equals("trade") && count(v.getInventory(), o.give()) - Contracts.owed(v, new ItemStack(o.give())) < o.giveCount()) {
            OFFERS.remove(id);
            p.displayClientMessage(Component.translatable("mca_ai_expansion.offer.gone").withStyle(ChatFormatting.GRAY), true);
            return 0;
        }
        OFFERS.remove(id);
        // the player's side, into the villager's pockets (its own now): first what they already paid in advance, then from their pockets
        if (!favour) {
            Deals.usePrepaid(v, p.getUUID(), o.price(), fromHeld);
            move(inv, o.price(), o.priceCount() - fromHeld, v);
            inv.setChanged();
        }
        String note;
        switch (o.kind()) {
            case "trade" -> {
                // the villager's side, into the player's pockets
                int left = o.giveCount();
                var vi = v.getInventory();
                for (int i = 0; i < vi.getContainerSize() && left > 0; i++) {
                    ItemStack s = vi.getItem(i);
                    if (s.is(o.give())) {
                        ItemStack out = s.split(Math.min(left, s.getCount()));
                        left -= out.getCount();
                        Tools.handTo(p, out);
                    }
                }
                Gifts.used(v, new ItemStack(o.give()), Math.max(0, Gifts.gifted(v, new ItemStack(o.give())) - count(vi, o.give())));
                note = "(" + p.getScoreboardName() + " traded you " + o.priceLabel() + " for your " + o.giveLabel() + ".)";
                p.displayClientMessage(Component.translatable("mca_ai_expansion.offer.trade.done", o.priceLabel(), o.giveLabel(), v.getName())
                        .withStyle(ChatFormatting.GREEN), true);
            }
            case "work" -> {
                Attention.stop(v.getUUID()); // off to work, not standing with the player
                WorkArea.hide(p, "work-" + o.id());
                Contracts.start(v, p, Chore.valueOf(o.chore()), o.anchor(), o.radius(), o.minutes(), o.chests());
                if (favour) {
                    if (!"mercenary".equals(Tools.job(v))) {
                        Deals.favourDone(v, p.getUUID());
                    }
                    note = "(" + p.getScoreboardName() + " took you up on your favour: " + o.minutes() + " minutes of " + choreWord(o.chore())
                            + " around " + o.anchor().toShortString() + "; what you gather is theirs.)";
                    p.displayClientMessage(Component.translatable("mca_ai_expansion.offer.favour.done", v.getName(), o.minutes(), choreWord(o.chore()))
                            .withStyle(ChatFormatting.GREEN), true);
                } else {
                    note = "(" + p.getScoreboardName() + " paid you " + o.priceLabel() + " to do " + o.minutes() + " minutes of " + choreWord(o.chore())
                            + " around " + o.anchor().toShortString() + "; what you gather is theirs.)";
                    p.displayClientMessage(Component.translatable("mca_ai_expansion.offer.work.done", o.priceLabel(), v.getName(), o.minutes())
                            .withStyle(ChatFormatting.GREEN), true);
                }
            }
            case "build" -> {
                buildJob.paid = true;
                com.mcaaiexpansion.build.Builds.confirm(buildJob, p.server);
                Attention.stop(v.getUUID()); // off to build, not standing with the player
                note = "(" + p.getScoreboardName() + " paid you " + o.priceLabel() + " to build the " + o.giveLabel() + "; you started, and keep at it until it is done.)";
                p.displayClientMessage(Component.translatable("mca_ai_expansion.offer.build.done", o.priceLabel(), v.getName(), o.giveLabel())
                        .withStyle(ChatFormatting.GREEN), true);
            }
            default -> {
                Service.paid(v, p, o.minutes());
                note = "(" + p.getScoreboardName() + " paid you " + o.priceLabel() + " for " + o.minutes() + " more minutes of your time.)";
                p.displayClientMessage(Component.translatable("mca_ai_expansion.offer.done", o.priceLabel(), v.getName(), o.minutes())
                        .withStyle(ChatFormatting.GREEN), true);
            }
        }
        try {
            List<Tuple<String, String>> mem = com.mcaaiexpansion.ChatMemory.memory().computeIfAbsent(v.getUUID(), k -> new LinkedList<>());
            synchronized (mem) {
                mem.add(new Tuple<>("user", note));
                mem.add(new Tuple<>("assistant", "(Done.)"));
            }
            com.mcaaiexpansion.ChatMemoryStore.save(p.server);
        } catch (Throwable ignored) {
        }
        v.level().playSound(null, v.blockPosition(), net.minecraft.sounds.SoundEvents.VILLAGER_YES, net.minecraft.sounds.SoundSource.NEUTRAL, 1F, 1F);
        McaAiExpansion.LOG.info("[deal] {} {} with {}: {}", p.getScoreboardName(), o.kind(), v.getName().getString(), note);
        MenuTalk.refresh(p, v);
        return 1;
    }

    private static void move(Inventory from, Item item, int count, VillagerEntityMCA to) {
        for (int i = 0; i < from.getContainerSize() && count > 0; i++) {
            ItemStack s = from.getItem(i);
            if (s.is(item)) {
                ItemStack took = s.split(Math.min(count, s.getCount()));
                count -= took.getCount();
                ItemStack rest = to.getInventory().addItem(took);
                if (!rest.isEmpty()) {
                    to.spawnAtLocation(rest); // pockets full: at its feet, still its own
                }
            }
        }
    }

    public static void register(CommandDispatcher<CommandSourceStack> d) {
        d.register(Commands.literal("mcaai").then(Commands.literal("pay").then(Commands.argument("id", StringArgumentType.word())
                .executes(c -> pay(c.getSource().getPlayerOrException(), StringArgumentType.getString(c, "id"))))));
        Player2.register(d);
    }

    public static void forgetPlayer(UUID player) {
        OFFERS.values().removeIf(o -> o.player().equals(player));
    }

    public static void reset() {
        OFFERS.clear();
    }

    private Offers() {
    }
}
