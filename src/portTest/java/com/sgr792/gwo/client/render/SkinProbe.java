package com.sgr792.gwo.client.render;

import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline;
import com.mojang.renderpearl.api.textures.*;
import com.sgr792.gwo.client.render.gpu.BonePipeline;
import com.sgr792.gwo.client.render.gpu.BoneUniforms;
import com.sgr792.gwo.client.render.gpu.BoneMeshUpload;
import com.mojang.blaze3d.vertex.*;
import java.nio.ByteBuffer;
import java.util.Optional;
import java.util.OptionalDouble;
import net.minecraft.client.renderer.RenderPassLayouts;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.lwjgl.system.MemoryUtil;

/** Draws an asymmetric skin fixture and reads the actual color attachment after a fence. */
final class SkinProbe {
    private static final int SIZE = 64;
    private static final int PIXEL_BYTES = SIZE * SIZE * 4;

    static GpuBuffer upload(GpuDevice device, int usage, int size,
                                    java.util.function.Consumer<ByteBuffer> fill) {
        ByteBuffer data = MemoryUtil.memCalloc(size);
        try {
            fill.accept(data);
            data.rewind();
            return device.createBuffer(() -> "GWO test data", usage, data);
        } finally {
            MemoryUtil.memFree(data);
        }
    }

    private static GpuBuffer uniform(GpuDevice device, int bytes, java.util.function.Consumer<ByteBuffer> fill) {
        return upload(device, GpuBuffer.USAGE_UNIFORM, bytes, fill);
    }

    private static void vertex(BufferBuilder out, float x, float y) {
        out.addVertex(x, y, .5f).setColor(255, 0, 0, 255).setUv(.5f, .5f)
                .setUv1(0, 0).setLight(0x00f000f0).setNormal(0, 0, 1);
    }

    private static GpuBuffer mesh(GpuDevice device) {
        try (var bytes = new ByteBufferBuilder(432)) {
            var b = BoneMeshUpload.builder(bytes);
            vertex(b, -.87f, -.4f);
            vertex(b, -.13f, -.4f);
            vertex(b, -.5f, .4f);
            // Hidden triangle between two visible spans. The second span contains two triangles.
            vertex(b, -.10f, -.2f);
            vertex(b, .10f, -.2f);
            vertex(b, 0, .2f);
            for (float y : new float[] {-.625f, .625f}) {
                vertex(b, -.7f, y - .16f);
                vertex(b, -.3f, y - .16f);
                vertex(b, -.5f, y + .16f);
            }
            return BoneMeshUpload.upload(device, b, 12);
        }
    }

    static void verify(GpuDevice device, CompiledRenderPipeline pipeline, BonePipeline mode) {
        final int vertexBytes = mode.pipeline.getVertexFormatBinding(0).getVertexSize();
        if (vertexBytes != 36) throw new AssertionError("Unexpected entity stride " + vertexBytes);
        try (var color = device.createTexture("GWO test color", GpuTexture.USAGE_RENDER_ATTACHMENT | GpuTexture.USAGE_COPY_SRC,
                    GpuFormat.RGBA8_UNORM, SIZE, SIZE, 1, 1);
             var depth = device.createTexture("GWO test depth", GpuTexture.USAGE_RENDER_ATTACHMENT,
                    GpuFormat.D32_FLOAT, SIZE, SIZE, 1, 1);
             var colorView = device.createTextureView(color);
             var depthView = device.createTextureView(depth);
             var white = device.createTexture("GWO test white", GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_COPY_DST,
                    GpuFormat.RGBA8_UNORM, 1, 1, 1, 1);
             var whiteView = device.createTextureView(white);
             var sampler = device.createSampler(AddressMode.CLAMP_TO_EDGE, AddressMode.CLAMP_TO_EDGE,
                    FilterMode.NEAREST, FilterMode.NEAREST, 1, OptionalDouble.empty());
             var readback = device.createBuffer(() -> "GWO pixels", GpuBuffer.USAGE_COPY_DST | GpuBuffer.USAGE_MAP_READ, PIXEL_BYTES);
             var projection = uniform(device, 64, b -> new Matrix4f().get(0, b));
             var matrices = uniform(device, 160, b -> {
                 new Matrix4f().get(0, b);
                 new Matrix4f().get(64, b);
                 new Vector4f(1).get(128, b);
             });
             var fog = uniform(device, 48, b -> new Vector4f(5, 10, 5, 10).get(16, b));
             var lighting = uniform(device, 32, b -> b.putFloat(8, 1).putFloat(24, 1));
             var palette = uniform(device, 256 * 128, b ->
                    b.asFloatBuffer().put(com.sgr792.gwo.client.render.gpu.SkinningChecks.joints()));
             var vertices = mesh(device);
             var skin = upload(device, GpuBuffer.USAGE_VERTEX, 384, b -> {
                 for (int i = 0; i < 12; i++) {
                     new Vector4f(0, 1, 0, 0).get(i*32, b);
                     new Vector4f(.25f, .75f, 0, 0).get(i*32+16, b);
                 }
             })) {
            com.sgr792.gwo.client.render.gpu.SkinningChecks.geometry(vertices, mode.weighted ? skin : null);
            var commands = device.createCommandEncoder();
            var params = BoneUniforms.write(device, commands, BoneUniforms.DRAW_BYTES,
                    b -> BoneUniforms.draw(b, new Matrix4f(), 0, false, mode.weighted, 0, 0, 2, 0, 1));
            var material = BoneUniforms.write(device, commands, BoneUniforms.MATERIAL_BYTES,
                    b -> BoneUniforms.material(b, false, false, false, false, false, false, true,
                            0, 0, 0, 0, 0, -1, mode.translucent ? .5f : 1));
            var surface = BoneUniforms.write(device, commands, BoneUniforms.SURFACE_BYTES, b -> b.putInt(0, 0));
            var pixel = MemoryUtil.memAlloc(4);
            try {
                commands.writeToTexture(white, pixel.putInt(0, -1), 0, 0, 0, 0, 1, 1);
            } finally {
                MemoryUtil.memFree(pixel);
            }
            try (var pass = commands.createRenderPass(() -> "GWO skin", RenderPassLayouts.COLOR_DEPTH,
                    colorView, Optional.of(new Vector4f()), depthView, OptionalDouble.of(0))) {
                pass.setPipeline(pipeline);
                pass.setUniform("Projection", projection);
                pass.setUniform("DynamicTransforms", matrices);
                pass.setUniform("Fog", fog);
                pass.setUniform("Lighting", lighting);
                pass.setUniform("GwoDraw", params);
                pass.setUniform("GwoMaterial", material);
                pass.setUniform("GwoSurface", surface);
                pass.setUniform("GwoBoneUBO", palette);
                for (int i = 0; i <= 6; i++) pass.setUniform("Sampler" + i, whiteView, sampler);
                for (String name : new String[] {"GwoSurfaceMask", "GwoSurfaceLayer1", "GwoSurfaceLayer2", "GwoLens"})
                    pass.setUniform(name, whiteView, sampler);
                pass.setVertexBuffer(0, vertices.slice());
                if (mode.weighted) pass.setVertexBuffer(1, skin.slice());
                com.sgr792.gwo.client.render.gpu.SkinningChecks.drawSeparated(pass,
                        device.getDeviceInfo().features().multiDrawDirectSeparate());
            }
            commands.copyTextureToBuffer(color, readback, 0, 0);
            try (var fence = commands.createFence()) {
                commands.submit();
                if (!fence.awaitCompletion(10_000_000_000L)) throw new AssertionError("GPU timeout");
            }
            try (var mapped = readback.map(true, false)) {
                int left = mapped.data().get((SIZE * 32 + 16) * 4) & 255;
                int right = mapped.data().get((SIZE * 32 + 40) * 4) & 255;
                int expected = mode.translucent ? 128 : 255;
                if (Math.abs((mode.weighted ? right : left) - expected) > 1 || (mode.weighted ? left : right) != 0)
                    throw new AssertionError(mode + " incorrect red pixels " + left + " / " + right);
                int x = mode.weighted ? 40 : 16;
                int hidden = mapped.data().get((SIZE * 32 + x + 16) * 4) & 255;
                int top = mapped.data().get((SIZE * 12 + x) * 4) & 255;
                int bottom = mapped.data().get((SIZE * 52 + x) * 4) & 255;
                if (hidden != 0 || Math.abs(top - expected) > 1 || Math.abs(bottom - expected) > 1)
                    throw new AssertionError(mode + " invalid ranges " + hidden + " / " + top + " / " + bottom);
                System.out.printf("PASS draw %s left=%d right=%d gap=%d top=%d bottom=%d multiDraw=%s%n",
                        mode, left, right, hidden, top, bottom, device.getDeviceInfo().features().multiDrawDirectSeparate());
            }
        }
    }
}
