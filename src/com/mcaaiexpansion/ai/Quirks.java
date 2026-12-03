package com.mcaaiexpansion.ai;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import com.mcaaiexpansion.Config;
import com.mcaaiexpansion.McaAiExpansion;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.WalkTarget;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.LevelResource;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * What makes each villager its own, beyond MCA's personality: favourite colour, animal, food, flower, gem, music, time of
 * day and weather, a hobby, a fear, an allergy, a dream, a pet peeve, a superstition, how it likes to be loved, its humour
 * and more. Rolled once per villager (so they never change), kept from contradicting each other or its personality, and
 * saved. They are background in its prompt, and real where the game can tell: gifts it loves or cannot stand, hearts for
 * the kind of moment it values most, foods it will not eat, walks it prefers, and fears, allergies and loves it notices
 * around it (one small look every 10 seconds, only while a player is near).
 */
public final class Quirks {
    public static final class Q {
        public String colour, animal = "", animalName = "", hobby, fear, food = "", foodName = "", hated = "", hatedName = "", place, fitness, party,
                allergy, flower = "", flowerName = "", gem, time, weather, disc = "", discName = "", dream, peeve, superstition, love, humour, water, tidy,
                talent, collects;
        public String likes = "", likesName = "", dislikes = "", dislikesName = "", diet = "";
        public int version;
    }

    private record Note(String text, long at) {
    }

    private static final String[] HOBBIES = {"fishing", "picking flowers", "stargazing", "gardening", "reading", "cooking", "baking", "woodcarving", "drawing",
            "singing", "collecting shells on the shore", "exploring caves", "bird watching", "knitting", "playing music", "telling stories", "swimming", "running",
            "dancing", "hunting", "looking for pretty stones", "taming animals", "brewing", "climbing", "building little models", "keeping bees"};
    private static final Set<String> OUTDOOR_HOBBIES = Set.of("fishing", "picking flowers", "stargazing", "gardening", "collecting shells on the shore",
            "exploring caves", "bird watching", "swimming", "running", "hunting", "taming animals", "climbing", "keeping bees");
    private static final String[] FEARS = {"the dark", "spiders", "heights", "endermen", "deep water", "thunderstorms", "zombies", "creepers", "skeletons", "fire",
            "crowds", "bees", "wolves", "chickens", "bats", "phantoms", "slimes", "silverfish", "clowns", "being alone", "cats", "drowned", "the Nether", "caves",
            "small spaces", "witches", "the open ocean", "pillagers", "the void", "ghosts"};
    private static final Map<String, Set<String>> FEAR_MOBS = Map.ofEntries(
            Map.entry("spiders", Set.of("spider", "cave_spider")), Map.entry("endermen", Set.of("enderman")), Map.entry("zombies", Set.of("zombie", "husk", "zombie_villager")),
            Map.entry("creepers", Set.of("creeper")), Map.entry("skeletons", Set.of("skeleton", "stray", "bogged")), Map.entry("bees", Set.of("bee")),
            Map.entry("wolves", Set.of("wolf")), Map.entry("chickens", Set.of("chicken")), Map.entry("bats", Set.of("bat")), Map.entry("phantoms", Set.of("phantom")),
            Map.entry("slimes", Set.of("slime")), Map.entry("silverfish", Set.of("silverfish")), Map.entry("cats", Set.of("cat", "ocelot")),
            Map.entry("drowned", Set.of("drowned")), Map.entry("witches", Set.of("witch")), Map.entry("pillagers", Set.of("pillager", "vindicator", "evoker")));
    private static final String[] ALLERGIES = {"cats", "feathers", "flowers", "bee stings"};
    private static final int VERSION = 6;
    private static final Map<String, Set<String>> ALLERGY_MOBS = Map.of("cats", Set.of("cat", "ocelot"), "feathers", Set.of("chicken", "parrot"), "bee stings", Set.of("bee"));
    private static final String[] GEMS = {"diamond", "emerald", "amethyst", "gold", "lapis", "quartz", "redstone", "copper", "prismarine"};
    private static final String[] TIMES = {"a morning person (up early, at your best at dawn)", "a late sleeper (hates early mornings)",
            "a night owl (loves the dark quiet of night)", ""};
    private static final String[] WEATHERS = {"loves the rain", "loves sunny days", "loves thunderstorms", "loves a clear starry night"};
    private static final String[] DREAMS = {"to slay the Ender Dragon", "to sail across the whole ocean and see what lies beyond", "to build the tallest tower in the land",
            "to find a lost city deep underground and come back alive", "to captain an airship of their own", "to found a village of their own",
            "to stand against a Wither and live to tell of it", "to find wings and fly over the mountains", "to become the leader of the village",
            "to map the whole world", "to walk through a woodland mansion and come out with its treasure", "to reach the highest island in the Aether",
            "to raise a family the whole village knows and loves", "to brew a potion no one has ever made", "to find the treasure of a sunken ship",
            "to be remembered in a legend told for generations", "to open the finest inn in the land", "to climb the highest peak in the world",
            "to tame the fiercest beast in the land", "to cross the Nether and find a bastion's gold"};
    private static final String[] PEEVES = {"doors left open", "trampled crops", "being interrupted", "mud on the floor", "creeper holes left unfixed",
            "noise at night", "people who don't say thank you", "messy chests", "being called by the wrong name", "people standing too close",
            "too many torches", "chickens indoors", "people who jump everywhere", "wasted food"};
    private static final String[] SUPERSTITIONS = {"black cats are bad luck", "a full moon brings trouble", "breaking glass is bad luck", "never whistle at night",
            "a horseshoe over the door keeps zombies away", "it is bad luck to sleep facing north", "a crow on the roof means a visitor"};
    private static final String[] LOVES = {"gifts", "kind words", "time together", "help", "touch"};
    private static final String[] HUMOURS = {"puns", "dry sarcasm", "silly jokes", "dark humour", "teasing", "clever wordplay"};
    private static final String[] TALENTS = {"singing", "juggling", "poetry", "drawing", "whistling like a bird", "card tricks", "dancing", "impressions of other villagers",
            "telling ghost stories", "perfect aim with a snowball"};
    private static final String[] COLLECTS = {"shells", "flowers", "books", "feathers", "bones", "pretty stones", "bottles", "maps", "candles"};
    private static final Map<String, String[]> COLLECT_ITEMS = Map.of("shells", new String[]{"nautilus_shell", "scute"}, "books", new String[]{"book"},
            "feathers", new String[]{"feather"}, "bones", new String[]{"bone"}, "pretty stones", new String[]{"amethyst", "quartz", "diamond", "emerald", "lapis"},
            "bottles", new String[]{"bottle"}, "maps", new String[]{"map"}, "candles", new String[]{"candle"});
    private static final long FRIGHT_WAIT = 3600, NICE_WAIT = 12000, NOTE_LIFE = 6000;
    private static final int LOOK = 8, CLOSE = 6, ALLERGY_RANGE = 4, CROWD = 5, PLAYER_NEAR = 48;

    private static final Map<String, Q> DATA = new ConcurrentHashMap<>();
    private static final Map<UUID, Note> NOTES = new ConcurrentHashMap<>();
    private static final Map<String, Long> LAST = new ConcurrentHashMap<>();
    private static List<Item> foods, flowers, discs;
    private static List<EntityType<?>> animals;
    private static Path file;
    private static volatile boolean dirty;

    public static boolean enabled() {
        return Config.get(Config.LIFE_QUIRKS::get, true);
    }

    /** Its quirks, rolled the first time they are needed (server thread). */
    static Q of(VillagerEntityMCA v) {
        if (v.getServer() != null) {
            load(v.getServer());
        }
        Q q = DATA.computeIfAbsent(v.getUUID().toString(), k -> {
            dirty = true;
            return roll(v);
        });
        if (q.version < VERSION) {
            upgrade(v, q);
        }
        return q;
    }

    /** Older quirks: taste from recipes, the new dreams, no night owl afraid of the dark. Everything else stays. */
    private static void upgrade(VillagerEntityMCA v, Q q) {
        Random r = new Random(v.getUUID().getLeastSignificantBits() ^ 0x5DEECE66DL);
        if (q.version >= 3) {
            fixTime(q, r); // the times of day changed since, and the food bases (only real foods now)
            taste(v, q, r);
            favourites(q, r);
            q.version = VERSION;
            dirty = true;
            return;
        }
        taste(v, q, r);
        q.dream = pick(r, DREAMS);
        fixTime(q, r);
        if ("wheat".equals(q.allergy) || "fish".equals(q.allergy)) {
            q.allergy = "";
        }
        q.version = VERSION;
        dirty = true;
    }

    /** Morning person, late sleeper, night owl (never afraid of the dark) or none. */
    private static void fixTime(Q q, Random r) {
        String t = q.time == null ? "" : q.time;
        if (t.startsWith("a morning person")) {
            q.time = TIMES[0];
        } else if (t.startsWith("a night owl")) {
            q.time = "the dark".equals(q.fear) ? TIMES[1] : TIMES[2];
        } else {
            do {
                q.time = pick(r, TIMES);
            } while (q.time.startsWith("a night owl") && "the dark".equals(q.fear));
        }
    }

    /** A diet now and then, then a base it loves and one it dislikes, from the installed recipes. */
    private static void taste(VillagerEntityMCA v, Q q, Random r) {
        FoodTaste.index(v.getServer());
        // diets come from MCA's own traits (which its gift values already respect); only what MCA has no trait for is rolled, rarely
        List<String> diets = new ArrayList<>();
        var t = v.getTraits();
        if (t.hasTrait(net.conczin.mca.entity.ai.Traits.VEGETARIAN)) {
            diets.add(FoodTaste.DIETS[0]);
        }
        if (t.hasTrait(net.conczin.mca.entity.ai.Traits.COELIAC_DISEASE)) {
            diets.add(FoodTaste.DIETS[3]);
        }
        if (t.hasTrait(net.conczin.mca.entity.ai.Traits.LACTOSE_INTOLERANCE)) {
            diets.add(FoodTaste.DIETS[4]);
        }
        if (t.hasTrait(net.conczin.mca.entity.ai.Traits.DIABETES)) {
            diets.add(FoodTaste.DIETS[5]);
        }
        if (diets.isEmpty()) {
            int d = r.nextInt(100);
            if (d < 3) {
                diets.add(FoodTaste.DIETS[1]);
            } else if (d < 7) {
                diets.add(FoodTaste.DIETS[2]);
            }
        }
        q.diet = String.join("; ", diets);
        Item liked = FoodTaste.pickLiked(r, q.diet);
        Item disliked = FoodTaste.pickDisliked(r, q.diet, liked);
        if (liked != null) {
            q.likes = id(liked);
            q.likesName = FoodTaste.name(liked);
        }
        if (disliked != null) {
            q.dislikes = id(disliked);
            q.dislikesName = FoodTaste.name(disliked);
        }
    }

    // ---- rolling ----

    private static Q roll(VillagerEntityMCA v) {
        lists();
        Random r = new Random(v.getUUID().getMostSignificantBits() ^ (v.getUUID().getLeastSignificantBits() * 31));
        String me = Relations.personality(v);
        Q q = new Q();
        q.colour = DyeColor.values()[r.nextInt(DyeColor.values().length)].getName().replace('_', ' ');
        if (!animals.isEmpty()) {
            EntityType<?> a = common(r, animals, t -> BuiltInRegistries.ENTITY_TYPE.getKey(t).getNamespace());
            q.animal = BuiltInRegistries.ENTITY_TYPE.getKey(a).getPath();
            q.animalName = a.getDescription().getString().toLowerCase(Locale.ROOT);
        }
        do {
            q.hobby = pick(r, HOBBIES);
        } while (me.equals("peaceful") && q.hobby.equals("hunting"));
        do {
            q.fear = pick(r, FEARS);
        } while (FEAR_MOBS.containsKey(q.fear) && FEAR_MOBS.get(q.fear).contains(q.animal) || q.fear.equals("bees") && q.hobby.equals("keeping bees")
                || q.fear.equals("deep water") && q.hobby.equals("swimming") || q.fear.equals("caves") && q.hobby.equals("exploring caves")
                || q.fear.equals("heights") && q.hobby.equals("climbing") || q.fear.equals("the dark") && q.hobby.equals("stargazing"));
        if (!foods.isEmpty()) {
            Item f = foods.get(r.nextInt(foods.size()));
            q.food = id(f);
            q.foodName = name(f);
            if (foods.size() > 1) {
                Item h;
                do {
                    h = foods.get(r.nextInt(foods.size()));
                } while (h == f);
                q.hated = id(h);
                q.hatedName = name(h);
            }
        }
        taste(v, q, r);
        int pl = r.nextInt(10);
        q.place = pl < 4 ? "outdoors" : pl < 7 ? "indoors" : "either";
        if (q.place.equals("indoors") && OUTDOOR_HOBBIES.contains(q.hobby)) {
            q.place = "either";
        }
        int fit = r.nextInt(10);
        q.fitness = me.equals("athletic") || v.getTraits().hasTrait(net.conczin.mca.entity.ai.Traits.ATHLETIC) ? "keeps fit"
                : me.equals("relaxed") || me.equals("lazy") || v.getTraits().hasTrait(net.conczin.mca.entity.ai.Traits.WEAK) ? "not one for exercise"
                : fit < 3 ? "keeps fit" : fit < 6 ? "not one for exercise" : "";
        int party = r.nextInt(10);
        q.party = q.fear.equals("crowds") || me.equals("introverted") ? (party < 6 ? "a homebody" : "") : me.equals("extroverted") ? (party < 6 ? "loves a party" : "")
                : party < 3 ? "loves a party" : party < 6 ? "a homebody" : "";
        q.allergy = "";
        if (r.nextInt(10) < 3) {
            for (int i = 0; i < 6 && q.allergy.isEmpty(); i++) {
                String a = pick(r, ALLERGIES);
                boolean clash = ALLERGY_MOBS.containsKey(a) && ALLERGY_MOBS.get(a).contains(q.animal) || a.equals("flowers") && q.hobby.equals("picking flowers")
                        || a.equals("bee stings") && q.hobby.equals("keeping bees") || allergen(a, q.food);
                if (!clash) {
                    q.allergy = a;
                }
            }
        }
        if (!flowers.isEmpty() && !q.allergy.equals("flowers")) {
            Item fl = common(r, flowers, it -> BuiltInRegistries.ITEM.getKey(it).getNamespace());
            q.flower = id(fl);
            q.flowerName = name(fl);
        }
        q.gem = me.equals("greedy") ? pick(r, new String[]{"diamond", "emerald", "gold"}) : pick(r, GEMS);
        do {
            q.time = pick(r, TIMES);
        } while (q.time.startsWith("a night owl") && q.fear.equals("the dark"));
        do {
            q.weather = pick(r, WEATHERS);
        } while (q.weather.equals("loves thunderstorms") && (q.fear.equals("thunderstorms") || me.equals("anxious"))
                || q.weather.equals("loves a clear starry night") && q.fear.equals("the dark"));
        if (!discs.isEmpty()) {
            Item d = common(r, discs, it -> BuiltInRegistries.ITEM.getKey(it).getNamespace());
            q.disc = id(d);
            String p = BuiltInRegistries.ITEM.getKey(d).getPath().replace("music_disc_", "").replace('_', ' ');
            q.discName = p.isEmpty() ? name(d) : Character.toUpperCase(p.charAt(0)) + p.substring(1);
        }
        do {
            q.dream = pick(r, DREAMS);
        } while (q.dream.equals("to see the ocean") && q.fear.equals("the open ocean") || q.dream.equals("to see the Nether and come back") && q.fear.equals("the Nether")
                || q.dream.equals("to visit the End") && (q.fear.equals("endermen") || q.fear.equals("the void")));
        q.peeve = pick(r, PEEVES);
        q.superstition = r.nextInt(10) < 4 ? pick(r, SUPERSTITIONS) : "";
        q.love = pick(r, LOVES);
        q.humour = me.equals("upbeat") ? pick(r, new String[]{"puns", "silly jokes", "clever wordplay"}) : me.equals("gloomy") ? pick(r, new String[]{"dry sarcasm", "dark humour"})
                : pick(r, HUMOURS);
        q.water = q.fear.equals("deep water") || q.fear.equals("the open ocean") ? "cannot swim" : q.hobby.equals("swimming") || q.hobby.equals("collecting shells on the shore")
                ? "loves swimming" : pick(r, new String[]{"loves swimming", "cannot swim", "", ""});
        q.tidy = pick(r, new String[]{"very tidy", "messy", ""});
        q.talent = pick(r, TALENTS);
        q.collects = r.nextInt(10) < 3 ? pick(r, COLLECTS) : ""; // most people collect nothing
        q.version = VERSION;
        if (q.collects.equals("flowers") && q.allergy.equals("flowers")) {
            q.collects = "";
        }
        return q;
    }

    /** Mostly vanilla (7 in 10), now and then something from a mod. */
    private static <T> T common(Random r, List<T> all, java.util.function.Function<T, String> ns) {
        List<T> vanilla = new ArrayList<>();
        for (T t : all) {
            if ("minecraft".equals(ns.apply(t))) {
                vanilla.add(t);
            }
        }
        List<T> from = !vanilla.isEmpty() && r.nextInt(10) < 7 ? vanilla : all;
        return from.get(r.nextInt(from.size()));
    }

    /** Favourite animal, flower and music again with the vanilla lean (older quirks). */
    private static void favourites(Q q, Random r) {
        lists();
        if (!animals.isEmpty()) {
            EntityType<?> a;
            int tries = 0;
            do {
                a = common(r, animals, t -> BuiltInRegistries.ENTITY_TYPE.getKey(t).getNamespace());
            } while (FEAR_MOBS.getOrDefault(q.fear, Set.of()).contains(BuiltInRegistries.ENTITY_TYPE.getKey(a).getPath()) && ++tries < 5);
            q.animal = BuiltInRegistries.ENTITY_TYPE.getKey(a).getPath();
            q.animalName = a.getDescription().getString().toLowerCase(Locale.ROOT);
        }
        if (!flowers.isEmpty() && !"flowers".equals(q.allergy)) {
            Item fl = common(r, flowers, it -> BuiltInRegistries.ITEM.getKey(it).getNamespace());
            q.flower = id(fl);
            q.flowerName = name(fl);
        }
        if (!discs.isEmpty()) {
            Item d = common(r, discs, it -> BuiltInRegistries.ITEM.getKey(it).getNamespace());
            q.disc = id(d);
            String p = BuiltInRegistries.ITEM.getKey(d).getPath().replace("music_disc_", "").replace('_', ' ');
            q.discName = p.isEmpty() ? name(d) : Character.toUpperCase(p.charAt(0)) + p.substring(1);
        }
    }

    private static String pick(Random r, String[] a) {
        return a[r.nextInt(a.length)];
    }

    /** Installed foods, passive animals, flowers and music discs (once). */
    private static synchronized void lists() {
        if (foods != null) {
            return;
        }
        List<Item> fs = new ArrayList<>(), ds = new ArrayList<>(), fl = new ArrayList<>();
        for (Item it : BuiltInRegistries.ITEM) {
            ItemStack s = new ItemStack(it);
            String path = BuiltInRegistries.ITEM.getKey(it).getPath();
            FoodProperties f = s.get(DataComponents.FOOD);
            if (f != null && f.nutrition() >= 2 && f.effects().isEmpty() && !path.matches(".*(raw|rotten|poison|spider|suspicious|puffer|chorus|_seeds|kelp|cookie_dough|dough).*")) {
                fs.add(it);
            }
            if (s.has(DataComponents.JUKEBOX_PLAYABLE)) {
                ds.add(it);
            }
        }
        for (Holder<Item> h : BuiltInRegistries.ITEM.getTagOrEmpty(ItemTags.SMALL_FLOWERS)) {
            fl.add(h.value());
        }
        List<EntityType<?>> an = new ArrayList<>();
        Set<MobCategory> kinds = Set.of(MobCategory.CREATURE, MobCategory.AMBIENT, MobCategory.WATER_CREATURE, MobCategory.WATER_AMBIENT, MobCategory.AXOLOTLS,
                MobCategory.UNDERGROUND_WATER_CREATURE);
        for (EntityType<?> t : BuiltInRegistries.ENTITY_TYPE) {
            ResourceLocation k = BuiltInRegistries.ENTITY_TYPE.getKey(t);
            if (kinds.contains(t.getCategory()) && !k.getNamespace().equals("mca") && !k.getPath().contains("villager") && !k.getPath().contains("trader")) {
                an.add(t);
            }
        }
        foods = fs;
        discs = ds;
        flowers = fl;
        animals = an;
    }

    private static String id(Item it) {
        return BuiltInRegistries.ITEM.getKey(it).toString();
    }

    private static String name(Item it) {
        return new ItemStack(it).getHoverName().getString().toLowerCase(Locale.ROOT);
    }

    /** Does this item set off the allergy? */
    private static boolean allergen(String allergy, String itemId) {
        if (allergy == null || allergy.isEmpty() || itemId == null || itemId.isEmpty()) {
            return false;
        }
        String p = itemId.substring(itemId.indexOf(':') + 1);
        return switch (allergy) {
            case "wheat" -> p.matches(".*(wheat|bread|cake|cookie|pie|pasta|noodle|dumpling|bun|toast|sandwich|pizza|baguette).*");
            case "fish" -> p.matches(".*(cod|salmon|fish|tuna|sushi|tropical).*");
            case "flowers" -> p.matches(".*(poppy|dandelion|tulip|orchid|allium|bluet|daisy|cornflower|lily|rose|peony|lilac|flower).*");
            default -> false;
        };
    }

    // ---- what it means for it ----

    /** For its prompt: its quirks as quiet background, plus what just happened to it because of them. */
    static String prompt(VillagerEntityMCA v) {
        if (!enabled() || Ages.babbles(v)) {
            return "";
        }
        Q q = of(v);
        List<String> l = new ArrayList<>();
        boolean colourBlind = v.getTraits().hasTrait(net.conczin.mca.entity.ai.Traits.COLOR_BLIND);
        l.add(colourBlind ? "colour blind (you mix up colours, though you say " + q.colour + " is your favourite)" : "favourite colour " + q.colour);
        if (!q.animalName.isEmpty()) {
            l.add("favourite animal: " + q.animalName);
        }
        l.add("hobby: " + q.hobby);
        l.add("biggest fear: " + q.fear);
        if (!q.likesName.isEmpty()) {
            List<String> eg = FoodTaste.dishesWith(item(q.likes), 3);
            l.add("loves anything made with " + q.likesName + (eg.isEmpty() ? "" : " (like " + String.join(", ", eg) + ")"));
        } else if (!q.foodName.isEmpty()) {
            l.add("favourite food: " + q.foodName);
        }
        if (!q.dislikesName.isEmpty()) {
            l.add("dislikes anything with " + q.dislikesName + " in it");
        } else if (!q.hatedName.isEmpty()) {
            l.add("cannot stand " + q.hatedName);
        }
        if (!q.diet.isEmpty()) {
            l.add("diet: " + q.diet + ", and you stick to it");
        }
        if (!q.allergy.isEmpty()) {
            l.add("allergic to " + q.allergy);
        }
        if (!q.flowerName.isEmpty()) {
            l.add("favourite flower: " + q.flowerName);
        }
        l.add("favourite gem: " + q.gem);
        if (!q.time.isEmpty()) {
            l.add(q.time);
        }
        l.add(q.weather);
        if (!q.discName.isEmpty()) {
            l.add("favourite music disc: " + q.discName);
        }
        if (!q.place.equals("either")) {
            l.add("prefers being " + q.place);
        }
        if (!q.fitness.isEmpty()) {
            l.add(q.fitness);
        }
        if (!q.party.isEmpty()) {
            l.add(q.party);
        }
        l.add("dream: " + q.dream);
        l.add("pet peeve: " + q.peeve);
        if (!q.superstition.isEmpty()) {
            l.add("believes " + q.superstition);
        }
        l.add("feels most loved through " + q.love);
        l.add("humour: " + q.humour);
        if (!q.water.isEmpty()) {
            l.add(q.water);
        }
        if (!q.tidy.isEmpty()) {
            l.add(q.tidy);
        }
        l.add("secret talent: " + q.talent + " (only shown to people you are close to)");
        if (!q.collects.isEmpty()) {
            l.add("collects " + q.collects);
        }
        StringBuilder sb = new StringBuilder("Your own quirks, yours alone (quiet background like your personality: they colour you now and then; never list them or bring them up all the time): ")
                .append(String.join("; ", l)).append(".");
        String now = moment(v, q);
        if (!now.isEmpty()) {
            sb.append(" ").append(now);
        }
        Note n = NOTES.get(v.getUUID());
        if (n != null && v.level().getGameTime() - n.at() < NOTE_LIFE) {
            sb.append(" A moment ago: ").append(n.text()).append(".");
        }
        return sb.toString();
    }

    /** Only traits the AI could not know (MCA's own) or should handle a certain way; the rest are just named. */
    private static final Map<String, String> TRAIT_WORDS = Map.ofEntries(
            Map.entry("sirben", "a Sirben (MCA's odd folk), which you cannot help and do not like to talk about"),
            Map.entry("electrified", "you were once struck by lightning and lived"),
            Map.entry("no_aging", "you never grow any older"),
            Map.entry("rainbow", "rainbow-coloured hair"),
            Map.entry("rainbow_eyes", "rainbow-coloured eyes"),
            Map.entry("infertile", "infertile, which you keep private"),
            Map.entry("lactose_intolerance", "lactose intolerant"),
            Map.entry("coeliac_disease", "coeliac"),
            Map.entry("color_blind", "colour blind"),
            Map.entry("homosexual", "gay"),
            Map.entry("weak", "frail"));

    /** MCA's traits in words, as background (they replace MCA's own bare one-line facts). */
    static String traits(VillagerEntityMCA v) {
        List<String> out = new ArrayList<>();
        try {
            for (var t : v.getTraits().getTraits()) {
                String path = t.getId().getPath();
                out.add(TRAIT_WORDS.getOrDefault(path, path.replace('_', ' ')));
            }
        } catch (Throwable ignored) {
            // MCA changed
        }
        return out.isEmpty() ? "" : "Also about you (background): " + String.join("; ", out) + ".";
    }

    /** The weather or the time of day it loves, when it is here. */
    private static String moment(VillagerEntityMCA v, Q q) {
        var level = v.level();
        long t = level.getDayTime() % 24000;
        String s = "";
        if (q.weather.equals("loves the rain") && level.isRaining() && !level.isThundering() || q.weather.equals("loves thunderstorms") && level.isThundering()
                || q.weather.equals("loves sunny days") && !level.isRaining() && t < 12000 || q.weather.equals("loves a clear starry night") && !level.isRaining() && t > 13000 && t < 23000) {
            s = "The weather is just the kind you love.";
        }
        if (q.time.startsWith("a morning person") && (t > 23000 || t < 3000) || q.time.startsWith("a night owl") && t > 14000 && t < 22000) {
            s += (s.isEmpty() ? "" : " ") + "It is your favourite time of day.";
        } else if ((q.time.startsWith("a late sleeper") || q.time.startsWith("a night owl")) && (t > 23000 || t < 2000)) {
            s += (s.isEmpty() ? "" : " ") + "It is early and you are still half asleep.";
        } else if (q.time.startsWith("a morning person") && t > 14000 && t < 22000) {
            s += (s.isEmpty() ? "" : " ") + "It is late and you are getting sleepy.";
        }
        return s;
    }

    /** For ideas of its own: they tend to come from its hobby and what it loves. */
    static String ideaHint(VillagerEntityMCA v) {
        if (!enabled()) {
            return "";
        }
        Q q = of(v);
        return " Your ideas often come from your hobby (" + q.hobby + ") or the things you love.";
    }

    /** Hearts a gift wins or loses because of what it is to this villager, and a note for its memory. */
    public static int giftHearts(VillagerEntityMCA v, ItemStack gift) {
        if (!enabled() || gift.isEmpty()) {
            return 0;
        }
        Q q = of(v);
        String id = BuiltInRegistries.ITEM.getKey(gift.getItem()).toString();
        String path = id.substring(id.indexOf(':') + 1);
        int taste = taste(q, gift);
        if (taste < 0 || allergen(q.allergy, id)) {
            return -2;
        }
        int h = taste > 0 ? 2 : 0;
        boolean colour = path.startsWith(q.colour.replace(' ', '_') + "_") && !v.getTraits().hasTrait(net.conczin.mca.entity.ai.Traits.COLOR_BLIND);
        if (id.equals(q.flower) || id.equals(q.disc) || path.contains(q.gem) || colour || collects(q, path)) {
            h += 1;
        }
        if (q.love.equals("gifts")) {
            h += 1;
        }
        return Math.min(3, h);
    }

    public static String giftNote(VillagerEntityMCA v, ItemStack gift) {
        if (!enabled() || gift.isEmpty()) {
            return "";
        }
        Q q = of(v);
        String id = BuiltInRegistries.ITEM.getKey(gift.getItem()).toString();
        String path = id.substring(id.indexOf(':') + 1);
        if (allergen(q.allergy, id)) {
            return " You are allergic to it.";
        }
        int taste = taste(q, gift);
        if (taste == -2) {
            return " It goes against your diet (" + q.diet + "): you will not eat it.";
        }
        if (taste == -1) {
            return " It has " + (q.dislikesName.isEmpty() ? q.hatedName : q.dislikesName) + " in it, which you dislike.";
        }
        if (taste > 0) {
            return " It is made with " + (q.likesName.isEmpty() ? q.foodName : q.likesName) + ", which you love!";
        }
        if (id.equals(q.flower)) {
            return " It is your favourite flower!";
        }
        if (id.equals(q.disc)) {
            return " It is your favourite music!";
        }
        if (path.contains(q.gem)) {
            return " It is your favourite gem!";
        }
        if (path.startsWith(q.colour.replace(' ', '_') + "_")) {
            return " It is in your favourite colour!";
        }
        return collects(q, path) ? " It is just the kind of thing you collect!" : "";
    }

    private static boolean collects(Q q, String path) {
        if (q.collects.isEmpty()) {
            return false;
        }
        if (q.collects.equals("flowers")) {
            return allergen("flowers", "x:" + path);
        }
        for (String s : COLLECT_ITEMS.getOrDefault(q.collects, new String[0])) {
            if (path.contains(s)) {
                return true;
            }
        }
        return false;
    }

    /** It will not eat what it cannot stand or is allergic to. */
    public static boolean wontEat(VillagerEntityMCA v, ItemStack food) {
        if (!enabled() || food.isEmpty()) {
            return false;
        }
        Q q = of(v);
        String id = BuiltInRegistries.ITEM.getKey(food.getItem()).toString();
        return taste(q, food) < 0 || allergen(q.allergy, id);
    }

    /** 1 loves it (made with its favourite base), -1 has the base it dislikes, -2 against its diet, 0 neither. */
    private static int taste(Q q, ItemStack s) {
        Item it = s.getItem();
        String id = BuiltInRegistries.ITEM.getKey(it).toString();
        if (!q.likes.isEmpty() || !q.dislikes.isEmpty() || !q.diet.isEmpty()) {
            boolean food = s.has(DataComponents.FOOD);
            if (food && !FoodTaste.allowed(q.diet, it)) {
                return -2;
            }
            Set<Item> in = FoodTaste.of(it);
            Item dis = item(q.dislikes), love = item(q.likes);
            if (dis != null && (it == dis || in.contains(dis))) {
                return -1;
            }
            return love != null && (it == love || in.contains(love)) ? 1 : 0;
        }
        return id.equals(q.hated) ? -1 : id.equals(q.food) ? 1 : 0; // quirks from before tastes
    }

    private static Item item(String id) {
        if (id == null || id.isEmpty()) {
            return null;
        }
        try {
            Item it = BuiltInRegistries.ITEM.get(ResourceLocation.parse(id));
            return it == net.minecraft.world.item.Items.AIR ? null : it;
        } catch (Exception e) {
            return null;
        }
    }

    /** The kind of moment it values most earns one more heart (love language). */
    static int loveBonus(VillagerEntityMCA v, String kind) {
        if (!enabled()) {
            return 0;
        }
        return switch (of(v).love) {
            case "kind words" -> kind.equals("compliment") || kind.equals("kindness") || kind.equals("kind") ? 1 : 0;
            case "time together" -> kind.equals("chat") || kind.equals("play") ? 1 : 0;
            case "help" -> kind.equals("help") || kind.equals("food") ? 1 : 0;
            case "touch" -> kind.equals("flirt") ? 1 : 0;
            default -> 0;
        };
    }

    /** Walks: how much more or less often than usual (keeps fit: more). */
    static double walkFactor(VillagerEntityMCA v) {
        if (!enabled()) {
            return 1.0;
        }
        String f = of(v).fitness;
        return f.equals("keeps fit") ? 0.6 : f.equals("not one for exercise") ? 1.4 : 1.0;
    }

    static boolean indoorsy(VillagerEntityMCA v) {
        return enabled() && of(v).place.equals("indoors");
    }

    // ---- noticing things around it ----

    /** Every 200 ticks per villager, only with a player near: fears, allergies, its favourite animal, crowds. */
    public static void tick(VillagerEntityMCA v) {
        if (!enabled() || !(v.level() instanceof ServerLevel level) || !v.isAlive() || v.isSleeping() || Ages.babbles(v)
                || level.getNearestPlayer(v, PLAYER_NEAR) == null) {
            return;
        }
        Q q = of(v);
        BlockPos pos = v.blockPosition();
        switch (q.fear) {
            case "the dark" -> {
                if (level.getMaxLocalRawBrightness(pos) < 4) {
                    fright(v, level, q, "it is dark here, and you are afraid of the dark", null);
                }
            }
            case "heights" -> {
                if (edge(level, pos)) {
                    fright(v, level, q, "you were right by a big drop, and heights scare you", null);
                }
            }
            case "deep water", "the open ocean" -> {
                if (v.isInWater()) {
                    fright(v, level, q, "you are in the water, and deep water scares you", null);
                }
            }
            case "thunderstorms" -> {
                if (level.isThundering() && level.canSeeSky(pos.above())) {
                    fright(v, level, q, "a thunderstorm is raging overhead, and storms terrify you", null);
                }
            }
            case "fire" -> {
                if (v.isOnFire() || v.isInLava()) {
                    fright(v, level, q, "fire! the thing you fear most", null);
                }
            }
            case "caves" -> {
                if (!level.canSeeSky(pos.above()) && pos.getY() < level.getSeaLevel() - 8) {
                    fright(v, level, q, "you are deep underground, and caves frighten you", null);
                }
            }
            default -> {
            }
        }
        if (q.water.equals("cannot swim") && v.isInWater() && !q.fear.equals("deep water") && !q.fear.equals("the open ocean")) {
            notice(v, level, "water", "you are in the water and cannot swim", -1, FRIGHT_WAIT);
        }
        Set<String> scary = FEAR_MOBS.getOrDefault(q.fear, Set.of()), sneezy = ALLERGY_MOBS.getOrDefault(q.allergy, Set.of());
        boolean crowd = !q.party.isEmpty() || q.fear.equals("crowds");
        if (scary.isEmpty() && sneezy.isEmpty() && q.animal.isEmpty() && !crowd) {
            return;
        }
        int villagers = 0;
        for (LivingEntity e : level.getEntitiesOfClass(LivingEntity.class, v.getBoundingBox().inflate(LOOK), e -> e != v && e.isAlive())) {
            if (e instanceof VillagerEntityMCA) {
                villagers++;
                continue;
            }
            String type = BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).getPath();
            double d = e.distanceTo(v);
            if (scary.contains(type) && d <= CLOSE && v.hasLineOfSight(e)) {
                fright(v, level, q, "a " + e.getName().getString().toLowerCase(Locale.ROOT) + " came close, and " + q.fear + " scare you", e);
            } else if (sneezy.contains(type) && d <= ALLERGY_RANGE) {
                if (notice(v, level, "allergy", "you started sneezing: a " + e.getName().getString().toLowerCase(Locale.ROOT) + " is near and you are allergic to " + q.allergy, -1, FRIGHT_WAIT)) {
                    level.sendParticles(ParticleTypes.SNEEZE, v.getX(), v.getEyeY(), v.getZ(), 6, 0.2, 0.1, 0.2, 0.02);
                }
            } else if (type.equals(q.animal) && v.hasLineOfSight(e)) {
                notice(v, level, "animal", "you spotted a " + q.animalName + " nearby, your favourite animal", 2, NICE_WAIT);
            }
        }
        if (villagers >= CROWD) {
            if (q.fear.equals("crowds")) {
                fright(v, level, q, "there are too many people around, and crowds frighten you", null);
            } else if (q.party.equals("loves a party")) {
                notice(v, level, "crowd", "lots of people are around, just how you like it", 1, NICE_WAIT);
            } else if (q.party.equals("a homebody")) {
                notice(v, level, "crowd", "there are a lot of people around, and you would rather be somewhere quiet", -1, NICE_WAIT);
            }
        }
    }

    private static void fright(VillagerEntityMCA v, ServerLevel level, Q q, String what, LivingEntity from) {
        if (!notice(v, level, "fear", what, -3, FRIGHT_WAIT)) {
            return;
        }
        if (v.isGuard() || Combat.fighting(v)) {
            return; // a guard holds its nerve on the outside
        }
        if (from != null) {
            Combat.flee(v, from);
        } else if (q.fear.equals("heights") || q.fear.equals("crowds") || q.fear.equals("the dark")) {
            var away = net.minecraft.world.entity.ai.util.LandRandomPos.getPos(v, 8, 3);
            if (away != null) {
                v.getBrain().setMemory(MemoryModuleType.WALK_TARGET, new WalkTarget(BlockPos.containing(away), 0.6F, 1));
            }
        }
    }

    /** A moment its quirks noticed: mood, a note for its next reply. False if it already reacted to this lately. */
    private static boolean notice(VillagerEntityMCA v, ServerLevel level, String kind, String what, int mood, long wait) {
        long now = level.getGameTime();
        String key = v.getUUID() + "/" + kind;
        Long last = LAST.get(key);
        if (last != null && now - last < wait) {
            return false;
        }
        LAST.put(key, now);
        if (LAST.size() > 4096) {
            LAST.clear();
        }
        v.getVillagerBrain().modifyMoodValue(mood);
        NOTES.put(v.getUUID(), new Note(what, now));
        McaAiExpansion.LOG.info("[quirk] {}: {}", v.getName().getString(), what);
        Diary.add(v, what);
        return true;
    }

    /** Standing by a drop of 5 blocks or more. */
    private static boolean edge(ServerLevel level, BlockPos pos) {
        for (Direction d : Direction.Plane.HORIZONTAL) {
            BlockPos p = pos.relative(d);
            int air = 0;
            for (int i = 0; i < 6 && level.getBlockState(p.below(i)).isAir(); i++) {
                air++;
            }
            if (air >= 6) {
                return true;
            }
        }
        return false;
    }

    // ---- saving ----

    public static synchronized void load(MinecraftServer server) {
        if (file != null) {
            return;
        }
        file = server.getWorldPath(LevelResource.ROOT).resolve("data").resolve("mca_ai_expansion_quirks.json");
        if (!Files.exists(file)) {
            return;
        }
        try {
            Map<String, Q> d = new Gson().fromJson(Files.readString(file, StandardCharsets.UTF_8), new TypeToken<HashMap<String, Q>>() { }.getType());
            if (d != null) {
                DATA.putAll(d);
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
        com.mcaaiexpansion.Persist.write(file, new Gson().toJson(new HashMap<>(DATA)));
    }

    public static Set<UUID> ids() {
        Set<UUID> out = new HashSet<>();
        DATA.keySet().forEach(k -> out.add(UUID.fromString(k)));
        return out;
    }

    public static void forgetVillager(UUID id) {
        NOTES.remove(id);
        if (DATA.remove(id.toString()) != null) {
            dirty = true;
        }
    }

    public static synchronized void reset() {
        DATA.clear();
        NOTES.clear();
        LAST.clear();
        FoodTaste.reset();
        file = null;
        dirty = false;
    }

    private Quirks() {
    }
}
