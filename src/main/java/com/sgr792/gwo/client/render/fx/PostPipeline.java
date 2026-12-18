package com.sgr792.gwo.client.render.fx;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.pipeline.*;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.minecraft.client.renderer.RenderPassLayouts;
import net.minecraft.client.renderer.pipeline.RenderPipelines;
import net.minecraft.resources.Identifier;
import net.neoforged.neoforge.client.event.RegisterRenderPipelinesEvent;

/** Single-color fullscreen passes. The source views are always distinct from the destination. */
public enum PostPipeline {
    LAYER("minecraft:core/blit_screen", BlendFunction.TRANSLUCENT_PREMULTIPLIED_ALPHA, null, "InSampler"),
    ICON("gwo:core/hud_weapon_silhouette_26", null, null, "InSampler"),
    FLASH("gwo:core/muzzle_flash_env_26", BlendFunction.LIGHTNING, "GwoFlash", "gdepth"),
    CONTRIBUTION("gwo:core/iris_gun_post_26", BlendFunction.LIGHTNING, null, "MuzzleLightContributionSampler"),
    THERMAL("gwo:core/thermal_lens_26", BlendFunction.TRANSLUCENT, "GwoThermal",
            "Sampler0", "Sampler1", "Sampler2", "Sampler3", "Sampler4", "Sampler5", "GwoLens"),
    LIGHT("gwo:core/flashlight_26", new BlendFunction(BlendFactor.ONE, BlendFactor.ONE, BlendFactor.ZERO,
            BlendFactor.ONE), "GwoLights", "DepthSampler", "SceneSampler", "HandDepthSampler",
            "BlockShadowSampler", "MaterialSampler", "MaterialDepthSampler");

    public final RenderPipeline pipeline;
    private final String block;
    private final String[] inputs;

    PostPipeline(String fragment, BlendFunction blend, String block, String... inputs) {
        this.block = block;
        this.inputs = inputs;
        var bindings = BindGroupLayout.builder();
        if (block != null) bindings.withUniform(block, UniformType.UNIFORM_BUFFER);
        for (String input : inputs) bindings.withUniform(input, UniformType.COMBINED_IMAGE_SAMPLER);
        pipeline = RenderPipeline.builder(RenderPipelines.GLOBALS_SNIPPET)
                .withLocation(Identifier.fromNamespaceAndPath("gwo", "pipeline/post_" + name().toLowerCase(java.util.Locale.ROOT)))
                .withVertexShader("core/screentriangle")
                .withFragmentShader(Identifier.parse(fragment))
                .withBindGroupLayout(bindings.build())
                .withColorTargetState(blend == null ? ColorTargetState.DEFAULT : new ColorTargetState(blend))
                .withPrimitiveTopology(PrimitiveTopology.TRIANGLES).build();
    }

    public static void register(RegisterRenderPipelinesEvent event) {
        for (var post : values()) event.registerStaticPipeline(post.pipeline, RenderPassLayouts.COLOR_ONLY);
    }

    public void draw(GpuTextureView destination, GpuBufferSlice params, GpuTextureView... textures) {
        if (textures.length != inputs.length || (params == null) != (block == null))
            throw new IllegalArgumentException("Wrong post inputs for " + name());
        var encoder = RenderSystem.getDevice().createCommandEncoder();
        try (var pass = encoder.createRenderPass(() -> "GWO " + name(), RenderPassLayouts.COLOR_ONLY, destination)) {
            pass.setPipeline(RenderSystem.getCompiledPipeline(pipeline, pass.activeSubpass()));
            RenderSystem.bindDefaultUniforms(pass);
            if (block != null) pass.setUniform(block, params);
            var sampler = RenderSystem.getSamplerCache().getClampToEdge(this == ICON ? FilterMode.LINEAR : FilterMode.NEAREST);
            for (int i = 0; i < inputs.length; i++) pass.setUniform(inputs[i], textures[i], sampler);
            pass.draw(3, 1, 0, 0);
        }
    }
}
