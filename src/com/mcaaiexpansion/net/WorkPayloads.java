package com.mcaaiexpansion.net;

import com.mcaaiexpansion.McaAiExpansion;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;

/**
 * The Work page of MCA's town planner: the client asks for a village's builds and paid work areas, the server answers
 * with the list, and the buttons (dismiss a worker, cancel, show the outline) come back as actions.
 */
public final class WorkPayloads {
    public static final int MAX_ENTRIES = 64;
    public static final int MAX_WORKERS = 32;

    /** One worker on a build or work area. */
    public record Worker(String id, String name, String doing) {
    }

    /**
     * A build ("build") or a paid work area ("work"). pct: -1 when not known (site not loaded since the last restart).
     * The box is the footprint on the ground, for the map.
     */
    public record Entry(String kind, String id, String title, String owner, String state, int pct,
                        int minX, int minZ, int maxX, int maxZ, List<Worker> workers) {
    }

    /** Client -> server: send me the work of this village. */
    public record Request(int village) implements CustomPacketPayload {
        public static final Type<Request> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(McaAiExpansion.MOD_ID, "work_request"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Request> CODEC = StreamCodec.of(
                (buf, p) -> buf.writeVarInt(p.village()), buf -> new Request(buf.readVarInt()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /**
     * Client -> server: a button on the Work page. action: dismiss (worker set), cancel or show. kind and id name the
     * build or work area as the server sent it.
     */
    public record Act(int village, String kind, String id, String action, String worker) implements CustomPacketPayload {
        public static final Type<Act> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(McaAiExpansion.MOD_ID, "work_act"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Act> CODEC = StreamCodec.of(
                (buf, p) -> {
                    buf.writeVarInt(p.village());
                    buf.writeUtf(p.kind(), 16);
                    buf.writeUtf(p.id(), 64);
                    buf.writeUtf(p.action(), 16);
                    buf.writeUtf(p.worker() == null ? "" : p.worker(), 64);
                },
                buf -> new Act(buf.readVarInt(), buf.readUtf(16), buf.readUtf(64), buf.readUtf(16), buf.readUtf(64)));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** Server -> client: the village's work, and a line about the last action ("" if none). */
    public record Board(int village, String note, List<Entry> entries) implements CustomPacketPayload {
        public static final Type<Board> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(McaAiExpansion.MOD_ID, "work_board"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Board> CODEC = StreamCodec.of(
                (buf, p) -> {
                    buf.writeVarInt(p.village());
                    buf.writeUtf(p.note(), 512);
                    int n = Math.min(MAX_ENTRIES, p.entries().size());
                    buf.writeVarInt(n);
                    for (Entry e : p.entries().subList(0, n)) {
                        buf.writeUtf(e.kind(), 16);
                        buf.writeUtf(e.id(), 64);
                        buf.writeUtf(e.title(), 128);
                        buf.writeUtf(e.owner(), 64);
                        buf.writeUtf(e.state(), 256);
                        buf.writeVarInt(e.pct() + 1);
                        buf.writeInt(e.minX());
                        buf.writeInt(e.minZ());
                        buf.writeInt(e.maxX());
                        buf.writeInt(e.maxZ());
                        int w = Math.min(MAX_WORKERS, e.workers().size());
                        buf.writeVarInt(w);
                        for (Worker k : e.workers().subList(0, w)) {
                            buf.writeUtf(k.id(), 64);
                            buf.writeUtf(k.name(), 64);
                            buf.writeUtf(k.doing(), 128);
                        }
                    }
                },
                buf -> {
                    int village = buf.readVarInt();
                    String note = buf.readUtf(512);
                    int n = buf.readVarInt();
                    if (n < 0 || n > MAX_ENTRIES) {
                        throw new IllegalArgumentException("too many work entries: " + n);
                    }
                    List<Entry> entries = new ArrayList<>(n);
                    for (int i = 0; i < n; i++) {
                        String kind = buf.readUtf(16);
                        String id = buf.readUtf(64);
                        String title = buf.readUtf(128);
                        String owner = buf.readUtf(64);
                        String state = buf.readUtf(256);
                        int pct = buf.readVarInt() - 1;
                        int minX = buf.readInt(), minZ = buf.readInt(), maxX = buf.readInt(), maxZ = buf.readInt();
                        int w = buf.readVarInt();
                        if (w < 0 || w > MAX_WORKERS) {
                            throw new IllegalArgumentException("too many workers: " + w);
                        }
                        List<Worker> workers = new ArrayList<>(w);
                        for (int j = 0; j < w; j++) {
                            workers.add(new Worker(buf.readUtf(64), buf.readUtf(64), buf.readUtf(128)));
                        }
                        entries.add(new Entry(kind, id, title, owner, state, pct, minX, minZ, maxX, maxZ, workers));
                    }
                    return new Board(village, note, entries);
                });

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    private WorkPayloads() {
    }
}
