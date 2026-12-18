package com.sgr792.gwo.client.render;

import com.mojang.blaze3d.pipeline.PipelineBuilder;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.sgr792.gwo.client.render.scope.OpticPipeline;
import net.minecraft.client.renderer.RenderPassLayouts;
import org.joml.Vector4f;

/** Partial overlap: none, front alone, both lenses, rear alone. */
final class OpticProbe {
    static void verify(GpuDevice device, PipelineBuilder builder, ShaderChecks source) throws Exception {
        try (var target = device.createTexture("GWO lens probe", GpuTexture.USAGE_RENDER_ATTACHMENT |
                GpuTexture.USAGE_COPY_SRC | GpuTexture.USAGE_COPY_DST, GpuFormat.RGBA8_UNORM, 64, 64, 1, 1);
             var view = device.createTextureView(target);
             var results = device.createBuffer(() -> "GWO lens coverage", GpuBuffer.USAGE_MAP_READ |
                     GpuBuffer.USAGE_COPY_DST, 64 * 64 * 4)) {
            var commands = device.createCommandEncoder();
            commands.clearColorTexture(target, new Vector4f());
            for (var mode : new OpticPipeline[]{OpticPipeline.FRONT, OpticPipeline.REAR}) {
                var left = mode == OpticPipeline.FRONT ? -0.75f : -0.25f;
                var vertices = OpticPipeline.quad(left, -.5f, left + 1, .5f, 0, 0, 1, 1);
                try (var program = builder.compilePipeline(mode.pipeline, RenderPassLayouts.COLOR_ONLY.subpass(0),
                            source).finishCompile();
                     var mesh = SkinProbe.upload(device, GpuBuffer.USAGE_VERTEX, 120, b -> b.asFloatBuffer().put(vertices));
                     var pass = commands.createRenderPass(() -> "GWO lens coverage", RenderPassLayouts.COLOR_ONLY, view)) {
                    pass.setPipeline(program);
                    pass.setVertexBuffer(0, mesh.slice());
                    pass.draw(6, 1, 0, 0);
                }
            }
            commands.copyTextureToBuffer(target, results, 0, 0);
            try (var fence = commands.createFence()) {
                commands.submit();
                if (!fence.awaitCompletion(10_000_000_000L)) throw new AssertionError("Lens readback timeout");
            }
            try (var read = results.map(true, false)) {
                for (int x = 0; x < 64; x++) {
                    int i = (32 * 64 + x) * 4;
                    int front = read.data().get(i) & 255, rear = read.data().get(i + 1) & 255;
                    if (front != (x >= 8 && x < 40 ? 255 : 0) || rear != (x >= 24 && x < 56 ? 255 : 0))
                        throw new AssertionError("Bad coverage at " + x + " front=" + front + " rear=" + rear);
                }
                System.out.println("PASS optic coverage 64 pixels, overlap [24,40)");
            }
        }
    }
}
