package com.sgr792.gwo.client.render;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.renderpearl.api.pipeline.BlendFactor;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.textures.FilterMode;
import java.util.Optional;
import java.util.function.Function;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.pipeline.RenderPipelines;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Util;

enum EffectPass {
    HEAT("heat_smoke", Surface.COVERAGE, Depth.READ, BlendFunction.TRANSLUCENT, false, true, false),
    PULSE("energy_pulse", Surface.COLOR, Depth.READ, Blending.ADD, false, false, false),
    FLASH("muzzle_flash", Surface.LIGHTMAPPED, Depth.WRITE, BlendFunction.TRANSLUCENT, false, false, true),
    SMOKE("muzzle_smoke", Surface.COVERAGE, Depth.READ, BlendFunction.TRANSLUCENT, false, true, false),
    FLASH_ADD("muzzle_flash_additive", Surface.LIGHTMAPPED, Depth.READ, Blending.ADD, false, false, true),
    BEAM("laser", Surface.LIGHTMAPPED, Depth.READ, Blending.ADD, false, false, true),
    CAP("laser_cap", Surface.LIGHTMAPPED, Depth.READ, Blending.ADD, true, false, true),
    OVERLAY("scope_laser_overlay", Surface.LIGHTMAPPED, Depth.OVERLAY, Blending.ADD, false, false, true),
    OVERLAY_CAP("scope_laser_cap_overlay", Surface.LIGHTMAPPED, Depth.OVERLAY, Blending.ADD, true, false, true),
    CAPTURE_BEAM("capture_laser", Surface.COVERAGE, Depth.READ, Blending.CAPTURE, false, false, true),
    CAPTURE_CAP("capture_cap", Surface.COVERAGE, Depth.READ, Blending.CAPTURE, true, false, true),
    CAPTURE_OVERLAY("capture_overlay", Surface.COVERAGE, Depth.OVERLAY, Blending.CAPTURE, false, false, true),
    CAPTURE_OVERLAY_CAP("capture_overlay_cap", Surface.COVERAGE, Depth.OVERLAY, Blending.CAPTURE, true, false, true),
    CLIPPED_BEAM("clipped_laser", Surface.LIGHTMAPPED, Depth.READ, Blending.ADD, false, false, true),
    CLIPPED_CAP("clipped_laser_cap", Surface.LIGHTMAPPED, Depth.READ, Blending.ADD, true, false, true),
    CLIPPED_CAPTURE_BEAM("clipped_capture_laser", Surface.COVERAGE, Depth.READ, Blending.CAPTURE, false, false, true),
    CLIPPED_CAPTURE_CAP("clipped_capture_cap", Surface.COVERAGE, Depth.READ, Blending.CAPTURE, true, false, true),
    THERMAL("thermal", Surface.THERMAL, Depth.WRITE, null, false, false, false),
    DECAL("bullet_decal", Surface.LIGHTMAPPED, Depth.READ, BlendFunction.TRANSLUCENT, false, false, true);

    final RenderPipeline pipeline;
    final Function<Identifier, RenderType> material;

    EffectPass(String name, Surface surface, Depth depth, BlendFunction blend, boolean triangles,
         boolean linear, boolean crumbling) {
        Identifier shader = Identifier.fromNamespaceAndPath("gwo", "core/effect_26");
        if (surface == Surface.THERMAL) shader = Identifier.fromNamespaceAndPath("gwo", "core/thermal_mask_26");
        var builder = RenderPipeline.builder(RenderPipelines.GLOBALS_SNIPPET)
                .withLocation(Identifier.fromNamespaceAndPath("gwo", "pipeline/" + name))
                .withBindGroupLayout(BindGroupLayouts.PROJECTION)
                .withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
                .withVertexShader(shader).withFragmentShader(shader)
                .withVertexBinding(0, surface == Surface.THERMAL ? DefaultVertexFormat.ENTITY
                        : surface == Surface.COLOR ? DefaultVertexFormat.POSITION_COLOR
                        : DefaultVertexFormat.POSITION_COLOR_TEX_LIGHTMAP)
                .withPrimitiveTopology(triangles ? PrimitiveTopology.TRIANGLES : PrimitiveTopology.QUADS)
                .withCull(false)
                .withColorTargetState(blend == null ? ColorTargetState.DEFAULT : new ColorTargetState(blend));
        if (depth == Depth.OVERLAY) builder.withDepthStencilState(Optional.empty());
        else builder.withDepthStencilState(new DepthStencilState(
                DepthStencilState.DEFAULT.depthTest(), depth == Depth.WRITE));
        if (surface == Surface.COLOR) builder.withShaderDefine("COLOR_ONLY");
        else builder.withBindGroupLayout(BindGroupLayouts.SAMPLER0);
        if (surface == Surface.LIGHTMAPPED)
            builder.withBindGroupLayout(BindGroupLayouts.SAMPLER2).withShaderDefine("LIGHTMAPPED");
        boolean clipped = name.startsWith("clipped_") || depth == Depth.OVERLAY;
        if (clipped) {
            builder.withBindGroupLayout(BindGroupLayouts.SAMPLER1);
            builder.withShaderDefine(depth == Depth.OVERLAY ? "GWO_INSIDE" : "GWO_OUTSIDE");
        }
        pipeline = builder.build();
        material = Util.memoize(texture -> {
            var setup = RenderSetup.nonOitBuilder(pipeline);
            if (surface != Surface.COLOR) setup.withTexture("Sampler0", texture,
                    () -> RenderSystem.getSamplerCache().getRepeat(linear ? FilterMode.LINEAR : FilterMode.NEAREST));
            if (clipped) setup.withTexture("Sampler1", Identifier.fromNamespaceAndPath("gwo", "dynamic/ocular"));
            if (surface == Surface.LIGHTMAPPED) setup.useLightmap();
            if (crumbling) setup.affectsCrumbling();
            if (!triangles && surface != Surface.THERMAL) setup.sortOnUpload();
            return RenderType.create("gwo_" + name, setup.createRenderSetup());
        });
    }

    private enum Surface { THERMAL, COLOR, COVERAGE, LIGHTMAPPED }
    private enum Depth { WRITE, READ, OVERLAY }

    private static final class Blending {
        private static final BlendFunction ADD = new BlendFunction(
                BlendFactor.SRC_ALPHA, BlendFactor.ONE, BlendFactor.ONE, BlendFactor.ZERO);
        private static final BlendFunction CAPTURE = new BlendFunction(
                BlendFactor.SRC_ALPHA, BlendFactor.ONE_MINUS_SRC_ALPHA,
                BlendFactor.ONE, BlendFactor.ONE_MINUS_SRC_ALPHA);
    }
}
