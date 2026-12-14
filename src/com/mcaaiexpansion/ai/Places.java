package com.mcaaiexpansion.ai;

import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.server.world.data.Building;
import net.conczin.mca.server.world.data.Village;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * The village's own buildings, as MCA's city planner (the blueprint) knows them: the inn, the town center, the armory,
 * the graveyard... so "guard the tavern" or "meet me at the library" can find the real place. Players use everyday
 * words, so a few common ones are mapped onto MCA's building types.
 */
public final class Places {
    public record Place(String type, String label, BlockPos center, int radius) {
    }

    /** everyday word -> MCA building type */
    private static final Map<String, String> ALIASES = Map.ofEntries(
            Map.entry("tavern", "inn"), Map.entry("pub", "inn"), Map.entry("bar", "inn"), Map.entry("hotel", "inn"),
            Map.entry("alehouse", "inn"), Map.entry("hostel", "inn"),
            Map.entry("town hall", "town_center"), Map.entry("townhall", "town_center"), Map.entry("hall", "town_center"),
            Map.entry("square", "town_center"), Map.entry("centre", "town_center"), Map.entry("center", "town_center"),
            Map.entry("town centre", "town_center"), Map.entry("plaza", "town_center"),
            Map.entry("jail", "prison"), Map.entry("dungeon", "prison"), Map.entry("cells", "prison"),
            Map.entry("hospital", "infirmary"), Map.entry("clinic", "infirmary"), Map.entry("doctor", "infirmary"),
            Map.entry("cemetery", "graveyard"), Map.entry("graves", "graveyard"), Map.entry("churchyard", "graveyard"),
            Map.entry("barracks", "armory"), Map.entry("armoury", "armory"),
            Map.entry("warehouse", "storage"), Map.entry("storehouse", "storage"), Map.entry("store room", "storage"),
            Map.entry("smithy", "blacksmith"), Map.entry("forge", "blacksmith"), Map.entry("anvil", "blacksmith"),
            Map.entry("bakehouse", "bakery"), Map.entry("bread shop", "bakery"),
            Map.entry("butchers", "butcher"), Map.entry("butcher shop", "butcher"),
            Map.entry("fishing hut", "fishermans_hut"), Map.entry("fisherman", "fishermans_hut"), Map.entry("fishery", "fishermans_hut"),
            Map.entry("mill", "weaving_mill"), Map.entry("weaver", "weaving_mill"),
            Map.entry("masonry", "mason"), Map.entry("stonemason", "mason"),
            Map.entry("bookshop", "library"), Map.entry("books", "library"),
            Map.entry("music shop", "music_store"), Map.entry("bard", "music_store"));

    /** "Inn" for "inn": MCA's own name for the type, in English (the AI talks English). */
    static String label(String type) {
        String key = "buildingType." + type;
        String s = Component.translatable(key).getString();
        return s.equals(key) ? type.replace('_', ' ') : s;
    }

    private static String norm(String s) {
        return s.toLowerCase(Locale.ROOT).replace("'", "").replaceAll("^(the|our|my|your) ", "").replace("the ", "").trim();
    }

    /** The type a name like "the tavern" or "Fisherman's Hut" means, or null. */
    static String typeFor(String name) {
        String n = norm(name);
        if (n.isEmpty()) {
            return null;
        }
        if (ALIASES.containsKey(n)) {
            return ALIASES.get(n);
        }
        String key = n.replace(' ', '_');
        for (String t : List.of("armorer", "armory", "bakery", "big_house", "blacksmith", "bookkeeper", "butcher", "cartographer",
                "fishermans_hut", "fletcher", "graveyard", "house", "infirmary", "inn", "leatherworker", "library", "mason",
                "music_store", "prison", "storage", "toolsmith", "town_center", "weaponsmith", "weaving_mill")) {
            if (t.equals(key) || norm(label(t)).equals(n)) {
                return t;
            }
        }
        for (Map.Entry<String, String> e : ALIASES.entrySet()) {
            if (n.contains(e.getKey())) {
                return e.getValue();
            }
        }
        return null;
    }

    /** The building a sentence talks of ("the new steps by the square"), or "". Whole words only. */
    static String mentioned(VillagerEntityMCA v, String text) {
        String n = " " + ChatRouting.norm(text == null ? "" : text) + " ";
        List<String> names = new ArrayList<>(ALIASES.keySet());
        village(v).ifPresent(h -> h.getBuildings().values().forEach(b -> {
            if (!b.getType().equals("building") && !b.getType().equals("blocked")) {
                names.add(ChatRouting.norm(label(b.getType())));
            }
        }));
        names.sort((a, b) -> b.length() - a.length()); // "town hall" before "hall"
        for (String s : names) {
            if (!s.isBlank() && n.contains(" " + s + " ") && find(v, s).isPresent()) {
                return s;
            }
        }
        return "";
    }

    private static Optional<Village> village(VillagerEntityMCA v) {
        return Relations.home(v);
    }

    /** The nearest building of the village with that name, or empty. */
    public static Optional<Place> find(VillagerEntityMCA v, String name) {
        String type = typeFor(name == null ? "" : name);
        Optional<Village> home = village(v);
        if (type == null || home.isEmpty()) {
            return Optional.empty();
        }
        Building best = null;
        double bestDist = Double.MAX_VALUE;
        for (Building b : home.get().getBuildings().values()) {
            if (b.getType().equalsIgnoreCase(type)) {
                double d = b.getCenter().distSqr(v.blockPosition());
                if (d < bestDist) {
                    bestDist = d;
                    best = b;
                }
            }
        }
        if (best == null) {
            return Optional.empty();
        }
        BlockPos a = best.getPos0(), c = best.getPos1();
        int half = Math.max(Math.abs(a.getX() - c.getX()), Math.abs(a.getZ() - c.getZ())) / 2;
        return Optional.of(new Place(type, label(type), best.getCenter(), Math.max(6, Math.min(24, half + 6))));
    }

    /** "Inn 24m north-east, Armory 40m south, ..." for the special buildings of the villager's village (nearest first). */
    public static String describe(VillagerEntityMCA v, int max) {
        Optional<Village> home = village(v);
        if (home.isEmpty()) {
            return "";
        }
        List<Building> list = new ArrayList<>();
        for (Building b : home.get().getBuildings().values()) {
            String t = b.getType();
            if (!t.equals("house") && !t.equals("building") && !t.equals("blocked") && !t.equals("big_house")) {
                list.add(b);
            }
        }
        list.sort((x, y) -> Double.compare(x.getCenter().distSqr(v.blockPosition()), y.getCenter().distSqr(v.blockPosition())));
        List<String> out = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (Building b : list) {
            if (out.size() >= max) {
                break;
            }
            if (!seen.add(b.getType())) {
                continue; // the nearest of each kind
            }
            BlockPos c = b.getCenter();
            int dist = (int) Math.round(Math.sqrt(c.distSqr(v.blockPosition())));
            out.add(label(b.getType()) + (b.containsPos(v.blockPosition()) ? " (you are in it)" : " " + dist + "m " + compass(v.blockPosition(), c)));
        }
        return String.join(", ", out);
    }

    static String compass(BlockPos from, BlockPos to) {
        double dx = to.getX() - from.getX(), dz = to.getZ() - from.getZ();
        String[] names = {"south", "south-west", "west", "north-west", "north", "north-east", "east", "south-east"};
        return names[(int) Math.round(((Math.toDegrees(Math.atan2(-dx, dz)) + 360) % 360) / 45.0) % 8];
    }

    private Places() {
    }
}
