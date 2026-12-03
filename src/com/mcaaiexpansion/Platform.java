package com.mcaaiexpansion;

import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;

import java.nio.file.Path;

/**
 * The few things the shared code needs from the mod loader (NeoForge or Fabric). Each loader's entry point sets
 * {@link #set} before anything else runs.
 */
public abstract class Platform {
    private static Platform instance;

    public static void set(Platform p) {
        instance = p;
    }

    private static Platform get() {
        if (instance == null) {
            throw new IllegalStateException("MCA AI Expansion: no platform set");
        }
        return instance;
    }

    /** Is another mod installed? */
    public static boolean isModLoaded(String id) {
        return get().modLoaded(id);
    }

    /** A folder (such as "assets") inside another mod's jar, or null. */
    public static Path modPath(String id, String path) {
        return get().pathInMod(id, path);
    }

    public static void sendToPlayer(ServerPlayer p, CustomPacketPayload payload) {
        get().toPlayer(p, payload);
    }

    /** To every player that has this entity loaded. */
    public static void sendToTracking(Entity e, CustomPacketPayload payload) {
        get().toTracking(e, payload);
    }

    /** From the client. */
    public static void sendToServer(CustomPacketPayload payload) {
        get().toServer(payload);
    }

    public static boolean isDedicatedServer() {
        return get().dedicatedServer();
    }

    protected abstract boolean modLoaded(String id);

    protected abstract Path pathInMod(String id, String path);

    protected abstract void toPlayer(ServerPlayer p, CustomPacketPayload payload);

    protected abstract void toTracking(Entity e, CustomPacketPayload payload);

    protected abstract void toServer(CustomPacketPayload payload);

    protected abstract boolean dedicatedServer();
}
