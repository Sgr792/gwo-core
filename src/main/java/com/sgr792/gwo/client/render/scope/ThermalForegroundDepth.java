package com.sgr792.gwo.client.render.scope;

import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.sgr792.gwo.client.render.HandProjection;
import java.nio.ByteBuffer;

/** Keep only the lens rectangle of the hand depth both before and after opaque geometry. */
final class ThermalForegroundDepth {
    private final TextureTarget[] targets = new TextureTarget[2];
    private int x, y, width, height, viewportWidth, viewportHeight;
    private boolean started, ready;

    void resetFrame() { started = ready = false; }

    void begin(ScopeStencilRenderer.Target target) {
        resetFrame();
        if (target == null) return;
        var depth = HandProjection.depth();
        int w = viewportWidth = depth.getWidth(0);
        int h = viewportHeight = depth.getHeight(0);
        if (w <= 0 || h <= 0) return;
        x = y = 0;
        width = w;
        height = h;
        // Protected oculars submit their stencil natively. For ordinary assets copy
        // only the lens footprint, with a one-pixel margin for rasterization.
        float[] vertices = target.projectedVertices();
        if (vertices != null) {
            float left = 1, right = -1, bottom = 1, top = -1;
            for (int i = 0; i + 2 < vertices.length; i += 3) {
                left = Math.min(left, vertices[i]);
                right = Math.max(right, vertices[i]);
                bottom = Math.min(bottom, vertices[i + 1]);
                top = Math.max(top, vertices[i + 1]);
            }
            if (left > right || bottom > top || left > 1 || right < -1 || bottom > 1 || top < -1) return;
            x = Math.max(0, (int) Math.floor((Math.max(-1, left) + 1) * 0.5 * w) - 1);
            y = Math.max(0, (int) Math.floor((Math.max(-1, bottom) + 1) * 0.5 * h) - 1);
            width = Math.min(w, (int) Math.ceil((Math.min(1, right) + 1) * 0.5 * w) + 1) - x;
            height = Math.min(h, (int) Math.ceil((Math.min(1, top) + 1) * 0.5 * h) + 1) - y;
        }
        if (width <= 0 || height <= 0) return;
        copy(0);
        started = true;
    }

    void finish() {
        if (!started || ready) return;
        copy(1);
        ready = true;
    }

    private void copy(int slot) {
        var target = targets[slot];
        if (target == null || target.width < width || target.height < height) {
            if (target != null) target.destroyBuffers();
            targets[slot] = target = new TextureTarget("GWO foreground " + slot, width, height, null, GpuFormat.D32_FLOAT);
        }
        RenderSystem.getDevice().createCommandEncoder().copyTextureToTexture(
                HandProjection.depth().texture(), target.getDepthTexture(), 0, 0, 0, x, y, width, height);
    }

    void region(ByteBuffer b) {
        if (ready) b.putFloat(0, viewportWidth).putFloat(4, viewportHeight).putFloat(8, x).putFloat(12, y);
    }

    com.mojang.renderpearl.api.textures.GpuTextureView depth(int i, TextureTarget fallback) {
        return (ready ? targets[i] : fallback).getDepthTextureView();
    }

    void close() {
        resetFrame();
        for (int i = 0; i < targets.length; i++) {
            if (targets[i] != null) targets[i].destroyBuffers();
            targets[i] = null;
        }
    }
}
