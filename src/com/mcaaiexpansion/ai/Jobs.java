package com.mcaaiexpansion.ai;

import com.google.gson.Gson;
import com.mcaaiexpansion.Config;
import com.mcaaiexpansion.McaAiExpansion;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.Chore;
import net.conczin.mca.registry.ProfessionsMCA;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Changing a villager's job by talking to them: give a job, switch it, take it away, or let them find their own.
 * A trade needs a free workstation of its kind (the one the player looks at, else the nearest within 24 blocks); guards and
 * archers need none but take a village leader or deep trust. Someone told to have no job stays jobless (saved) instead of
 * taking the next free workstation they pass, or being drafted. Experience and trades are lost on a switch, so that needs a
 * clear yes. Dismissing a guard lowers that village's guard quota as far as needed, so MCA does not draft a replacement;
 * appointing one gives a place back.
 */
public final class Jobs {
    private static final int SEARCH = 24;
    private static final Pattern TALK = Pattern.compile(".*\\b(jobs?|professions?|careers?|occupation|work as|working as|become|retrain|quit|resign\\w*|unemployed|jobless|"
            + "fired?|sacked|dismiss\\w*|workstation|job site|switch|change your work|new trade|apprentice|be an?|guards?|archers?|"
            + "swordsman|swordswoman|sword fighter|swordfighter|knight|soldier|warrior|bowman|bowwoman|marksman|markswoman|ranger|settle|settle down|join (?:the|our|my) village|join us|live here|adventurers?|stop wandering)\\b.*");
    private static final Map<String, String> ALIASES = Map.ofEntries(
            Map.entry("fisher", "fisherman"), Map.entry("fisherwoman", "fisherman"), Map.entry("priest", "cleric"), Map.entry("priestess", "cleric"),
            Map.entry("tanner", "leatherworker"), Map.entry("leather_worker", "leatherworker"), Map.entry("stonemason", "mason"),
            Map.entry("map_maker", "cartographer"), Map.entry("mapmaker", "cartographer"), Map.entry("arrow_maker", "fletcher"),
            Map.entry("bowyer", "fletcher"), Map.entry("weapon_smith", "weaponsmith"), Map.entry("tool_smith", "toolsmith"), Map.entry("armourer", "armorer"),
            Map.entry("soldier", "guard"), Map.entry("swordsman", "guard"), Map.entry("swordswoman", "guard"), Map.entry("swordfighter", "guard"),
            Map.entry("sword_fighter", "guard"), Map.entry("sword_guard", "guard"), Map.entry("knight", "guard"), Map.entry("warrior", "guard"),
            Map.entry("bowman", "archer"), Map.entry("bowwoman", "archer"), Map.entry("marksman", "archer"), Map.entry("markswoman", "archer"),
            Map.entry("ranger", "archer"), Map.entry("bow_guard", "archer"), Map.entry("archer_guard", "archer"), Map.entry("no_job", "none"), Map.entry("jobless", "none"),
            Map.entry("unemployed", "none"), Map.entry("nothing", "none"));

    private static final Set<UUID> HOLD = ConcurrentHashMap.newKeySet();
    private static final Map<String, Integer> CUTS = new ConcurrentHashMap<>(); // "dimension#village id" -> places off the guard quota
    private static Path file;
    private static volatile boolean dirty;
    private static boolean applying; // server thread

    public static boolean talk(String normalised) {
        if (!Config.get(Config.POLICY_JOB_CHANGES::get, true)) {
            return false;
        }
        if (TALK.matcher(normalised).matches()) {
            return true;
        }
        // a trade or its workstation named ("so you a mason now?", "see the stone cutter?")
        String flat = normalised.replace(" ", "");
        for (String w : tradeWords()) {
            String joined = w.replace(" ", "");
            if (joined.length() >= 7 ? flat.contains(joined) : Pattern.compile("\\b" + Pattern.quote(w) + "s?\\b").matcher(normalised).find()) {
                return true;
            }
        }
        return false;
    }

    private static volatile List<String> TRADE_WORDS;

    /** Trade names (with the usual other names) and the names of their workstations, lower case. */
    private static List<String> tradeWords() {
        List<String> w = TRADE_WORDS;
        if (w != null) {
            return w;
        }
        Set<String> out = new TreeSet<>();
        for (VillagerProfession p : BuiltInRegistries.VILLAGER_PROFESSION) {
            if (!assignable(p)) {
                continue;
            }
            out.add(BuiltInRegistries.VILLAGER_PROFESSION.getKey(p).getPath().replace('_', ' '));
            for (String b : stationNames(p)) {
                out.add(b);
            }
        }
        for (String a : ALIASES.keySet()) {
            out.add(a.replace('_', ' '));
        }
        out.remove("none");
        TRADE_WORDS = w = new ArrayList<>(out);
        return w;
    }

    /** "stonecutter", "blast furnace"... for the trade's workstation blocks. */
    static List<String> stationNames(VillagerProfession p) {
        Set<String> out = new TreeSet<>();
        BuiltInRegistries.POINT_OF_INTEREST_TYPE.holders().filter(h -> p.acquirableJobSite().test(h)).forEach(h -> {
            for (net.minecraft.world.level.block.state.BlockState st : h.value().matchingStates()) {
                out.add(st.getBlock().getName().getString().toLowerCase(Locale.ROOT));
            }
        });
        return new ArrayList<>(out);
    }

    /** "Stonecutter 2m north (free: mason)" for workstations within r blocks, or "". */
    public static String workstations(VillagerEntityMCA v, int r) {
        if (!(v.level() instanceof ServerLevel level)) {
            return "";
        }
        PoiManager poi = level.getPoiManager();
        List<String> out = new ArrayList<>();
        List<VillagerProfession> trades = new ArrayList<>();
        for (VillagerProfession p : BuiltInRegistries.VILLAGER_PROFESSION) {
            if (assignable(p) && needsSite(p)) {
                trades.add(p);
            }
        }
        Set<BlockPos> free = new HashSet<>();
        poi.getInRange(h -> trades.stream().anyMatch(p -> p.acquirableJobSite().test(h)), v.blockPosition(), r, PoiManager.Occupancy.HAS_SPACE)
                .forEach(rec -> free.add(rec.getPos()));
        poi.getInRange(h -> trades.stream().anyMatch(p -> p.acquirableJobSite().test(h)), v.blockPosition(), r, PoiManager.Occupancy.ANY)
                .sorted(java.util.Comparator.comparingDouble(rec -> rec.getPos().distSqr(v.blockPosition())))
                .limit(8)
                .forEach(rec -> {
                    String trade = trades.stream().filter(p -> p.acquirableJobSite().test(rec.getPoiType())).map(Jobs::path).findFirst().orElse("?");
                    BlockPos at = rec.getPos();
                    out.add(level.getBlockState(at).getBlock().getName().getString() + " " + (int) Math.sqrt(at.distSqr(v.blockPosition())) + "m "
                            + Places.compass(v.blockPosition(), at) + " (" + (free.contains(at) ? "free, " : "taken, ") + trade + ")");
                });
        return String.join(", ", out);
    }

    /** The change_job tool (server thread). */
    public static String change(VillagerEntityMCA v, ServerPlayer asker, String job, boolean confirmed) {
        if (!Config.get(Config.POLICY_JOB_CHANGES::get, true)) {
            return "refused: jobs cannot be changed by talking on this server";
        }
        if (v.isBaby()) {
            return "refused: you are a child and have no job";
        }
        VillagerProfession current = v.getProfession();
        if (locked(current) && current != ProfessionsMCA.ADVENTURER) {
            return "refused: being a " + Tools.job(v) + " is not a job you can simply swap";
        }
        boolean wanderer = current == ProfessionsMCA.ADVENTURER;
        String name = job == null ? "" : job.trim().toLowerCase(Locale.ROOT).replace(' ', '_').replace('-', '_');
        name = name.startsWith("a_") ? name.substring(2) : name.startsWith("an_") ? name.substring(3) : name;
        name = ALIASES.getOrDefault(name, name);
        if (name.equals("blacksmith") || name.equals("smith")) {
            return "not done: which smith? armorer, weaponsmith or toolsmith";
        }
        // a wanderer who agrees to stay joins the village there and then, bed or trade or not: with none it is free to
        // take up any work it finds, and MCA gives it a home in the village by itself
        boolean findOwn = name.equals("find_own") || wanderer && (name.equals("none") || name.isEmpty() || name.equals("join") || name.equals("settle"));
        VillagerProfession wanted = findOwn ? VillagerProfession.NONE : resolve(name);
        if (wanted == null) {
            return "refused: \"" + job + "\" is not a job here. Jobs: " + String.join(", ", choices()) + ", or none";
        }
        boolean military = isGuardJob(wanted) || v.isGuard();
        String no = military ? Policy.patrol(v, asker) : Policy.check(Policy.Order.WORK, v, asker);
        if (no != null) {
            return "refused: " + no;
        }
        if (findOwn && current == VillagerProfession.NONE) {
            release(v);
            return "done: you are free to take up whatever work you find";
        }
        if (wanted == current) {
            if (wanted == VillagerProfession.NONE) {
                hold(v);
                return "done: you stay without a job until someone gives you one";
            }
            return "you already are a " + Tools.job(v);
        }
        if (Contracts.has(v) || com.mcaaiexpansion.build.Builds.activeJobOf(v).isPresent()) {
            return "refused: finish or cancel the paid work or build you are on first";
        }
        if (v.isTrading()) {
            return "refused: you are in the middle of a trade";
        }
        int level = v.getVillagerData().getLevel();
        if ((level > 1 || v.getVillagerXp() > 0) && !confirmed) {
            return "not done yet: you are a level " + level + " " + Tools.job(v) + ", and changing means losing that experience and your trades for good. "
                    + "Tell them so, and only call this again with confirm=true if they clearly say yes";
        }
        ServerLevel world = (ServerLevel) v.level();
        BlockPos site = null;
        String noStation = null;
        if (needsSite(wanted)) {
            site = takeSite(v, asker, world, wanted);
            if (site == null && wanderer) {
                // joining does not wait for a workstation: settle now, free to take up work, and the trade later
                noStation = path(wanted);
                wanted = VillagerProfession.NONE;
                findOwn = true;
            } else if (site == null) {
                return "refused: there is no free workstation for a " + path(wanted) + " within " + SEARCH + " blocks. They need to place one, or free one up, and then ask again";
            }
        }
        boolean wasGuard = v.isGuard();
        apply(v, world, wanted, site);
        adjustQuota(v, world, wasGuard, isGuardJob(wanted));
        if (findOwn) {
            HOLD.remove(v.getUUID());
            dirty = true;
        } else if (wanted == VillagerProfession.NONE) {
            hold(v);
        } else if (HOLD.remove(v.getUUID())) {
            dirty = true;
        }
        McaAiExpansion.LOG.info("[job] {} changed from {} to {} for {}", v.getName().getString(), path(current), path(wanted), asker.getScoreboardName());
        if (wanderer) {
            String home = v.getResidency().getHomeVillage().map(vi -> vi.getName()).orElse("the village");
            if (noStation != null) {
                return "done: you have stopped wandering and joined " + home + ". There is no free " + noStation + " workstation near, so you have no trade yet: "
                        + "once they place one, ask again and you take it up (or you take up whatever work you find). You get a bed in the village by yourself";
            }
            if (wanted == VillagerProfession.NONE) {
                return "done: you have stopped wandering and joined " + home + "; you take up whatever work you find and get a bed in the village by yourself";
            }
        }
        if (wanted == VillagerProfession.NONE) {
            return findOwn ? "done: you left your job and will take up whatever work you find" : "done: you have no job now, and stay that way until someone gives you one";
        }
        Combat.issueKit(v); // a new guard or archer gets a plain weapon from the armoury if it has none
        return "done: you are now a " + path(wanted) + (site == null ? "" : ", working at the station at " + site.toShortString()) + ", starting as a novice with new trades";
    }

    private static void apply(VillagerEntityMCA v, ServerLevel level, VillagerProfession wanted, BlockPos site) {
        boolean wasGuard = v.isGuard();
        boolean wasWanderer = v.getProfession() == ProfessionsMCA.ADVENTURER;
        Chore chore = v.getVillagerBrain().getCurrentJob();
        if (chore != null && chore != Chore.NONE) {
            v.getVillagerBrain().abandonJob();
        }
        Rest.forget(v);
        Duties.stopGuarding(v);
        if (wasGuard && !isGuardJob(wanted)) {
            Patrols.forgetVillager(v.getUUID());
        }
        dropSites(v);
        if (site != null) {
            v.getBrain().setMemory(MemoryModuleType.JOB_SITE, GlobalPos.of(level.dimension(), site));
            assign(v.getUUID(), new Assigned(BuiltInRegistries.VILLAGER_PROFESSION.getKey(wanted).toString(), GlobalPos.of(level.dimension(), site)));
        } else {
            unassign(v.getUUID());
        }
        applying = true;
        try {
            v.setVillagerData(v.getVillagerData().setProfession(wanted).setLevel(1));
        } finally {
            applying = false;
        }
        v.setVillagerXp(0);
        v.setOffers(null);
        v.refreshBrain(level);
        if (wasWanderer) {
            // an adventurer comes with a despawn timer like a wandering trader: while it runs MCA never takes the
            // villager into a village (and when it ends the villager vanishes). Settled now: no timer, join the village.
            v.setDespawnDelay(0);
            com.mcaaiexpansion.McaCompat.seekHome(v);
            McaAiExpansion.LOG.info("[jobs] {} settled down: no longer a wanderer, joined {}", v.getName().getString(),
                    v.getResidency().getHomeVillage().map(vi -> vi.getName()).orElse("no village yet"));
        }
    }

    private static void dropSites(VillagerEntityMCA v) {
        v.releasePoi(MemoryModuleType.POTENTIAL_JOB_SITE);
        v.getBrain().eraseMemory(MemoryModuleType.POTENTIAL_JOB_SITE);
        v.releasePoi(MemoryModuleType.JOB_SITE);
        v.getBrain().eraseMemory(MemoryModuleType.JOB_SITE);
    }

    private static BlockPos takeSite(VillagerEntityMCA v, ServerPlayer asker, ServerLevel level, VillagerProfession wanted) {
        PoiManager poi = level.getPoiManager();
        HitResult hit = asker.pick(6, 0, false);
        if (hit instanceof BlockHitResult b && hit.getType() == HitResult.Type.BLOCK
                && poi.getType(b.getBlockPos()).filter(wanted.acquirableJobSite()).isPresent()) {
            BlockPos looked = b.getBlockPos();
            Optional<BlockPos> got = poi.take(wanted.acquirableJobSite(), (h, p) -> p.equals(looked), looked, 1);
            if (got.isPresent()) {
                return got.get();
            }
        }
        return poi.take(wanted.acquirableJobSite(), (h, p) -> true, v.blockPosition(), SEARCH).orElse(null);
    }

    private static VillagerProfession resolve(String name) {
        if (name.equals("none")) {
            return VillagerProfession.NONE;
        }
        for (ResourceLocation id : BuiltInRegistries.VILLAGER_PROFESSION.keySet()) {
            if (id.getPath().equals(name)) {
                VillagerProfession p = BuiltInRegistries.VILLAGER_PROFESSION.get(id);
                return assignable(p) ? p : null;
            }
        }
        return null;
    }

    private static List<String> choices() {
        Set<String> out = new TreeSet<>();
        for (VillagerProfession p : BuiltInRegistries.VILLAGER_PROFESSION) {
            if (assignable(p)) {
                out.add(path(p));
            }
        }
        return new ArrayList<>(out);
    }

    private static String path(VillagerProfession p) {
        String s = BuiltInRegistries.VILLAGER_PROFESSION.getKey(p).getPath();
        return s.equals("none") ? "no job" : s;
    }

    private static boolean assignable(VillagerProfession p) {
        return p != VillagerProfession.NONE && p != VillagerProfession.NITWIT && !locked(p);
    }

    private static boolean locked(VillagerProfession p) {
        return p == ProfessionsMCA.OUTLAW || p == ProfessionsMCA.CULTIST || p == ProfessionsMCA.MERCENARY || p == ProfessionsMCA.ADVENTURER;
    }

    private static boolean isGuardJob(VillagerProfession p) {
        return p == ProfessionsMCA.GUARD || p == ProfessionsMCA.ARCHER;
    }

    private static boolean needsSite(VillagerProfession p) {
        return p != VillagerProfession.NONE && !isGuardJob(p);
    }

    // ---- staying jobless ----

    private static void hold(VillagerEntityMCA v) {
        if (HOLD.add(v.getUUID())) {
            dirty = true;
        }
    }

    /** MCA's "set workplace" or anything else that deliberately places them: they may work again. */
    public static void release(VillagerEntityMCA v) {
        if (HOLD.remove(v.getUUID())) {
            dirty = true;
        }
    }

    /**
     * Vanilla's job search is about to hand this jobless villager a trade (it has just given them the workstation): no.
     * Only that path is stopped, so MCA's editor, guards and hiring still work.
     */
    public static boolean blocks(VillagerEntityMCA v, VillagerProfession next) {
        if (applying || !HOLD.contains(v.getUUID()) || v.level().isClientSide()) {
            return false;
        }
        if (next == VillagerProfession.NONE || !assignable(next) || isGuardJob(next) || !v.getBrain().hasMemoryValue(MemoryModuleType.JOB_SITE)) {
            return false;
        }
        dropSites(v);
        return true;
    }

    /** A trade given by chat, and its workstation: watched until the villager has traded (then vanilla keeps it anyway). */
    private record Assigned(String profession, GlobalPos site) {
    }

    private static final Map<UUID, Assigned> ASSIGNED = new ConcurrentHashMap<>();

    private static void assign(UUID id, Assigned a) {
        ASSIGNED.put(id, a);
        dirty = true; // kept over restarts: the guard has to outlast them
    }

    private static void unassign(UUID id) {
        if (ASSIGNED.remove(id) != null) {
            dirty = true;
        }
    }
    /** Trade give-backs per villager: game time of the first in the current minute, and how many since. */
    private static final Map<UUID, long[]> RESTORES = new ConcurrentHashMap<>();

    /**
     * A novice who has never traded and forgets its workstation is made jobless by vanilla, then takes whatever station
     * it passes (Colby the mason became a farmer, Roy the farmer a fisherman). While the station still stands, it is
     * given back before that happens; a change anyway is logged with why.
     */
    private static void guardAssigned(VillagerEntityMCA v) {
        Assigned a = ASSIGNED.get(v.getUUID());
        if (a == null) {
            RESTORES.remove(v.getUUID());
            return;
        }
        if (!(v.level() instanceof ServerLevel level)) {
            return;
        }
        String now = BuiltInRegistries.VILLAGER_PROFESSION.getKey(v.getProfession()).toString();
        if (v.getProfession() == VillagerProfession.NONE && level.isLoaded(a.site().pos()) && a.site().dimension().equals(level.dimension())) {
            // vanilla made it jobless (it forgot the station): while the station stands, the trade it was given comes back
            VillagerProfession was = BuiltInRegistries.VILLAGER_PROFESSION.get(ResourceLocation.parse(a.profession()));
            BlockPos pos = a.site().pos();
            if (level.getPoiManager().getType(pos).filter(was.heldJobSite()).isPresent()) {
                long t = level.getGameTime();
                long[] r = RESTORES.compute(v.getUUID(), (k, o) -> o == null || t - o[0] > 1200 ? new long[]{t, 1} : new long[]{o[0], o[1] + 1});
                if (r[1] > 3) {
                    // given back three times in a minute and lost again each time: something keeps taking it, stop fighting it
                    unassign(v.getUUID());
                    RESTORES.remove(v.getUUID());
                    McaAiExpansion.LOG.info("[job] {} keeps losing its {} station at {}: no longer given back, it takes whatever work it finds",
                            v.getName().getString(), path(was), pos.toShortString());
                    return;
                }
                level.getPoiManager().take(was.heldJobSite(), (h, p) -> p.equals(pos), pos, 1);
                v.getBrain().setMemory(MemoryModuleType.JOB_SITE, a.site());
                v.getBrain().eraseMemory(MemoryModuleType.POTENTIAL_JOB_SITE);
                applying = true;
                try {
                    v.setVillagerData(v.getVillagerData().setProfession(was).setLevel(1));
                } finally {
                    applying = false;
                }
                // the brain was built for a jobless villager: its station check would wipe the mason's station at once
                // (and vanilla make it jobless again a second later). Rebuilt for the trade; memories are kept.
                v.refreshBrain(level);
                McaAiExpansion.LOG.info("[job] {} was made jobless by vanilla (forgot its {} station at {}): trade and station given back",
                        v.getName().getString(), path(was), pos.toShortString());
                return;
            }
        }
        if (!now.equals(a.profession())) {
            unassign(v.getUUID());
            McaAiExpansion.LOG.info("[job] {} changed from {} to {} by itself (workstation memory: {}; station at {}: {})", v.getName().getString(),
                    a.profession(), now, v.getBrain().getMemory(MemoryModuleType.JOB_SITE).map(g -> g.pos().toShortString()).orElse("none"),
                    a.site().pos().toShortString(), level.isLoaded(a.site().pos()) ? BuiltInRegistries.BLOCK.getKey(level.getBlockState(a.site().pos()).getBlock()).getPath() : "not loaded");
            return;
        }
        if (v.getVillagerXp() > 0 || v.getVillagerData().getLevel() > 1) {
            unassign(v.getUUID()); // has traded: vanilla never takes the trade away now
            return;
        }
        Optional<GlobalPos> mem = v.getBrain().getMemory(MemoryModuleType.JOB_SITE);
        if (mem.isPresent() && mem.get().equals(a.site())) {
            return;
        }
        if (!a.site().dimension().equals(level.dimension()) || !level.isLoaded(a.site().pos())) {
            return;
        }
        VillagerProfession prof = v.getProfession();
        BlockPos pos = a.site().pos();
        PoiManager poi = level.getPoiManager();
        if (poi.getType(pos).filter(prof.heldJobSite()).isEmpty()) {
            unassign(v.getUUID()); // the station is gone: nothing to give back
            McaAiExpansion.LOG.info("[job] {} lost its {} station at {}: it is not there any more", v.getName().getString(), path(prof), pos.toShortString());
            return;
        }
        poi.take(prof.heldJobSite(), (h, p) -> p.equals(pos), pos, 1); // its place at the station again (if free)
        v.getBrain().setMemory(MemoryModuleType.JOB_SITE, a.site());
        McaAiExpansion.LOG.info("[job] {} forgot its {} station at {} (memory: {}): given back", v.getName().getString(), path(prof), pos.toShortString(),
                mem.map(g -> g.pos().toShortString()).orElse("none"));
    }

    /** Every 20 ticks per villager (server thread). */
    public static void tick(VillagerEntityMCA v) {
        guardAssigned(v);
        if (!HOLD.contains(v.getUUID())) {
            return;
        }
        if (v.getProfession() != VillagerProfession.NONE) {
            release(v); // MCA's editor, a hire or the like gave them work
        } else if (v.getBrain().hasMemoryValue(MemoryModuleType.POTENTIAL_JOB_SITE) || v.getBrain().hasMemoryValue(MemoryModuleType.JOB_SITE)) {
            dropSites(v);
        }
    }

    // ---- the guard quota ----

    private static String key(ServerLevel level, net.conczin.mca.server.world.data.Village village) {
        return level.dimension().location() + "#" + village.getId();
    }

    private static int naturalQuota(net.conczin.mca.server.world.data.Village village) {
        return (int) Math.ceil(village.getPopulation() * net.conczin.mca.Config.getInstance().guardSpawnFraction);
    }

    /** Guards and archers: those loaded, plus MCA's estimate for residents who are not. */
    private static int guardCount(net.conczin.mca.server.world.data.Village village, ServerLevel level) {
        int guards = 0, others = 0;
        for (VillagerEntityMCA r : village.getResidents(level)) {
            if (r.isGuard()) {
                guards++;
            } else {
                others++;
            }
        }
        return guards + (int) Math.ceil((village.getPopulation() - guards - others) * net.conczin.mca.Config.getInstance().guardSpawnFraction);
    }

    private static void adjustQuota(VillagerEntityMCA v, ServerLevel level, boolean wasGuard, boolean isGuard) {
        if (wasGuard == isGuard) {
            return; // a guard became an archer or the like: no change
        }
        Optional<net.conczin.mca.server.world.data.Village> home = Relations.home(v);
        if (home.isEmpty()) {
            return;
        }
        String k = key(level, home.get());
        int cut = CUTS.getOrDefault(k, 0);
        int next = wasGuard ? Math.max(cut, naturalQuota(home.get()) - guardCount(home.get(), level)) : Math.max(0, cut - 1);
        if (next != cut) {
            if (next == 0) {
                CUTS.remove(k);
            } else {
                CUTS.put(k, next);
            }
            dirty = true;
        }
    }

    /** MCA's guard draft (once a minute per village), minus the places taken off by dismissals and anyone told to stay jobless. */
    public static void draft(net.conczin.mca.server.world.data.Village village, ServerLevel level) {
        int target = Math.max(0, naturalQuota(village) - CUTS.getOrDefault(key(level, village), 0));
        int guards = guardCount(village, level);
        if (guards >= target) {
            return;
        }
        List<VillagerEntityMCA> free = new ArrayList<>();
        // Townstead leaves the employed alone when MCA drafts guards; this draft replaces MCA's, so it does the same
        boolean employedStay = com.mcaaiexpansion.Platform.isModLoaded("townstead");
        for (VillagerEntityMCA r : village.getResidents(level)) {
            if (!r.isGuard() && !r.isBaby() && !r.isProfessionImportant() && r.getVillagerXp() == 0 && r.getVillagerData().getLevel() <= 1
                    && !HOLD.contains(r.getUUID())
                    && !(employedStay && r.getVillagerData().getProfession() != net.minecraft.world.entity.npc.VillagerProfession.NONE)) {
                free.add(r);
            }
        }
        if (!free.isEmpty()) {
            free.get(level.random.nextInt(free.size())).setProfession(guards % 2 == 0 ? ProfessionsMCA.GUARD : ProfessionsMCA.ARCHER);
        }
    }

    // ---- saving ----

    private static final class Saved {
        List<String> hold = new ArrayList<>();
        Map<String, Integer> cuts = new java.util.HashMap<>();
        Map<String, String> assigned = new java.util.HashMap<>(); // villager -> "profession|dimension|x|y|z"
    }

    public static synchronized void load(MinecraftServer server) {
        if (file != null) {
            return;
        }
        file = server.getWorldPath(LevelResource.ROOT).resolve("data").resolve("mca_ai_expansion_jobs.json");
        if (!Files.exists(file)) {
            return;
        }
        try {
            Saved saved = new Gson().fromJson(Files.readString(file, StandardCharsets.UTF_8), Saved.class);
            if (saved != null) {
                if (saved.hold != null) {
                    saved.hold.forEach(s -> HOLD.add(UUID.fromString(s)));
                }
                if (saved.cuts != null) {
                    CUTS.putAll(saved.cuts);
                }
                if (saved.assigned != null) {
                    saved.assigned.forEach((k, val) -> {
                        String[] f = val.split("[|]");
                        if (f.length == 5) {
                            ASSIGNED.put(UUID.fromString(k), new Assigned(f[0], GlobalPos.of(net.minecraft.resources.ResourceKey.create(
                                    net.minecraft.core.registries.Registries.DIMENSION, ResourceLocation.parse(f[1])),
                                    new BlockPos(Integer.parseInt(f[2]), Integer.parseInt(f[3]), Integer.parseInt(f[4])))));
                        }
                    });
                }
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
        Saved saved = new Saved();
        HOLD.forEach(id -> saved.hold.add(id.toString()));
        saved.cuts.putAll(CUTS);
        ASSIGNED.forEach((id, a) -> saved.assigned.put(id.toString(), a.profession() + "|" + a.site().dimension().location() + "|" + a.site().pos().getX() + "|" + a.site().pos().getY() + "|" + a.site().pos().getZ()));
        try {
            com.mcaaiexpansion.Persist.write(file, new Gson().toJson(saved));
        } catch (Exception ex) {
            McaAiExpansion.LOG.warn("Could not save job holds", ex);
        }
    }

    public static Set<UUID> ids() {
        return new HashSet<>(HOLD);
    }

    public static void forgetVillager(UUID id) {
        unassign(id);
        RESTORES.remove(id);
        if (HOLD.remove(id)) {
            dirty = true;
        }
    }

    public static synchronized void reset() {
        HOLD.clear();
        CUTS.clear();
        ASSIGNED.clear();
        RESTORES.clear();
        file = null;
        dirty = false;
        applying = false;
    }

    private Jobs() {
    }
}
