package com.mcaaiexpansion.ai;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.MoveState;
import net.conczin.mca.entity.ai.chatAI.TriggerCommandInfo;
import net.conczin.mca.entity.ai.chatAI.TriggerCommandInfos;
import net.conczin.mca.resources.Rank;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiFunction;

/** The tool registry. Other mods can add tools with register(). */
public final class Tools {
    private static final Map<String, Tool> TOOLS = new LinkedHashMap<>();

    public static synchronized void register(Tool tool) {
        TOOLS.put(tool.name(), tool);
    }

    public static synchronized Tool get(String name) {
        return TOOLS.get(name);
    }

    public static synchronized List<Tool> all() {
        return List.copyOf(TOOLS.values());
    }

    // ---- helpers ----

    /** Object schema from (name, type, description) triples; every property optional. */
    public static JsonObject schema(String... props) {
        JsonObject o = new JsonObject();
        o.addProperty("type", "object");
        JsonObject p = new JsonObject();
        for (int i = 0; i + 2 < props.length; i += 3) {
            JsonObject prop = new JsonObject();
            prop.addProperty("type", props[i + 1]);
            if (!props[i + 2].isEmpty()) {
                prop.addProperty("description", props[i + 2]); // the name says it all for some (north, east...)
            }
            p.add(props[i], prop);
        }
        o.add("properties", p);
        return o;
    }

    public static Tool tool(String name, String description, JsonObject params, BiFunction<ToolContext, JsonObject, String> run) {
        return new Tool() {
            public String name() {
                return name;
            }

            public String description() {
                return Prompts.tool(name, description); // the prompt files' wording, if any
            }

            public JsonObject parameters() {
                return Prompts.params(name, params);
            }

            public String builtInDescription() {
                return description;
            }

            public JsonObject builtInParameters() {
                return params;
            }

            public String run(ToolContext ctx, JsonObject args) {
                return run.apply(ctx, args);
            }
        };
    }

    public static String str(JsonObject args, String key) {
        return args != null && args.has(key) && args.get(key).isJsonPrimitive() ? args.get(key).getAsString().trim() : "";
    }

    /** A player near the villager by name (case-insensitive), or the speaker when the name is blank. */
    static Optional<ServerPlayer> player(ToolContext ctx, String name) {
        if (name.isEmpty() || name.equalsIgnoreCase(ctx.speaker().getScoreboardName())) {
            ServerPlayer sp = ctx.speaker();
            return sp.level() == ctx.villager().level() && sp.distanceTo(ctx.villager()) < 64 ? Optional.of(sp) : Optional.empty();
        }
        return ((ServerLevel) ctx.villager().level()).players().stream()
                .filter(p -> p.getScoreboardName().equalsIgnoreCase(name) && p.distanceTo(ctx.villager()) < 64)
                .findFirst();
    }

    static String stack(ItemStack s) {
        return s.isEmpty() ? "nothing" : s.getCount() + " " + s.getHoverName().getString();
    }

    static String mcaTrigger(ToolContext ctx, String command) {
        Optional<TriggerCommandInfo> c = TriggerCommandInfos.findCommand(command, ctx.speaker(), ctx.villager());
        if (c.isEmpty()) {
            return "refused: that is not possible right now";
        }
        c.get().call.accept(ctx.speaker(), ctx.villager());
        return "done";
    }

    static String dir(Entity from, Entity to) {
        double dx = to.getX() - from.getX(), dz = to.getZ() - from.getZ();
        String[] names = {"south", "south-west", "west", "north-west", "north", "north-east", "east", "south-east"};
        int i = (int) Math.round(((Math.toDegrees(Math.atan2(-dx, dz)) + 360) % 360) / 45.0) % 8;
        return names[i];
    }

    public static String job(VillagerEntityMCA v) {
        try {
            String j = BuiltInRegistries.VILLAGER_PROFESSION.getKey(v.getProfession()).getPath();
            return j.equals("none") ? "no job" : j;
        } catch (Throwable t) {
            return "unknown";
        }
    }

    public static String doing(VillagerEntityMCA v) {
        List<String> busy = new ArrayList<>();
        MoveState ms = v.getVillagerBrain().getMoveState();
        if (ms == MoveState.FOLLOW) {
            busy.add("following someone");
        } else if (ms == MoveState.STAY) {
            busy.add("staying put");
        }
        try {
            net.conczin.mca.entity.ai.Chore job = v.getVillagerBrain().getCurrentJob();
            if (job != null && job != net.conczin.mca.entity.ai.Chore.NONE) {
                busy.add("doing a chore (" + job.name().toLowerCase().replace("prospect", "mining") + ")");
            }
        } catch (Throwable ignored) {
            // MCA changed
        }
        String plan = Plans.status(v);
        if (plan == null) {
            plan = Promises.status(v);
        }
        if (Lead.active(v)) {
            plan = Lead.status(v);
        }
        if (plan != null) {
            busy.add(plan);
        }
        if (Meals.eating(v)) {
            busy.add("eating");
        }
        if (Duties.post(v) != null) {
            busy.add("guarding a spot");
        }
        if (Duties.fetching(v)) {
            busy.add("picking something up");
        }
        if (Combat.fighting(v)) {
            busy.add("fighting");
        }
        if (Seats.sitting(v)) {
            busy.add("sitting on a seat");
        }
        com.mcaaiexpansion.build.Builds.jobOf(v).ifPresent(j -> busy.add("building the " + j.name + " (" + j.id + ")"
                + (j.waiting ? com.mcaaiexpansion.build.Builds.waitingNote(j, (net.minecraft.server.level.ServerLevel) v.level())
                : Rest.offHours(v) && !Rest.mayWorkAtNight(v) ? (Rest.night(v.level()) ? ", stopped for the night" : ", stopped: outside your work hours") : "")));
        if (Rest.resting(v)) {
            busy.add("resting for the night, back to your work in the morning");
        }
        if (Rest.agreedNightWork(v)) {
            busy.add("agreed to work through the night");
        }
        String svc = Service.status(v);
        if (!svc.isEmpty()) {
            busy.add(svc);
        }
        return busy.isEmpty() ? "going about your day" : String.join(", ", busy);
    }

    static String guardKit(VillagerEntityMCA v) {
        boolean archer = false;
        try {
            archer = job(v).contains("archer");
        } catch (Throwable ignored) {
            // MCA changed
        }
        return "As a " + (archer ? "village archer you always carry your bow" : "village guard you always carry your guard sword")
                + ", drawn when on duty or in danger and put away otherwise (it is part of your post, not a spare item you can give away).";
    }

    /** "210 designs. Regions: plains (40), desert (38)... Kinds: small house, barn, animal pen, ..." */
    static String designOverview(net.minecraft.server.MinecraftServer server) {
        List<String[]> all = com.mcaaiexpansion.build.Design.list(server, "");
        java.util.Map<String, Integer> regions = new java.util.TreeMap<>();
        java.util.Set<String> kinds = new java.util.TreeSet<>();
        for (String[] d : all) {
            String n = d[1].toLowerCase(java.util.Locale.ROOT);
            if (n.startsWith("create schematic")) {
                regions.merge("create schematics", 1, Integer::sum);
                continue;
            }
            String[] w = n.split(" ");
            int i = w.length > 2 && !d[0].startsWith("template:minecraft:") ? 1 : 0; // skip the mod name (terralith ...)
            regions.merge(w[i], 1, Integer::sum);
            String kind = String.join(" ", java.util.Arrays.copyOfRange(w, Math.min(i + 1, w.length), w.length)).replaceAll("\\s*\\d+$", "").trim();
            if (!kind.isEmpty()) {
                kinds.add(kind);
            }
        }
        List<String> rs = new ArrayList<>();
        regions.forEach((k, v) -> rs.add(k + " (" + v + ")"));
        List<String> ks = new ArrayList<>(kinds);
        return all.size() + " designs. Regions: " + String.join(", ", rs) + ". Kinds include: " + String.join(", ", ks.subList(0, Math.min(60, ks.size())))
                + (ks.size() > 60 ? " and more" : "") + ".";
    }

    static String names(List<String[]> ds, int max) {
        List<String> n = new ArrayList<>();
        for (String[] d : ds.subList(0, Math.min(max, ds.size()))) {
            n.add(d[1]);
        }
        return String.join("; ", n) + (ds.size() > max ? " and " + (ds.size() - max) + " more" : "");
    }

    private static final java.util.Set<String> BUILD_TOOLS = java.util.Set.of("list_designs", "plan_build", "build_schematic", "join_build", "build_status",
            "set_material_chest", "leave_build", "cancel_build", "pause_build", "set_build_clearing", "adjust_build", "confirm_build", "show_build_outline",
            "show_materials", "write_material_clipboard", "resume_build", "skip_natural_blocks", "swap_build_block", "dig_out_space");
    private static final java.util.Set<String> PATROL_TOOLS = java.util.Set.of("patrol_route", "add_patrol_post", "edit_patrol_post", "remove_patrol_post");

    /** While building but not talking about it: just what is needed to report and stop. */
    private static final java.util.Set<String> BUILD_QUIET = java.util.Set.of("build_status", "show_materials", "pause_build", "leave_build", "cancel_build", "resume_build");
    private static final java.util.Set<String> DANGER_TOOLS = java.util.Set.of("attack", "stop_fighting", "draw_weapon", "add_rule", "remove_rule", "list_rules", "march");
    private static final java.util.Set<String> CHORE_TOOLS = java.util.Set.of("do_chore", "stop_chore");
    private static final java.util.Set<String> GUARD_SPOT_TOOLS = java.util.Set.of("guard_here", "stop_guarding");

    private static final java.util.regex.Pattern BUILD_STRONG = java.util.regex.Pattern.compile(
            ".*\\b(build|builds|building|built|builder|construct|design|designs|schematic|blueprint|materials?|mats|clipboard|scaffold\\w*)\\b.*");
    private static final java.util.regex.Pattern BUILD_TALK = java.util.regex.Pattern.compile(
            ".*\\b(build|builds|building|built|builder|house|barn|home for|construct|design|designs|schematic|blueprint|chest|materials?|mats|clipboard|outline|preview|ghost|move it|turn it|rotate|blocks?|scaffold\\w*|clear\\w*|finish\\w*|continue|carry on with|help with|join|progress|done yet|how long)\\b.*");
    private static final java.util.regex.Pattern DANGER_TALK = java.util.regex.Pattern.compile(
            ".*\\b(defend|protect|guard|warn|watch|fight\\w*|attack\\w*|kill|hit|flee|run|safe|danger\\w*|zombies?|monsters?|mobs?|creepers?|skeletons?|spiders?|hostile|enem\\w+|threat\\w*|weapon|sword|bow|draw|sheath|holster|put away|orders?|rules?|whenever|if|when|always|don t|dont|never|stop|cover|back me|help me|march\\w*|raid\\w*|charge|advance|storm|army|troops|soldiers|head to|move out)\\b.*");
    private static final java.util.regex.Pattern CHORE_TALK = java.util.regex.Pattern.compile(
            ".*\\b(chop\\w*|harvest\\w*|farm\\w*|fish\\w*|hunt\\w*|mine|mining|dig\\w*|wood|logs?|trees?|crops?|wheat|chores?|work|job|stop)\\b.*");
    private static final java.util.regex.Pattern DEAL_TALK = java.util.regex.Pattern.compile(
            ".*\\b(buy|sell|selling|trade|trading|swap|barter|exchange|pay|paid|price|cost|costs|how much|emeralds?|deal|offer|hire|hiring|wage|work areas?|saved areas?|my areas?|forget (the|that|my) area)\\b.*");
    static final java.util.regex.Pattern REPAIR_TALK = java.util.regex.Pattern.compile(
            ".*\\b(repair\\w*|fix|fixes|fixed|fixing|mend\\w*|restore|broken|breaking|worn|damaged|durability|patch\\w* up|sharpen\\w*|good as new)\\b.*");
    private static final java.util.regex.Pattern MOUNT_TALK = java.util.regex.Pattern.compile(
            ".*\\b(horses?|mounts?|mounted|ride|rides|riding|saddles?|saddled|camels?|donkeys?|mules?|steeds?|boats?|dismount\\w*|get on|get off|hop on|hop off|climb on|jump on|cavalry|horseback)\\b.*");
    private static final java.util.regex.Pattern CRAFT_TALK = java.util.regex.Pattern.compile(
            ".*\\b(make|makes|making|made|craft\\w*|forge\\w*|smith\\w*|brew\\w*|potions?|cook\\w*|bake\\w*|smelt\\w*|tools?|toolset|weapons?|armou?r|"
                    + "swords?|pickaxes?|axes?|shovels?|hoes?|bows?|arrows?|helmets?|chestplates?|boots|shields?|bread|cake|pies?|books?|maps?|wool|bricks?|done|ready|finished|materials)\\b.*");
    static final java.util.regex.Pattern QUEST_TALK = java.util.regex.Pattern.compile(
            ".*\\b(need anything|want anything|need something|need help|need a hand|anything i can do|something i can do|can i help|could i help|how can i help|"
                    + "help you with|do anything for you|do for you|any work|any jobs?|odd jobs?|quests?|tasks? for me|any tasks?|errands?|a favou?r)\\b.*");
    private static final java.util.regex.Pattern WHERE_TALK = java.util.regex.Pattern.compile(
            ".*\\b(where|wheres|seen|find|finding|looking for|whereabouts|know where|any idea where)\\b.*");
    private static final java.util.regex.Pattern RUMOUR_TALK = java.util.regex.Pattern.compile(
            ".*\\b(rumou?rs?|gossip|news|legends?|lore|stor(y|ies)|tales?|myths?|places?|ruins?|treasures?|explor\\w*|adventur\\w*|dungeons?|temples?|towers?"
                    + "|castles?|forts?|structures?|haunted|cursed|secrets?|around here|nearby|interesting|landmarks?|where (is|are|can)|directions?|coordinates?|coords?|maps?)\\b.*");
    private static final java.util.regex.Pattern NIGHT_TALK = java.util.regex.Pattern.compile(
            ".*\\b(night|nights|tonight|overnight|dark|late|sleep\\w*|bed ?time|keep (working|going|at it)|all night)\\b.*");
    private static final java.util.regex.Pattern ARMOR_TALK = java.util.regex.Pattern.compile(
            ".*\\b(armou?r|wear|equip|helmet|chestplate|leggings|boots|take off|put on)\\b.*");

    /**
     * Tools worth offering right now (fewer tool definitions = smaller, cheaper, faster requests). Always: looking,
     * moving, items, trading, handing over, ending the chat. By situation: building (all of it when building comes up,
     * a few for a builder otherwise), danger (fighting and standing orders), chores, guarding a spot, night work,
     * armour, beds, patrols and payment for guards, standing up when sitting. An event (standing order "think",
     * guard service) gets every situational tool, since there is no message to go by.
     */
    public static java.util.Set<String> relevant(VillagerEntityMCA v, String msg) {
        return relevant(v, msg, false);
    }

    /** Who is talking, while the tool list is worked out (server thread). */
    private static final ThreadLocal<ServerPlayer> CURRENT_SPEAKER = new ThreadLocal<>();

    public static java.util.Set<String> relevant(VillagerEntityMCA v, ServerPlayer speaker, String msg, boolean event) {
        CURRENT_SPEAKER.set(speaker);
        try {
            java.util.Set<String> out = relevant(v, msg, event);
            if (speaker == null || event) {
                out.remove("secret_romance");
            }
            if (Ages.child(v)) {
                out.retainAll(Ages.CHILD_TOOLS); // children play, follow and eat; work and deals are for grown-ups
            }
            return out;
        } finally {
            CURRENT_SPEAKER.remove();
        }
    }

    public static java.util.Set<String> relevant(VillagerEntityMCA v, String msg, boolean event) {
        String m = " " + ChatRouting.norm(msg) + " ";
        boolean building = com.mcaaiexpansion.build.Builds.jobOf(v).isPresent();
        boolean nearBuild = !building && !com.mcaaiexpansion.build.Builds.near((net.minecraft.server.level.ServerLevel) v.level(), v.position(), 48).isEmpty();
        boolean buildTalk = BUILD_STRONG.matcher(m).matches() || (building || nearBuild) && BUILD_TALK.matcher(m).matches()
                || com.mcaaiexpansion.build.Builds.jobOf(v).map(j -> j.proposed).orElse(false);
        boolean danger = event || v.isGuard() || Combat.fighting(v) || !Rules.list(v).isBlank() && !Rules.list(v).contains("no standing orders")
                || DANGER_TALK.matcher(m).matches();
        boolean chores = event || CHORE_TALK.matcher(m).matches() || hasChore(v);
        boolean guardSpot = event || v.isGuard() || Duties.post(v) != null || DANGER_TALK.matcher(m).matches();
        boolean night = event || Rest.night(v.level()) || NIGHT_TALK.matcher(m).matches();
        boolean armor = event || ARMOR_TALK.matcher(m).matches();
        java.util.Set<String> out = new java.util.HashSet<>();
        boolean store = VillageStorage.forVillager(v).isPresent();
        for (Tool t : all()) {
            String n = t.name();
            if (n.equals("lead_to") && event) {
                continue; // only when the player is there talking
            }
            if (n.equals("check_storage") && !store) {
                continue; // only where the village has a storage room
            }
            if (BUILD_TOOLS.contains(n)) {
                if (!(buildTalk || building && BUILD_QUIET.contains(n) || nearBuild && (n.equals("join_build") || n.equals("build_status")))) {
                    continue;
                }
                if ((n.equals("write_material_clipboard") || n.equals("build_schematic")) && !com.mcaaiexpansion.build.Builds.createLoaded()) {
                    continue;
                }
            } else if (PATROL_TOOLS.contains(n) || n.equals("accept_payment") || n.equals("ask_payment")) {
                if (!v.isGuard()) {
                    continue;
                }
            } else if (DANGER_TOOLS.contains(n)) {
                if (!danger) {
                    continue;
                }
            } else if (CHORE_TOOLS.contains(n)) {
                if (!chores) {
                    continue;
                }
            } else if (GUARD_SPOT_TOOLS.contains(n)) {
                if (!guardSpot) {
                    continue;
                }
            } else if (n.equals("give_quest") && AddonInfo.questsLoaded()) {
                continue; // MCA Quests gives the quests (open_quests); two quest systems would clash
            } else if (n.equals("play_song") || n.equals("stop_song")) {
                if (!Music.loaded() || Music.instrumentOf(v).isEmpty()) {
                    continue; // only for a villager that carries an instrument (Immersive Melodies)
                }
            } else if (n.equals("open_quests")) {
                if (!AddonInfo.questsLoaded()) {
                    continue;
                }
            } else if (n.equals("village_option")) {
                if (CURRENT_SPEAKER.get() == null || DialogueBridge.options(v, CURRENT_SPEAKER.get()).isEmpty()) {
                    continue; // only when another addon has a choice for this player here
                }
            } else if (n.equals("start_work")) {
                if (!Offers.hasWorkOffer(v)) {
                    continue;
                }
            } else if (n.equals("adjust_work_area") || n.equals("set_work_chest") || n.equals("show_work_area") || n.equals("save_work_area")) {
                if (!Offers.hasWorkOffer(v) && !Contracts.has(v)) {
                    continue;
                }
            } else if (n.equals("offer_trade") || n.equals("offer_work") || n.equals("list_work_areas") || n.equals("forget_work_area")) {
                if (!event && !DEAL_TALK.matcher(m).matches() && !CHORE_TALK.matcher(m).matches()) {
                    continue;
                }
            } else if (n.equals("craft")) {
                ServerPlayer cs = CURRENT_SPEAKER.get();
                boolean underWay = cs != null && (Crafting.recent(v, cs.getUUID()) || Deals.prepaidAny(v, cs.getUUID()) || Plans.making(v));
                if (!Crafting.crafter(v) || !event && !underWay && !CRAFT_TALK.matcher(m).matches()) {
                    continue;
                }
            } else if (n.equals("give_quest")) {
                if (event || !Quests.enabled() || !QUEST_TALK.matcher(m).matches()) {
                    continue;
                }
            } else if (n.equals("end_quest")) {
                if (event || CURRENT_SPEAKER.get() == null || Quests.open(v, CURRENT_SPEAKER.get()) == null) {
                    continue;
                }
            } else if (n.equals("find_person")) {
                if (!event && !WHERE_TALK.matcher(m).matches()) {
                    continue;
                }
            } else if (n.equals("remember_legend")) {
                if (!RUMOUR_TALK.matcher(m).matches()) {
                    continue;
                }
            } else if (n.equals("work_through_night")) {
                if (!night) {
                    continue;
                }
            } else if (n.equals("wear_armor")) {
                if (!armor) {
                    continue;
                }
            } else if (n.equals("claim_bed")) {
                if (!Beds.homeless(v) && !m.contains(" bed")) {
                    continue;
                }
            } else if (n.equals("feel")) {
                if (!event) {
                    continue; // in a conversation the reply carries its feeling itself (Feelings.MARK_KEY)
                }
            } else if (n.equals("secret_romance")) {
                if (CURRENT_SPEAKER.get() == null || !Secrets.relevant(v, CURRENT_SPEAKER.get(), m)) {
                    continue;
                }
            } else if (n.equals("eat")) {
                if (Meals.spareSlot(v, "") < 0 && (CURRENT_SPEAKER.get() == null || Meals.theirFoodSlot(v, CURRENT_SPEAKER.get().getUUID()) < 0)) {
                    continue; // nothing it could eat
                }
            } else if (n.equals("change_job")) {
                // a wandering adventurer can settle at any point in the talk ("want to stay?"), not only when jobs come up
                if (!Jobs.talk(m) && !job(v).equals("adventurer")) {
                    continue;
                }
            } else if (n.equals("mca_action")) {
                continue; // only while talking face to face in the menu (Brain adds it)
            } else if (n.equals("repair")) {
                if (!Repairs.repairer(v) || !event && !REPAIR_TALK.matcher(m).matches()) {
                    continue;
                }
            } else if (n.equals("mount") || n.equals("dismount")) {
                if (Ages.child(v) || !Mounts.riding(v) && !MOUNT_TALK.matcher(m).matches()) {
                    continue;
                }
            } else if (n.equals("stand_up")) {
                if (!Seats.sitting(v)) {
                    continue;
                }
            }
            out.add(n);
        }
        return out;
    }

    private static boolean hasChore(VillagerEntityMCA v) {
        try {
            return v.getVillagerBrain().getCurrentJob() != net.conczin.mca.entity.ai.Chore.NONE;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * Put a stack into a player's inventory; what does not fit lands at their feet as a plain drop (not "thrown by
     * them", so no villager mistakes it for a payment).
     */
    /** How many of this stack really fit in the player's main inventory. Inventory.add deletes the rest for creative players, so check first. */
    public static int roomFor(net.minecraft.world.entity.player.Inventory inv, ItemStack stack) {
        int room = 0;
        int max = Math.min(stack.getMaxStackSize(), inv.getMaxStackSize());
        for (ItemStack here : inv.items) {
            if (here.isEmpty()) {
                room += max;
            } else if (ItemStack.isSameItemSameComponents(here, stack)) {
                room += Math.max(0, max - here.getCount());
            }
        }
        return room;
    }

    public static void handTo(ServerPlayer p, ItemStack stack) {
        int fit = Math.min(stack.getCount(), roomFor(p.getInventory(), stack));
        if (fit > 0) {
            p.getInventory().add(stack.split(fit));
        }
        if (!stack.isEmpty()) {
            net.minecraft.world.entity.item.ItemEntity it = new net.minecraft.world.entity.item.ItemEntity(p.level(), p.getX(), p.getY() + 0.3, p.getZ(), stack.copy());
            it.setPickUpDelay(10);
            p.level().addFreshEntity(it);
            stack.setCount(0);
        }
    }

    /** "flax seeds" -> "flax seed", "emeralds" -> "emerald" (for matching item names; "grass" and "glass" stay). */
    static String singular(String n) {
        String[] w = n.split(" ");
        String last = w[w.length - 1];
        if (last.length() > 3 && last.endsWith("s") && !last.endsWith("ss")) {
            w[w.length - 1] = last.substring(0, last.length() - 1);
        }
        return String.join(" ", w);
    }

    private static final ThreadLocal<String> DENIED = new ThreadLocal<>();

    /** For build controls: remember why the speaker may not change this job (the tool then reports it). */
    static boolean deny(ToolContext ctx, com.mcaaiexpansion.build.Builds.Job jb) {
        DENIED.set("refused: the " + jb.name + " is " + jb.ownerName + "'s building job; only they (or a village leader) can change it");
        return false;
    }

    /** Clear "you're free / that's all / you can stop" style releases. */
    static boolean isRelease(String message) {
        String n = " " + ChatRouting.norm(message) + " ";
        for (String p : new String[]{" be free ", " you re free ", " youre free ", " you are free ", " you can go now ", " you can go ",
                " you can stop ", " that s all ", " thats all ", " that is all ", " dismissed ", " you re done ", " youre done ",
                " you are done ", " go about your day ", " do whatever you like ", " do whatever you want ", " do what you want ",
                " do what you like ", " you can leave ", " off you go ",
                " stop what you re doing ", " stop what youre doing ", " that ll do ", " thatll do ", " thanks for the help "}) {
            if (n.contains(p)) {
                return true;
            }
        }
        return false;
    }

    /**
     * A plain dismissal that also ends what was asked ("you're free", "stop what you're doing", "that's all"), not one
     * that sends them off to work ("stop following me and get to work", "you can go chop now").
     */
    static boolean isFullRelease(String message) {
        String n = " " + ChatRouting.norm(message) + " ";
        if (n.matches(".*\\b(work|working|job|chop\\w*|farm\\w*|harvest\\w*|fish\\w*|mine|mining|build\\w*|guard\\w*|patrol\\w*|start|crack on|carry on|keep going|get going|following)\\b.*")) {
            return false;
        }
        for (String p : new String[]{" be free ", " you re free ", " youre free ", " you are free ", " dismissed ", " you re done ", " youre done ",
                " you are done ", " that s all ", " thats all ", " that is all ", " stop what you re doing ", " stop what youre doing ",
                " do whatever you like ", " do whatever you want ", " do what you want ", " do what you like "}) {
            if (n.contains(p)) {
                return true;
            }
        }
        return false;
    }

    private static final java.util.regex.Pattern STOP_FOLLOW = java.util.regex.Pattern.compile(
            " (stop|quit|no need to|dont need to|don t need to|dont have to|don t have to|dont|don t|do not|no more|no longer need to|enough) (\\w+ ){0,3}(follow|following|tagging along|coming after) ");

    /** "you can stop following me", "no need to follow me any more". */
    static boolean asksToStopFollowing(String message) {
        return STOP_FOLLOW.matcher(" " + ChatRouting.norm(message) + " ").find();
    }

    /** "you can BOTH stop", "all of you": meant for every villager following them, not just the one answering. */
    static boolean plural(String message) {
        String n = " " + ChatRouting.norm(message) + " ";
        for (String w : new String[]{" both ", " you two ", " the two of you ", " you all ", " all of you ", " yall ", " y all ", " everyone ", " you guys ", " everybody "}) {
            if (n.contains(w)) {
                return true;
            }
        }
        return false;
    }

    /** The reply refuses to stop following ("no, I'm coming with you"). */
    static boolean refusesStop(String reply) {
        String n = " " + ChatRouting.norm(reply == null ? "" : reply) + " ";
        if (n.startsWith(" no ")) {
            return true;
        }
        for (String w : new String[]{" rather not ", " not yet ", " keep following ", " still follow ", " stay with you ", " coming with you ", " i want to come ", " not leaving "}) {
            if (n.contains(w)) {
                return true;
            }
        }
        return false;
    }

    /** "that one is yours", "here's your bed": the player gives it a bed (this message, or with a bed in the last lines). */
    static boolean offersBed(String message, java.util.List<net.minecraft.util.Tuple<String, String>> history) {
        String n = " " + ChatRouting.norm(message) + " ";
        boolean yours = false;
        for (String w : new String[]{" yours ", " for you ", " your bed ", " your new bed ", " your own bed ", " you can have ", " you can sleep "}) {
            if (n.contains(w)) {
                yours = true;
                break;
            }
        }
        if (!yours) {
            return false;
        }
        if (n.contains(" bed ")) {
            return true;
        }
        for (int i = Math.max(0, history.size() - 4); i < history.size(); i++) {
            if (history.get(i).getB() != null && history.get(i).getB().toLowerCase().contains("bed")) {
                return true;
            }
        }
        return false;
    }

    /** The reply happily takes it ("Really? It's mine? Thank you!"), not a no. */
    static boolean acceptsBed(String reply) {
        String n = " " + ChatRouting.norm(reply == null ? "" : reply) + " ";
        for (String no : new String[]{" can t ", " cant ", " won t ", " wont ", " someone else ", " belongs to ", " not mine ", " check ", " rather not ", " no thanks "}) {
            if (n.contains(no)) {
                return false;
            }
        }
        for (String yes : new String[]{" thank ", " thanks ", " mine ", " my own ", " i ll take ", " love it ", " my bed "}) {
            if (n.contains(yes)) {
                return true;
            }
        }
        return false;
    }

    /** "follow me", "come with me": a request to follow the speaker. */
    static boolean asksToFollow(String message) {
        String n = " " + ChatRouting.norm(message) + " ";
        return !n.contains(" stop ") && !n.contains(" dont ") && !n.contains(" don t ") && !n.contains(" not ")
                && (n.contains(" follow me ") || n.contains(" follow us ") || n.contains(" come with me ") || n.contains(" come along ")
                || n.contains(" walk with me ") || n.contains(" tag along ") || n.contains(" this way "));
    }

    /** "Stop", "never mind", "let's not go there": said to one that is leading the way. */
    static boolean callsOffWalk(String message) {
        String n = " " + ChatRouting.norm(message) + " ";
        for (String w : new String[]{" stop ", " never mind ", " nevermind ", " forget it ", " changed my mind ", " let s not ", " lets not ", " don t want to go ", " dont want to go ",
                " let s stay here ", " lets stay here ", " let s go back ", " lets go back "}) {
            if (n.contains(w)) {
                return !n.contains(" don t stop ") && !n.contains(" dont stop ") && !n.contains(" never stop ");
            }
        }
        return false;
    }

    /** "I'll follow you", "take me there", "lead the way": the speaker wants to be led. */
    static boolean asksToBeLed(String message) {
        String n = " " + ChatRouting.norm(message) + " ";
        if (n.contains(" don t ") || n.contains(" dont ") || n.contains(" not ") || n.contains(" stop ")) {
            return false;
        }
        for (String w : new String[]{" lead the way ", " lead on ", " lead me ", " take me to ", " take me there ", " take me somewhere ", " i ll follow you ", " ill follow you ",
                " i will follow you ", " after you ", " show me the way ", " bring me to ", " guide me "}) {
            if (n.contains(w)) {
                return true;
            }
        }
        return false;
    }

    /** The reply says it goes ahead ("I'll lead the way", "follow me", "I'll show you the square") and is not a no. */
    static boolean saysItLeads(String reply) {
        String n = " " + ChatRouting.norm(reply == null ? "" : reply) + " ";
        if (n.startsWith(" no ")) {
            return false;
        }
        for (String no : new String[]{" can t ", " cant ", " cannot ", " won t ", " wont ", " rather not ", " maybe later ", " not now ", " not today ", " tomorrow ", " some other time "}) {
            if (n.contains(no)) {
                return false;
            }
        }
        for (String yes : new String[]{" i ll lead ", " ill lead ", " i will lead ", " let me lead ", " follow me ", " i ll show you ", " ill show you ", " let me show you ", " i ll take you ",
                " ill take you ", " let me take you ", " come with me ", " this way "}) {
            if (n.contains(yes)) {
                return true;
            }
        }
        return false;
    }

    /** The reply says yes to following ("I'll follow you", "lead the way") and is not a no. */
    static boolean agreesToFollow(String reply) {
        String n = " " + ChatRouting.norm(reply == null ? "" : reply) + " ";
        if (n.startsWith(" no ")) {
            return false;
        }
        for (String no : new String[]{" cant ", " can t ", " cannot ", " wont ", " won t ", " rather not ", " sorry ", " maybe later ", " not coming ", " not going ",
                " not following ", " not follow ", " not now ", " not today ", " not yet ", " no way ", " no thanks ", " dont want ", " don t want "}) { // "close but not too close" is still a yes
            if (n.contains(no)) {
                return false;
            }
        }
        for (String yes : new String[]{" follow you ", " ll follow ", " will follow ", " lead the way ", " lead on ", " right behind you ", " behind you ",
                " after you ", " coming ", " i m coming ", " with you ", " let s go ", " lets go ", " show me "}) {
            if (n.contains(yes)) {
                return true;
            }
        }
        return false;
    }

    static boolean busy(VillagerEntityMCA v) {
        String d = doing(v).replace(", sitting on a seat", "").replace("sitting on a seat", "");
        return !d.isEmpty() && !d.equals("going about your day");
    }

    /** An entity near the villager from a description: a player or villager name, a mob type ("zombie"), "nearest hostile", or "attacker of NAME". */
    static Optional<Entity> target(ToolContext ctx, String spec) {
        VillagerEntityMCA v = ctx.villager();
        ServerLevel level = (ServerLevel) v.level();
        String s = ChatRouting.norm(spec);
        List<Entity> near = level.getEntities(v, new AABB(v.blockPosition()).inflate(24), e -> e instanceof LivingEntity le && le.isAlive());
        near.sort(Comparator.comparingDouble(e -> e.distanceTo(v)));
        if (s.isEmpty() || s.contains("nearest hostile") || s.equals("hostile") || s.contains("monster")) {
            return near.stream().filter(e -> e instanceof Enemy && v.hasLineOfSight(e)).findFirst();
        }
        if (s.startsWith("attacker of ") || s.startsWith("whoever is attacking ") || s.contains("attacking ")) {
            String who = s.substring(s.lastIndexOf(' ') + 1);
            Optional<ServerPlayer> p = player(ctx, who.equals("me") ? "" : who);
            if (p.isPresent()) {
                LivingEntity last = p.get().getLastHurtByMob();
                if (last != null && last.isAlive() && last.distanceTo(v) < 32) {
                    return Optional.of(last);
                }
                return near.stream().filter(e -> e instanceof Mob m && m.getTarget() == p.get()).findFirst();
            }
        }
        ServerPlayer sp0 = ctx.speaker();
        if (sp0 != null && sp0.level() == level) { // what the speaker sees counts too: "that creeper" may be nearer them than the villager
            for (Entity e : level.getEntities(sp0, new AABB(sp0.blockPosition()).inflate(32), e -> e instanceof LivingEntity le && le.isAlive() && e != v)) {
                if (!near.contains(e)) {
                    near.add(e);
                }
            }
        }
        List<Entity> hits = new ArrayList<>();
        for (Entity e : near) {
            String name = ChatRouting.norm(e instanceof ServerPlayer sp ? sp.getScoreboardName() : e.getName().getString());
            String type = BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).getPath().replace('_', ' ');
            String single = s.endsWith("s") ? s.substring(0, s.length() - 1) : s;
            if (name.equals(s) || name.startsWith(s + " ") || type.equals(s) || type.equals(single) || s.endsWith(" " + type) || s.endsWith(" " + single) && single.equals(type)) {
                hits.add(e);
            }
        }
        if (hits.isEmpty()) {
            return Optional.empty();
        }
        if (sp0 != null && sp0.level() == level && hits.size() > 1) {
            // the one the speaker is looking at, else the one nearest the speaker: the whole group goes for the same one
            net.minecraft.world.phys.Vec3 eye = sp0.getEyePosition(), look = sp0.getLookAngle();
            Entity best = null;
            double bestCos = Math.cos(Math.toRadians(12));
            for (Entity e : hits) {
                net.minecraft.world.phys.Vec3 to = e.getBoundingBox().getCenter().subtract(eye);
                double dist = to.length();
                if (dist < 64 && dist > 0.1 && to.normalize().dot(look) > bestCos) {
                    bestCos = to.normalize().dot(look);
                    best = e;
                }
            }
            if (best != null) {
                return Optional.of(best);
            }
            return hits.stream().min(Comparator.comparingDouble(e -> e.distanceTo(sp0)));
        }
        return Optional.of(hits.get(0));
    }

    public static JsonObject ruleSchema() {
        JsonObject o = schema(
                "when", "string", "Trigger, exactly one of: " + String.join(", ", new java.util.TreeSet<>(Rules.TRIGGERS)),
                "do", "string", "Action, exactly one of: " + String.join(", ", new java.util.TreeSet<>(Rules.ACTIONS)),
                "player", "string", "Which player the trigger is about and who you act for (default: the player talking to you)",
                "filter", "string", "What counts for attack/hostile triggers: hostile (default), any, players, villagers, villagers of VILLAGE, or a name or mob type",
                "value", "number", "Distance in blocks (hostile_near_*, player_far), health percent (my_health_low) or seconds (every/after_seconds)",
                "text", "string", "What to say (do=say) or a note to yourself (do=think)",
                "only_if_armed", "boolean", "Only act if you have a weapon",
                "min_hearts", "integer", "Only act while you have at least this many hearts with the player",
                "once", "boolean", "Remove the order after it fires once",
                "minutes", "integer", "How long the order lasts (default 60)");
        JsonArray req = new JsonArray();
        req.add("when");
        req.add("do");
        o.add("required", req);
        return o;
    }

    // ---- built-in tools ----

    static {
        register(tool("look_around",
                "See who and what is around you right now: players, villagers, hostile mobs (and who they are targeting), animals, items on the ground, time and weather.",
                schema("radius", "integer", "How far to look in blocks (default 16, max 32)"),
                (ctx, args) -> {
                    VillagerEntityMCA v = ctx.villager();
                    int r = 16;
                    try {
                        r = Math.max(4, Math.min(32, args.get("radius").getAsInt()));
                    } catch (Throwable ignored) {
                        // default
                    }
                    final int radius = r;
                    ServerLevel level = (ServerLevel) v.level();
                    List<Entity> near = level.getEntities(v, new AABB(v.blockPosition()).inflate(radius),
                            e -> e.isAlive() && e.distanceTo(v) <= radius);
                    near.sort(Comparator.comparingDouble(e -> e.distanceTo(v)));
                    List<String> players = new ArrayList<>(), villagers = new ArrayList<>(), hostiles = new ArrayList<>(), items = new ArrayList<>();
                    Map<String, Integer> animals = new LinkedHashMap<>();
                    for (Entity e : near) {
                        String where = (int) e.distanceTo(v) + "m " + dir(v, e);
                        if (e instanceof ServerPlayer p) {
                            players.add(p.getScoreboardName() + " (" + where + ", health " + (int) p.getHealth() + "/" + (int) p.getMaxHealth()
                                    + ", holding " + stack(p.getMainHandItem()) + ")");
                        } else if (e instanceof VillagerEntityMCA o) {
                            String ill = Relations.looksSick(o, ctx.villager());
                            villagers.add(o.getName().getString() + " (" + where + ", " + job(o) + (ill.isEmpty() ? "" : ", " + ill) + ")");
                        } else if (e instanceof Enemy && e instanceof Mob m) {
                            LivingEntity t = m.getTarget();
                            hostiles.add(e.getName().getString() + " (" + where + (t == null ? "" : ", targeting " + t.getName().getString()) + ")");
                        } else if (e instanceof Animal) {
                            animals.merge(e.getName().getString(), 1, Integer::sum);
                        } else if (e instanceof ItemEntity it && items.size() < 8) {
                            items.add(stack(it.getItem()) + " (" + where + ")");
                        }
                    }
                    // notable blocks: crops (ripe or not) and trees, within 12 blocks
                    Map<String, int[]> crops = new LinkedHashMap<>();
                    Map<String, Integer> logs = new LinkedHashMap<>();
                    int br = Math.min(radius, 12);
                    net.minecraft.core.BlockPos c0 = v.blockPosition();
                    for (net.minecraft.core.BlockPos bp : net.minecraft.core.BlockPos.betweenClosed(c0.offset(-br, -4, -br), c0.offset(br, 6, br))) {
                        net.minecraft.world.level.block.state.BlockState st = level.getBlockState(bp);
                        if (st.getBlock() instanceof net.minecraft.world.level.block.CropBlock crop) {
                            int[] n = crops.computeIfAbsent(st.getBlock().getName().getString(), k -> new int[2]);
                            n[0]++;
                            if (crop.isMaxAge(st)) {
                                n[1]++;
                            }
                        } else if (st.is(net.minecraft.tags.BlockTags.LOGS)) {
                            logs.merge(st.getBlock().getName().getString(), 1, Integer::sum);
                        }
                    }
                    long time = level.getDayTime() % 24000;
                    String tod = time < 1000 ? "dawn" : time < 6000 ? "morning" : time < 11000 ? "afternoon"
                            : time < 13000 ? "evening" : time < 23000 ? "night" : "dawn";
                    StringBuilder sb = new StringBuilder();
                    sb.append("Time: ").append(tod).append(level.isThundering() ? ", thunderstorm" : level.isRaining() ? ", raining" : ", clear").append(". ");
                    sb.append("Players: ").append(players.isEmpty() ? "none" : String.join("; ", players.subList(0, Math.min(8, players.size())))).append(". ");
                    sb.append("Villagers: ").append(villagers.isEmpty() ? "none" : String.join("; ", villagers.subList(0, Math.min(10, villagers.size())))
                            + (villagers.size() > 10 ? " and " + (villagers.size() - 10) + " more" : "")).append(". ");
                    sb.append("Hostile mobs: ").append(hostiles.isEmpty() ? "none" : String.join("; ", hostiles.subList(0, Math.min(10, hostiles.size())))).append(". ");
                    if (!animals.isEmpty()) {
                        List<String> a = new ArrayList<>();
                        animals.forEach((k, n) -> a.add(n + " " + k));
                        sb.append("Animals: ").append(String.join(", ", a)).append(". ");
                    }
                    if (!items.isEmpty()) {
                        sb.append("Items on the ground: ").append(String.join("; ", items)).append(". ");
                    }
                    if (!crops.isEmpty()) {
                        List<String> cl = new ArrayList<>();
                        crops.forEach((k, n) -> cl.add(k + " (" + n[0] + ", " + n[1] + " ripe)"));
                        sb.append("Crops: ").append(String.join(", ", cl)).append(". ");
                    }
                    if (!logs.isEmpty()) {
                        List<String> ll = new ArrayList<>();
                        logs.forEach((k, n) -> ll.add(k + " x" + n));
                        sb.append("Tree logs: ").append(String.join(", ", ll)).append(". ");
                    }
                    String stations = Jobs.workstations(ctx.villager(), radius);
                    if (!stations.isEmpty()) {
                        sb.append("Workstations: ").append(stations).append(". ");
                    }
                    String places = Places.describe(ctx.villager(), 6);
                    if (!places.isEmpty()) {
                        sb.append("Village buildings: ").append(places).append(".");
                    }
                    return sb.toString().trim();
                }));

        register(tool("give_quest",
                "Give the player a task when they ask if you need or want anything (or offer help): your own idea, in your own words. The game checks it gets done. "
                        + "fetch = bring you something (what, count; 'food' = anything to eat); protect = stay close and keep you safe (minutes 2-20); "
                        + "hunt = kill monsters (what: a monster kind or 'monsters', count); clear = clear out a dangerous place you know of (place).",
                schema("kind", "string", "fetch, protect, hunt or clear", "what", "string", "fetch: the item; hunt: the monster",
                        "count", "integer", "How many", "minutes", "integer", "protect: how long", "place", "string", "clear: which place you know of",
                        "task", "string", "The task in your own words, short (\"Bring me 6 bread for the harvest supper\")"),
                (ctx, args) -> {
                    String no = Policy.check(Policy.Order.SMALL, ctx.villager(), ctx.speaker());
                    if (no != null) {
                        return "refused: " + no;
                    }
                    int count = 0, minutes = 0;
                    try { count = args.get("count").getAsInt(); } catch (Throwable ignored) { }
                    try { minutes = args.get("minutes").getAsInt(); } catch (Throwable ignored) { }
                    return Quests.give(ctx.villager(), ctx.speaker(), str(args, "kind"), str(args, "what"), count, minutes, str(args, "place"), str(args, "task"));
                }));

        register(tool("play_song",
                "Play a tune on your instrument when asked to (or when you feel like it and it fits): a song from the tunes you know. "
                        + "If you are not sure which, pick one that suits the mood.",
                schema("song", "string", "Which tune (its name, e.g. drunken sailor, skyrim, the bard's song)"),
                (ctx, args) -> Music.play(ctx.villager(), str(args, "song"))));

        register(tool("stop_song",
                "Stop playing your instrument.",
                schema(),
                (ctx, args) -> Music.stop(ctx.villager())));

        register(tool("open_quests",
                "Tell the player about the jobs and favours you have for them, so they can take one on, when they ask for work or a task, "
                        + "or ask what they can do for you.",
                schema(),
                (ctx, args) -> AddonInfo.openQuests(ctx.speaker(), ctx.villager())));

        register(tool("end_quest",
                "Call off the task you gave this player: they give up, or you no longer need it.",
                schema(),
                (ctx, args) -> Quests.end(ctx.villager(), ctx.speaker())));

        register(tool("find_person",
                "Where is someone? Looks them up among the people of your village (and your family), even ones far away, and tells you what you would "
                        + "really know: family, your spouse and people of your own trade you know about; anyone in sight you see; the rest only sometimes, roughly. "
                        + "Only say what it tells you.",
                schema("name", "string", "Who (a villager or player name)"),
                (ctx, args) -> People.find(ctx.villager(), ctx.speaker(), str(args, "name"))));

        register(tool("check_self",
                "Check yourself: health, what you are holding and wearing, your inventory, mood, personality, job and what you are currently doing.",
                schema(),
                (ctx, args) -> {
                    VillagerEntityMCA v = ctx.villager();
                    StringBuilder sb = new StringBuilder();
                    sb.append("Health ").append((int) v.getHealth()).append("/").append((int) v.getMaxHealth()).append(". ");
                    String sick = Relations.sickness(v);
                    if (!sick.isEmpty()) {
                        sb.append(sick).append(" ");
                    }
                    sb.append("Holding ").append(stack(v.getMainHandItem())).append(". ");
                    List<String> armour = new ArrayList<>();
                    for (EquipmentSlot s : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
                        ItemStack a = v.getItemBySlot(s);
                        if (!a.isEmpty()) {
                            armour.add(a.getHoverName().getString());
                        }
                    }
                    sb.append("Wearing ").append(armour.isEmpty() ? "no armour" : String.join(", ", armour)).append(". ");
                    SimpleContainer inv = v.getInventory();
                    Map<String, Integer> counts = new LinkedHashMap<>();
                    for (int i = 0; i < inv.getContainerSize(); i++) {
                        ItemStack s = inv.getItem(i);
                        if (!s.isEmpty()) {
                            counts.merge(s.getHoverName().getString(), s.getCount(), Integer::sum);
                        }
                    }
                    List<String> inl = new ArrayList<>();
                    counts.forEach((k, n) -> inl.add(n + " " + k));
                    sb.append("Inventory: ").append(inl.isEmpty() ? "empty" : String.join(", ", inl)).append(". ");
                    String given = Gifts.describe(v);
                    if (!given.isEmpty()) {
                        sb.append(given).append(" The more you value one, the closer you must be to someone to give it away. ");
                    }
                    int mood = Relations.mood(v);
                    sb.append("Mood ").append(mood).append(" (").append(Relations.moodWords(mood)).append("). ");
                    sb.append("Personality ").append(Relations.personality(v)).append(". ");
                    sb.append("Job: ").append(job(v)).append(". ");
                    if (v.isGuard()) {
                        sb.append(guardKit(v)).append(" Patrol: ").append(Patrols.describe(v)).append(". ");
                    }
                    String gifts = Gifts.describe(v);
                    if (!gifts.isEmpty()) {
                        sb.append(gifts).append(" ");
                    }
                    sb.append("Currently: ").append(doing(v)).append(".");
                    return sb.toString();
                }));

        register(tool("check_relationship",
                "How you feel about a player: your exact hearts with them, family ties, and their rank in your village.",
                schema("player", "string", "Player name (default: the player talking to you)"),
                (ctx, args) -> {
                    Optional<ServerPlayer> op = player(ctx, str(args, "player"));
                    if (op.isEmpty()) {
                        return "refused: no player by that name is nearby";
                    }
                    ServerPlayer p = op.get();
                    VillagerEntityMCA v = ctx.villager();
                    int h = Relations.hearts(v, p);
                    StringBuilder sb = new StringBuilder(p.getScoreboardName() + ": " + h + " hearts (you " + Relations.heartsWords(h) + ")");
                    String fam = Relations.family(v, p);
                    if (fam != null) {
                        sb.append("; they are ").append(fam);
                    }
                    Rank rank = Relations.rank(v, p);
                    sb.append(rank == null ? "; you have no home village" : "; rank in your village: " + rank.name().toLowerCase());
                    Relations.home(v).ifPresent(vil -> sb.append(" (").append(vil.getName()).append(")"));
                    return sb.toString();
                }));

        register(tool("follow",
                "Start following a player around. Only if you are willing. Give a purpose when the following has an end (\"to get my new bed\", "
                        + "\"to find Mother\", \"to the market\"): once that is done you stop by yourself. No purpose = until told otherwise.",
                schema("player", "string", "Who to follow (default: the player talking to you)",
                        "purpose", "string", "Why, if it has an end, e.g. 'to get my new bed' (empty if they just want company)"),
                (ctx, args) -> {
                    String no = Policy.check(Policy.Order.FOLLOW, ctx.villager(), ctx.speaker());
                    if (no != null) {
                        return "refused: " + no;
                    }
                    Optional<ServerPlayer> op = player(ctx, str(args, "player"));
                    if (op.isEmpty()) {
                        return "refused: no player by that name is nearby";
                    }
                    if (op.get() == ctx.speaker() && Lead.justStarted(ctx.villager())) {
                        return "you are leading the way and they come with you; once you are there you walk with them again";
                    }
                    Lead.stop(ctx.villager());
                    ctx.villager().getVillagerBrain().setMoveState(MoveState.FOLLOW, op.get());
                    Service.started(ctx.villager(), op.get());
                    Follows.started(ctx.villager(), op.get(), str(args, "purpose"));
                    return "now following " + op.get().getScoreboardName()
                            + (ctx.villager().isGuard() && !Service.leader(ctx.villager(), op.get())
                            ? " (as a favour for a while; you are the village's guard, so after that your time may cost something)" : "");
                }));

        register(tool("lead_to",
                "Lead the player talking to you somewhere: you walk ahead and they come along (\"take me to the inn\", \"lead the way\", \"I'll follow you\", or your own idea, "
                        + "like showing them something). Only if you are willing. Saying that you lead the way does nothing without this.",
                schema("place", "string", "A building of your village (inn, square, library, blacksmith...), 'home' for your own home, or 'somewhere nice' for a pleasant spot nearby. Where they asked to go; if you can't take them there, say so instead of going elsewhere"),
                (ctx, args) -> Lead.start(ctx.villager(), ctx.speaker(), str(args, "place"))));

        register(tool("stay_here",
                "Stay where you are and wait (also stops following).",
                schema(),
                (ctx, args) -> {
                    String no = Policy.check(Policy.Order.SMALL, ctx.villager(), ctx.speaker());
                    if (no != null) {
                        return "refused: " + no;
                    }
                    ctx.villager().getVillagerBrain().setMoveState(MoveState.STAY, ctx.speaker());
                    return "staying here";
                }));

        register(tool("move_freely",
                "Stop following or waiting and go back to your normal day. With keep_orders true it only ends the following or waiting and you carry on with everything else you were asked (building, paid work, chores, guarding, standing orders): use that for a plain \"stop following\", \"get going\" or \"go back to work\". Without it, it also drops what this player asked of you; only for \"forget all that\", \"you're free\", \"stop everything\". Things other people asked of you stay unless this player leads your village.",
                schema("keep_orders", "boolean", "Only stop following or waiting and keep doing every job and order you have (default false)"),
                (ctx, args) -> {
                    VillagerEntityMCA v = ctx.villager();
                    ServerPlayer sp = ctx.speaker();
                    if (Policy.outlaw(v, sp)) {
                        return "refused: " + sp.getScoreboardName() + " is an outlaw of your village; you take no orders from them";
                    }
                    Lead.stop(v);
                    List<String> kept = new ArrayList<>();
                    MoveState ms = v.getVillagerBrain().getMoveState();
                    if (ms == MoveState.FOLLOW) {
                        var f = v.getBrain().getMemory(net.conczin.mca.entity.ai.MemoryModuleTypeMCA.PLAYER_FOLLOWING).orElse(null);
                        if (f == null || Policy.manages(v, sp, f.getUUID().toString())) {
                            v.getVillagerBrain().setMoveState(MoveState.MOVE, sp);
                        } else {
                            kept.add("following " + f.getScoreboardName());
                        }
                    } else if (ms == MoveState.STAY) {
                        v.getVillagerBrain().setMoveState(MoveState.MOVE, sp);
                    }
                    Attention.stop(v.getUUID());
                    boolean keep = args != null && args.has("keep_orders") && args.get("keep_orders").getAsBoolean();
                    if (keep) {
                        // "stop following, carry on": only the following or waiting ends; jobs, posts and orders stay
                        return "going about your day (still doing what you were asked: building, paid work, chores, guarding and standing orders)"
                                + (kept.isEmpty() ? "" : "; still busy with: " + String.join(", ", kept) + " (only they or a village leader can call that off)");
                    }
                    Duties.Post post = Duties.post(v);
                    if (post != null) {
                        if (Policy.manages(v, sp, post.owner() == null ? null : post.owner().toString())) {
                            Duties.stopGuarding(v);
                        } else {
                            kept.add("guarding a spot for someone else");
                        }
                    }
                    if (Duties.fetching(v)) {
                        Duties.stopAll(v);
                        if (post != null && !kept.isEmpty() && Duties.post(v) == null) {
                            Duties.guard(v, post.pos(), post.radius(), 30, post.owner()); // keep the other player's post
                        }
                    }
                    kept.addAll(Rest.forgetFor(v, sp));
                    boolean workOff = Contracts.cancel(v); // paid work called off too (what was gathered is still theirs)
                    var job = com.mcaaiexpansion.build.Builds.jobOf(v);
                    if (job.isPresent()) {
                        if (Policy.manages(v, sp, job.get().owner)) {
                            com.mcaaiexpansion.build.Builds.leave(v);
                        } else {
                            kept.add("building the " + job.get().name + " for " + job.get().ownerName);
                        }
                    }
                    if (v.getVillagerBrain().getCurrentJob() != net.conczin.mca.entity.ai.Chore.NONE) {
                        String who = v.getVillagerBrain().getJobAssigner().map(pl -> pl.getUUID().toString()).orElse(null);
                        if (Policy.manages(v, sp, who)) {
                            v.getVillagerBrain().abandonJob();
                        } else {
                            kept.add("a chore for someone else");
                        }
                    }
                    if (kept.isEmpty()) {
                        Combat.stop(v);
                    }
                    int dropped = Rules.removeFrom(v, sp);
                    return "going about your day" + (workOff ? "; your paid work is called off: you no longer do it (keep or return the pay as you see fit)" : "") + (dropped > 0 ? "; dropped " + dropped + " standing order" + (dropped == 1 ? "" : "s") : "")
                            + (kept.isEmpty() ? "" : "; still busy with: " + String.join(", ", kept) + " (only they or a village leader can call that off)");
                }));

        register(tool("go_home",
                "Head to your home in the village.",
                schema(),
                (ctx, args) -> {
                    String no = Policy.check(Policy.Order.SMALL, ctx.villager(), ctx.speaker());
                    if (no != null) {
                        return "refused: " + no;
                    }
                    Attention.stop(ctx.villager().getUUID());
                    Lead.stop(ctx.villager());
                    return mcaTrigger(ctx, "try-go-home");
                }));

        register(tool("open_trade_menu",
                "Open your trade menu for the player talking to you, when they want to trade, buy, sell or see your prices.",
                schema(),
                (ctx, args) -> mcaTrigger(ctx, "open-trade-window")));

        register(tool("hand_over",
                "ONLY when the message was clearly meant for another villager nearby (not just mentioning or asking about them): they answer instead and you say nothing.",
                schema("villager", "string", "Name of the villager the message was meant for"),
                (ctx, args) -> {
                    Optional<VillagerEntityMCA> other = ChatRouting.byName(ctx.speaker(), str(args, "villager"));
                    if (other.isEmpty() || other.get() == ctx.villager()) {
                        return "refused: nobody by that name is nearby; answer yourself";
                    }
                    ctx.handOver().set(other.get());
                    return "handed over to " + other.get().getName().getString() + "; say nothing";
                }));

        register(tool("attack",
                "Attack someone or something now, with whatever weapon you have. Target: a player or villager name, a mob type like \"zombie\", \"nearest hostile\", or \"attacker of NAME\". Only if you are willing; it may be refused.",
                schema("target", "string", "Who or what to attack"),
                (ctx, args) -> {
                    Optional<Entity> t = target(ctx, str(args, "target"));
                    if (t.isEmpty()) {
                        return "refused: you cannot see that target nearby";
                    }
                    String no = Policy.attack(ctx.villager(), ctx.speaker(), t.get(), false);
                    if (no != null) {
                        return "refused: " + no;
                    }
                    Combat.issueKit(ctx.villager()); // a guard or archer with nothing to fight with gets one from the village armoury
                    Combat.drawWeapon(ctx.villager()); // an archer's is its bow
                    Combat.attack(ctx.villager(), t.get());
                    return "attacking " + Rules.describe(t.get(), ctx.villager()) + ", holding " + stack(ctx.villager().getMainHandItem());
                }));

        register(tool("stop_fighting",
                "Stop fighting or fleeing right now.",
                schema(),
                (ctx, args) -> Combat.stop(ctx.villager()) ? "stopped fighting" : "you were not fighting"));

        register(tool("draw_weapon",
                "Take your best weapon out (or put it away).",
                schema("draw", "boolean", "true to draw your weapon, false to put it away"),
                (ctx, args) -> {
                    boolean draw = args == null || !args.has("draw") || args.get("draw").getAsBoolean();
                    if (draw) {
                        ItemStack held = Combat.drawWeapon(ctx.villager());
                        return Combat.armed(ctx.villager()) ? "holding " + stack(held) : "refused: you have no weapon";
                    }
                    return Combat.putAwayWeapon(ctx.villager()) ? "weapon put away" : "nothing to put away";
                }));

        register(tool("add_rule",
                "Set a standing order that runs on its own, instantly, without you thinking. Use it whenever you agree to keep doing something or react later "
                        + "(\"defend me\", \"guard here\", \"warn me about zombies\", \"run if it gets bad\"). "
                        + "when: player_attacked (something hurts the player), mob_targets_player, i_am_attacked, hostile_near_me, hostile_near_player, "
                        + "player_far, my_health_low, night_falls, day_breaks, every_seconds, after_seconds. "
                        + "do: attack (the thing that triggered it), flee, follow, stay, move_freely, go_home, draw_weapon, put_away_weapon, say (text), think (you get woken up to decide). "
                        + "Replace or remove orders when the player changes their mind, e.g. \"do not fight\" means removing attack orders.",
                ruleSchema(),
                (ctx, args) -> {
                    String when = str(args, "when").toLowerCase();
                    String what = str(args, "do").toLowerCase();
                    if (!Rules.TRIGGERS.contains(when)) {
                        return "refused: unknown trigger " + when;
                    }
                    if (!Rules.ACTIONS.contains(what)) {
                        return "refused: unknown action " + what;
                    }
                    Optional<ServerPlayer> p = player(ctx, str(args, "player"));
                    if (p.isEmpty()) {
                        return "refused: no player by that name is nearby";
                    }
                    if (what.equals("follow")) {
                        String no = Policy.check(Policy.Order.FOLLOW, ctx.villager(), ctx.speaker());
                        if (no != null) {
                            return "refused: " + no;
                        }
                    }
                    Rules.Rule r = new Rules.Rule();
                    r.when = when;
                    r.action = what;
                    r.player = p.get().getUUID().toString();
                    r.playerName = p.get().getScoreboardName();
                    r.owner = ctx.speaker().getUUID().toString();
                    r.ownerName = ctx.speaker().getScoreboardName();
                    if (args.has("filter")) {
                        r.filter = str(args, "filter");
                    }
                    try {
                        r.value = args.get("value").getAsDouble();
                    } catch (Throwable ignored) {
                        // none
                    }
                    r.text = str(args, "text");
                    r.onlyIfArmed = args.has("only_if_armed") && args.get("only_if_armed").getAsBoolean();
                    r.once = args.has("once") && args.get("once").getAsBoolean();
                    try {
                        r.minHearts = args.get("min_hearts").getAsInt();
                    } catch (Throwable ignored) {
                        // none
                    }
                    int minutes = com.mcaaiexpansion.Config.get(com.mcaaiexpansion.Config.RULES_DEFAULT_MINUTES::get, 60);
                    try {
                        minutes = Math.max(1, args.get("minutes").getAsInt());
                    } catch (Throwable ignored) {
                        // default
                    }
                    r.expires = System.currentTimeMillis() + minutes * 60_000L;
                    return Rules.add(ctx.villager(), r);
                }));

        register(tool("remove_rule",
                "Remove one of your standing orders by id (like r3), or \"all\".",
                schema("id", "string", "Rule id, or all"),
                (ctx, args) -> Rules.remove(ctx.villager(), ctx.speaker(), str(args, "id"))));

        register(tool("list_rules",
                "See your current standing orders.",
                schema(),
                (ctx, args) -> Rules.list(ctx.villager())));

        register(tool("do_chore",
                "Offer to do a chore for the player as a favour, without pay: chop (needs an axe), harvest (a hoe), fish (a fishing rod), hunt (a sword), "
                        + "mine (a pickaxe), for a limited time in an area where they point. They agree with one click; what you gather is theirs. Only for people "
                        + "you are close to, now and then; otherwise they can pay you (offer_work). Only offer it if you really want to.",
                schema("chore", "string", "chop, harvest, fish, hunt or mine", "minutes", "integer", "How long in minutes (default 20)",
                        "radius", "integer", "Size of the area in blocks (default 12)",
                        "area", "string", "A work area the player saved, by name (instead of where they point)"),
                (ctx, args) -> {
                    int m = 20, r = 0;
                    try { m = args.get("minutes").getAsInt(); } catch (Throwable ignored) { }
                    try { r = args.get("radius").getAsInt(); } catch (Throwable ignored) { }
                    return Offers.offerFavour(ctx.villager(), ctx.speaker(), str(args, "chore"), m, r, str(args, "area"));
                }));

        register(tool("stop_chore",
                "Stop the chore you are doing.",
                schema(),
                (ctx, args) -> {
                    boolean paused = Rest.forgetChore(ctx.villager());
                    Contracts.cancel(ctx.villager());
                    if (ctx.villager().getVillagerBrain().getCurrentJob() == net.conczin.mca.entity.ai.Chore.NONE) {
                        return paused ? "stopped your chore (it was paused for the night)" : "you were not doing a chore";
                    }
                    ctx.villager().getVillagerBrain().abandonJob();
                    return "stopped your chore";
                }));

        register(tool("march",
                "Marching orders: draw your best weapon and walk to a place, however far (up to 600 blocks), then hold it (fight monsters that come close) "
                        + "or, with stance attack, also go for a target on sight there: monsters, a player by name, or the villagers of a village (\"villagers of Oakvale\"). "
                        + "Only if you are willing; following, staying or being sent off ends it.",
                schema("to", "string", "Where: here, there (where the speaker is looking), a player, a village name, a place you know of, a villager, or x y z / x z",
                        "stance", "string", "hold (default) or attack",
                        "target", "string", "For attack: hostile (default), a player name, or villagers of VILLAGE",
                        "radius", "integer", "How far around the spot to defend (default 10, max 24)"),
                (ctx, args) -> {
                    int radius = 0;
                    try { radius = args.get("radius").getAsInt(); } catch (Throwable ignored) { }
                    return March.order(ctx.villager(), ctx.speaker(), str(args, "to"), str(args, "stance"), str(args, "target"), radius);
                }));

        register(tool("guard_here",
                "Guard a spot: stay near it and fight any monster that comes close, then return to your post. Default: where you stand now. For a building of the village (the tavern, the town hall, the armory, the graveyard...) give place.",
                schema("at", "string", "here (default) or a player name to guard where they are standing",
                        "place", "string", "A village building to guard, e.g. tavern, inn, town hall, library, armory, graveyard (look_around lists them)",
                        "radius", "integer", "How far around the spot to defend (default 10, max 24)",
                        "minutes", "integer", "How long (default 30)"),
                (ctx, args) -> {
                    String no = Policy.check(Policy.Order.WORK, ctx.villager(), ctx.speaker());
                    if (no != null) {
                        return "refused: " + no;
                    }
                    if (ctx.villager().isBaby()) {
                        return "refused: you are a child";
                    }
                    String at = str(args, "at");
                    net.minecraft.core.BlockPos pos = ctx.villager().blockPosition();
                    if (!at.isEmpty() && !at.equalsIgnoreCase("here")) {
                        Optional<ServerPlayer> p = player(ctx, at.equalsIgnoreCase("me") ? "" : at);
                        if (p.isEmpty()) {
                            return "refused: no player by that name is nearby";
                        }
                        pos = p.get().blockPosition();
                    }
                    int radius = 10, minutes = 30;
                    String placeName = str(args, "place");
                    String placeNote = "";
                    if (!placeName.isEmpty()) {
                        Optional<Places.Place> pl = Places.find(ctx.villager(), placeName);
                        if (pl.isEmpty()) {
                            String known = Places.describe(ctx.villager(), 8);
                            return "refused: your village has no " + placeName + (known.isEmpty() ? " (it has no special buildings yet)" : "; its buildings: " + known);
                        }
                        pos = pl.get().center();
                        radius = pl.get().radius();
                        placeNote = " (the " + pl.get().label() + ")";
                    }
                    try { radius = Math.max(3, Math.min(24, args.get("radius").getAsInt())); } catch (Throwable ignored) { }
                    try { minutes = Math.max(1, Math.min(600, args.get("minutes").getAsInt())); } catch (Throwable ignored) { }
                    ctx.villager().getVillagerBrain().abandonJob();
                    ctx.villager().getVillagerBrain().setMoveState(MoveState.MOVE, ctx.speaker());
                    Duties.guard(ctx.villager(), pos, radius, minutes, ctx.speaker().getUUID());
                    Service.started(ctx.villager(), ctx.speaker());
                    Combat.issueKit(ctx.villager());
                    Combat.drawWeapon(ctx.villager()); // an archer's is its bow
                    return (Rest.night(ctx.villager().level()) && !ctx.villager().isGuard() ? "(it is night: you will sleep and take up the post in the morning) " : "")
                            + "guarding " + pos.toShortString() + placeNote + " within " + radius + " blocks for " + minutes + " minutes, holding "
                            + stack(ctx.villager().getMainHandItem());
                }));

        register(tool("stop_guarding",
                "Stop guarding your post.",
                schema(),
                (ctx, args) -> Duties.stopGuarding(ctx.villager()) | Rest.forgetPost(ctx.villager()) ? "stopped guarding" : "you were not guarding anything"));

        register(tool("give_item",
                "Give a player something you carry (a gift). For a swap, offer_trade is easier for them. in_exchange=true: your side of a barter they already handed over. "
                        + "A golden apple can also go to a villager with the zombie sickness, to cure them (player = their name; you walk over to them if need be).",
                schema("item", "string", "The item name, like \"bread\" or \"iron sword\"",
                        "count", "integer", "How many (default 1)",
                        "player", "string", "Who to give it to (default: the player talking to you)",
                        "in_exchange", "boolean", "true if this is your side of a barter for what the player just handed you"),
                (ctx, args) -> {
                    String no = Policy.check(Policy.Order.SMALL, ctx.villager(), ctx.speaker());
                    if (no != null) {
                        return "refused: " + no;
                    }
                    Optional<ServerPlayer> op = player(ctx, str(args, "player"));
                    if (op.isEmpty()) {
                        String treated = Sickness.treat(ctx.villager(), ctx.speaker(), str(args, "player"), str(args, "item"));
                        return treated != null ? treated : "refused: nobody by that name is nearby";
                    }
                    String want = ChatRouting.norm(str(args, "item"));
                    if (want.isEmpty()) {
                        return "refused: say which item";
                    }
                    int count = 1;
                    try { count = Math.max(1, Math.min(64, args.get("count").getAsInt())); } catch (Throwable ignored) { }
                    VillagerEntityMCA v = ctx.villager();
                    SimpleContainer inv = v.getInventory();
                    // decide on ONE kind of item: its exact name (plurals allowed), never a different item with a similar name
                    ItemStack kind = ItemStack.EMPTY;
                    String wantOne = singular(want);
                    java.util.Set<String> similar = new java.util.LinkedHashSet<>();
                    for (int i = 0; i < inv.getContainerSize(); i++) {
                        ItemStack s = inv.getItem(i);
                        if (s.isEmpty()) {
                            continue;
                        }
                        String n = ChatRouting.norm(s.getHoverName().getString());
                        if (singular(n).equals(wantOne)) {
                            kind = s;
                            break;
                        }
                        if (n.contains(wantOne) || wantOne.contains(singular(n))) {
                            similar.add(s.getHoverName().getString());
                        }
                    }
                    if (kind.isEmpty()) {
                        return "refused: you do not have any " + str(args, "item")
                                + (similar.isEmpty() ? "" : "; similar things you do carry: " + String.join(", ", similar)
                                + ". These are different items: ask the player if one of them is what they want before giving it");
                    }
                    int have = 0;
                    for (int j = 0; j < inv.getContainerSize(); j++) {
                        if (ItemStack.isSameItem(inv.getItem(j), kind)) {
                            have += inv.getItem(j).getCount();
                        }
                    }
                    int heldFor = Deals.held(v, op.get().getUUID(), kind.getItem());
                    boolean returning = heldFor >= Math.min(count, have);
                    // gifts are the villager's own: giving them away needs hearts depending on how much they are valued
                    int gifted = Gifts.gifted(v, kind);
                    int need = Gifts.heartsToGiveBack(v, kind);
                    if (!returning && gifted > 0 && have - Math.min(count, have) < gifted && Relations.hearts(v, ctx.speaker()) < need) {
                        String from = Gifts.giver(v, kind);
                        return "refused: the " + kind.getHoverName().getString() + " was a gift to you" + (from == null ? "" : " from " + from)
                                + " and is yours now; you value it too much to give it to " + ctx.speaker().getScoreboardName()
                                + " (" + Relations.hearts(v, ctx.speaker()) + " hearts, would need " + need + ")";
                    }
                    // everything else is the villager's own too: for nothing only with trust or standing (scaled by worth), else a fair exchange
                    boolean exchange = false;
                    try { exchange = args.has("in_exchange") && args.get("in_exchange").getAsBoolean(); } catch (Throwable ignored) { }
                    double worth = Worth.of(v, kind, Math.min(count, have));
                    Payments.Paid paid = null;
                    String keep = returning ? null : exchange ? "this is a trade, so you hand it over once you have their side" : Policy.share(v, ctx.speaker(), worth);
                    if (keep != null) {
                        if (!exchange) {
                            return "refused: " + keep;
                        }
                        paid = Payments.peek(v, ctx.speaker().getUUID());
                        if (paid == null) {
                            return "refused: nothing has reached you from " + ctx.speaker().getScoreboardName() + " yet, so you have not given anything; "
                                    + "ask them to hand it to you or drop it at your feet first";
                        }
                        double fair = Policy.fairPayment(v, worth);
                        if (paid.worth() < fair) {
                            return "refused: " + paid.what() + " (worth " + Worth.words(paid.worth()) + ") is not enough for " + Math.min(count, have) + " "
                                    + kind.getHoverName().getString() + " (worth " + Worth.words(worth) + "); ask for more or offer less";
                        }
                    }
                    String name = kind.getHoverName().getString();
                    ItemStack like = kind.copy();
                    int given = 0;
                    for (int i = 0; i < inv.getContainerSize() && given < count; i++) {
                        ItemStack s = inv.getItem(i);
                        if (ItemStack.isSameItem(s, like)) {
                            ItemStack out = inv.removeItem(i, count - given);
                            given += out.getCount();
                            handTo(op.get(), out);
                        }
                    }
                    if (returning) {
                        Deals.release(v, op.get().getUUID(), like.getItem(), given); // theirs, back to them
                    }
                    int left = have - given;
                    int over = gifted - left;
                    if (over > 0) {
                        Gifts.used(v, like, over); // a gift left the inventory
                    }
                    if (given == 0) {
                        return "refused: you do not have any " + str(args, "item");
                    }
                    if (paid != null) {
                        Payments.take(v, paid); // the payment is used up by this deal
                    }
                    v.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
                    return "gave " + given + " " + name + " to " + op.get().getScoreboardName() + (paid != null ? " in exchange for " + paid.what() : "");
                }));

        register(tool("pick_up",
                "Pick up an item lying on the ground nearby (for example one a player dropped for you).",
                schema("item", "string", "What to pick up (default: the nearest item)"),
                (ctx, args) -> {
                    VillagerEntityMCA v = ctx.villager();
                    String want = ChatRouting.norm(str(args, "item"));
                    Optional<net.minecraft.world.entity.item.ItemEntity> it = ((ServerLevel) v.level())
                            .getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class, new AABB(v.blockPosition()).inflate(16),
                                    e -> e.isAlive() && (e.getOwner() == null || e.getOwner() == ctx.speaker())
                                            && (want.isEmpty() || ChatRouting.norm(e.getItem().getHoverName().getString()).contains(want)))
                            .stream().min(Comparator.comparingDouble(e -> e.distanceToSqr(v)));
                    if (it.isEmpty()) {
                        return "refused: you see no such item on the ground nearby";
                    }
                    String what = stack(it.get().getItem());
                    if (it.get().distanceTo(v) <= 2.5) {
                        int n = Duties.collect(v, it.get());
                        return n > 0 ? "picked up " + what + " (it is in your inventory now)" : "refused: your inventory is full";
                    }
                    Duties.fetch(v, it.get());
                    return "walking over to pick up " + what + " (" + (int) it.get().distanceTo(v) + "m away); it is NOT in your inventory yet";
                }));

        register(tool("feel",
                "How you feel about the speaker changed because of what they just said or did, judged as yourself (personality, mood, job, closeness, situation): amount -5..+5, usually 1 or 2.",
                schema("amount", "integer", "-5 to +5", "reason", "string", "Why, in a few words"),
                (ctx, args) -> {
                    int amount = 0;
                    try { amount = args.get("amount").getAsInt(); } catch (Throwable ignored) { }
                    return Feelings.change(ctx.villager(), ctx.speaker(), amount, str(args, "reason"));
                }));

        register(tool("mca_action",
                "Start one of the village's own customs with the player, if you are willing: hire (only if you are a wandering adventurer: become their "
                        + "mercenary), stay (ask you to stay), procreate, procreate_engaged, adopt, divorceInitiate, divorcePapers, rock_paper_scissor. "
                        + "Being paid for a job (chopping, farming...) is offer_work, not hire.",
                schema("action", "string", "Which custom"),
                (ctx, args) -> Feelings.mcaAction(ctx.villager(), ctx.speaker(), str(args, "action"))));

        register(tool("village_option",
                "Act on one of the village options listed in your instructions (things other parts of the village offer, like petitions to the crown or "
                        + "paying a fine), for the player you talk to, when they ask for it and you are willing. The village then decides what happens.",
                schema("id", "string", "The option's id from the list", "confirmed", "boolean",
                        "true only after the player answered yes to your question whether they are sure (serious options ask for it)"),
                (ctx, args) -> DialogueBridge.choose(ctx.villager(), ctx.speaker(), str(args, "id"),
                        args != null && args.has("confirmed") && args.get("confirmed").getAsBoolean())));

        register(tool("end_conversation",
                "The chat is over (the player wraps up, or you are done): go back to what you were doing. Ends no job or order.",
                schema(),
                (ctx, args) -> {
                    Attention.stop(ctx.villager().getUUID());
                    return "done: you go back to what you were doing; now say a short goodbye in your own words (a few words)";
                }));

        register(tool("stand_up",
                "Get up from the seat or chair you are sitting on.",
                schema(),
                (ctx, args) -> Seats.standUp(ctx.villager()) ? "you stood up" : "you were not sitting"));

        register(tool("mount",
                "Get on a mount, if you are willing: the nearest free saddled horse, donkey, mule, camel or other saddled animal (you walk over to it), or a seat in "
                        + "the speaker's own boat or camel. Riding, you follow, march and go places on it. You fight from the saddle, bow or sword"
                        + ".",
                schema("which", "string", "A name or kind (\"Brownie\", \"donkey\", \"with me\" for their boat or camel); empty = the nearest",
                        "stay_mounted", "boolean", "Stay in the saddle even in a fight (default false)",
                        "borrow", "boolean", "true only once you have decided to take another player's own animal anyway (they insisted and you trust them enough)"),
                (ctx, args) -> {
                    boolean stay = args != null && args.has("stay_mounted") && args.get("stay_mounted").getAsBoolean();
                    boolean borrow = args != null && args.has("borrow") && args.get("borrow").getAsBoolean();
                    return Mounts.mount(ctx.villager(), ctx.speaker(), str(args, "which"), stay, borrow);
                }));

        register(tool("dismount",
                "Get off the animal, boat or camel you are riding. The animal waits about there.",
                schema(),
                (ctx, args) -> Mounts.dismount(ctx.villager())));

        register(tool("list_designs",
                "Search the buildings you know. Pass the region and/or kind the player mentions as filter (\"plains barn\", \"animal pen\"); no filter = an overview of regions and kinds.",
                schema("filter", "string", "Search words, e.g. plains barn"),
                (ctx, args) -> {
                    String filter = str(args, "filter");
                    List<String[]> ds = com.mcaaiexpansion.build.Design.list(ctx.villager().getServer(), filter);
                    if (ds.isEmpty()) {
                        return "no designs match \"" + filter + "\". " + designOverview(ctx.villager().getServer());
                    }
                    if (filter.isBlank() || ds.size() > 40) {
                        return (filter.isBlank() ? "" : ds.size() + " designs match, too many to list. ") + designOverview(ctx.villager().getServer())
                                + " Call list_designs again with a filter (a region and/or kind, like \"plains barn\" or \"desert house\") to get exact names.";
                    }
                    List<String> names = new ArrayList<>();
                    for (String[] d : ds) {
                        names.add(d[1]);
                    }
                    return ds.size() + " designs: " + String.join("; ", names);
                }));

        register(tool("plan_build",
                "Agree to build a design, shown as a preview centred where the player points, you as builder. Only once they picked one design and a spot; another design replaces your proposal.",
                schema("design", "string", "Exact design name from list_designs",
                        "sink", "integer", "Blocks the bottom layer goes into the ground (default 1)"),
                (ctx, args) -> {
                    String no = Policy.check(Policy.Order.SMALL, ctx.villager(), ctx.speaker()) /* paid now: a job, like offer_work */;
                    if (no != null) {
                        return "refused: " + no;
                    }
                    if (ctx.villager().isBaby()) {
                        return "refused: you are a child";
                    }
                    List<String[]> ds = com.mcaaiexpansion.build.Design.list(ctx.villager().getServer(), "");
                    String want = str(args, "design").toLowerCase();
                    String source = null;
                    for (String[] d : ds) {
                        if (d[1].equalsIgnoreCase(want)) {
                            source = d[0];
                            break;
                        }
                    }
                    if (source == null) {
                        for (String[] d : ds) {
                            if (d[1].toLowerCase().contains(want) || d[0].toLowerCase().contains(want)) {
                                source = d[0];
                                break;
                            }
                        }
                    }
                    if (source == null) {
                        List<String[]> close = com.mcaaiexpansion.build.Design.list(ctx.villager().getServer(), want);
                        if (close.size() == 1) {
                            source = close.get(0)[0];
                        } else {
                            // suggest designs sharing any word
                            List<String> sug = new ArrayList<>();
                            for (String w : want.split("\\s+")) {
                                if (w.length() < 3) {
                                    continue;
                                }
                                for (String[] d : com.mcaaiexpansion.build.Design.list(ctx.villager().getServer(), w)) {
                                    if (!sug.contains(d[1]) && sug.size() < 15) {
                                        sug.add(d[1]);
                                    }
                                }
                            }
                            return "refused: you do not know a design called \"" + want + "\"" + (close.size() > 1 ? "; it could be any of: " + names(close, 15)
                                    : sug.isEmpty() ? "; use list_designs with a filter" : "; similar ones: " + String.join("; ", sug)) + ". Ask the player which, or pick the exact name";
                        }
                    }
                    int sink = 1;
                    try { sink = Math.max(0, Math.min(5, args.get("sink").getAsInt())); } catch (Throwable ignored) { }
                    Duties.stopAll(ctx.villager());
                    ctx.villager().getVillagerBrain().abandonJob();
                    ctx.villager().getVillagerBrain().setMoveState(MoveState.MOVE, ctx.speaker());
                    return com.mcaaiexpansion.build.Builds.plan(ctx.villager(), ctx.speaker(), source, sink);
                }));

        register(tool("build_schematic",
                "Agree to build the Create schematic the player holds (or gave you), shown as a preview: exactly where it is deployed, otherwise centred where they point.",
                schema(),
                (ctx, args) -> {
                    String no = Policy.check(Policy.Order.SMALL, ctx.villager(), ctx.speaker()) /* paid now: a job, like offer_work */;
                    if (no != null) {
                        return "refused: " + no;
                    }
                    if (ctx.villager().isBaby()) {
                        return "refused: you are a child";
                    }
                    String r = com.mcaaiexpansion.build.Builds.planSchematic(ctx.villager(), ctx.speaker());
                    if (!r.startsWith("refused")) {
                        Duties.stopAll(ctx.villager());
                        ctx.villager().getVillagerBrain().abandonJob();
                        ctx.villager().getVillagerBrain().setMoveState(MoveState.MOVE, ctx.speaker());
                    }
                    return r;
                }));

        register(tool("join_build",
                "Help with a building job: by id (like b1), else the one nearest the player, else their newest.",
                schema("id", "string", "Build id (optional)"),
                (ctx, args) -> {
                    String no = Policy.check(Policy.Order.WORK, ctx.villager(), ctx.speaker());
                    if (no != null) {
                        return "refused: " + no;
                    }
                    if (ctx.villager().isBaby()) {
                        return "refused: you are a child";
                    }
                    String id = str(args, "id");
                    com.mcaaiexpansion.build.Builds.Job job = null;
                    if (!id.isEmpty()) {
                        for (com.mcaaiexpansion.build.Builds.Job j : com.mcaaiexpansion.build.Builds.jobs()) {
                            if (j.id.equalsIgnoreCase(id)) {
                                job = j;
                            }
                        }
                    } else {
                        // the build the player is at (nearest within 48 blocks), else their newest started one
                        List<com.mcaaiexpansion.build.Builds.Job> near = com.mcaaiexpansion.build.Builds.near((ServerLevel) ctx.speaker().level(), ctx.speaker().position(), 48);
                        if (!near.isEmpty()) {
                            job = near.get(0);
                        } else {
                            for (com.mcaaiexpansion.build.Builds.Job j : com.mcaaiexpansion.build.Builds.jobs()) {
                                if (ctx.speaker().getUUID().toString().equals(j.owner) && !j.proposed) {
                                    job = j; // newest wins
                                }
                            }
                        }
                    }
                    if (job == null) {
                        return "refused: there is no such building job";
                    }
                    Duties.stopAll(ctx.villager());
                    ctx.villager().getVillagerBrain().abandonJob();
                    ctx.villager().getVillagerBrain().setMoveState(MoveState.MOVE, ctx.speaker());
                    return com.mcaaiexpansion.build.Builds.join(ctx.villager(), job);
                }));

        register(tool("build_status",
                "How your building job is going: progress, builders, what is needed. If you are not building, it lists building jobs nearby.",
                schema(),
                (ctx, args) -> com.mcaaiexpansion.build.Builds.jobOf(ctx.villager())
                        .map(j -> com.mcaaiexpansion.build.Builds.status(j, (ServerLevel) ctx.villager().level()))
                        .orElseGet(() -> {
                    String d = DENIED.get();
                    DENIED.remove();
                    if (d != null) {
                        return d;
                    }
                    String near = com.mcaaiexpansion.build.Builds.nearbyLine(ctx.villager(), 64);
                    return "you are not building anything yourself" + (near.isEmpty() ? " and there is no building job nearby" : ". " + near);
                })));

        register(tool("adjust_build",
                "Move or turn your build. here=true: to where the player points (\"move it here\"). forward/right are from the player's view; negatives go the other way.",
                schema("here", "boolean", "Move it to where the player points",
                        "up", "integer", "Blocks up",
                        "forward", "integer", "Blocks forward",
                        "right", "integer", "Blocks right",
                        "north", "integer", "", "east", "integer", "",
                        "south", "integer", "", "west", "integer", "",
                        "turns", "integer", "Quarter turns clockwise (2 = turn around)"),
                (ctx, args) -> com.mcaaiexpansion.build.Builds.jobOf(ctx.villager()).filter(jb -> Policy.manages(ctx.villager(), ctx.speaker(), jb.owner) || deny(ctx, jb)).map(j -> {
                    java.util.function.ToIntFunction<String> n = k -> {
                        try {
                            return args.has(k) ? args.get(k).getAsInt() : 0;
                        } catch (Throwable t) {
                            return 0;
                        }
                    };
                    boolean here = false;
                    try { here = args.has("here") && args.get("here").getAsBoolean(); } catch (Throwable ignored) { }
                    String moved = here ? com.mcaaiexpansion.build.Builds.moveHere(j, ctx.speaker()) : null;
                    boolean more = java.util.stream.Stream.of("up", "forward", "right", "north", "east", "south", "west", "turns").anyMatch(k -> n.applyAsInt(k) != 0);
                    if (moved != null && !more) {
                        return moved;
                    }
                    if (moved == null && !more) {
                        return "nothing moved: no direction or distance was given. If they mean where they are pointing or standing, use here:true; otherwise ask how far and which way";
                    }
                    return com.mcaaiexpansion.build.Builds.adjust(j, ctx.speaker(), n.applyAsInt("up"), n.applyAsInt("forward"), n.applyAsInt("right"),
                            n.applyAsInt("north"), n.applyAsInt("east"), n.applyAsInt("south"), n.applyAsInt("west"), n.applyAsInt("turns"));
                }).orElseGet(() -> {
                    String d = DENIED.get();
                    DENIED.remove();
                    return d != null ? d : "you are not building anything";
                })));

        register(tool("confirm_build",
                "The player is happy with the spot and says go ahead: start the proposed build. Only works once your price is paid (they click the offer, "
                        + "or already handed you the emeralds); otherwise the offer is shown again.",
                schema(),
                (ctx, args) -> com.mcaaiexpansion.build.Builds.jobOf(ctx.villager()).filter(jb -> Policy.manages(ctx.villager(), ctx.speaker(), jb.owner) || deny(ctx, jb))
                        .map(j -> Offers.confirmBuild(ctx.villager(), ctx.speaker(), j))
                        .orElseGet(() -> {
                    String d = DENIED.get();
                    DENIED.remove();
                    return d != null ? d : "you are not building anything";
                })));

        register(tool("resume_build",
                "Go back to your building job that you left because the materials ran out. You do not need everything: if you or the chest have ANY of what it "
                        + "still needs, go back and place that.",
                schema(),
                (ctx, args) -> com.mcaaiexpansion.build.Builds.jobOf(ctx.villager())
                        .map(j -> com.mcaaiexpansion.build.Builds.resume(j, (ServerLevel) ctx.villager().level()))
                        .orElse("refused: you have no building job")));

        register(tool("show_build_outline",
                "Show the outline of your build again (5 minutes by default).",
                schema("minutes", "integer", "How long (default 5)"),
                (ctx, args) -> com.mcaaiexpansion.build.Builds.jobOf(ctx.villager()).map(j -> {
                    int m = 5;
                    try { m = Math.max(1, Math.min(30, args.get("minutes").getAsInt())); } catch (Throwable ignored) { }
                    com.mcaaiexpansion.build.Builds.preview(j, (ServerLevel) ctx.villager().level(), m);
                    return "the outline of build " + j.id + " is showing for " + m + " minutes";
                }).orElseGet(() -> {
                    String d = DENIED.get();
                    DENIED.remove();
                    return d != null ? d : "you are not building anything";
                })));

        register(tool("show_materials",
                "Send the player the complete list of materials still needed for your build, straight to their chat.",
                schema(),
                (ctx, args) -> com.mcaaiexpansion.build.Builds.jobOf(ctx.villager())
                        .map(j -> com.mcaaiexpansion.build.Builds.sendFullList(j, ctx.villager(), ctx.speaker()))
                        .orElseGet(() -> {
                    String d = DENIED.get();
                    DENIED.remove();
                    return d != null ? d : "you are not building anything";
                })));

        register(tool("write_material_clipboard",
                "Write the full materials list on a clipboard from your inventory and throw it to the player (they must give you a clipboard first).",
                schema(),
                (ctx, args) -> com.mcaaiexpansion.build.Builds.jobOf(ctx.villager())
                        .map(j -> com.mcaaiexpansion.build.Builds.writeClipboard(j, ctx.villager(), ctx.speaker()))
                        .orElseGet(() -> {
                    String d = DENIED.get();
                    DENIED.remove();
                    return d != null ? d : "you are not building anything";
                })));

        register(tool("check_storage",
                "Look inside your village's storage room (the Storage building of the village plan): what is there, or how much of something, e.g. to tell whether there is enough for a build.",
                schema("item", "string", "What to look for, e.g. oak log or stone (empty = everything)"),
                (ctx, args) -> {
                    var store = VillageStorage.forVillager(ctx.villager());
                    if (store.isEmpty()) {
                        return "refused: your village has no storage room (a room marked Storage in the village plan, with chests in it)";
                    }
                    return VillageStorage.describe((ServerLevel) ctx.villager().level(), store.get(), str(args, "item"), 25);
                }));

        register(tool("set_material_chest",
                "Add a chest for building materials: the one the player is looking at, or the nearest one to them. A build can use several chests and the village storage room together; builders fetch from the nearest that has what they need. A build near your village uses its storage room by itself. village_storage=true: the village storage room (all its chests). mode=only to use just this one, mode=remove to stop using it (village_storage=true mode=remove unlinks the storage room for good).",
                schema("village_storage", "boolean", "true for the village storage room", "mode", "string", "add (default: as well as the chests already chosen), only (this one alone, dropping the others) or remove"),
                (ctx, args) -> {
                    var oj = com.mcaaiexpansion.build.Builds.jobOf(ctx.villager());
                    if (oj.isEmpty()) {
                        return "refused: you are not building anything";
                    }
                    ServerLevel level = (ServerLevel) ctx.villager().level();
                    net.minecraft.core.BlockPos pos = null;
                    boolean useStore = args != null && args.has("village_storage") && args.get("village_storage").getAsBoolean();
                    if (useStore) {
                        var store = VillageStorage.forVillager(ctx.villager());
                        if (store.isEmpty()) {
                            return "refused: your village has no storage room";
                        }
                        if (!Policy.manages(ctx.villager(), ctx.speaker(), oj.get().owner)) {
                            return "refused: only " + oj.get().ownerName + " (whose building it is) can choose where the materials come from";
                        }
                        return com.mcaaiexpansion.build.Builds.setChest(oj.get(), store.get().anchor(), level, str(args, "mode"))
                                + " (the village storage room counts as one: builders take what they need from all its chests and make the rest from it)";
                    }
                    var hit = ctx.speaker().pick(16.0, 1.0F, false);
                    if (hit instanceof net.minecraft.world.phys.BlockHitResult bh
                            && com.mcaaiexpansion.build.Builds.container(level, bh.getBlockPos()) != null) {
                        pos = bh.getBlockPos();
                    }
                    if (pos == null) {
                        double best = 200;
                        for (net.minecraft.core.BlockPos bp : net.minecraft.core.BlockPos.betweenClosed(
                                ctx.speaker().blockPosition().offset(-10, -4, -10), ctx.speaker().blockPosition().offset(10, 4, 10))) {
                            if (level.getBlockEntity(bp) instanceof net.minecraft.world.Container) {
                                double d = bp.distSqr(ctx.speaker().blockPosition());
                                if (d < best) {
                                    best = d;
                                    pos = bp.immutable();
                                }
                            }
                        }
                    }
                    if (pos == null) {
                        return "refused: there is no chest near the player";
                    }
                    if (!Policy.manages(ctx.villager(), ctx.speaker(), oj.get().owner)) {
                        return "refused: only " + oj.get().ownerName + " (whose building it is) can choose the materials chest";
                    }
                    if (ctx.speaker().distanceToSqr(net.minecraft.world.phys.Vec3.atCenterOf(pos)) > 36) {
                        return "refused: the player has to be at the chest (within 6 blocks) to hand it over";
                    }
                    return com.mcaaiexpansion.build.Builds.setChest(oj.get(), pos, level, str(args, "mode"));
                }));

        register(tool("leave_build",
                "Stop helping with your building job (it carries on with the other builders).",
                schema(),
                (ctx, args) -> com.mcaaiexpansion.build.Builds.leave(ctx.villager()) ? "you left the building job" : "you were not building"));

        register(tool("cancel_build",
                "Call off your building job entirely, for everyone (what is built stays). Only if the player who asked for it wants that.",
                schema(),
                (ctx, args) -> com.mcaaiexpansion.build.Builds.jobOf(ctx.villager()).filter(jb -> Policy.manages(ctx.villager(), ctx.speaker(), jb.owner) || deny(ctx, jb))
                        .map(j -> com.mcaaiexpansion.build.Builds.cancel(j, ctx.villager().getServer()))
                        .orElseGet(() -> {
                    String d = DENIED.get();
                    DENIED.remove();
                    return d != null ? d : "you are not building anything";
                })));

        register(tool("set_build_clearing",
                "What you may break in the way of your build: nothing, natural (default: ground, stone, plants) or everything (built blocks too, never containers; broken blocks go to the chest).",
                schema("mode", "string", "nothing, natural or everything"),
                (ctx, args) -> com.mcaaiexpansion.build.Builds.jobOf(ctx.villager()).filter(jb -> Policy.manages(ctx.villager(), ctx.speaker(), jb.owner) || deny(ctx, jb))
                        .map(j -> com.mcaaiexpansion.build.Builds.setClearing(j, str(args, "mode"), ctx.speaker()))
                        .orElseGet(() -> {
                    String d = DENIED.get();
                    DENIED.remove();
                    return d != null ? d : "you are not building anything";
                })));

        register(tool("dig_out_space",
                "Dig out the ground and plants where your build's design has empty space (rooms, doorways, round the outside), or leave the ground there. Off unless its owner asks (or the server has it on). Needed when a build sits in a hill, or ground stays in its rooms. Works at any point, also before or during building; never leaves a pit outside.",
                schema("dig", "boolean", "true to dig it out (default), false to leave the ground"),
                (ctx, args) -> com.mcaaiexpansion.build.Builds.jobOf(ctx.villager()).filter(jb -> Policy.manages(ctx.villager(), ctx.speaker(), jb.owner) || deny(ctx, jb))
                        .map(j -> com.mcaaiexpansion.build.Builds.setDigOut(j, args == null || !args.has("dig") || args.get("dig").getAsBoolean(), ctx.speaker()))
                        .orElseGet(() -> {
                    String d = DENIED.get();
                    DENIED.remove();
                    return d != null ? d : "you are not building anything";
                })));

        register(tool("skip_natural_blocks",
                "Leave the natural blocks of your build out (dirt, grass blocks and other ground cover, leaves, flowers, tall grass, saplings, vines, mushrooms, snow), or build them again. Works at any point, also before or during building; what is placed already stays.",
                schema("skip", "boolean", "true to leave them out (default), false to build them again"),
                (ctx, args) -> com.mcaaiexpansion.build.Builds.jobOf(ctx.villager()).filter(jb -> Policy.manages(ctx.villager(), ctx.speaker(), jb.owner) || deny(ctx, jb))
                        .map(j -> com.mcaaiexpansion.build.Builds.setSkipNatural(j, args == null || !args.has("skip") || args.get("skip").getAsBoolean(), ctx.speaker()))
                        .orElseGet(() -> {
                    String d = DENIED.get();
                    DENIED.remove();
                    return d != null ? d : "you are not building anything";
                })));

        register(tool("swap_build_block",
                "Build one block instead of another the design has (the owner's choice, at any point): e.g. from granite to holystone bricks. With family (default) their stairs, slabs, walls and the like are swapped too where both have them. Blocks placed already stay. to=none undoes a swap.",
                schema("from", "string", "the block in the design", "to", "string", "the block to build instead, or none to undo", "family", "boolean", "also their stairs, slabs, walls... (default true)"),
                (ctx, args) -> com.mcaaiexpansion.build.Builds.jobOf(ctx.villager()).filter(jb -> Policy.manages(ctx.villager(), ctx.speaker(), jb.owner) || deny(ctx, jb))
                        .map(j -> com.mcaaiexpansion.build.Builds.setSwap(j, str(args, "from"), str(args, "to"),
                                args == null || !args.has("family") || args.get("family").getAsBoolean(), ctx.speaker()))
                        .orElseGet(() -> {
                    String d = DENIED.get();
                    DENIED.remove();
                    return d != null ? d : "you are not building anything";
                })));

        register(tool("pause_build",
                "Pause or resume your building job.",
                schema("paused", "boolean", "true to pause, false to resume"),
                (ctx, args) -> com.mcaaiexpansion.build.Builds.jobOf(ctx.villager()).filter(jb -> Policy.manages(ctx.villager(), ctx.speaker(), jb.owner) || deny(ctx, jb)).map(j -> {
                    j.paused = args == null || !args.has("paused") || args.get("paused").getAsBoolean();
                    com.mcaaiexpansion.build.Builds.markDirty();
                    if (!j.paused && j.waiting) {
                        return com.mcaaiexpansion.build.Builds.resume(j, (ServerLevel) ctx.villager().level());
                    }
                    return "build " + j.id + (j.paused ? " paused" : " resumed");
                }).orElseGet(() -> {
                    String d = DENIED.get();
                    DENIED.remove();
                    return d != null ? d : "you are not building anything";
                })));

        register(tool("work_through_night",
                "Agree (or stop agreeing) to keep working tonight instead of going home to sleep. Dangerous: most villagers need convincing; if attacked you run home.",
                schema("agree", "boolean", "true to work through the night, false to go back to sleeping at night"),
                (ctx, args) -> {
                    VillagerEntityMCA v = ctx.villager();
                    boolean agree = args == null || !args.has("agree") || args.get("agree").getAsBoolean();
                    if (v.isGuard()) {
                        return "as a guard you work nights anyway";
                    }
                    if (!agree) {
                        Rest.allowNightWork(v, false);
                        return "you will stop working at night again";
                    }
                    Rank rank = Relations.rank(v, ctx.speaker());
                    boolean mayor = rank != null && rank.isAtLeast(Rank.MAYOR);
                    int need = Personalities.nightWorkHearts(v, com.mcaaiexpansion.Config.get(com.mcaaiexpansion.Config.POLICY_NIGHT_WORK_HEARTS::get, 75));
                    if (!mayor && Relations.hearts(v, ctx.speaker()) < need) {
                        return "refused: you do not trust " + ctx.speaker().getScoreboardName() + " enough to risk the night for them";
                    }
                    if (v.isBaby()) {
                        return "refused: you are a child";
                    }
                    Rest.allowNightWork(v, true);
                    Rest.tick(v); // pick paused work back up now
                    return "you will keep working through tonight (until morning, unless attacked, sent off, or you change your mind)";
                }));

        register(tool("patrol_route",
                "Guards and archers only: see your patrol posts (where you patrol). Without a route you patrol random spots all over the village.",
                schema(),
                (ctx, args) -> ctx.villager().isGuard() ? "Your patrol: " + Patrols.describe(ctx.villager())
                        : "you are not a guard and do not patrol (guard_here can hold one spot)"));

        register(tool("add_patrol_post",
                "Guards and archers only: add a post to your patrol route, at the player's position (or another player's). Give it a short name from what the player calls it (\"the north gate\").",
                schema("name", "string", "Short name for the post",
                        "at", "string", "me (default, where the player stands) or another player's name"),
                (ctx, args) -> {
                    if (!ctx.villager().isGuard()) {
                        return "refused: you are not a guard";
                    }
                    String no = Policy.patrol(ctx.villager(), ctx.speaker());
                    if (no != null) {
                        return "refused: " + no;
                    }
                    String at = str(args, "at");
                    Optional<ServerPlayer> p = player(ctx, at.equalsIgnoreCase("me") || at.equalsIgnoreCase("here") ? "" : at);
                    if (p.isEmpty()) {
                        return "refused: no player by that name is nearby";
                    }
                    // a route replaces following and a single guard post
                    if (ctx.villager().getVillagerBrain().getMoveState() == MoveState.FOLLOW) {
                        ctx.villager().getVillagerBrain().setMoveState(MoveState.MOVE, ctx.speaker());
                    }
                    Duties.stopGuarding(ctx.villager());
                    Rest.forgetPost(ctx.villager());
                    return Patrols.add(ctx.villager(), str(args, "name"), p.get().blockPosition());
                }));

        register(tool("edit_patrol_post",
                "Guards and archers only: rename a patrol post (new_name) and/or move it to where the player (or another player) stands (move_to: me or a name).",
                schema("name", "string", "The post to change",
                        "new_name", "string", "New name (optional)",
                        "move_to", "string", "me / here to move it to the player's position, or another player's name (optional)"),
                (ctx, args) -> {
                    if (!ctx.villager().isGuard()) {
                        return "refused: you are not a guard";
                    }
                    String no = Policy.patrol(ctx.villager(), ctx.speaker());
                    if (no != null) {
                        return "refused: " + no;
                    }
                    String name = str(args, "name");
                    String result = "";
                    String to = str(args, "move_to");
                    if (!to.isEmpty()) {
                        Optional<ServerPlayer> p = player(ctx, to.equalsIgnoreCase("me") || to.equalsIgnoreCase("here") ? "" : to);
                        if (p.isEmpty()) {
                            return "refused: no player by that name is nearby";
                        }
                        result = Patrols.move(ctx.villager(), name, p.get().blockPosition());
                    }
                    String nn = str(args, "new_name");
                    if (!nn.isEmpty()) {
                        result = Patrols.rename(ctx.villager(), name, nn);
                    }
                    return result.isEmpty() ? "nothing to change: give new_name and/or move_to" : result;
                }));

        register(tool("remove_patrol_post",
                "Guards and archers only: drop a post from your patrol route by name, or \"all\" to go back to patrolling the whole village.",
                schema("name", "string", "Post name, or all"),
                (ctx, args) -> {
                    if (!ctx.villager().isGuard()) {
                        return "refused: you are not a guard";
                    }
                    String no = Policy.patrol(ctx.villager(), ctx.speaker());
                    if (no != null) {
                        return "refused: " + no;
                    }
                    return Patrols.remove(ctx.villager(), str(args, "name"));
                }));

        register(tool("remember_legend",
                "Save the legend you just made up about one of the places you have heard of (by its number or name), so the whole village tells it the same way. "
                        + "Only for a place with no legend yet.",
                schema("place", "string", "The place's number or name from your list", "legend", "string", "The legend, a few sentences"),
                (ctx, args) -> Rumours.remember(ctx.villager(), str(args, "place"), str(args, "legend"))));

        register(tool("secret_romance",
                "A secret relationship between you and the speaker, only if you truly want it (adults only, tasteful, never explicit). Flirting you return grows into one by itself, "
                        + "so never use this just to flirt. action: start (only when you both plainly agree to see each other in secret, even if one of you is married), "
                        + "say_it (you were the first to say out loud what is between you), end, make_official (go public, when neither is with anyone else), leave_spouse (leave your villager spouse for them), "
                        + "child (have a child together in secret, only if you both clearly want one).",
                schema("action", "string", "start, say_it, end, make_official, leave_spouse or child"),
                (ctx, args) -> Secrets.act(ctx.villager(), ctx.speaker(), str(args, "action"))));

        register(tool("repair",
                "Mend the worn thing of your trade the speaker is holding (a weaponsmith weapons, toolsmith tools, armourer armour and shields, "
                        + "leatherworker leather armour and elytra, fletcher bows, fisherman rods): it goes with you to your workstation and you bring it back whole. "
                        + "Only once you agreed: after they paid the price you asked, or as a favour.",
                schema(),
                (ctx, args) -> Repairs.repair(ctx.villager(), ctx.speaker())));

        register(tool("craft",
                "Make something of your own trade from what you carry, now, by the real recipes: a toolsmith tools, weaponsmith weapons, armourer armour, "
                        + "fletcher bows and arrows, cleric potions (brewing), farmer/butcher/fisherman food, mason stone blocks, shepherd wool things, librarian books, "
                        + "cartographer maps, leatherworker leather goods. Simple parts like sticks you make on the way if you have the wood. If something is missing it "
                        + "says what: ask them for it. To make it later and bring it over, promise it with a craft: step instead.",
                schema("item", "string", "What to make, e.g. diamond pickaxe, bread, potion of healing, splash potion of swiftness", "count", "integer", "How many (default 1)"),
                (ctx, args) -> {
                    int n = 1;
                    try { n = args.get("count").getAsInt(); } catch (Throwable ignored) { }
                    return Crafting.make(ctx.villager(), str(args, "item"), n, ctx.speaker() != null ? ctx.speaker().getUUID() : null, true).text();
                }));

        register(tool("eat",
                "Eat some of your own food right now, whenever you would: hungry, a snack while you talk, comfort, nerves, a celebration, or getting your strength back after being hurt. "
                        + "Your own spare food, or with theirs=true food you hold for the speaker, which needs their yes first. To go somewhere for a proper meal, use a plan instead.",
                schema("food", "string", "What to eat, if you have a preference (optional)",
                        "theirs", "boolean", "true for food you are holding that belongs to the speaker"),
                (ctx, args) -> Meals.tool(ctx.villager(), ctx.speaker(), str(args, "food"),
                        args != null && args.has("theirs") && args.get("theirs").getAsBoolean())));

        register(tool("change_job",
                "Change your own job when the player asks and you are willing: take up a trade (farmer, librarian, ...), guard (sword: also swordsman, knight) or archer (bow), switch to another, "
                        + "give it up (none: you stay jobless until given work), or find_own (leave it to you to find work). A trade needs a free workstation nearby. "
                        + "Only when they clearly mean you; your personality decides if you want to. If it says you would lose experience, tell them and ask first. "
                        + "Asked to take up a trade: call this rather than answer from memory that you have it already (your job now is the one in your Job line; it may have changed since you last talked).",
                schema("job", "string", "The job, or none, or find_own",
                        "confirm", "boolean", "true only after the player clearly agreed to you losing your experience and trades"),
                (ctx, args) -> Jobs.change(ctx.villager(), ctx.speaker(), str(args, "job"),
                        args != null && args.has("confirm") && args.get("confirm").getAsBoolean())));

        register(tool("claim_bed",
                "Take a bed as your home: the bed the player is looking at or standing next to (\"here's your bed\"). "
                        + "If it belongs to someone else you say whose it is and do not take it, unless the player ranks high enough and insists (replace=true).",
                schema("replace", "boolean", "Take it even though it is someone else's (only when the player insists and the first try said they may)"),
                (ctx, args) -> {
                    String no = Policy.check(Policy.Order.SMALL, ctx.villager(), ctx.speaker());
                    if (no != null) {
                        return "refused: " + no;
                    }
                    boolean replace = args != null && args.has("replace") && args.get("replace").getAsBoolean();
                    String r = Beds.claim(ctx.villager(), ctx.speaker(), replace);
                    if (r.contains("is your home now") && Follows.following(ctx.villager(), ctx.speaker())) {
                        String why = Follows.purpose(ctx.villager());
                        r += ". You are following " + ctx.speaker().getScoreboardName() + (why.isEmpty() ? "" : " (" + why + ")")
                                + ": if that was for this bed, stop following now (move_freely with keep_orders true), unless they want you along";
                    }
                    return r;
                }));

        register(tool("ask_payment",
                "Guards and archers: name your price for more of your time (following or guarding for the player). They get a button to pay it from "
                        + "their pockets with one click; nothing is taken until they do. The usual price: an emerald for 10 minutes (between about 8 and 10).",
                schema("item", "string", "What you want, something they carry, e.g. emerald", "count", "integer", "How many", "minutes", "integer", "Minutes it buys"),
                (ctx, args) -> {
                    int count = 1, minutes = 10;
                    try { count = args.get("count").getAsInt(); } catch (Throwable ignored) { }
                    try { minutes = args.get("minutes").getAsInt(); } catch (Throwable ignored) { }
                    return Offers.askService(ctx.villager(), ctx.speaker(), str(args, "item"), count, minutes);
                }));

        register(tool("offer_trade",
                "Barter: offer something you carry for something the player carries, if the deal suits you. They accept with one click and both sides swap at once.",
                schema("give_item", "string", "What you give", "give_count", "integer", "How many you give",
                        "price_item", "string", "What you want from them", "price_count", "integer", "How many you want"),
                (ctx, args) -> {
                    int gc = 1, pc = 1;
                    try { gc = args.get("give_count").getAsInt(); } catch (Throwable ignored) { }
                    try { pc = args.get("price_count").getAsInt(); } catch (Throwable ignored) { }
                    return Offers.offerTrade(ctx.villager(), ctx.speaker(), str(args, "give_item"), gc, str(args, "price_item"), pc);
                }));

        register(tool("start_work",
                "Start the agreed work now, on the player's word (\"go ahead\", \"start\"), when there is nothing left to pay: they already paid you in "
                        + "advance, or it is a favour. If they still have to pay, they click the offer instead.",
                schema(),
                (ctx, args) -> Offers.start(ctx.villager(), ctx.speaker())));

        register(tool("adjust_work_area",
                "Move or resize the area of the paid work you offered or are doing for the player (only they may). here=true: to where they point. forward/right from their view.",
                schema("here", "boolean", "Move it to where the player points", "up", "integer", "", "forward", "integer", "", "right", "integer", "",
                        "north", "integer", "", "east", "integer", "", "south", "integer", "", "west", "integer", "",
                        "size", "integer", "New radius in blocks (4 to 24)"),
                (ctx, args) -> {
                    java.util.function.ToIntFunction<String> n = k -> {
                        try {
                            return args.has(k) ? args.get(k).getAsInt() : 0;
                        } catch (Throwable t) {
                            return 0;
                        }
                    };
                    boolean here = false;
                    try { here = args.has("here") && args.get("here").getAsBoolean(); } catch (Throwable ignored) { }
                    String r = Offers.adjustWork(ctx.villager(), ctx.speaker(), here, n.applyAsInt("up"), n.applyAsInt("forward"), n.applyAsInt("right"),
                            n.applyAsInt("north"), n.applyAsInt("east"), n.applyAsInt("south"), n.applyAsInt("west"), n.applyAsInt("size"));
                    if (r == null) {
                        r = Contracts.adjust(ctx.villager(), ctx.speaker(), here, n.applyAsInt("up"), n.applyAsInt("forward"), n.applyAsInt("right"),
                                n.applyAsInt("north"), n.applyAsInt("east"), n.applyAsInt("south"), n.applyAsInt("west"), n.applyAsInt("size"));
                    }
                    return r != null ? r : "refused: there is no paid work between you and " + ctx.speaker().getScoreboardName() + " to change";
                }));

        register(tool("set_work_chest",
                "Add a chest for the goods from paid work for the player: the one they look at or the nearest to them. You take their goods to the first one with room, then the next. village_storage=true: the village storage room. mode=only to use just this one, mode=remove to stop using it.",
                schema("village_storage", "boolean", "true for the village storage room", "mode", "string", "add (default: as well as the chests already chosen), only (this one alone, dropping the others) or remove"),
                (ctx, args) -> {
                    net.minecraft.core.BlockPos c;
                    if (args != null && args.has("village_storage") && args.get("village_storage").getAsBoolean()) {
                        var store = VillageStorage.forVillager(ctx.villager());
                        if (store.isEmpty()) {
                            return "refused: your village has no storage room";
                        }
                        c = store.get().anchor();
                    } else {
                        c = WorkArea.findChest(ctx.speaker());
                    }
                    if (c == null) {
                        return "refused: there is no chest near the player";
                    }
                    String r = Offers.chestForWork(ctx.villager(), ctx.speaker(), c, str(args, "mode"));
                    if (r == null) {
                        r = Contracts.chest(ctx.villager(), ctx.speaker(), c, str(args, "mode"));
                    }
                    return r != null ? r : "refused: there is no paid work between you and " + ctx.speaker().getScoreboardName();
                }));

        register(tool("show_work_area",
                "Show the player the outline of the paid work area again.",
                schema(),
                (ctx, args) -> Offers.showWork(ctx.villager(), ctx.speaker()) || Contracts.show(ctx.villager(), ctx.speaker())
                        ? "the outline of the work area is showing" : "refused: there is no paid work between you"));

        register(tool("offer_work",
                "Be hired for paid work where the player points: chop, harvest, fish, hunt or mine for some minutes, at your price. They accept with one click; "
                        + "what you gather then belongs to them. The usual price: an emerald for 20 minutes of work (between about 15 and 20).",
                schema("chore", "string", "chop, harvest, fish, hunt or mine", "minutes", "integer", "How long",
                        "price_item", "string", "What you want, e.g. emerald", "price_count", "integer", "How many",
                        "radius", "integer", "Size of the area in blocks (default 12)",
                        "area", "string", "A work area the player saved, by name (instead of where they point)"),
                (ctx, args) -> {
                    int m = 30, pc = 1, r = 12;
                    try { m = args.get("minutes").getAsInt(); } catch (Throwable ignored) { }
                    try { pc = args.get("price_count").getAsInt(); } catch (Throwable ignored) { }
                    try { r = args.get("radius").getAsInt(); } catch (Throwable ignored) { }
                    return Offers.offerWork(ctx.villager(), ctx.speaker(), str(args, "chore"), m, str(args, "price_item"), pc, r, str(args, "area"));
                }));

        register(tool("save_work_area",
                "Remember the area of the paid work you offered or are doing for the player under a name they choose (\"the north woodlot\"), with its chest, "
                        + "so they can hire anyone to work there again by naming it. Saving under an existing name replaces it.",
                schema("name", "string", "The name"),
                (ctx, args) -> {
                    Offers.Offer o = Offers.workOffer(ctx.villager(), ctx.speaker());
                    if (o != null) {
                        return SavedAreas.save(ctx.speaker(), str(args, "name"), o.anchor(), o.radius(), o.chests());
                    }
                    Contracts.Contract k = Contracts.of(ctx.villager(), ctx.speaker());
                    if (k != null) {
                        return SavedAreas.save(ctx.speaker(), str(args, "name"), net.minecraft.core.BlockPos.of(k.anchor), k.radius, Contracts.spots(k));
                    }
                    return "refused: there is no work area between you and " + ctx.speaker().getScoreboardName() + " to save";
                }));

        register(tool("list_work_areas",
                "The work areas the player has saved.",
                schema(),
                (ctx, args) -> SavedAreas.list(ctx.speaker())));

        register(tool("forget_work_area",
                "Forget one of the player's saved work areas (only when they ask).",
                schema("name", "string", "The name"),
                (ctx, args) -> SavedAreas.forget(ctx.speaker(), str(args, "name"))));

        register(tool("accept_payment",
                "Guards and archers: accept what the player just gave you as payment for helping them longer (following or guarding for them). "
                        + "Only works for something you really received from them in the last 2 minutes. Decide how many minutes it is worth (an emerald buys about 8 to 10).",
                schema("minutes", "integer", "How many more minutes the payment buys"),
                (ctx, args) -> {
                    int m = 10;
                    try { m = args.get("minutes").getAsInt(); } catch (Throwable ignored) { }
                    return Service.accept(ctx.villager(), ctx.speaker(), m);
                }));

        register(tool("wear_armor",
                "Put on any armour you carry, or take your armour off.",
                schema("wear", "boolean", "true to put armour on, false to take it off"),
                (ctx, args) -> {
                    String no = Policy.check(Policy.Order.ARMOR, ctx.villager(), ctx.speaker());
                    if (no != null) {
                        return "refused: " + no;
                    }
                    boolean wear = args == null || !args.has("wear") || args.get("wear").getAsBoolean();
                    return mcaTrigger(ctx, wear ? "wear-armor" : "remove-armor");
                }));
    }

    private Tools() {
    }
}
