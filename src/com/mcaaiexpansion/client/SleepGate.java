package com.mcaaiexpansion.client;

import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.events.GuiEventListener;

import java.util.List;
import java.util.Set;

/**
 * A sleeping villager can't be talked to or interacted with: MCA's menu buttons are greyed out while it sleeps (the
 * family tree stays), and come back when it wakes up. Buttons are told apart by MCA's own identifiers.
 */
public final class SleepGate {
    private static final Set<String> STAY = Set.of("gui.button.familyTree");

    private static String id(Object widget) {
        try {
            Object api = widget.getClass().getMethod("getApiButton").invoke(widget);
            return (String) api.getClass().getMethod("identifier").invoke(api);
        } catch (Throwable t) {
            return null;
        }
    }

    /** Called every frame for MCA's menu. */
    public static void apply(List<? extends GuiEventListener> children, boolean asleep) {
        for (GuiEventListener c : children) {
            if (c instanceof AbstractWidget w) {
                String id = id(w);
                if (id != null && id.startsWith("gui.button.") && !STAY.contains(id)) {
                    w.active = !asleep;
                }
            }
        }
    }

    private SleepGate() {
    }
}
