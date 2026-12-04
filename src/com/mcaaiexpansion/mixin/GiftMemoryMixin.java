package com.mcaaiexpansion.mixin;

import com.mcaaiexpansion.ChatMemoryStore;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.BreedableRelationship;
import net.conczin.mca.entity.ai.Memories;
import net.conczin.mca.entity.interaction.gifts.GiftType;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Tuple;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.LinkedList;
import java.util.List;

// MCA puts an accepted gift into the villager's inventory, but the chat AI never hears about it ("do you like the
// sword?" -> "what sword?"). Write accepted gifts into the villager's conversation memory.
@Mixin(value = BreedableRelationship.class, remap = false, priority = 900) // the infection cure looks at a gift before other addons (Townstead)
public abstract class GiftMemoryMixin {
    @org.spongepowered.asm.mixin.Unique
    private static final ThreadLocal<Object[]> MCAAI_BEFORE = new ThreadLocal<>();

    @org.spongepowered.asm.mixin.Unique
    private static java.lang.reflect.Field mcaai$entityField;

    /** MCA's Relationship.entity (declared in the parent class, so not shadowable here). */
    private VillagerEntityMCA mcaai$villager() {
        try {
            if (mcaai$entityField == null) {
                java.lang.reflect.Field f = net.conczin.mca.entity.ai.Relationship.class.getDeclaredField("entity");
                f.setAccessible(true);
                mcaai$entityField = f;
            }
            return mcaai$entityField.get(this) instanceof VillagerEntityMCA v ? v : null;
        } catch (Throwable t) {
            return null;
        }
    }

    // A villager that is turning into a zombie always takes a golden apple, of any kind, whatever MCA would say to the gift.
    @Inject(method = "giveGift", at = @At("HEAD"), cancellable = true, remap = false)
    private void mcaai$cure(ServerPlayer player, Memories memories, CallbackInfo ci) {
        try {
            VillagerEntityMCA v = mcaai$villager();
            if (v != null && com.mcaaiexpansion.ai.Sickness.gift(v, player)) {
                ci.cancel();
            }
        } catch (Throwable t) {
            com.mcaaiexpansion.McaAiExpansion.warnOnce("cure:" + t.getClass().getName(), "Could not check a gift for a cure", t);
        }
    }

    @Inject(method = "acceptGift", at = @At("HEAD"), remap = false)
    private void mcaai$before(ItemStack stack, GiftType type, ServerPlayer player, Memories memories, CallbackInfo ci) {
        VillagerEntityMCA v = mcaai$villager();
        if (v != null) {
            MCAAI_BEFORE.set(new Object[]{stack.copy(), count(v.getInventory(), stack), v, memories.getHearts()});
        }
    }

    @Inject(method = "acceptGift", at = @At("TAIL"), remap = false)
    private void mcaai$after(ItemStack stack, GiftType type, ServerPlayer player, Memories memories, CallbackInfo ci) {
        Object[] before = MCAAI_BEFORE.get();
        MCAAI_BEFORE.remove();
        if (before == null) {
            return;
        }
        ItemStack gift = (ItemStack) before[0];
        VillagerEntityMCA v = (VillagerEntityMCA) before[2];
        int got = count(v.getInventory(), gift) - (int) before[1];
        if (got <= 0) {
            return; // refused
        }
        try {
            if (v.getServer() != null) {
                ChatMemoryStore.load(v.getServer()); // saved memory first, so this does not replace it
            }
            boolean deal = com.mcaaiexpansion.ai.Deals.expecting(v, player, gift);
            boolean forBuild = deal && com.mcaaiexpansion.ai.Deals.forBuild(v, player.getUUID(), gift);
            List<Tuple<String, String>> mem = com.mcaaiexpansion.ChatMemory.memory().computeIfAbsent(v.getUUID(), k -> new LinkedList<>());
            synchronized (mem) {
                if (forBuild) {
                    mem.add(new Tuple<>("user", "(" + player.getScoreboardName() + " gave you " + got + " " + gift.getHoverName().getString()
                            + " for the build: not a gift or payment, still theirs. It goes into the build, and what is left goes back to them.)"));
                    mem.add(new Tuple<>("assistant", "(You hold it for the build, in your inventory.)"));
                } else if (deal && com.mcaaiexpansion.ai.Deals.lends(gift)) {
                    mem.add(new Tuple<>("user", "(" + player.getScoreboardName() + " lent you " + got + " " + gift.getHoverName().getString()
                            + " for the job: not a gift, still theirs, it goes back when the job is done.)"));
                    mem.add(new Tuple<>("assistant", "(You hold it for them, in your inventory.)"));
                } else if (deal) {
                    mem.add(new Tuple<>("user", "(" + player.getScoreboardName() + " paid you " + got + " " + gift.getHoverName().getString()
                            + " in advance for the deal you are talking about: not a gift but their payment, so it pays for that deal.)"));
                    mem.add(new Tuple<>("assistant", "(It is yours now, in your inventory, as payment.)"));
                } else {
                    mem.add(new Tuple<>("user", "(" + player.getScoreboardName() + " gave you " + got + " " + gift.getHoverName().getString() + " as a gift."
                            + com.mcaaiexpansion.ai.Quirks.giftNote(v, gift) + ")"));
                    mem.add(new Tuple<>("assistant", "(You accepted it. It is yours now, in your inventory.)"));
                }
            }
            com.mcaaiexpansion.ChatMemory.lastInteractions().put(v.getUUID(), v.level().getGameTime());
            int value = memories.getHearts() - (int) before[3];
            if (deal) {
                // payment, a lent tool, the player's side of a trade: no hearts for it, and not the villager's own
                if (value != 0) {
                    memories.modHearts(-value);
                }
                com.mcaaiexpansion.ai.Deals.hold(v, player.getUUID(), gift, got);
                com.mcaaiexpansion.ai.Combat.showBetterWeapon(v);
                if (!forBuild) {
                    com.mcaaiexpansion.ai.Payments.received(v, player.getUUID(), gift, got);
                }
                ChatMemoryStore.save(v.getServer());
                return;
            }
            int bonus = com.mcaaiexpansion.ai.Personalities.giftBonus(v, gift, value) // relaxed: food pleases them more
                    + com.mcaaiexpansion.ai.Quirks.giftHearts(v, gift); // its favourite food, flower, colour... or what it cannot stand
            if (bonus != 0) {
                memories.modHearts(bonus);
                value += bonus;
            }
            boolean slow = com.mcaaiexpansion.Config.get(com.mcaaiexpansion.Config.CHAT_HEARTS_SLOW_MCA::get, false);
            if (value > 0 && slow) {
                // slow hearts: MCA's value can be 30+ for a diamond block, so hearts grow more slowly than the gift's worth
                int max = com.mcaaiexpansion.Config.get(com.mcaaiexpansion.Config.CHAT_HEARTS_GIFT_MAX::get, 5);
                int scaled = Math.max(1, Math.min(max, (int) Math.round(Math.pow(value, 0.6))));
                if (scaled != value) {
                    memories.modHearts(scaled - value);
                    value = scaled;
                }
            }
            if (value > 0 && slow) {
                // slow hearts: one daily warmth budget for gifts and talk together: what is over today's budget is not gained
                int allowed = com.mcaaiexpansion.ai.Feelings.budget(v, player, value);
                if (allowed < value) {
                    memories.modHearts(allowed - value);
                    com.mcaaiexpansion.McaAiExpansion.LOG.info("[hearts] {} <- {} gift: +{} of +{} (daily warmth reached)", v.getName().getString(),
                            player.getScoreboardName(), allowed, value);
                    value = allowed;
                }
            }
            com.mcaaiexpansion.ai.Gifts.record(v, gift, got, player.getUUID(), player.getScoreboardName(), value);
            com.mcaaiexpansion.ai.Combat.showBetterWeapon(v);
            com.mcaaiexpansion.ai.Payments.received(v, player.getUUID(), gift, got);
            ChatMemoryStore.save(v.getServer());
        } catch (Throwable ignored) {
            // never break gifting
        }
    }

    private static int count(SimpleContainer inv, ItemStack like) {
        int n = 0;
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (ItemStack.isSameItemSameComponents(s, like)) {
                n += s.getCount();
            }
        }
        return n;
    }
}
