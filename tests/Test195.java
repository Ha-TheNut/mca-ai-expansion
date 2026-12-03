import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.*;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Item moving of Leftovers.put against random chests, the saved file's round trip, and Sickness.cures. No game, no world. */
public class Test195 {
    static int total(Container c) {
        int n = 0;
        for (int i = 0; i < c.getContainerSize(); i++) n += c.getItem(i).getCount();
        return n;
    }

    public static void main(String[] a) throws Exception {
        SharedConstants.tryDetectVersion();
        for (Method m : Class.forName("net.neoforged.fml.loading.LoadingModList").getDeclaredMethods()) {
            if (m.getName().equals("of")) { // no mods
                Object[] args = new Object[m.getParameterCount()];
                for (int i = 0; i < args.length; i++) args[i] = Map.class.isAssignableFrom(m.getParameterTypes()[i]) ? new HashMap<>() : new ArrayList<>();
                m.setAccessible(true);
                m.invoke(null, args);
            }
        }
        Bootstrap.bootStrap();
        Class<?> lo = Class.forName("com.mcaaiexpansion.ai.Leftovers");
        Method put = lo.getDeclaredMethod("put", Container.class, ItemStack.class);
        put.setAccessible(true);
        Random r = new Random(5);
        var kinds = List.of(Items.STONE, Items.OAK_PLANKS, Items.SCAFFOLDING, Items.ENDER_PEARL, Items.OAK_DOOR);
        int runs = 20000, partial = 0, full = 0;
        for (int k = 0; k < runs; k++) {
            Container c = new SimpleContainer(1 + r.nextInt(27));
            for (int i = 0; i < c.getContainerSize(); i++) {
                if (r.nextInt(4) > 0) {
                    ItemStack s = new ItemStack(kinds.get(r.nextInt(kinds.size())));
                    s.setCount(1 + r.nextInt(s.getMaxStackSize()));
                    c.setItem(i, s);
                }
            }
            ItemStack in = new ItemStack(kinds.get(r.nextInt(kinds.size())));
            in.setCount(1 + r.nextInt(in.getMaxStackSize()));
            int want = in.getCount(), before = total(c);
            int left = (int) put.invoke(null, c, in);
            if (total(c) - before != want - left || left < 0 || left > want) throw new AssertionError("items lost or made: " + want + " " + left);
            for (int i = 0; i < c.getContainerSize(); i++) {
                if (c.getItem(i).getCount() > c.getItem(i).getMaxStackSize()) throw new AssertionError("stack too big");
            }
            if (left == want) full++; else if (left > 0) partial++;
        }
        System.out.println("put: " + runs + " random chests, nothing lost or duplicated (" + full + " full, " + partial + " only partly fitted)");

        Class<?> en = Class.forName("com.mcaaiexpansion.ai.Leftovers$Entry");
        var ctor = en.getDeclaredConstructor();
        ctor.setAccessible(true);
        Object e = ctor.newInstance();
        for (String[] kv : new String[][] {{"build", "house"}, {"dimension", "minecraft:overworld"}}) {
            Field f = en.getDeclaredField(kv[0]);
            f.setAccessible(true);
            f.set(e, kv[1]);
        }
        Field spots = en.getDeclaredField("spots"), plan = en.getDeclaredField("plan"), items = en.getDeclaredField("items");
        for (Field f : List.of(spots, plan, items)) f.setAccessible(true);
        long pos = new net.minecraft.core.BlockPos(-2380, 76, -2567).asLong();
        ((List<Long>) spots.get(e)).add(pos);
        ((Set<String>) plan.get(e)).add("minecraft:stone");
        Gson g = new Gson();
        var type = TypeToken.getParameterized(Map.class, String.class, TypeToken.getParameterized(List.class, en).getType()).getType();
        for (boolean counted : new boolean[] {false, true}) {
            if (counted) items.set(e, new LinkedHashMap<>(Map.of("minecraft:stone", 37)));
            Map<String, List<Object>> back = g.fromJson(g.toJson(Map.of("id", List.of(e))), type);
            Object b = back.get("id").get(0);
            Object first = ((List<?>) spots.get(b)).get(0);
            if (!(first instanceof Long) || (Long) first != pos) throw new AssertionError("position changed: " + first);
            if (counted ? !Objects.equals(items.get(b), Map.of("minecraft:stone", 37)) : items.get(b) != null) throw new AssertionError("items " + items.get(b));
            for (Object n : counted ? ((Map<?, ?>) items.get(b)).values() : List.of()) if (!(n instanceof Integer)) throw new AssertionError("count type " + n.getClass());
        }
        System.out.println("saved file: position, materials and counts come back exactly");

        Class<?> si = Class.forName("com.mcaaiexpansion.ai.Sickness");
        Method cures = si.getMethod("cures", ItemStack.class);
        for (Object[] x : new Object[][] {{Items.GOLDEN_APPLE, true}, {Items.ENCHANTED_GOLDEN_APPLE, true}, {Items.APPLE, false}, {Items.GOLDEN_CARROT, false}, {Items.AIR, false}}) {
            boolean got = (boolean) cures.invoke(null, new ItemStack((net.minecraft.world.item.Item) x[0]));
            if (got != (boolean) x[1]) throw new AssertionError(x[0] + " " + got);
        }
        System.out.println("cures: both golden apples yes; apple, golden carrot and an empty hand no");
        System.out.println("ALL PASSED");
        System.exit(0);
    }
}
