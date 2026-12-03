package com.mcaaiexpansion.ai;

import com.mcaaiexpansion.Config;
import com.mcaaiexpansion.McaAiExpansion;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.Memories;
import net.conczin.mca.entity.ai.MoveState;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.tags.TagKey;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Curing MCA's zombie infection. MCA only does it for a plain golden apple given with its Gift button. Here a villager
 * that is turning always takes any golden apple (the item tag mca_ai_expansion:infection_cures adds more), however it
 * gets it: as a gift (also with full pockets), thrown to it, from another villager, or one it had already. It eats
 * it at once, is cured the way MCA does it, and thanks whoever gave it. Server thread only; no AI requests.
 */
public final class Sickness {
    public static final TagKey<Item> CURES = TagKey.create(Registries.ITEM,
            ResourceLocation.fromNamespaceAndPath(McaAiExpansion.MOD_ID, "infection_cures"));

    private record From(UUID player, long at) {
    }

    private record Visit(UUID patient, UUID asker, long until) {
    }

    /** villager -> the player who last gave it a cure */
    private static final Map<UUID, From> FROM = new ConcurrentHashMap<>();
    /** healer -> who it is bringing a cure to */
    private static final Map<UUID, Visit> VISITS = new ConcurrentHashMap<>();
    private static final long THANK_FOR = 6000, VISIT_TIME = 2400;
    private static final int FIND = 48, LINES = 4;
    private static final double THROWN = 3, HAND = 3.5;

    public static boolean cures(ItemStack s) {
        return !s.isEmpty() && (s.is(Items.GOLDEN_APPLE) || s.is(Items.ENCHANTED_GOLDEN_APPLE) || s.is(CURES));
    }

    private static boolean on() {
        return Config.get(Config.LIFE_GOLDEN_APPLES::get, true);
    }

    private static boolean turning(VillagerEntityMCA v) {
        return v.isAlive() && Relations.infection(v) >= 0;
    }

    /** MCA's Gift button, before MCA looks at the gift: true if this was the cure (MCA must not handle it as well). */
    public static boolean gift(VillagerEntityMCA v, ServerPlayer p) {
        ItemStack hand = p.getMainHandItem();
        if (!on() || !turning(v) || !cures(hand)) {
            return false;
        }
        cure(v, p.hasInfiniteMaterials() ? hand.copyWithCount(1) : hand.split(1), p, null);
        return true;
    }

    /** It picked up something a player threw: if that is a cure, remember who to thank. */
    static void received(VillagerEntityMCA v, UUID player, ItemStack stack) {
        if (cures(stack)) {
            FROM.put(v.getUUID(), new From(player, v.level().getGameTime()));
        }
    }

    /** Every 20 ticks per villager; does nothing unless it is turning or on its way to treat someone. */
    public static void tick(VillagerEntityMCA v) {
        if (!(v.level() instanceof ServerLevel level) || !on()) {
            return;
        }
        if (turning(v)) {
            VISITS.remove(v.getUUID()); // its own cure first
            if (!eatOwn(v)) {
                takeThrown(v, level);
            }
            return;
        }
        Visit visit = VISITS.get(v.getUUID());
        if (visit != null) {
            visit(v, level, visit);
        }
    }

    /** Eats a cure it carries. Its own first; one it holds for somebody only when there is no other: its life comes first. */
    private static boolean eatOwn(VillagerEntityMCA v) {
        SimpleContainer inv = v.getInventory();
        int slot = -1;
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (cures(s)) {
                if (carried(v, s) > Deals.heldTotal(v, s)) {
                    slot = i;
                    break;
                }
                if (slot < 0) {
                    slot = i;
                }
            }
        }
        if (slot < 0) {
            return false;
        }
        From from = FROM.get(v.getUUID());
        ServerPlayer giver = from == null || v.level().getGameTime() - from.at() > THANK_FOR || v.getServer() == null ? null
                : v.getServer().getPlayerList().getPlayer(from.player());
        cure(v, take(v, slot), giver, null);
        return true;
    }

    /** One item out of its inventory, with the gift and deal records kept right. */
    private static ItemStack take(VillagerEntityMCA v, int slot) {
        ItemStack one = v.getInventory().removeItem(slot, 1);
        int left = carried(v, one);
        int over = Gifts.gifted(v, one) - left;
        if (over > 0) {
            Gifts.used(v, one, over);
        }
        Deals.gone(v, one, left);
        return one;
    }

    private static int carried(VillagerEntityMCA v, ItemStack like) {
        int n = 0;
        for (int i = 0; i < v.getInventory().getContainerSize(); i++) {
            if (v.getInventory().getItem(i).is(like.getItem())) {
                n += v.getInventory().getItem(i).getCount();
            }
        }
        return n;
    }

    /** A cure a player just threw at its feet, with that player still close by (never one lost or dropped long ago). */
    private static void takeThrown(VillagerEntityMCA v, ServerLevel level) {
        for (ItemEntity it : level.getEntitiesOfClass(ItemEntity.class, v.getBoundingBox().inflate(THROWN),
                e -> e.isAlive() && e.getAge() > 10 && e.getAge() < 1200 && cures(e.getItem()))) {
            if (it.getOwner() instanceof ServerPlayer p && p.level() == level && p.distanceTo(v) <= 8) {
                ItemStack rest = it.getItem().copy();
                ItemStack one = rest.split(1);
                v.take(it, 1);
                if (rest.isEmpty()) {
                    it.discard();
                } else {
                    it.setItem(rest);
                }
                cure(v, one, p, null);
                return;
            }
        }
    }

    /** Eats the cure (already taken from wherever it was) and is cured, as with MCA's own gift, then says thank you. */
    private static void cure(VillagerEntityMCA v, ItemStack one, ServerPlayer giver, VillagerEntityMCA healer) {
        ServerLevel level = (ServerLevel) v.level();
        String what = one.getHoverName().getString();
        int progress = Math.round(Math.max(0, Relations.infection(v)) * 100);
        v.setInfected(false);
        if (one.has(DataComponents.FOOD)) {
            v.eat(level, one);
        } else {
            level.playSound(null, v.blockPosition(), SoundEvents.GENERIC_EAT, v.getSoundSource(), 1.0F, 1.0F);
        }
        FROM.remove(v.getUUID());
        level.sendParticles(ParticleTypes.HEART, v.getX(), v.getEyeY() + 0.3, v.getZ(), 5, 0.4, 0.3, 0.4, 0.0);
        McaAiExpansion.LOG.info("[sick] {} ate {} and is cured (was {}%){}", v.getName().getString(), what, progress,
                giver != null ? ", from " + giver.getScoreboardName() : healer != null ? ", from " + healer.getName().getString() : "");
        try {
            thank(v, level, what, giver, healer);
        } catch (Throwable t) {
            McaAiExpansion.warnOnce("sick.thanks:" + t.getClass().getName(), "A cured villager could not say thank you", t);
        }
    }

    private static void thank(VillagerEntityMCA v, ServerLevel level, String what, ServerPlayer giver, VillagerEntityMCA healer) {
        String who = giver != null ? giver.getScoreboardName() : healer != null ? healer.getName().getString() : null;
        if (giver != null) {
            Memories m = v.getVillagerBrain().getMemoriesForPlayer(giver);
            int hearts = Feelings.budget(v, giver, Config.get(Config.LIFE_CURE_HEARTS::get, 8));
            if (hearts > 0) {
                m.modHearts(hearts);
                level.broadcastEntityEvent(v, (byte) 16);
                v.getVillagerBrain().modifyMoodValue(hearts);
            }
        }
        Diary.add(v, (who == null ? "you ate " + what : who + " gave you " + what + " and you ate it") + ", and it cured the sickness that was turning you into a zombie");
        Component line = who == null ? Component.translatable("mca_ai_expansion.sick.better")
                : Component.translatable("mca_ai_expansion.sick.thanks." + (1 + v.getRandom().nextInt(LINES)), who);
        if (!v.isSleeping()) {
            if (giver != null && giver.level() == level && giver.distanceTo(v) <= 24) {
                v.getLookControl().setLookAt(giver, 30.0F, 30.0F);
            } else if (healer != null) {
                v.getLookControl().setLookAt(healer, 30.0F, 30.0F);
            }
            Speech.say(v, line);
        }
        if (!Ages.babbles(v)) {
            Brain.rememberOwn(level.getServer(), v, "(" + (who == null ? "You ate " + what + " you had" : who + " gave you " + what + ". You took it gladly and ate it at once")
                    + ". It cured the sickness you had: you are well again" + (who == null ? "" : ", and very thankful to " + who) + ".)", line.getString());
        }
    }

    // ---- from one villager to another ----

    static boolean treating(VillagerEntityMCA v) {
        return VISITS.containsKey(v.getUUID());
    }

    /**
     * give_item to a villager: only a cure, and only to one that is turning. Right away if it is beside it, otherwise
     * it walks over first. Null when no villager of that name is around.
     */
    static String treat(VillagerEntityMCA healer, ServerPlayer asker, String name, String item) {
        String want = ChatRouting.norm(name);
        if (want.isEmpty() || !on()) {
            return null;
        }
        VillagerEntityMCA patient = null;
        for (VillagerEntityMCA o : healer.level().getEntitiesOfClass(VillagerEntityMCA.class, healer.getBoundingBox().inflate(FIND),
                o -> o != healer && o.isAlive() && ChatRouting.norm(o.getName().getString()).equals(want))) {
            if (patient == null || turning(o) && !turning(patient)
                    || turning(o) == turning(patient) && o.distanceToSqr(healer) < patient.distanceToSqr(healer)) {
                patient = o;
            }
        }
        if (patient == null) {
            return null;
        }
        String who = patient.getName().getString();
        if (!turning(patient)) {
            return "refused: " + who + " is a villager and not sick. You can only give other villagers a golden apple, and only to cure the zombie sickness";
        }
        int slot = spare(healer, asker, item);
        if (slot < 0) {
            return "refused: you have no golden apple you can give " + who + " (nothing else cures them)";
        }
        if (healer.distanceTo(patient) <= HAND) {
            hand(healer, patient, slot);
            return "gave " + who + " the golden apple: they ate it at once and are cured";
        }
        if (healer.getVillagerBrain().getMoveState() != MoveState.MOVE) {
            return "refused: " + who + " is " + (int) healer.distanceTo(patient) + "m away, and you are following someone or were told to stay. Say they need to let you go first, or bring you to " + who;
        }
        VISITS.put(healer.getUUID(), new Visit(patient.getUUID(), asker.getUUID(), healer.level().getGameTime() + VISIT_TIME));
        return "not given yet: you set off to " + who + " (" + (int) healer.distanceTo(patient) + "m away) as soon as this talk is over, and give them the golden apple when you get there";
    }

    /** A cure of the kind named (or any golden apple) that is its own, or this player's. */
    private static int spare(VillagerEntityMCA v, ServerPlayer asker, String item) {
        String want = Tools.singular(ChatRouting.norm(item));
        SimpleContainer inv = v.getInventory();
        int any = -1;
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (!cures(s)) {
                continue;
            }
            int others = Deals.heldTotal(v, s);
            if (asker != null) {
                others -= Deals.held(v, asker.getUUID(), s.getItem()) + Deals.prepaid(v, asker.getUUID(), s.getItem());
            }
            if (carried(v, s) <= others) {
                continue; // somebody else's
            }
            if (Tools.singular(ChatRouting.norm(s.getHoverName().getString())).equals(want)) {
                return i;
            }
            if (any < 0) {
                any = i;
            }
        }
        // only an apple (or nothing in particular) may stand for another kind: never hand over something not asked for
        return want.isEmpty() || want.endsWith("apple") ? any : -1;
    }

    private static void hand(VillagerEntityMCA healer, VillagerEntityMCA patient, int slot) {
        healer.getLookControl().setLookAt(patient, 30.0F, 30.0F);
        healer.swing(InteractionHand.MAIN_HAND);
        ItemStack one = take(healer, slot);
        cure(patient, one, null, healer);
        Diary.add(healer, "you cured " + patient.getName().getString() + " of the zombie sickness with a golden apple");
    }

    private static void visit(VillagerEntityMCA v, ServerLevel level, Visit visit) {
        int slot = -1;
        if (level.getEntity(visit.patient()) instanceof VillagerEntityMCA patient && turning(patient) && level.getGameTime() < visit.until()
                && (slot = spare(v, v.getServer().getPlayerList().getPlayer(visit.asker()), "")) >= 0) {
            if (!Errands.free(v)) {
                return; // when it is free again, within the time
            }
            if (v.distanceTo(patient) <= HAND) {
                VISITS.remove(v.getUUID());
                hand(v, patient, slot);
            } else {
                Travel.walk(v, patient.blockPosition(), 0.6F, 2);
            }
            return;
        }
        VISITS.remove(v.getUUID()); // cured, gone, too late, or the cure is gone
        McaAiExpansion.LOG.info("[sick] {} no longer brings anyone a cure", v.getName().getString());
    }

    public static void forgetVillager(UUID id) {
        FROM.remove(id);
        VISITS.remove(id);
    }

    public static void reset() {
        FROM.clear();
        VISITS.clear();
    }

    private Sickness() {
    }
}
