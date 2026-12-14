package com.mcaaiexpansion.mixin;

import com.mcaaiexpansion.ai.Combat;
import com.mcaaiexpansion.ai.Rules;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.brain.VillagerBrain;
import net.minecraft.world.entity.Mob;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// Runs standing orders (every 10 ticks) and fights the brain started (every 2 ticks) for each villager.
@Mixin(value = VillagerBrain.class, remap = false)
public abstract class BehaviourTickMixin {
    @Shadow(remap = false)
    @Final
    private Mob entity;

    @Inject(method = "think()V", at = @At("HEAD"), remap = false)
    private void mcaai$behaviour(CallbackInfo ci) {
        if (!(this.entity instanceof VillagerEntityMCA v) || v.level().isClientSide()) {
            return;
        }
        try {
            if (v.tickCount % 200 == 17) {
                // MCA shows inventory items in the hands and armour slots (the same stacks), and gives guards kit gear that
                // is not a real item: equipment must never drop on death on its own (the inventory drops the real items)
                for (net.minecraft.world.entity.EquipmentSlot slot : net.minecraft.world.entity.EquipmentSlot.values()) {
                    net.minecraft.world.item.ItemStack worn = v.getItemBySlot(slot);
                    if (!worn.isEmpty() && (Combat.inInventory(v, worn) || v.isGuard())) {
                        v.setDropChance(slot, 0.0F); // a mirror of an inventory item, or MCA's guard kit
                    }
                }
            }
            com.mcaaiexpansion.build.Builds.still(v); // using scaffolding: held still (a map lookup for everyone else)
            if (v.tickCount % 2 == 0) {
                Combat.tick(v);
            }
            if (v.tickCount % 10 == 3) {
                Rules.tick(v);
            }
            if (v.tickCount % 10 == 1) {
                com.mcaaiexpansion.ai.Defence.tick(v); // called out: awake and ready (two map lookups for everyone else)
            }
            boolean called = com.mcaaiexpansion.ai.Defence.called(v); // its patrol, post and work wait until the village is safe
            if (v.tickCount % 2 == 1 && v.isGuard() && !called && !com.mcaaiexpansion.ai.Lead.active(v) && !com.mcaaiexpansion.ai.Infirmary.resting(v)) {
                com.mcaaiexpansion.ai.Patrols.tick(v); // walking checks every 10 ticks, standing watch every 2
            }
            int tidyEvery = com.mcaaiexpansion.Config.get(com.mcaaiexpansion.Config.TIDY_MINUTES::get, 10) * 1200;
            if ((v.tickCount + (v.getUUID().hashCode() & 0x7fffffff)) % tidyEvery == 0) {
                com.mcaaiexpansion.ai.Tidy.tick(v); // spread over time per villager
            }
            if (v.tickCount % 100 == 29 && v.isGuard()) {
                com.mcaaiexpansion.ai.Service.tick(v);
            }
            if (v.tickCount % 10 == 7 && !called) {
                com.mcaaiexpansion.ai.Duties.tick(v);
            }
            if (v.tickCount % 20 == 11) {
                com.mcaaiexpansion.ai.Seats.tick(v);
            }
            if (v.tickCount % 20 == 5) {
                com.mcaaiexpansion.ai.Jobs.tick(v); // someone told to stay jobless does not walk to a workstation
            }
            if (v.tickCount % 40 == 13) {
                com.mcaaiexpansion.ai.Rest.tick(v);
            }
            if (v.tickCount % 40 == 17 && !called) {
                com.mcaaiexpansion.ai.Contracts.tick(v); // paid work: time, area, handing over
            }
            if (v.tickCount % 40 == 31) {
                com.mcaaiexpansion.ai.Plans.tick(v); // what it said it would go and do
            }
            if (v.tickCount % 40 == 33) {
                com.mcaaiexpansion.ai.Promises.tick(v); // what it promised to do or tell someone later
            }
            if (v.tickCount % 100 == 41) {
                com.mcaaiexpansion.ai.Meals.hurtTick(v); // badly hurt: eat, or ask someone nearby for help
            }
            if (v.tickCount % 20 == 3) {
                com.mcaaiexpansion.ai.Sickness.tick(v); // turning into a zombie: eats any golden apple it gets
            }
            if (v.tickCount % 20 == 15) {
                com.mcaaiexpansion.ai.Infirmary.tick(v); // ill, or hurt with no food: rests in the infirmary
            }
            if (v.tickCount % 20 == 17) {
                com.mcaaiexpansion.ai.Leftovers.tick(v); // its build is over: the blocks left over go back
            }
            if (v.tickCount % 20 == 19) {
                com.mcaaiexpansion.ai.Lead.tick(v); // leading a player somewhere
            }
            if (v.tickCount % 40 == 35) {
                com.mcaaiexpansion.ai.Dates.tick(v); // only does anything on a date
            }
            if (v.tickCount % 200 == 83) {
                com.mcaaiexpansion.ai.Quirks.tick(v); // fears, allergies, favourite animal, crowds (only with a player near)
            }
            if (v.tickCount % 1200 == 97) {
                com.mcaaiexpansion.ai.Stock.tick(v); // at work: now and then a new piece of its own goods
            }
            if (v.tickCount % 20 == 13 && !called) {
                com.mcaaiexpansion.ai.CraftJobs.tick(v); // making things at the workstation, then bringing them over
            }
            if (v.tickCount % 20 == 11) {
                com.mcaaiexpansion.ai.Mounts.tick(v); // getting on; off when idle, asleep or fighting with a sword
            }
            if (v.tickCount % 40 == 21) {
                com.mcaaiexpansion.ai.Beds.watch(v); // logs a lost, new or swapped bed and why
            }
            if (v.tickCount % 20 == 7) {
                com.mcaaiexpansion.ai.Travel.tick(v); // no longer sent anywhere: normal path search again
            }
            if (v.tickCount % 20 == 9) {
                com.mcaaiexpansion.ai.March.tick(v); // marching orders: the next leg of the way
            }
            if (v.tickCount % 100 == 71) {
                com.mcaaiexpansion.ai.Quests.tick(v); // tasks it gave: time kept, rewards owed, running out
            }
            if (v.tickCount % 200 == 149) {
                com.mcaaiexpansion.ai.Rescue.tick(v); // found no way somewhere: is it closed in?
            }
            if (v.tickCount % 200 == 61) {
                com.mcaaiexpansion.ai.Follows.tick(v); // following for a reason in silence: is it over?
            }
            if (v.tickCount % 200 == 37) {
                com.mcaaiexpansion.ai.Plans.greetTick(v); // someone it knows well just arrived?
            }
            if (v.tickCount % 40 == 23) {
                com.mcaaiexpansion.ai.Roam.tick(v); // idle: explore the town now and then
            }
            if (v.tickCount % 5 == 1 && com.mcaaiexpansion.Config.get(com.mcaaiexpansion.Config.BUILD_ENABLED::get, true)) {
                com.mcaaiexpansion.build.Builds.tick(v);
            }
        } catch (Throwable t) {
            com.mcaaiexpansion.McaAiExpansion.warnOnce("tick:" + t.getClass().getName() + ":" + t.getMessage(), "Villager behaviour tick failed", t);
        }
    }
}
