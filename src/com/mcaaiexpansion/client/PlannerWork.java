package com.mcaaiexpansion.client;

import com.mcaaiexpansion.Platform;
import com.mcaaiexpansion.net.WorkPayloads;
import net.conczin.mca.server.world.data.Village;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;

/**
 * Client side of the town planner's Work page: the last list the server sent for the open village, and how to put
 * world positions on MCA's map (its map code differs between MCA 7.7, 7.8 and the 1.20.1 build).
 */
public final class PlannerWork {
    /** Implemented by the planner screen (mixin), so a new list can redraw the open page. */
    public interface Host {
        void mcaai$workUpdated();
    }

    public static int village = Integer.MIN_VALUE;
    public static List<WorkPayloads.Entry> entries = List.of();
    public static String note = "";
    public static long noteUntil;
    private static long lastRequest;
    private static int lastRequested = Integer.MIN_VALUE;

    private PlannerWork() {
    }

    public static void accept(WorkPayloads.Board b) {
        village = b.village();
        entries = b.entries();
        if (!b.note().isEmpty()) {
            note = b.note();
            noteUntil = System.currentTimeMillis() + 8000;
        }
        if (Minecraft.getInstance().screen instanceof Host h) {
            h.mcaai$workUpdated();
        }
    }

    /** Ask for this village's work (at most every 2 s for the same village, unless forced). */
    public static void request(int villageId, boolean force) {
        long now = System.currentTimeMillis();
        if (!force && villageId == lastRequested && now - lastRequest < 2000) {
            return;
        }
        lastRequest = now;
        lastRequested = villageId;
        Platform.sendToServer(new WorkPayloads.Request(villageId));
    }

    public static void act(int villageId, WorkPayloads.Entry e, String action, String worker) {
        Platform.sendToServer(new WorkPayloads.Act(villageId, e.kind(), e.id(), action, worker == null ? "" : worker));
    }

    public static List<WorkPayloads.Entry> current(Village v) {
        return v != null && v.getId() == village ? entries : List.of();
    }

    // ---- the map ----

    /** Where MCA's map is on screen and how world blocks map onto it. */
    public record MapView(double centerX, double centerY, double mapCenterX, double mapCenterZ, double scale,
                          int left, int top, int right, int bottom) {
        public double x(double worldX) {
            return centerX + (worldX - mapCenterX) * scale;
        }

        public double y(double worldZ) {
            return centerY + (worldZ - mapCenterZ) * scale;
        }
    }

    /** The map as MCA draws it right now, or null if this MCA's map is not one we know. */
    public static MapView map(Screen screen, Village village) {
        if (village == null) {
            return null;
        }
        try {
            //#if MC>=12100
            Object vp;
            Method current = find(screen.getClass(), "currentViewport");
            if (current != null) { // MCA 7.8
                vp = current.invoke(screen);
            } else { // MCA 7.7: the viewport is made inside renderMap from these
                Method scaleM = find(screen.getClass(), "getMapScale");
                Field centred = findField(screen.getClass(), "playerCentered");
                if (scaleM == null) {
                    return null;
                }
                float scale = (float) scaleM.invoke(screen);
                boolean playerCentred = centred != null && centred.getBoolean(java.lang.reflect.Modifier.isStatic(centred.getModifiers()) ? null : screen);
                var box = village.getBox();
                double mx = (box.minX() + box.maxX() + 1) / 2.0, mz = (box.minZ() + box.maxZ() + 1) / 2.0;
                var player = Minecraft.getInstance().player;
                if (playerCentred && player != null) {
                    mx = player.getX();
                    mz = player.getZ();
                }
                Class<?> vpc = Class.forName("net.conczin.mca.client.gui.BlueprintMapViewport");
                Method create = vpc.getDeclaredMethod("create", int.class, int.class, int.class, double.class, double.class, float.class);
                create.setAccessible(true);
                vp = create.invoke(null, screen.width / 2, screen.height / 2 + 8, 75, mx, mz, scale);
            }
            Class<?> c = vp.getClass();
            return new MapView(num(c, vp, "centerX"), num(c, vp, "centerY"), num(c, vp, "mapCenterX"), num(c, vp, "mapCenterZ"),
                    num(c, vp, "scale"), (int) num(c, vp, "left"), (int) num(c, vp, "top"), (int) num(c, vp, "right"), (int) num(c, vp, "bottom"));
            //#else
            //$$ int size = 75;
            //$$ double cx = screen.width / 2.0, cy = screen.height / 2 + 8;
            //$$ float sc = Math.min((float) size / (float) (village.getBox().getMaxBlockCount() + 3) * 2.0F, 2.0F);
            //$$ var c = village.getCenter();
            //$$ return new MapView(cx, cy, c.getX(), c.getZ(), sc, (int) cx - size, (int) cy - size, (int) cx + size, (int) cy + size);
            //#endif
        } catch (Throwable t) {
            return null;
        }
    }

    private static double num(Class<?> c, Object o, String name) throws ReflectiveOperationException {
        Method m = c.getDeclaredMethod(name);
        m.setAccessible(true);
        return ((Number) m.invoke(o)).doubleValue();
    }

    private static Method find(Class<?> c, String name) {
        for (Class<?> k = c; k != null; k = k.getSuperclass()) {
            for (Method m : k.getDeclaredMethods()) {
                if (m.getName().equals(name) && m.getParameterCount() == 0) {
                    m.setAccessible(true);
                    return m;
                }
            }
        }
        return null;
    }

    private static Field findField(Class<?> c, String name) {
        for (Class<?> k = c; k != null; k = k.getSuperclass()) {
            try {
                Field f = k.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException ignored) {
            }
        }
        return null;
    }
}
