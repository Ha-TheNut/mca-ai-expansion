package com.mcaaiexpansion.ai;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import com.mcaaiexpansion.McaAiExpansion;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelResource;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Work areas a player has named ("the north woodlot"), like a guard's patrol posts but the player's own, so any
 * villager can be hired to work there again: the box, its size and the goods chest. Up to 20 per player, usable in the
 * dimension they were saved in. Saved in world/data/mca_ai_expansion_work_areas.json.
 */
public final class SavedAreas {
    public static final class Area {
        public String name;
        public String dimension;
        public long anchor;
        public int radius;
        public Long chest;
        public List<Long> moreChests; // more chests after the main one
    }

    /** All the area's chests, the main one first. */
    public static List<Long> spots(Area a) {
        List<Long> out = new java.util.ArrayList<>();
        if (a.chest != null) {
            out.add(a.chest);
        }
        if (a.moreChests != null) {
            a.moreChests.stream().filter(l -> l != null && !out.contains(l)).forEach(out::add);
        }
        return out;
    }

    private static final int MAX = 20;
    private static final Map<String, Map<String, Area>> AREAS = new ConcurrentHashMap<>(); // player -> key -> area
    private static Path file;
    private static volatile boolean dirty;

    private static String key(String name) {
        return ChatRouting.norm(name).replaceAll("^the ", "");
    }

    /** Save (or overwrite) an area under a name. */
    public static String save(ServerPlayer p, String name, BlockPos anchor, int radius, List<Long> chests) {
        String k = key(name);
        if (k.isEmpty()) {
            return "refused: give the area a name";
        }
        load(p.server);
        Map<String, Area> mine = AREAS.computeIfAbsent(p.getUUID().toString(), x -> new LinkedHashMap<>());
        if (!mine.containsKey(k) && mine.size() >= MAX) {
            return "refused: " + p.getScoreboardName() + " already has " + MAX + " saved work areas; forget one first";
        }
        Area a = new Area();
        a.name = name.trim();
        a.dimension = p.level().dimension().location().toString();
        a.anchor = anchor.asLong();
        a.radius = radius;
        a.chest = chests == null || chests.isEmpty() ? null : chests.get(0);
        a.moreChests = chests == null || chests.size() < 2 ? null : new java.util.ArrayList<>(chests.subList(1, chests.size()));
        mine.put(k, a);
        dirty = true;
        return "saved the work area as \"" + a.name + "\" (" + (2 * radius + 1) + " x " + (2 * radius + 1) + " around " + anchor.toShortString()
                + (a.chest != null ? ", goods to " + Chests.words(p.serverLevel(), chests) : "") + "); next time they can just name it";
    }

    /** A saved area by name, in the player's current dimension, or null. */
    public static Area get(ServerPlayer p, String name) {
        load(p.server);
        Map<String, Area> mine = AREAS.get(p.getUUID().toString());
        if (mine == null || name == null) {
            return null;
        }
        String k = key(name);
        Area a = mine.get(k);
        if (a == null) {
            for (Map.Entry<String, Area> e : mine.entrySet()) {
                if (e.getKey().contains(k) || k.contains(e.getKey())) {
                    a = e.getValue();
                    break;
                }
            }
        }
        return a != null && a.dimension.equals(p.level().dimension().location().toString()) ? a : null;
    }

    public static String forget(ServerPlayer p, String name) {
        load(p.server);
        Map<String, Area> mine = AREAS.get(p.getUUID().toString());
        if (mine == null || mine.remove(key(name)) == null) {
            return "refused: there is no saved work area called \"" + name + "\"";
        }
        dirty = true;
        return "forgot the work area \"" + name + "\"";
    }

    /** "the north woodlot, the wheat fields" (this dimension), or "". */
    public static String names(ServerPlayer p) {
        load(p.server);
        Map<String, Area> mine = AREAS.get(p.getUUID().toString());
        if (mine == null || mine.isEmpty()) {
            return "";
        }
        String dim = p.level().dimension().location().toString();
        List<String> out = new ArrayList<>();
        for (Area a : mine.values()) {
            if (a.dimension.equals(dim)) {
                out.add(a.name);
            }
        }
        return String.join(", ", out);
    }

    public static String list(ServerPlayer p) {
        load(p.server);
        Map<String, Area> mine = AREAS.get(p.getUUID().toString());
        if (mine == null || mine.isEmpty()) {
            return p.getScoreboardName() + " has no saved work areas";
        }
        List<String> out = new ArrayList<>();
        for (Area a : mine.values()) {
            out.add(a.name + " (" + (2 * a.radius + 1) + " x " + (2 * a.radius + 1) + " around " + BlockPos.of(a.anchor).toShortString()
                    + (a.dimension.equals(p.level().dimension().location().toString()) ? "" : ", in " + a.dimension.replaceAll("^.*:", ""))
                    + (a.chest != null ? ", with a chest" : "") + ")");
        }
        return p.getScoreboardName() + "'s saved work areas: " + String.join("; ", out);
    }

    // ---- saving ----

    public static synchronized void load(MinecraftServer server) {
        if (file != null) {
            return;
        }
        file = server.getWorldPath(LevelResource.ROOT).resolve("data").resolve("mca_ai_expansion_work_areas.json");
        if (!Files.exists(file)) {
            return;
        }
        try {
            Map<String, LinkedHashMap<String, Area>> data = new Gson().fromJson(Files.readString(file, StandardCharsets.UTF_8),
                    new TypeToken<HashMap<String, LinkedHashMap<String, Area>>>() { }.getType());
            if (data != null) {
                data.forEach((pl, m) -> AREAS.put(pl, new LinkedHashMap<>(m)));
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
            com.mcaaiexpansion.Persist.write(file, new Gson().toJson(AREAS));
        } catch (Exception ex) {
            McaAiExpansion.LOG.warn("Could not save work areas", ex);
        }
    }

    public static synchronized void reset() {
        AREAS.clear();
        file = null;
        dirty = false;
    }

    private SavedAreas() {
    }
}
