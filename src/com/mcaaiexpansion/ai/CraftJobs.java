package com.mcaaiexpansion.ai;

import com.mcaaiexpansion.Config;
import com.mcaaiexpansion.McaAiExpansion;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.ai.behavior.EntityTracker;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.WalkTarget;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Making things takes time, at the villager's own workstation: it takes the materials, walks to its job block, works
 * there (arm swings and the sounds of its trade) for a while that grows with how good the thing is (bread in seconds,
 * diamond tools about half a minute each, netherite longer), then brings what it made to whoever asked and hands it
 * over. Several things asked at once are made one after another and brought together. Made for a promise, it keeps them
 * and the promise carries on (bringing and giving them its own way). With Apotheosis, a skilled maker's work sometimes
 * comes out with an affix (see ApothCompat).
 */
public final class CraftJobs {
    private static final int GOING = 0, WORKING = 1, BRINGING = 2;
    private static final long WALK_LIMIT = 900, BRING_LIMIT = 2400, MAX_TICKS = 4800;

    private static final class Job {
        List<ItemStack> items;
        String what;
        long ticks;
        boolean repair; // someone else's item, mended: theirs, comes back as it was but whole
    }

    private static ItemStack done(VillagerEntityMCA v, Job j, ItemStack s, ServerPlayer p) {
        if (j.repair) {
            ItemStack r = s.copy();
            r.setDamageValue(0);
            return r;
        }
        return ApothCompat.maybe(v, s, p);
    }

    /** Someone's worn item, taken to the workstation to be mended and brought back. */
    static String queueRepair(VillagerEntityMCA v, ServerPlayer owner, ItemStack item) {
        Bench b = BENCHES.computeIfAbsent(v.getUUID(), k -> new Bench());
        boolean fresh = b.queue.isEmpty() && b.made.isEmpty();
        if (!fresh && (b.player == null || !b.player.equals(owner.getUUID()))) {
            return null; // busy with someone else's work
        }
        if (fresh) {
            b.player = owner.getUUID();
            b.deliver = true;
            b.stage = GOING;
            b.stageSince = v.level().getGameTime();
            b.site = site(v);
        }
        Job j = new Job();
        j.items = new ArrayList<>(List.of(item));
        j.what = item.getHoverName().getString();
        j.repair = true;
        double worn = item.getMaxDamage() <= 0 ? 0.5 : (double) item.getDamageValue() / item.getMaxDamage();
        j.ticks = Math.max(200, (long) (ticksFor(v, item, 1) * (0.4 + worn)));
        if (!enabled()) {
            j.ticks = 0;
        }
        b.queue.add(j);
        Plans.label(v, "mending " + j.what);
        return "you took " + owner.getScoreboardName() + "'s " + j.what + " to mend it" + (b.site != null ? " at your workstation" : "") + ": about " + time(j.ticks)
                + ". It is still theirs. It is NOT mended yet: never say it is done. When it is, you bring it back and hand it over yourself.";
    }

    private static final class Bench {
        final Deque<Job> queue = new ArrayDeque<>();
        final List<ItemStack> made = new ArrayList<>();
        final List<String> names = new ArrayList<>();
        UUID player;
        boolean deliver;
        int stage;
        long stageSince, worked;
        BlockPos site;
    }

    private static final Map<UUID, Bench> BENCHES = new ConcurrentHashMap<>();

    static boolean enabled() {
        return Config.get(Config.LIFE_CRAFT_AT_WORKSTATION::get, true);
    }

    public static boolean busy(VillagerEntityMCA v) {
        return BENCHES.containsKey(v.getUUID());
    }

    /** How long one of these takes, in ticks: grows with what it is worth. */
    private static long ticksFor(VillagerEntityMCA v, ItemStack one, int count) {
        double worth = Math.max(0, Worth.each(v, one.copyWithCount(1)));
        double first = Math.max(6, Math.min(90, 6 + 8 * Math.sqrt(worth))) * 20;
        double more = count <= 1 ? 0 : (one.getMaxStackSize() > 1 ? 0.12 : 0.6) * first * (count - 1);
        return (long) Math.min(MAX_TICKS, first + more);
    }

    /**
     * Things just made from its materials (already taken from its inventory): make them at the workstation and bring
     * them over. Returns the words for the AI. With the feature off, they are ready at once.
     */
    static String queue(VillagerEntityMCA v, UUID forPlayer, boolean deliver, List<ItemStack> items, String what, String usedWords) {
        ServerPlayer p = forPlayer == null || v.getServer() == null ? null : v.getServer().getPlayerList().getPlayer(forPlayer);
        if (!enabled()) {
            List<String> names = new ArrayList<>();
            for (ItemStack s : items) {
                ItemStack out = ApothCompat.maybe(v, s, p);
                names.add(out.getHoverName().getString());
                store(v, out, forPlayer, false);
            }
            return "made " + what + " " + usedWords + "; it is in your inventory now (give it with give_item, or in a promise with give)"
                    + special(names, what);
        }
        Bench b = BENCHES.computeIfAbsent(v.getUUID(), k -> new Bench());
        boolean fresh = b.queue.isEmpty() && b.made.isEmpty();
        if (fresh) {
            b.player = forPlayer;
            b.deliver = deliver && forPlayer != null;
            b.stage = GOING;
            b.stageSince = v.level().getGameTime();
            b.site = site(v);
        }
        Job j = new Job();
        j.items = items;
        j.what = what;
        int count = items.stream().mapToInt(ItemStack::getCount).sum();
        j.ticks = ticksFor(v, items.get(0), count);
        b.queue.add(j);
        long left = 0;
        for (Job q : b.queue) {
            left += q.ticks;
        }
        left -= b.worked;
        Plans.label(v, "making " + what);
        String where = b.site != null ? "at your workstation" : "where you are (you have no workstation nearby)";
        return "you took the materials " + usedWords + " and will make " + what + " " + where + ": about " + time(left)
                + (fresh ? "" : " for everything asked so far") + ". It is NOT made yet: never say it is done or hand anything over now. "
                + (b.deliver ? "When it is finished you bring it over yourself and hand it to them." : "When it is finished it is in your inventory.");
    }

    private static String time(long ticks) {
        long s = Math.max(5, ticks / 20);
        return s < 90 ? s + " seconds" : Math.round(s / 60.0) + " minutes";
    }

    private static String special(List<String> names, String what) {
        List<String> odd = new ArrayList<>();
        for (String n : names) {
            if (!n.toLowerCase(java.util.Locale.ROOT).equals(what.replaceFirst("^\\d+ ", "").toLowerCase(java.util.Locale.ROOT))) {
                odd.add(n);
            }
        }
        return odd.isEmpty() ? "" : ". One came out especially fine: " + String.join(", ", odd);
    }

    private static BlockPos site(VillagerEntityMCA v) {
        Optional<GlobalPos> g = v.getBrain().getMemory(MemoryModuleType.JOB_SITE);
        if (g.isEmpty()) {
            g = v.getBrain().getMemory(MemoryModuleType.POTENTIAL_JOB_SITE);
        }
        if (g.isPresent() && g.get().dimension().equals(v.level().dimension()) && g.get().pos().distSqr(v.blockPosition()) < 64 * 64) {
            return g.get().pos();
        }
        return null;
    }

    /** For the prompt: what it is making right now, or "". */
    public static String describe(VillagerEntityMCA v) {
        Bench b = BENCHES.get(v.getUUID());
        if (b == null) {
            return "";
        }
        long left = -b.worked;
        List<String> w = new ArrayList<>();
        for (Job j : b.queue) {
            left += j.ticks;
            w.add(j.what);
        }
        String who = b.player == null || v.getServer() == null ? null
                : Optional.ofNullable(v.getServer().getPlayerList().getPlayer(b.player)).map(ServerPlayer::getScoreboardName).orElse(null);
        if (b.stage == BRINGING) {
            return "You have finished making " + String.join(", ", b.names) + " and are bringing it to " + (who == null ? "them" : who) + " now.";
        }
        return "You are " + (b.stage == GOING ? "on your way to your workstation to make " : "at your workstation making ") + String.join(", ", w)
                + " (about " + time(left) + " left)" + (b.made.isEmpty() ? "" : "; already made: " + String.join(", ", b.names))
                + ". It is not ready yet" + (b.deliver && who != null ? "; you will bring it to " + who + " when done." : ".");
    }

    /** Every 20 ticks per villager (server thread). */
    public static void tick(VillagerEntityMCA v) {
        Bench b = BENCHES.get(v.getUUID());
        if (b == null || !(v.level() instanceof ServerLevel level)) {
            return;
        }
        long now = level.getGameTime();
        if (!v.isAlive()) {
            finishAll(v, b);
            return;
        }
        switch (b.stage) {
            case GOING -> {
                if (b.site == null || Travel.walk(v, b.site, 0.6F, 2.2) || now - b.stageSince > WALK_LIMIT) {
                    b.stage = WORKING;
                    b.stageSince = now;
                }
            }
            case WORKING -> work(v, b, level, now);
            case BRINGING -> bring(v, b, level, now);
            default -> {
            }
        }
    }

    private static void work(VillagerEntityMCA v, Bench b, ServerLevel level, long now) {
        if (v.getTarget() != null || v.isSleeping()) {
            return; // a fight or sleep: the work waits
        }
        if (b.site != null && v.getVillagerBrain().getMoveState() == net.conczin.mca.entity.ai.MoveState.MOVE) {
            if (v.blockPosition().distSqr(b.site) > 9) {
                v.getBrain().setMemory(MemoryModuleType.WALK_TARGET, new WalkTarget(b.site, 0.6F, 1)); // wandered off: back to the bench
            } else {
                v.getBrain().eraseMemory(MemoryModuleType.WALK_TARGET);
                v.getNavigation().stop();
            }
            v.getLookControl().setLookAt(b.site.getX() + 0.5, b.site.getY() + 0.8, b.site.getZ() + 0.5);
        }
        v.swing(InteractionHand.MAIN_HAND, true);
        if (now % 40 < 20) {
            level.playSound(null, v.blockPosition(), sound(Tools.job(v), now), SoundSource.NEUTRAL, 0.5F, 0.9F + v.getRandom().nextFloat() * 0.2F);
        }
        b.worked += 20;
        Job j = b.queue.peek();
        if (j == null) {
            b.stage = BRINGING;
            b.stageSince = now;
            return;
        }
        if (b.worked < j.ticks) {
            return;
        }
        b.queue.poll();
        b.worked = 0;
        ServerPlayer p = b.player == null || v.getServer() == null ? null : v.getServer().getPlayerList().getPlayer(b.player);
        for (ItemStack s : j.items) {
            ItemStack out = done(v, j, s, p);
            b.made.add(out);
            b.names.add(out.getCount() > 1 ? out.getCount() + " " + out.getHoverName().getString() : out.getHoverName().getString());
        }
        McaAiExpansion.LOG.info("[craft] {} finished {} at {}", v.getName().getString(), j.what, b.site == null ? "where it stood" : b.site.toShortString());
        if (!b.queue.isEmpty()) {
            Plans.label(v, "making " + b.queue.peek().what);
            return;
        }
        if (!b.deliver || p == null || p.level() != level) {
            finishAll(v, b); // made for itself or a promise, or the asker is away: in its inventory, kept for them
            if (b.deliver && p != null) {
                Brain.event(p, v, "you have finished making " + String.join(", ", b.names) + " for " + p.getScoreboardName()
                        + "; it is in your inventory, kept for them. They are not near, so tell them it is ready.");
            }
            return;
        }
        b.stage = BRINGING;
        b.stageSince = now;
        Plans.label(v, "bringing " + String.join(", ", b.names));
    }

    private static void bring(VillagerEntityMCA v, Bench b, ServerLevel level, long now) {
        ServerPlayer p = v.getServer() == null ? null : v.getServer().getPlayerList().getPlayer(b.player);
        if (p == null || p.level() != level || v.distanceTo(p) > 96 || now - b.stageSince > BRING_LIMIT) {
            finishAll(v, b);
            if (p != null) {
                Brain.event(p, v, "you finished making " + String.join(", ", b.names) + " for " + p.getScoreboardName()
                        + " but could not get to them; it is in your inventory, kept for them. Tell them it is ready.");
            }
            return;
        }
        if (v.distanceTo(p) > 3) {
            v.getBrain().setMemory(MemoryModuleType.WALK_TARGET, new WalkTarget(new EntityTracker(p, false), 0.65F, 2));
            return;
        }
        BENCHES.remove(v.getUUID());
        Plans.label(v, "");
        v.getLookControl().setLookAt(p, 30.0F, 30.0F);
        for (ItemStack s : b.made) {
            ItemStack give = s.copy();
            if (!p.getInventory().add(give) && !give.isEmpty()) {
                p.drop(give, false);
            }
        }
        McaAiExpansion.LOG.info("[craft] {} handed {} to {}", v.getName().getString(), String.join(", ", b.names), p.getScoreboardName());
        Brain.event(p, v, "you came back from your workstation and just handed " + p.getScoreboardName() + " what you made or mended for them: "
                + String.join(", ", b.names) + ". It is theirs now. Say a few words as you hand it over.");
    }

    /** Everything made or still to make goes into its inventory (kept for the one it was for). */
    private static void finishAll(VillagerEntityMCA v, Bench b) {
        BENCHES.remove(v.getUUID());
        Plans.label(v, "");
        ServerPlayer p = b.player == null || v.getServer() == null ? null : v.getServer().getPlayerList().getPlayer(b.player);
        for (Job j : b.queue) {
            for (ItemStack s : j.items) {
                b.made.add(done(v, j, s, p));
            }
        }
        b.queue.clear();
        for (ItemStack s : b.made) {
            store(v, s, b.player, b.deliver);
        }
        b.made.clear();
    }

    private static void store(VillagerEntityMCA v, ItemStack s, UUID forPlayer, boolean hold) {
        int count = s.getCount();
        ItemStack left = v.getInventory().addItem(s.copy());
        if (!left.isEmpty()) {
            v.level().addFreshEntity(new ItemEntity(v.level(), v.getX(), v.getY() + 0.5, v.getZ(), left));
        }
        if (hold && forPlayer != null) {
            Deals.hold(v, forPlayer, s, count - left.getCount()); // theirs: not eaten, sold or tidied away
        }
    }

    private static SoundEvent sound(String job, long now) {
        boolean anvil = now % 80 < 40;
        return switch (job) {
            case "toolsmith" -> anvil ? SoundEvents.ANVIL_USE : SoundEvents.VILLAGER_WORK_TOOLSMITH;
            case "weaponsmith" -> anvil ? SoundEvents.ANVIL_USE : SoundEvents.VILLAGER_WORK_WEAPONSMITH;
            case "armorer" -> anvil ? SoundEvents.ANVIL_USE : SoundEvents.VILLAGER_WORK_ARMORER;
            case "fletcher" -> SoundEvents.VILLAGER_WORK_FLETCHER;
            case "leatherworker" -> SoundEvents.VILLAGER_WORK_LEATHERWORKER;
            case "librarian" -> SoundEvents.VILLAGER_WORK_LIBRARIAN;
            case "cartographer" -> SoundEvents.VILLAGER_WORK_CARTOGRAPHER;
            case "mason" -> SoundEvents.VILLAGER_WORK_MASON;
            case "shepherd" -> SoundEvents.VILLAGER_WORK_SHEPHERD;
            case "farmer" -> SoundEvents.VILLAGER_WORK_FARMER;
            case "butcher" -> SoundEvents.VILLAGER_WORK_BUTCHER;
            case "fisherman" -> SoundEvents.VILLAGER_WORK_FISHERMAN;
            case "cleric" -> anvil ? SoundEvents.BREWING_STAND_BREW : SoundEvents.VILLAGER_WORK_CLERIC;
            default -> SoundEvents.VILLAGER_WORK_TOOLSMITH;
        };
    }

    /** The server is stopping: nothing made is lost, it goes into the makers' inventories. */
    public static void flush(MinecraftServer server) {
        for (UUID id : List.copyOf(BENCHES.keySet())) {
            Bench b = BENCHES.get(id);
            for (ServerLevel l : server.getAllLevels()) {
                if (l.getEntity(id) instanceof VillagerEntityMCA v) {
                    finishAll(v, b);
                    break;
                }
            }
        }
    }

    public static void forgetVillager(UUID id) {
        BENCHES.remove(id);
    }

    public static void reset() {
        BENCHES.clear();
    }

    private CraftJobs() {
    }
}
