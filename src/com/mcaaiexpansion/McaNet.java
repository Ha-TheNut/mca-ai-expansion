package com.mcaaiexpansion;

import net.conczin.mca.network.s2c.VillagerMessage;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;

/**
 * MCA's villager chat line differs between its 1.21.1 builds (a record with prefix/message/uuid, sent through
 * Network) and its 1.20.1 build (a class with JSON fields, sent through cobalt's NetworkHandler).
 */
public final class McaNet {
    public static VillagerMessage line(Component prefix, Component message, java.util.UUID villager) {
        //#if MC>=12100
        return new VillagerMessage(prefix, message, villager);
        //#else
        //$$ return new VillagerMessage(prefix.copy(), message.copy(), villager);
        //#endif
    }

    public static void send(VillagerMessage m, ServerPlayer p) {
        //#if MC>=12100
        net.conczin.mca.network.Network.sendToPlayer(m, p);
        //#else
        //$$ net.conczin.mca.cobalt.network.NetworkHandler.sendToPlayer(m, p);
        //#endif
    }

    /** "Name: " (with MCA's chat prefix). */
    public static Component prefix(VillagerMessage m) {
        //#if MC>=12100
        return m.prefix();
        //#else
        //$$ try {
        //$$     java.lang.reflect.Field f = VillagerMessage.class.getDeclaredField("prefix");
        //$$     f.setAccessible(true);
        //$$     MutableComponent c = Component.Serializer.fromJson((String) f.get(m));
        //$$     return c == null ? Component.empty() : c;
        //$$ } catch (ReflectiveOperationException e) {
        //$$     return Component.empty();
        //$$ }
        //#endif
    }

    /** What the villager says. */
    public static Component message(VillagerMessage m) {
        //#if MC>=12100
        return m.message();
        //#else
        //$$ return m.getContent();
        //#endif
    }

    public static java.util.UUID villager(VillagerMessage m) {
        //#if MC>=12100
        return m.uuid();
        //#else
        //$$ return m.getUuid();
        //#endif
    }

    /** Ask the server for MCA's own dialogue (the Talk button when we do not take it). */
    public static void openMcaDialogue(java.util.UUID villager) {
        //#if MC>=12100
        net.conczin.mca.network.Network.sendToServer(new net.conczin.mca.network.c2s.InteractionDialogueInitMessage(villager));
        //#else
        //$$ net.conczin.mca.cobalt.network.NetworkHandler.sendToServer(new net.conczin.mca.network.c2s.InteractionDialogueInitMessage(villager));
        //#endif
    }

    /** A chat component kept as JSON text (MCA's 1.20.1 packets), or null. */
    public static Component fromJson(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            //#if MC>=12100
            return Component.Serializer.fromJson(json, net.minecraft.core.RegistryAccess.EMPTY);
            //#else
            //$$ return Component.Serializer.fromJson(json);
            //#endif
        } catch (Exception e) {
            return Component.literal(json);
        }
    }

    private McaNet() {
    }
}
