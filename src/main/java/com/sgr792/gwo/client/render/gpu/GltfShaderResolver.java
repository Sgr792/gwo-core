package com.sgr792.gwo.client.render.gpu;

import com.sgr792.gwo.client.render.GwoRenderPass;
import com.sgr792.gwo.client.render.GwoGeometryBatch;

/** Resolve the precompiled family, including warmup without a live submit collector. */
public final class GltfShaderResolver {
    private static BonePipeline warmupShader;
    private static boolean warnedPack;
    private GltfShaderResolver() {}

    public static BonePipeline resolve(GltfRenderMaterial material, GwoRenderPass pass, boolean shaderPackInUse) {
        if (warmupShader != null) return warmupShader;
        if (!BonePipeline.ready() || GwoGeometryBatch.active() == null) return null;
        if (PbrBindingPolicy.usesShaderPackMaterial(pass, shaderPackInUse) && !warnedPack) {
            warnedPack = true;
            com.mojang.logging.LogUtils.getLogger().warn(
                    "GWO uses Iris entity materials in world passes. Custom world PBR channels are unavailable.");
        }
        return TransparencyPolicy.isTransparent(material) ? BonePipeline.RIGID_GLASS : BonePipeline.RIGID;
    }

    // Iris replaces world pipelines with entity programs. Those programs cannot
    // read GwoBoneUBO. Keep GUI and the post-composite hand on the GWO pipelines.
    static boolean needsEntityStream(GwoRenderPass pass, boolean iris) {
        return iris && (pass == GwoRenderPass.WORLD_ITEM || pass == GwoRenderPass.WORLD_BLOCK_ENTITY)
                && !warming() && GwoGeometryBatch.active() != null && !GwoGeometryBatch.active().cameraSpace();
    }

    static boolean warming() { return warmupShader != null; }

    public static WarmupScope beginWarmup(GwoRenderPass pass, boolean shaderPackInUse) {
        return BonePipeline.ready() ? useWarmupShader(BonePipeline.RIGID) : null;
    }

    static WarmupScope useWarmupShader(BonePipeline selected) {
        java.util.Objects.requireNonNull(selected);
        WarmupScope scope = new WarmupScope(warmupShader);
        warmupShader = selected;
        return scope;
    }

    public static final class WarmupScope implements AutoCloseable {
        private final BonePipeline previous;
        private boolean closed;

        private WarmupScope(BonePipeline previous) { this.previous = previous; }

        @Override
        public void close() {
            if (closed) return;
            warmupShader = previous;
            closed = true;
        }
    }
}
