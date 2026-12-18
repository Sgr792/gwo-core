package com.sgr792.gwo.client.render.gpu;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.pipeline.*;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.RenderPassLayouts;
import net.minecraft.client.renderer.pipeline.RenderPipelines;
import net.minecraft.resources.Identifier;
import net.neoforged.neoforge.client.event.RegisterRenderPipelinesEvent;

/** RenderPearl layout shared by the rigid and weighted glTF paths. */
public enum BonePipeline {
    RIGID(false, false), RIGID_GLASS(false, true), WEIGHTED(true, false), WEIGHTED_GLASS(true, true);

    public final RenderPipeline pipeline;
    public final boolean weighted;
    public final boolean translucent;
    public static final RenderPassLayout EMISSION = RenderPassLayout.simple("GWO hand emission",
            GpuFormat.RGBA8_UNORM, GpuFormat.RGBA16_FLOAT, GpuFormat.D32_FLOAT);
    private final RenderPipeline[] variants = new RenderPipeline[16];

    BonePipeline(boolean weighted, boolean translucent) {
        this.weighted = weighted;
        this.translucent = translucent;
        for (int bits = 0; bits < variants.length; ++bits)
            variants[bits] = build((bits & 1) != 0, (bits & 2) != 0, (bits & 4) != 0, (bits & 8) != 0);
        pipeline = select(!translucent, true, true);
    }

    public RenderPipeline select(boolean depthWrite, boolean depthTest, boolean doubleSided) {
        return select(depthWrite, depthTest, doubleSided, false);
    }

    public RenderPipeline select(boolean depthWrite, boolean depthTest, boolean doubleSided, boolean emission) {
        return variants[(emission ? 8 : 0) | (depthWrite ? 1 : 0) | (depthTest ? 2 : 0) | (doubleSided ? 4 : 0)];
    }

    private RenderPipeline build(boolean depthWrite, boolean depthTest, boolean doubleSided, boolean emission) {
        var shader = Identifier.fromNamespaceAndPath("gwo", "core/entity_cutout_bone_ubo_26");
        var bindings = BindGroupLayout.builder();
        for (String uniform : new String[] {"GwoDraw", "GwoMaterial", "GwoSurface", "GwoBoneUBO"})
            bindings.withUniform(uniform, UniformType.UNIFORM_BUFFER);
        for (int i = 0; i <= 6; i++)
            bindings.withUniform("Sampler" + i, UniformType.COMBINED_IMAGE_SAMPLER);
        for (String uniform : new String[] {"GwoSurfaceMask", "GwoSurfaceLayer1", "GwoSurfaceLayer2", "GwoLens"})
            bindings.withUniform(uniform, UniformType.COMBINED_IMAGE_SAMPLER);
        var builder = RenderPipeline.builder(RenderPipelines.MATRICES_FOG_SNIPPET)
                .withLocation(Identifier.fromNamespaceAndPath("gwo", "pipeline/bone_" + name().toLowerCase(java.util.Locale.ROOT)
                        + (depthWrite ? "_write" : "_read") + (depthTest ? "_depth" : "_always")
                        + (doubleSided ? "_two" : "_one") + (emission ? "_emission" : "")))
                .withVertexShader(shader).withFragmentShader(shader)
                .withBindGroupLayout(BindGroupLayouts.LIGHTING)
                .withBindGroupLayout(bindings.build())
                .withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
                .withVertexBinding(0, DefaultVertexFormat.ENTITY)
                .withDepthStencilState(new DepthStencilState(depthTest ? DepthStencilState.DEFAULT.depthTest() : CompareOp.ALWAYS_PASS, depthWrite))
                .withColorTargetState(translucent ? new ColorTargetState(BlendFunction.TRANSLUCENT) : ColorTargetState.DEFAULT)
                .withCull(!doubleSided);
        if (emission) {
            builder.withShaderDefine("GWO_EMISSION_TARGET").withColorTargetState(1,
                    translucent ? new ColorTargetState(BlendFunction.TRANSLUCENT) : ColorTargetState.DEFAULT);
        }
        if (weighted) {
            builder.withShaderDefine("WEIGHTED")
                    .withVertexBinding(1, VertexFormat.builder(0)
                            .addAttribute("GwoSkinJoints", GpuFormat.RGBA32_FLOAT)
                            .addAttribute("GwoSkinWeights", GpuFormat.RGBA32_FLOAT).build());
        }
        return builder.build();
    }

    public static boolean ready() {
        if (com.mojang.blaze3d.systems.RenderSystem.tryGetDevice() == null) return false;
        return com.mojang.blaze3d.systems.RenderSystem.getCompiledPipelineNullable(
                RIGID.pipeline, RenderPassLayouts.COLOR_DEPTH.subpass(0)) != null;
    }

    public static void register(RegisterRenderPipelinesEvent event) {
        for (var pass : values())
            for (int i = 0; i < pass.variants.length; ++i)
                event.registerStaticPipeline(pass.variants[i], i < 8 ? RenderPassLayouts.COLOR_DEPTH : EMISSION);
    }
}
