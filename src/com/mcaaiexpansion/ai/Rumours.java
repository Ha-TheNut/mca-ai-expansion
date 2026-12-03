package com.mcaaiexpansion.ai;

import com.google.gson.Gson;
import com.mcaaiexpansion.McaAiExpansion;
import com.mojang.datafixers.util.Pair;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.server.world.data.Village;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.storage.LevelResource;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Rumours: each village knows a few real places around it (structures inside the world border), found ONCE by a slow
 * background search the first time someone there talks, then kept for good. The AI makes up the legends; the first
 * legend told about a place is saved so the whole village retells the same story. Directions by default; exact
 * coordinates only for close friends or cartographers. Saved in world/data/mca_ai_expansion_rumours.json.
 */
public final class Rumours {
    /** A known place. */
    public static final class Place {
        public String id;
        public int x, y, z;
        public String biome;
    }

    public static final class Known {
        public boolean complete;
        public int tried;
        public int version; // searches saved by an older, broken version are run again once
        public List<Place> places = new ArrayList<>();
    }

    public static final class Legend {
        public String text;
        public String by;
    }

    private static final class Data {
        Map<String, Known> villages = new ConcurrentHashMap<>();
        Map<String, Legend> legends = new ConcurrentHashMap<>();
    }

    private static final int MAX_PLACES = 5;     // a few places per village
    private static final int MAX_TRIES = 24;     // structure kinds tried per village (stops at 5 found), one search per second
    private static final int SEARCH_BLOCKS = 1280; // how far a village has heard of places
    private static final int SCAN_VERSION = 2;       // 1: the search radius counted placement cells, not chunks, and found places far away
    private static final int NEAR_RANGE = 1000;  // what an ordinary villager has heard of
    private static final int CHILD_RANGE = 350;
    private static final int COORD_HEARTS = 40;
    private static final int LEGEND_CHARS = 400;

    private static Data data = new Data();
    private static Path file;
    private static volatile boolean dirty;
    private static final ConcurrentLinkedQueue<String> QUEUE = new ConcurrentLinkedQueue<>();
    private static final Map<String, Scan> SCANS = new ConcurrentHashMap<>();

    private record Scan(ResourceKey<Level> dim, BlockPos centre, List<ResourceLocation> todo) {
    }

    // ---- which village / where ----

    private static BlockPos centre(VillagerEntityMCA v) {
        Optional<Village> home = Relations.home(v);
        if (home.isPresent()) {
            Vec3i c = home.get().getCenter();
            return new BlockPos(c.getX(), v.getBlockY(), c.getZ());
        }
        BlockPos p = v.blockPosition();
        return new BlockPos((p.getX() >> 9 << 9) + 256, p.getY(), (p.getZ() >> 9 << 9) + 256); // homeless: the 512-block region
    }

    private static String key(VillagerEntityMCA v) {
        String dim = v.level().dimension().location().toString();
        Optional<Village> home = Relations.home(v);
        if (home.isPresent()) {
            return dim + "|v" + home.get().getId();
        }
        BlockPos p = v.blockPosition();
        return dim + "|r" + (p.getX() >> 9) + "," + (p.getZ() >> 9);
    }

    private static String posKey(String dim, Place p) {
        return dim + "|" + p.x + "|" + p.z;
    }

    // ---- the one-time search ----

    /** Start the village's search if it never ran (server thread or not; the search itself runs in the server tick). */
    /** The places this villager has heard of, nearest first (server thread). */
    static List<Place> placesFor(VillagerEntityMCA v) {
        if (v.getServer() == null) {
            return new ArrayList<>();
        }
        load(v.getServer());
        ensure(v);
        return known(v);
    }

    private static void ensure(VillagerEntityMCA v) {
        String k = key(v);
        Known known = data.villages.get(k);
        if (known != null && known.version < SCAN_VERSION && !SCANS.containsKey(k)) {
            synchronized (known) {
                known.places.clear();
            }
            known.tried = 0;
            known.complete = false;
            known.version = SCAN_VERSION;
            dirty = true;
        }
        if (known != null && known.complete || SCANS.containsKey(k) || !(v.level() instanceof ServerLevel level)) {
            return;
        }
        List<ResourceLocation> kinds = new ArrayList<>();
        level.registryAccess().registryOrThrow(Registries.STRUCTURE).keySet().forEach(id -> {
            String p = id.getPath();
            if (!p.contains("village") && !p.contains("mineshaft") && !p.contains("buried_treasure") && !p.contains("nether_fossil")
                    && !p.contains("stronghold")) {
                kinds.add(id);
            }
        });
        Collections.sort(kinds);
        Collections.shuffle(kinds, new Random(k.hashCode()));
        int skip = known == null ? 0 : known.tried; // a search cut short by a restart carries on
        List<ResourceLocation> todo = new ArrayList<>(kinds.subList(Math.min(skip, kinds.size()), kinds.size()));
        SCANS.put(k, new Scan(level.dimension(), centre(v), todo));
        Known fresh = new Known();
        fresh.version = SCAN_VERSION;
        data.villages.putIfAbsent(k, fresh);
        QUEUE.add(k);
    }

    /** Server tick: at most one structure search per second, for one village at a time. */
    public static void tick(MinecraftServer server) {
        if (server.getTickCount() % 20 != 0) {
            return;
        }
        String k = QUEUE.peek();
        if (k == null) {
            return;
        }
        Scan s = SCANS.get(k);
        Known known = data.villages.get(k);
        ServerLevel level = s == null ? null : server.getLevel(s.dim());
        if (s == null || known == null || level == null || s.todo().isEmpty() || known.places.size() >= MAX_PLACES || known.tried >= MAX_TRIES) {
            if (known != null) {
                known.complete = true;
                dirty = true;
                McaAiExpansion.LOG.info("[rumours] {}: {} places known", k, known.places.size());
            }
            QUEUE.poll();
            SCANS.remove(k);
            return;
        }
        ResourceLocation id = s.todo().remove(0);
        known.tried++;
        dirty = true;
        try {
            Optional<Holder.Reference<Structure>> holder = level.registryAccess().registryOrThrow(Registries.STRUCTURE)
                    .getHolder(ResourceKey.create(Registries.STRUCTURE, id));
            if (holder.isEmpty()) {
                return;
            }
            // the search radius counts placement cells (spacing chunks each), not chunks: a fixed 80 searched tens of thousands of blocks
            int spacing = 1;
            for (var placement : level.getChunkSource().getGeneratorState().getPlacementsForStructure(holder.get())) {
                if (placement instanceof net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement r) {
                    spacing = Math.max(spacing, r.spacing());
                }
            }
            int cells = Math.max(1, (SEARCH_BLOCKS / 16 + spacing - 1) / spacing);
            Pair<BlockPos, Holder<Structure>> found = level.getChunkSource().getGenerator()
                    .findNearestMapStructure(level, HolderSet.direct(holder.get()), s.centre(), cells, false);
            if (found == null) {
                return;
            }
            BlockPos at = found.getFirst();
            double d = Math.sqrt(at.distToLowCornerSqr(s.centre().getX(), at.getY(), s.centre().getZ()));
            if (d < 64 || d > SEARCH_BLOCKS || !level.getWorldBorder().isWithinBounds(at) || !generated(level, at)) {
                return; // too close, too far, or out past the edge of the world players can reach (never generated)
            }
            int y = level.getChunkSource().getGenerator().getBaseHeight(at.getX(), at.getZ(),
                    net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE_WG, level, level.getChunkSource().randomState());
            BlockPos surface = new BlockPos(at.getX(), Math.max(level.getMinBuildHeight(), Math.min(level.getMaxBuildHeight() - 1, y)), at.getZ());
            Place p = new Place();
            p.id = id.toString();
            p.x = at.getX();
            p.y = surface.getY();
            p.z = at.getZ();
            p.biome = level.getBiome(surface).unwrapKey().map(b -> words(b.location().getPath())).orElse("");
            synchronized (known) {
                known.places.add(p);
            }
        } catch (Throwable t) {
            McaAiExpansion.warnOnce("rumours:" + id, "Rumour search for " + id + " failed", t);
        }
    }

    /** Is this spot in land that was ever generated (a region file exists)? Pack borders are tighter than the vanilla border. */
    private static boolean generated(ServerLevel level, BlockPos at) {
        Path dir = net.minecraft.world.level.dimension.DimensionType.getStorageFolder(level.dimension(),
                level.getServer().getWorldPath(LevelResource.ROOT)).resolve("region");
        return Files.exists(dir.resolve("r." + (at.getX() >> 9) + "." + (at.getZ() >> 9) + ".mca"));
    }

    // ---- what the villager knows ----

    private static boolean wellTravelled(VillagerEntityMCA v) {
        String job = Tools.job(v);
        return job.contains("cartographer") || job.contains("adventurer") || job.contains("mercenary") || job.contains("explorer");
    }

    private static int range(VillagerEntityMCA v) {
        if (v.isBaby()) {
            return CHILD_RANGE;
        }
        return wellTravelled(v) ? Integer.MAX_VALUE : NEAR_RANGE;
    }

    private static List<Place> known(VillagerEntityMCA v) {
        Known k = data.villages.get(key(v));
        List<Place> out = new ArrayList<>();
        if (k == null) {
            return out;
        }
        BlockPos c = centre(v);
        int r = range(v);
        List<Place> all;
        synchronized (k) {
            all = new ArrayList<>(k.places);
        }
        all.sort((a, b) -> Double.compare(dist(c, a), dist(c, b)));
        for (Place p : all) {
            if (dist(c, p) <= r) {
                out.add(p);
            }
        }
        return out;
    }

    private static double dist(BlockPos c, Place p) {
        double dx = p.x - c.getX(), dz = p.z - c.getZ();
        return Math.sqrt(dx * dx + dz * dz);
    }

    /** For the prompt (only when rumour talk is in the air): the places this villager has heard of, with legends. */
    public static String context(VillagerEntityMCA v, ServerPlayer p) {
        load(p.server);
        ensure(v);
        List<Place> places = known(v);
        String who = p.getScoreboardName();
        if (places.isEmpty()) {
            Known k = data.villages.get(key(v));
            return k != null && k.complete
                    ? "You have not heard of any notable places around here; make nothing up about real places."
                    : "You have heard bits of talk about places around here, but nothing you could point to yet.";
        }
        boolean coords = wellTravelled(v) || Relations.hearts(v, p) >= COORD_HEARTS;
        String dim = v.level().dimension().location().toString();
        BlockPos c = centre(v);
        StringBuilder sb = new StringBuilder("Places around here you have heard of (real places; tell of them in your own words and give directions"
                + (coords ? "; you trust " + who + " enough to give exact coordinates if they ask" : ", never exact coordinates") + "):");
        int n = 1;
        for (Place pl : places) {
            double dx = pl.x - c.getX(), dz = pl.z - c.getZ();
            String[] dirs = {"south", "south-west", "west", "north-west", "north", "north-east", "east", "south-east"};
            String dir = dirs[(int) Math.round(((Math.toDegrees(Math.atan2(-dx, dz)) + 360) % 360) / 45.0) % 8];
            int d = (int) Math.round(dist(c, pl) / 100.0) * 100;
            sb.append(" ").append(n++).append(") ").append(name(pl.id)).append(", ").append(walk(dist(c, pl))).append(" (about ").append(Math.max(100, d))
                    .append(" blocks) ").append(dir).append(" of the village").append(pl.biome.isEmpty() ? "" : ", in " + pl.biome);
            if (coords) {
                sb.append(" [at ").append(pl.x).append(", ").append(pl.y).append(", ").append(pl.z).append("]");
            }
            Legend l = data.legends.get(posKey(dim, pl));
            sb.append(l == null ? "; no legend about it yet" : "; the legend told around here: \"" + l.text + "\"").append(".");
        }
        sb.append(" When you tell of a place with no legend yet, make one up as you: short, mysterious, fitting the place and your personality, and save it with "
                + "remember_legend so everyone tells it the same way. Retell a known legend in your own words, with your own spin; do not contradict it."
                + (v.isBaby() ? " You are a child: these are tales the grown-ups and other children tell." : ""));
        return sb.toString();
    }

    /** remember_legend: the first legend told about a place sticks. */
    public static String remember(VillagerEntityMCA v, String place, String legend) {
        if (legend == null || legend.isBlank()) {
            return "refused: give the legend";
        }
        List<Place> places = known(v);
        Place pick = null;
        String q = place == null ? "" : ChatRouting.norm(place);
        try {
            int i = Integer.parseInt(q.trim());
            if (i >= 1 && i <= places.size()) {
                pick = places.get(i - 1);
            }
        } catch (NumberFormatException ignored) {
            for (Place pl : places) {
                String nm = ChatRouting.norm(name(pl.id));
                if (!q.isEmpty() && (nm.contains(q) || q.contains(nm))) {
                    pick = pl;
                    break;
                }
            }
        }
        if (pick == null) {
            return "refused: that is not one of the places you have heard of";
        }
        String k = posKey(v.level().dimension().location().toString(), pick);
        Legend have = data.legends.get(k);
        if (have != null) {
            return "the legend of that place is already told like this: \"" + have.text + "\"; keep to it";
        }
        Legend l = new Legend();
        l.text = legend.trim().length() > LEGEND_CHARS ? legend.trim().substring(0, LEGEND_CHARS) : legend.trim();
        l.by = v.getName().getString();
        data.legends.put(k, l);
        dirty = true;
        McaAiExpansion.LOG.info("[rumours] {} made up the legend of {} at {}: {}", l.by, pick.id, k, l.text);
        return "the legend is remembered; now tell it";
    }

    private static String walk(double d) {
        if (d < 250) return "a short walk";
        if (d < 600) return "a good walk";
        if (d < 1100) return "half a day's walk";
        return "a day's journey";
    }

    /** "dungeons_arise:heavenly_rider" -> "heavenly rider"; "jungle_pyramid" -> "jungle pyramid". */
    static String name(String id) {
        String path = id.contains(":") ? id.substring(id.indexOf(':') + 1) : id;
        path = path.substring(path.lastIndexOf('/') + 1);
        return words(path).replaceAll("\\s*\\d+$", "");
    }

    private static String words(String path) {
        return path.replace('_', ' ').replace('-', ' ').trim();
    }

    // ---- saving ----

    public static synchronized void load(MinecraftServer server) {
        if (file != null) {
            return;
        }
        file = server.getWorldPath(LevelResource.ROOT).resolve("data").resolve("mca_ai_expansion_rumours.json");
        if (!Files.exists(file)) {
            return;
        }
        try {
            Data d = new Gson().fromJson(Files.readString(file, StandardCharsets.UTF_8), Data.class);
            if (d != null) {
                data.villages.putAll(d.villages == null ? Map.of() : d.villages);
                data.legends.putAll(d.legends == null ? Map.of() : d.legends);
            }
        } catch (Exception ex) {
            McaAiExpansion.LOG.warn("Could not read {}", file, ex);
        }
    }

    public static void flush(MinecraftServer server) {
        if (!dirty || server == null) {
            return;
        }
        dirty = false;
        load(server);
        try {
            com.mcaaiexpansion.Persist.write(file, new Gson().toJson(data));
        } catch (Exception ex) {
            McaAiExpansion.LOG.warn("Could not save rumours", ex);
        }
    }

    public static synchronized void reset() {
        data = new Data();
        file = null;
        dirty = false;
        QUEUE.clear();
        SCANS.clear();
    }

    private Rumours() {
    }
}
