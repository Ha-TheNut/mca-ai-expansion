package com.mcaaiexpansion.ai;

import com.mcaaiexpansion.Config;
import com.mcaaiexpansion.McaAiExpansion;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.MoveState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.WalkTarget;
import net.minecraft.world.entity.ai.util.LandRandomPos;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Makes "*actions*" in a villager's reply really happen when the game can do them: a shove pushes you, a slap stings (it can
 * never kill), it hands over or throws its own spare food, eats, comes closer, backs away, storms off, shows hearts or anger.
 * Anything else stays as roleplay. Only something it actually does counts: "*almost hugs you*" does nothing.
 */
public final class ActionEffects {
    private static final Pattern ACTION = Pattern.compile("\\*([^*]{1,300})\\*");
    private static final Pattern NOT_DONE = Pattern.compile(".*\\b(doesn t|doesnt|does not|didn t|didnt|not|never|almost|nearly|pretends|wants to|tries to|about to|thinks about|considers|refuses|resists)\\b.*");
    private static final Pattern AT_YOU = Pattern.compile(".*\\b(you|your)\\b.*");
    private static final Pattern STORM = Pattern.compile(".*\\b(storms? off|storms? away|stomps? off|stomps? away|marches? off|marches? away|walks? off|walks? away|runs? off|runs? away|turns? and leaves?|leaves? in a huff)\\b.*");
    private static final Pattern HIT = Pattern.compile(".*\\b(slaps?|smacks?|punch(es)?|hits?|whacks?|thumps?|kicks?|swats?)\\b.*");
    private static final Pattern SHOVE = Pattern.compile(".*\\b(shoves?|pushes|push)\\b.*");
    private static final Pattern THROW = Pattern.compile(".*\\b(throws?|tosses|toss|lobs?|flings?|hurls?)\\b.*");
    private static final Pattern GIVE = Pattern.compile(".*\\b(hands?|gives?|offers?|passes|pass|slips?)\\b.*");
    private static final Pattern EAT = Pattern.compile(".*\\b(eats?|takes? a bite|bites? into|munch(es)?|chews? on|nibbles? on)\\b.*");
    private static final Pattern LOVE = Pattern.compile(".*\\b(kiss(es)?|hugs?|embrac(e|es)|cuddles?|nuzzles?|holds? your|takes? your hand|caress(es)?|snuggles?|blush(es)?|leans? in)\\b.*");
    private static final Pattern CLOSER = Pattern.compile(".*\\b(steps? closer|moves? closer|comes? closer|leans? in|leans? closer|pulls? you close|pulls? you closer|walks? over|hugs?|embrac(e|es)|cuddles?|kiss(es)?)\\b.*");
    private static final Pattern BACK = Pattern.compile(".*\\b(steps? back|steps? away|backs? away|backs? off|moves? away|pulls? away|recoils?|flinch(es)?)\\b.*");
    private static final Pattern ANGRY = Pattern.compile(".*\\b(glares?|scowls?|huffs?|fumes?|growls?|snarls?|rolls? (her |his |their )?eyes|crosses (her |his |their )?arms|frowns?)\\b.*");
    private static final Pattern HAPPY = Pattern.compile(".*\\b(laughs?|giggles?|smiles?|grins?|beams?|chuckles?|claps?|cheers?|winks?)\\b.*");
    private static final Pattern BOUNCE = Pattern.compile(".*\\b(jumps?|hops?|bounces?|dances?|twirls?|skips?)\\b.*");
    private static final Pattern WAVE = Pattern.compile(".*\\b(waves?|points?|gestures?|nudges?|pokes?|taps?)\\b.*");
    private static final Pattern CRY = Pattern.compile(".*\\b(cries|cry|sobs?|weeps?|tears? up|sniffles?)\\b.*");
    private static final long HIT_WAIT = 100;
    private static final double REACH = 4.5;

    private static final Map<UUID, Long> LAST_HIT = new ConcurrentHashMap<>();

    private static final Pattern LAUGH = Pattern.compile("(?s).*(\\*[^*]*\\b(laughs?|laughing|giggles?|giggling|chuckles?|chuckling|cackles?|snorts? with laughter|cracks? up|bursts? out laughing)\\b[^*]*\\*|\\b(ha ?ha|haha\\w*|hehe\\w*|lol)\\b).*", Pattern.CASE_INSENSITIVE);
    private static final Map<UUID, Long> LAST_LAUGH = new ConcurrentHashMap<>();

    /** A villager that laughs at something in its reply laughs out loud too (MCA's own laugh), at most every few seconds. */
    private static void laughAloud(VillagerEntityMCA v, String reply) {
        if (reply == null || v.isSleeping() || !(v.level() instanceof ServerLevel level) || !LAUGH.matcher(reply).matches()) {
            return;
        }
        long now = level.getGameTime();
        Long last = LAST_LAUGH.get(v.getUUID());
        if (last != null && now - last < 100) {
            return;
        }
        LAST_LAUGH.put(v.getUUID(), now);
        net.minecraft.sounds.SoundEvent s = v.isBaby() ? net.conczin.mca.registry.SoundsMCA.VILLAGER_BABY_LAUGH
                : v.getGenetics().getGender() == net.conczin.mca.entity.ai.relationship.Gender.MALE ? net.conczin.mca.registry.SoundsMCA.VILLAGER_MALE_LAUGH
                : net.conczin.mca.registry.SoundsMCA.VILLAGER_FEMALE_LAUGH;
        level.playSound(null, v.getX(), v.getEyeY(), v.getZ(), s, net.minecraft.sounds.SoundSource.NEUTRAL, 1.0F, 0.95F + v.getRandom().nextFloat() * 0.1F);
    }

    /** The villager's finished reply (server thread). */
    public static void apply(VillagerEntityMCA v, ServerPlayer p, String reply) {
        if (Config.get(Config.LIFE_ACTION_EFFECTS::get, true) && v.isAlive()) {
            laughAloud(v, reply);
        }
        if (!Config.get(Config.LIFE_ACTION_EFFECTS::get, true) || reply == null || reply.indexOf('*') < 0 || !v.isAlive() || p.hasDisconnected()
                || p.level() != v.level() || !Crushes.adult(v) || v.isSleeping() || !(v.level() instanceof ServerLevel level)) {
            return;
        }
        List<String> did = new ArrayList<>();
        Matcher m = ACTION.matcher(reply);
        boolean moved = false, contact = false, mood = false;
        while (m.find()) {
            String raw = m.group(1);
            String a = " " + ChatRouting.norm(raw) + " ";
            if (NOT_DONE.matcher(a).matches()) {
                continue; // it did not actually do it
            }
            boolean atYou = AT_YOU.matcher(a).matches();
            boolean inReach = v.distanceTo(p) <= REACH;
            if (!moved && STORM.matcher(a).matches()) {
                stormOff(v, p, level);
                did.add("stormed off");
                log(v, p, did);
                return;
            }
            if (!contact && atYou && inReach && HIT.matcher(a).matches()) {
                contact = true;
                if (hit(v, p, level)) {
                    did.add("hit");
                }
            } else if (!contact && atYou && inReach && SHOVE.matcher(a).matches()) {
                contact = true;
                shove(v, p, 0.7);
                v.swing(InteractionHand.MAIN_HAND);
                did.add("shoved");
            } else if (!contact && THROW.matcher(a).matches() && atYou) {
                int slot = namedFood(v, a);
                if (slot >= 0) {
                    contact = true;
                    throwAt(v, p, level, slot);
                    did.add("threw food");
                }
            } else if (!contact && GIVE.matcher(a).matches() && atYou && inReach) {
                int slot = namedFood(v, a);
                if (slot >= 0) {
                    contact = true;
                    ItemStack out = v.getInventory().removeItem(slot, 1);
                    v.swing(InteractionHand.MAIN_HAND);
                    Tools.handTo(p, out);
                    did.add("handed over " + out.getHoverName().getString());
                }
            }
            if (EAT.matcher(a).matches() && !Meals.eating(v)) {
                int slot = namedFood(v, a);
                if (slot >= 0 && Meals.start(v, v.getInventory().getItem(slot).getHoverName().getString()).isPresent()) {
                    did.add("ate");
                }
            }
            if (!moved && BACK.matcher(a).matches()) {
                moved = true;
                stepBack(v, p);
                did.add("stepped back");
            } else if (!moved && CLOSER.matcher(a).matches() && v.distanceTo(p) > 1.6 && v.getVillagerBrain().getMoveState() == MoveState.MOVE) {
                moved = true;
                v.getBrain().setMemory(MemoryModuleType.WALK_TARGET, new WalkTarget(p, 0.5F, 1));
                did.add("came closer");
            }
            if (!mood) {
                ParticleOptions fx = LOVE.matcher(a).matches() ? ParticleTypes.HEART : ANGRY.matcher(a).matches() ? ParticleTypes.ANGRY_VILLAGER
                        : HAPPY.matcher(a).matches() ? ParticleTypes.HAPPY_VILLAGER : CRY.matcher(a).matches() ? ParticleTypes.FALLING_WATER : null;
                if (fx != null) {
                    mood = true;
                    level.sendParticles(fx, v.getX(), v.getEyeY() + 0.4, v.getZ(), 5, 0.3, 0.2, 0.3, 0.02);
                    did.add("showed feeling");
                }
            }
            if (BOUNCE.matcher(a).matches() && v.onGround()) {
                v.getJumpControl().jump();
                did.add("jumped");
            }
            if (WAVE.matcher(a).matches()) {
                v.swing(InteractionHand.MAIN_HAND);
                did.add("gestured");
            }
        }
        log(v, p, did);
    }

    private static void log(VillagerEntityMCA v, ServerPlayer p, List<String> did, boolean ignored) {
        if (!did.isEmpty()) {
            McaAiExpansion.LOG.info("[action] {} to {}: {}", v.getName().getString(), p.getScoreboardName(), String.join(", ", did));
        }
    }

    private static void log(VillagerEntityMCA v, ServerPlayer p, List<String> did) {
        log(v, p, did, true);
    }

    /** A stinging slap: half a heart at most, never when it could matter, and no one is blamed for it. */
    private static boolean hit(VillagerEntityMCA v, ServerPlayer p, ServerLevel level) {
        long now = level.getGameTime();
        Long last = LAST_HIT.get(v.getUUID());
        if (last != null && now - last < HIT_WAIT) {
            return false;
        }
        LAST_HIT.put(v.getUUID(), now);
        v.swing(InteractionHand.MAIN_HAND);
        v.playSound(SoundEvents.PLAYER_ATTACK_WEAK, 0.8F, 1.1F);
        if (Config.get(Config.LIFE_ACTION_HITS::get, true) && p.getHealth() > 4.0F) {
            p.hurt(v.damageSources().generic(), 1.0F);
        }
        shove(v, p, 0.3);
        return true;
    }

    private static void shove(VillagerEntityMCA v, ServerPlayer p, double strength) {
        Vec3 away = p.position().subtract(v.position());
        if (away.horizontalDistanceSqr() < 1.0E-4) {
            away = new Vec3(0, 0, 1);
        }
        p.knockback(strength, -away.x, -away.z);
        p.hurtMarked = true;
    }

    /** Slot of its own spare food that the action names, or -1. Only food, never what it holds for anyone. */
    private static int namedFood(VillagerEntityMCA v, String action) {
        SimpleContainer inv = v.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack s = inv.getItem(i);
            FoodProperties f = s.isEmpty() ? null : s.get(DataComponents.FOOD);
            if (f == null || !f.effects().isEmpty() || s.has(DataComponents.CUSTOM_NAME) || s.getCount() <= Deals.heldTotal(v, s)) {
                continue;
            }
            String name = ChatRouting.norm(s.getHoverName().getString());
            String single = Tools.singular(name);
            if (action.contains(" " + name + " ") || action.contains(" " + single + " ") || action.contains(" " + single + "s ")) {
                return i;
            }
        }
        return -1;
    }

    private static void throwAt(VillagerEntityMCA v, ServerPlayer p, ServerLevel level, int slot) {
        ItemStack out = v.getInventory().removeItem(slot, 1);
        v.swing(InteractionHand.MAIN_HAND);
        v.playSound(SoundEvents.SNOWBALL_THROW, 0.7F, 1.0F);
        ItemEntity it = new ItemEntity(level, v.getX(), v.getEyeY() - 0.2, v.getZ(), out);
        Vec3 dir = p.getEyePosition().subtract(it.position());
        double speed = Math.min(0.9, 0.25 + dir.length() * 0.08);
        it.setDeltaMovement(dir.normalize().scale(speed).add(0, 0.12, 0));
        it.setPickUpDelay(10);
        level.addFreshEntity(it);
    }

    private static void stepBack(VillagerEntityMCA v, ServerPlayer p) {
        Vec3 away = v.position().subtract(p.position());
        if (away.horizontalDistanceSqr() < 1.0E-4) {
            away = new Vec3(1, 0, 0);
        }
        Vec3 to = v.position().add(new Vec3(away.x, 0, away.z).normalize().scale(4));
        v.getBrain().setMemory(MemoryModuleType.WALK_TARGET, new WalkTarget(BlockPos.containing(to), 0.6F, 1));
    }

    /** Ends what it was doing with this player and really leaves. */
    private static void stormOff(VillagerEntityMCA v, ServerPlayer p, ServerLevel level) {
        Dates.stormOff(v, p);
        if (v.getVillagerBrain().getMoveState() == MoveState.FOLLOW
                && v.getBrain().getMemory(net.conczin.mca.entity.ai.MemoryModuleTypeMCA.PLAYER_FOLLOWING).filter(f -> f.getUUID().equals(p.getUUID())).isPresent()) {
            v.getVillagerBrain().setMoveState(MoveState.MOVE, p);
        }
        ChatRouting.endTalk(p, v);
        Attention.stop(v.getUUID());
        level.sendParticles(ParticleTypes.ANGRY_VILLAGER, v.getX(), v.getEyeY() + 0.4, v.getZ(), 5, 0.3, 0.2, 0.3, 0.02);
        if (v.getVillagerBrain().getMoveState() == MoveState.MOVE) {
            Vec3 away = LandRandomPos.getPosAway(v, 20, 7, p.position());
            if (away != null) {
                v.getBrain().setMemory(MemoryModuleType.WALK_TARGET, new WalkTarget(BlockPos.containing(away), 0.7F, 2));
            }
        }
    }

    public static void forgetVillager(UUID id) {
        LAST_HIT.remove(id);
        LAST_LAUGH.remove(id);
    }

    public static void reset() {
        LAST_HIT.clear();
        LAST_LAUGH.clear();
    }

    private ActionEffects() {
    }
}
