package com.sgr792.gwo.client.render.fx;

import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.sgr792.gwo.client.render.gpu.BoneUniforms;
import java.nio.ByteBuffer;
import net.minecraft.client.Minecraft;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.lwjgl.system.MemoryStack;

final class FlashlightShader {
    private static final int SIZE = FlashlightBlockShadows.SIZE;
    private static final int STRIDE = 9 * 16;
    private static final FlashlightBlockShadows.MapData[] UPLOADED = new FlashlightBlockShadows.MapData[8];
    private static GpuTexture atlas;
    private static GpuTextureView view;

    static boolean draw(TextureTarget world, Matrix4f projection, FlashlightLightBudget lights,
                        int limit, int samples, GpuTextureView hand, TextureTarget material) {
        if (world == null || lights.size() == 0) return false;
        int count = Math.min(8, Math.min(limit, lights.size()));
        var maps = FlashlightBlockShadows.prepare(lights, count);
        var game = Minecraft.getInstance().gameRenderer;
        var camera = game.mainCamera();
        var inverse = new Quaternionf(camera.rotation()).conjugate();
        var device = RenderSystem.getDevice();
        var commands = device.createCommandEncoder();
        if (atlas == null) {
            atlas = device.createTexture("GWO block shadows", GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING,
                    GpuFormat.R32_FLOAT, SIZE, SIZE * 8, 1, 1);
            view = device.createTextureView(atlas);
        }
        for (int i = 0; i < count; i++) {
            if (maps[i] == null || maps[i] == UPLOADED[i]) continue;
            try (var stack = MemoryStack.stackPush()) {
                var pixels = stack.malloc(SIZE * SIZE * 4);
                pixels.asFloatBuffer().put(maps[i].depth());
                commands.writeToTexture(atlas, pixels, 0, 0, 0, i * SIZE, SIZE, SIZE);
            }
            UPLOADED[i] = maps[i];
        }
        var params = BoneUniforms.write(device, commands, 144 + 8 * STRIDE, b -> {
            new Matrix4f(projection).invert().get(0, b);
            projection.get(64, b);
            b.putInt(128, hand == null ? 0 : 1).putInt(132, material == null ? 0 : 1);
            b.putInt(136, count).putInt(140, samples);
            for (int i = 0; i < count; i++) {
                int base = 144 + STRIDE * i;
                var light = lights.get(i);
                var map = maps[i];
                vector(b, base, light.position());
                b.putFloat(base + 12, light.range());
                vector(b, base + 16, light.direction());
                b.putFloat(base + 28, light.intensity());
                b.putFloat(base + 32, (float) Math.cos(Math.toRadians(light.outer())));
                b.putFloat(base + 36, (float) Math.cos(Math.toRadians(light.inner())));
                b.putFloat(base + 48, ((light.color() >> 16) & 255) / 255f);
                b.putFloat(base + 52, ((light.color() >> 8) & 255) / 255f);
                b.putFloat(base + 56, (light.color() & 255) / 255f);
                b.putFloat(base + 64, light.hotspot()).putFloat(base + 68, light.softness()).putFloat(base + 72, light.falloff());
                if (map == null) continue;
                b.putFloat(base + 40, map.tangent()).putFloat(base + 44, 1);
                var delta = map.origin().subtract(camera.position());
                vector(b, base + 80, new Vector3f((float)delta.x, (float)delta.y, (float)delta.z).rotate(inverse));
                vector(b, base + 96, new Vector3f(map.forward()).rotate(inverse));
                vector(b, base + 112, new Vector3f(map.right()).rotate(inverse));
                vector(b, base + 128, new Vector3f(map.up()).rotate(inverse));
            }
        });
        PostPipeline.LIGHT.draw(game.mainRenderTarget().getColorTextureView(), params, world.getDepthTextureView(),
                world.getColorTextureView(), hand == null ? world.getDepthTextureView() : hand, view,
                (material == null ? world : material).getColorTextureView(),
                (material == null ? world : material).getDepthTextureView());
        return true;
    }

    private static void vector(ByteBuffer b, int offset, Vector3f v) {
        b.putFloat(offset, v.x).putFloat(offset + 4, v.y).putFloat(offset + 8, v.z);
    }

    static void reset() {
        if (view != null) view.close();
        if (atlas != null) atlas.close();
        view = null;
        atlas = null;
        java.util.Arrays.fill(UPLOADED, null);
        FlashlightBlockShadows.clear();
    }
}
