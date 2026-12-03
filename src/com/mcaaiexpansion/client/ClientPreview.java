package com.mcaaiexpansion.client;

import com.mcaaiexpansion.net.PreviewPayload;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Client only: draws planned builds as see-through ghost blocks plus an outline box. */
public final class ClientPreview {
    private record Preview(String dimension, long until, AABB box, BlockPos[] pos, BlockState[] states, boolean[] built) {
    }

    private static final Map<String, Preview> PREVIEWS = new ConcurrentHashMap<>();

    public static void accept(PreviewPayload p) {
        if (p.ticks() <= 0) {
            PREVIEWS.remove(p.id());
            return;
        }
        var level = Minecraft.getInstance().level;
        long now = level == null ? 0 : level.getGameTime();
        BlockPos min = BlockPos.of(p.min());
        BlockPos max = BlockPos.of(p.max());
        BlockPos[] pos = new BlockPos[p.positions().length];
        BlockState[] st = new BlockState[p.positions().length];
        for (int i = 0; i < pos.length; i++) {
            pos[i] = BlockPos.of(p.positions()[i]);
            st[i] = Block.stateById(p.states()[i]);
        }
        PREVIEWS.put(p.id(), new Preview(p.dimension(), now + p.ticks(),
                new AABB(min.getX(), min.getY(), min.getZ(), max.getX() + 1, max.getY() + 1, max.getZ() + 1), pos, st, new boolean[pos.length]));
    }

    /** Leaving a server/world: drop all previews. */
    public static void clearAll() {
        PREVIEWS.clear();
    }

    public static void onRender(RenderLevelStageEvent e) {
        if (e.getStage() != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS || PREVIEWS.isEmpty()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            return;
        }
        long now = mc.level.getGameTime();
        PREVIEWS.entrySet().removeIf(en -> now > en.getValue().until());
        Vec3 cam = e.getCamera().getPosition();
        PoseStack ps = e.getPoseStack();
        MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
        BlockRenderDispatcher br = mc.getBlockRenderer();
        String here = mc.level.dimension().location().toString();
        boolean recheck = now % 10 == 0;
        for (Preview pv : PREVIEWS.values()) {
            if (!pv.dimension().equals(here) || pv.box().getCenter().distanceTo(cam) > 160) {
                continue;
            }
            // ghost blocks
            VertexConsumer ghost = new Ghost(buffers.getBuffer(RenderType.translucent()), 0.45F);
            for (int i = 0; i < pv.pos().length; i++) {
                BlockState st = pv.states()[i];
                if (st == null || st.isAir() || st.getRenderShape() != RenderShape.MODEL) {
                    continue;
                }
                BlockPos p = pv.pos()[i];
                if (recheck) {
                    pv.built()[i] = mc.level.getBlockState(p).getBlock() == st.getBlock(); // re-checked twice a second, not every frame
                }
                if (pv.built()[i]) {
                    continue; // already built: no ghost over it
                }
                ps.pushPose();
                ps.translate(p.getX() - cam.x, p.getY() - cam.y, p.getZ() - cam.z);
                // shrink a touch so ghosts never z-fight with real blocks
                ps.translate(0.02, 0.02, 0.02);
                ps.scale(0.96F, 0.96F, 0.96F);
                br.getModelRenderer().renderModel(ps.last(), ghost, st, br.getBlockModel(st), 1.0F, 1.0F, 1.0F,
                        LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY);
                ps.popPose();
            }
            buffers.endBatch(RenderType.translucent());
            // outline
            ps.pushPose();
            ps.translate(-cam.x, -cam.y, -cam.z);
            LevelRenderer.renderLineBox(ps, buffers.getBuffer(RenderType.lines()), pv.box(), 1.0F, 0.8F, 0.1F, 1.0F);
            ps.popPose();
            buffers.endBatch(RenderType.lines());
        }
    }

    /** Passes everything through with the alpha scaled down. */
    private static final class Ghost extends net.neoforged.neoforge.client.model.pipeline.VertexConsumerWrapper {
        private final float alpha;

        Ghost(VertexConsumer parent, float alpha) {
            super(parent);
            this.alpha = alpha;
        }

        @Override
        public VertexConsumer setColor(int r, int g, int b, int a) {
            parent.setColor(r, g, b, (int) (a * alpha));
            return this;
        }
    }

    private ClientPreview() {
    }
}
