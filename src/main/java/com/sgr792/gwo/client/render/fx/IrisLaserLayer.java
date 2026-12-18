package com.sgr792.gwo.client.render.fx;

import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.sgr792.gwo.client.runtime.RuntimeBonePoseCache;
import com.sgr792.gwo.compat.IrisCompat;
import net.minecraft.client.Minecraft;

/** Owns just the accumulated color. Each pass borrows its caller's current depth view. */
public final class IrisLaserLayer {
    private static TextureTarget layer;
    private static long frame = Long.MIN_VALUE;
    private static boolean pending, capturing;

    private IrisLaserLayer() {}

    public static boolean capturing() { return capturing; }

    public static Capture begin() {
        if (capturing || !IrisCompat.isShaderPackInUse() || IrisCompat.isRenderingShadowPass()) return null;
        var target = Minecraft.getInstance().gameRenderer.mainRenderTarget();
        if (layer == null || layer.width != target.width || layer.height != target.height) {
            destroy();
            layer = new TextureTarget("GWO late effects", target.width, target.height, GpuFormat.RGBA8_UNORM, null);
        }
        long current = RuntimeBonePoseCache.frameIndex();
        if (frame != current || !pending) {
            RenderSystem.getDevice().createCommandEncoder().clearColorTexture(layer.getColorTexture(), new org.joml.Vector4f(0.0F));
            frame = current;
        }
        pending = capturing = true;
        return new Capture(layer.getColorTextureView());
    }

    public static void composite() {
        if (!pending || capturing) return;
        pending = false;
        if (frame != RuntimeBonePoseCache.frameIndex() || !IrisCompat.isShaderPackInUse()
                || IrisCompat.isRenderingShadowPass()) return;
        var target = Minecraft.getInstance().gameRenderer.mainRenderTarget();
        PostPipeline.LAYER.draw(target.getColorTextureView(), null, layer.getColorTextureView());
    }

    public static void destroy() {
        if (layer != null) layer.destroyBuffers();
        layer = null;
        pending = capturing = false;
        frame = Long.MIN_VALUE;
    }

    public static final class Capture implements AutoCloseable {
        private final GpuTextureView color;
        private Capture(GpuTextureView color) { this.color = color; }
        public GpuTextureView color() { return color; }
        @Override public void close() { capturing = false; }
    }
}
