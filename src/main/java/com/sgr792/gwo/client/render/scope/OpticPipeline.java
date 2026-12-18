package com.sgr792.gwo.client.render.scope;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.pipeline.*;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.sgr792.gwo.client.render.gpu.BoneUniforms;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderPassLayouts;
import net.minecraft.client.renderer.pipeline.RenderPipelines;
import net.minecraft.resources.Identifier;
import net.neoforged.neoforge.client.event.RegisterRenderPipelinesEvent;

/** Lens triangles are already projected. Each mask pass owns one coverage channel. */
public enum OpticPipeline {
    FRONT(ColorTargetState.WRITE_RED), REAR(ColorTargetState.WRITE_GREEN), OVER(0), GLOW(0);

    public final RenderPipeline pipeline;
    OpticPipeline(int channel) {
        var id = Identifier.fromNamespaceAndPath("gwo", "core/optic_26");
        var builder = RenderPipeline.builder(RenderPipelines.GLOBALS_SNIPPET)
                .withLocation(Identifier.fromNamespaceAndPath("gwo", "pipeline/optic_" + name().toLowerCase(java.util.Locale.ROOT)))
                .withVertexShader(id).withFragmentShader(id).withVertexBinding(0, DefaultVertexFormat.POSITION_TEX)
                .withPrimitiveTopology(PrimitiveTopology.TRIANGLES).withCull(false);
        if (channel != 0) {
            builder.withShaderDefine("GWO_MASK").withColorTargetState(new ColorTargetState(Optional.empty(), channel));
        } else {
            builder.withBindGroupLayout(BindGroupLayout.builder()
                    .withUniform("GwoOptic", UniformType.UNIFORM_BUFFER)
                    .withUniform("Sampler0", UniformType.COMBINED_IMAGE_SAMPLER)
                    .withUniform("GwoLens", UniformType.COMBINED_IMAGE_SAMPLER).build())
                    .withColorTargetState(new ColorTargetState(name().equals("GLOW")
                            ? BlendFunction.LIGHTNING : BlendFunction.TRANSLUCENT));
        }
        pipeline = builder.build();
    }

    public static void register(RegisterRenderPipelinesEvent event) {
        for (var optic : values()) event.registerStaticPipeline(optic.pipeline, RenderPassLayouts.COLOR_ONLY);
    }

    public static float[] quad(float l, float b, float r, float t, float u0, float v0, float u1, float v1) {
        return new float[] {l,b,0,u0,v1, r,b,0,u1,v1, r,t,0,u1,v0,
                l,b,0,u0,v1, r,t,0,u1,v0, l,t,0,u0,v0};
    }

    public void mask(GpuTextureView destination, float[] points, int stride) {
        if (points.length % (3 * stride) != 0) throw new IllegalArgumentException("Incomplete lens triangles");
        float[] packed = new float[points.length / stride * 5];
        for (int i = 0, j = 0; i < points.length; i += stride, j += 5) {
            packed[j] = points[i];
            packed[j + 1] = points[i + 1];
        }
        draw(destination, packed, null, null, null);
    }

    public void overlay(float[] points, Identifier texture, float r, float g, float b, float a,
                        GpuTextureView overlap, float[] shadow) {
        var mc = Minecraft.getInstance();
        var device = RenderSystem.getDevice();
        var params = BoneUniforms.write(device, device.createCommandEncoder(), 48, data -> {
            data.putFloat(r).putFloat(g).putFloat(b).putFloat(a);
            if (shadow != null) for (float value : shadow) data.putFloat(value);
            data.putInt(36, shadow != null ? 1 : overlap != null ? 2 : 0);
        });
        var diffuse = mc.getTextureManager().getTexture(texture != null ? texture :
                Identifier.withDefaultNamespace("textures/misc/white.png")).textureView();
        draw(mc.gameRenderer.mainRenderTarget().getColorTextureView(), points, params,
                diffuse, overlap == null ? diffuse : overlap);
    }

    private void draw(GpuTextureView target, float[] points, GpuBufferSlice params,
                      GpuTextureView diffuse, GpuTextureView mask) {
        if (points.length == 0) return;
        if (points.length % 15 != 0) throw new IllegalArgumentException("Incomplete optic triangles");
        var encoder = RenderSystem.getDevice().createCommandEncoder();
        GpuBufferSlice vertices;
        try (var mapped = encoder.transientMemory().allocateGpuMapped(
                (long)points.length * 4, 4, GpuBuffer.USAGE_VERTEX)) {
            mapped.data().order(java.nio.ByteOrder.nativeOrder()).asFloatBuffer().put(points);
            vertices = mapped.slice();
        }
        try (var pass = encoder.createRenderPass(() -> "GWO optic " + name(), RenderPassLayouts.COLOR_ONLY, target)) {
            pass.setPipeline(RenderSystem.getCompiledPipeline(pipeline, pass.activeSubpass()));
            RenderSystem.bindDefaultUniforms(pass);
            if (params != null) {
                pass.setUniform("GwoOptic", params);
                pass.setUniform("Sampler0", diffuse, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
                pass.setUniform("GwoLens", mask, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
            }
            pass.setVertexBuffer(0, vertices);
            pass.draw(points.length / 5, 1, 0, 0);
        }
    }
}
