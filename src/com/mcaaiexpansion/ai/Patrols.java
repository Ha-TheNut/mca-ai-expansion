package com.mcaaiexpansion.ai;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import com.mcaaiexpansion.McaAiExpansion;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.ai.memory.WalkTarget;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Patrol routes for MCA guards. MCA sends a patrolling guard to a random spot anywhere in its village; with a route,
 * the guard walks its named posts in order instead (MCA's own patrol timing, only the destinations change).
 * Saved to world/data/mca_ai_expansion_patrols.json.
 */
public final class Patrols {
    public static final class Post {
        public String name;
        public int x, y, z;
        public String dimension;

        BlockPos pos() {
            return new BlockPos(x, y, z);
        }
    }

    private static final Map<UUID, List<Post>> ROUTES = new ConcurrentHashMap<>();
    private static final Map<UUID, Integer> NEXT = new ConcurrentHashMap<>();
    private static Path file;

    public static List<Post> route(VillagerEntityMCA v) {
        return ROUTES.getOrDefault(v.getUUID(), List.of());
    }

    private static final Map<UUID, Long> ARRIVED_AT = new ConcurrentHashMap<>();
    private static final Map<UUID, Integer> LINGER = new ConcurrentHashMap<>();
    private static final Map<UUID, long[]> NEAR = new ConcurrentHashMap<>();

    /** The post the guard is heading for (or keeping watch at), without moving on; empty without a route here. */
    public static Optional<BlockPos> current(VillagerEntityMCA v) {
        List<Post> r = ROUTES.get(v.getUUID());
        if (r == null || r.isEmpty()) {
            return Optional.empty();
        }
        String dim = v.level().dimension().location().toString();
        int i = NEXT.getOrDefault(v.getUUID(), 0) % r.size();
        for (int k = 0; k < r.size(); k++) {
            Post p = r.get((i + k) % r.size());
            if (dim.equals(p.dimension)) {
                NEXT.put(v.getUUID(), (i + k) % r.size());
                return Optional.of(p.pos());
            }
        }
        return Optional.empty();
    }

    /**
     * Walks the route itself (MCA's own patrol only runs for guards with a home village, and not while following):
     * to each post, keep watch there 10-20 s, then on to the next. Fights, sleep, "stay" and following win.
     * Every 2 ticks per guard (server thread); walking is only re-checked every 10.
     */
    public static void tick(VillagerEntityMCA v) {
        Optional<BlockPos> target = current(v);
        if (target.isEmpty() || v.isSleeping() || Combat.fighting(v) || v.getVillagerBrain().isPanicking() || Duties.post(v) != null
                || v.getVillagerBrain().getMoveState() != net.conczin.mca.entity.ai.MoveState.MOVE) {
            return;
        }
        long now = v.level().getGameTime();
        BlockPos post = target.get();
        double dist = Math.sqrt(v.blockPosition().distSqr(post));
        Long since = ARRIVED_AT.get(v.getUUID());
        if (since == null && v.tickCount % 10 != 5) {
            return;
        }
        if (since == null) {
            // walking to the post; close and no longer getting closer (spot not standable, crowded) also counts as there
            boolean there = Travel.walk(v, post, 0.4F, 2.5);
            if (!there && dist <= 5) {
                long[] near = NEAR.computeIfAbsent(v.getUUID(), k -> new long[]{now, (long) (dist * 10)});
                if (dist * 10 < near[1] - 5) {
                    near[0] = now;
                    near[1] = (long) (dist * 10);
                } else if (now - near[0] > 100) {
                    there = true;
                }
            }
            if (there) {
                NEAR.remove(v.getUUID());
                Travel.forget(v);
                ARRIVED_AT.put(v.getUUID(), now);
                LINGER.put(v.getUUID(), 200 + v.getRandom().nextInt(200));
                v.getBrain().eraseMemory(MemoryModuleType.WALK_TARGET);
            }
            return;
        }
        // keeping watch: stand at the post looking around (MCA's idle strolling would walk off), then on to the next one
        if (now - since > LINGER.getOrDefault(v.getUUID(), 300)) {
            List<Post> r = ROUTES.get(v.getUUID());
            NEXT.put(v.getUUID(), (NEXT.getOrDefault(v.getUUID(), 0) + 1) % Math.max(1, r.size()));
            ARRIVED_AT.remove(v.getUUID());
            LINGER.remove(v.getUUID());
            return;
        }
        if (dist > 3) {
            v.getBrain().setMemory(MemoryModuleType.WALK_TARGET, new WalkTarget(post, 0.4F, 1)); // pushed off: back to the post
            return;
        }
        boolean toPost = v.getBrain().getMemory(MemoryModuleType.WALK_TARGET)
                .map(w -> w.getTarget().currentBlockPosition().distSqr(post) <= 4).orElse(false);
        if (!toPost && v.getBrain().hasMemoryValue(MemoryModuleType.WALK_TARGET)) {
            v.getBrain().eraseMemory(MemoryModuleType.WALK_TARGET); // some idle stroll: stay put
            v.getNavigation().stop();
        }
        if (v.getRandom().nextInt(40) == 0) {
            // look out in a random direction now and then
            double a = v.getRandom().nextDouble() * Math.PI * 2;
            v.getLookControl().setLookAt(v.getX() + Math.cos(a) * 8, v.getEyeY(), v.getZ() + Math.sin(a) * 8);
        }
    }

    /** Next post for MCA's patrol task, or empty to let MCA pick its random spot. */
    public static Optional<BlockPos> next(VillagerEntityMCA v) {
        List<Post> r = ROUTES.get(v.getUUID());
        if (r == null || r.isEmpty()) {
            return Optional.empty();
        }
        String dim = v.level().dimension().location().toString();
        int i = NEXT.getOrDefault(v.getUUID(), 0);
        for (int k = 0; k < r.size(); k++) {
            Post p = r.get((i + k) % r.size());
            if (dim.equals(p.dimension)) {
                NEXT.put(v.getUUID(), (i + k + 1) % r.size());
                return Optional.of(p.pos());
            }
        }
        return Optional.empty();
    }

    public static String add(VillagerEntityMCA v, String name, BlockPos pos) {
        Post p = new Post();
        p.name = name == null || name.isBlank() ? "post " + (route(v).size() + 1) : name.trim();
        p.x = pos.getX();
        p.y = pos.getY();
        p.z = pos.getZ();
        p.dimension = v.level().dimension().location().toString();
        List<Post> r = ROUTES.computeIfAbsent(v.getUUID(), k -> new CopyOnWriteArrayList<>());
        if (r.size() >= 12) {
            return "refused: you already have 12 posts; drop one first";
        }
        r.removeIf(o -> o.name.equalsIgnoreCase(p.name));
        r.add(p);
        save(v.getServer());
        return "added post \"" + p.name + "\" at " + pos.toShortString() + "; your route: " + describe(v);
    }

    public static String remove(VillagerEntityMCA v, String name) {
        List<Post> r = ROUTES.get(v.getUUID());
        if (r == null || r.isEmpty()) {
            return "you have no fixed posts; you patrol the whole village";
        }
        if (name.isBlank() || name.equalsIgnoreCase("all")) {
            r.clear();
            save(v.getServer());
            return "route cleared: you patrol the whole village again";
        }
        String n = name.toLowerCase(Locale.ROOT).trim();
        boolean gone = r.removeIf(p -> p.name.toLowerCase(Locale.ROOT).equals(n));
        if (!gone) {
            List<Post> partial = r.stream().filter(p -> p.name.toLowerCase(Locale.ROOT).contains(n)).toList();
            if (partial.size() > 1) {
                return "which one? " + describe(v);
            }
            gone = r.removeAll(partial);
        }
        save(v.getServer());
        return gone ? "removed; your route: " + describe(v) : "no post called " + name + "; your route: " + describe(v);
    }

    public static String rename(VillagerEntityMCA v, String from, String to) {
        Post p = find(v, from);
        if (p == null) {
            return "no post called " + from + "; your route: " + describe(v);
        }
        if (to == null || to.isBlank()) {
            return "refused: give the new name";
        }
        p.name = to.trim();
        save(v.getServer());
        return "renamed; your route: " + describe(v);
    }

    public static String move(VillagerEntityMCA v, String name, BlockPos to) {
        Post p = find(v, name);
        if (p == null) {
            return "no post called " + name + "; your route: " + describe(v);
        }
        p.x = to.getX();
        p.y = to.getY();
        p.z = to.getZ();
        p.dimension = v.level().dimension().location().toString();
        save(v.getServer());
        return "moved post " + p.name + " to " + to.toShortString() + "; your route: " + describe(v);
    }

    /** Exact name, else the single post whose name contains it. */
    private static Post find(VillagerEntityMCA v, String name) {
        List<Post> r = route(v);
        String n = name == null ? "" : name.toLowerCase(Locale.ROOT).trim();
        for (Post p : r) {
            if (p.name.toLowerCase(Locale.ROOT).equals(n)) {
                return p;
            }
        }
        List<Post> partial = r.stream().filter(p -> p.name.toLowerCase(Locale.ROOT).contains(n)).toList();
        return partial.size() == 1 ? partial.get(0) : null;
    }

    public static String describe(VillagerEntityMCA v) {
        List<Post> r = route(v);
        if (r.isEmpty()) {
            return "no fixed posts (you patrol random spots all over the village)";
        }
        List<String> parts = new ArrayList<>();
        for (Post p : r) {
            int d = (int) Math.sqrt(v.blockPosition().distSqr(p.pos()));
            parts.add(p.name + " (" + p.pos().toShortString() + ", " + d + "m away)");
        }
        return String.join("; ", parts);
    }

    public static synchronized void load(MinecraftServer server) {
        if (file != null) {
            return;
        }
        file = server.getWorldPath(LevelResource.ROOT).resolve("data").resolve("mca_ai_expansion_patrols.json");
        if (!Files.exists(file)) {
            return;
        }
        try {
            Map<String, List<Post>> data = new Gson().fromJson(Files.readString(file, StandardCharsets.UTF_8),
                    new TypeToken<Map<String, List<Post>>>() { }.getType());
            data.forEach((k, v) -> ROUTES.put(UUID.fromString(k), new CopyOnWriteArrayList<>(v)));
        } catch (Exception ex) {
            McaAiExpansion.LOG.warn("Could not read {}", file, ex);
        }
    }

    private static volatile boolean dirty;

    /** Mark as changed; written within 30 s (and on shutdown) by flush(). */
    static void save(MinecraftServer server) {
        dirty = true;
    }

    public static void markDirty() {
        dirty = true;
    }

    public static void flush(MinecraftServer server) {
        if (dirty) {
            dirty = false;
            writeNow(server);
        }
    }

    /** A villager died: drop what belonged to it. */
    /** Villagers this store remembers (for clearing out the dead). */
    public static java.util.Set<UUID> ids() {
        return new java.util.HashSet<>(ROUTES.keySet());
    }

    public static void forgetVillager(java.util.UUID id) {
        NEXT.remove(id);
        ARRIVED_AT.remove(id);
        LINGER.remove(id);
        NEAR.remove(id);
        if (ROUTES.remove(id) != null) {
            dirty = true;
        }
    }

    /** World closed: forget everything so the next world starts clean. */
    public static synchronized void reset() {
        ROUTES.clear();
        NEXT.clear();
        ARRIVED_AT.clear();
        LINGER.clear();
        NEAR.clear();
        file = null;
        dirty = false;
    }

    static synchronized void writeNow(MinecraftServer server) {
        if (server == null) {
            return;
        }
        load(server);
        try {
            Map<String, List<Post>> data = new HashMap<>();
            ROUTES.forEach((k, v) -> {
                if (!v.isEmpty()) {
                    data.put(k.toString(), new ArrayList<>(v));
                }
            });
            com.mcaaiexpansion.Persist.write(file, new Gson().toJson(data));
        } catch (Exception ex) {
            McaAiExpansion.LOG.warn("Could not save patrol routes", ex);
        }
    }

    private Patrols() {
    }
}
