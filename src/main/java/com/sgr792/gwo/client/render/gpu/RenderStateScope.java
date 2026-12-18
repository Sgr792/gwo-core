package com.sgr792.gwo.client.render.gpu;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.sgr792.gwo.client.render.direct.CompiledWeaponScene.RasterStateKey;

/** The selected pipeline owns all depth, cull and blend state for a single draw. */
public final class RenderStateScope {
    private RenderStateScope() {}

    public static RenderPipeline select(BonePipeline family, RasterStateKey state) {
        if (family.translucent != state.transparent())
            throw new IllegalArgumentException("GWO blend mode disagrees with the material");
        return family.select(state.depthWrite(), state.depthTest(), state.doubleSided());
    }
}
