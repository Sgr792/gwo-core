package com.sgr792.gwo.client.render;

import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.minecraft.client.Minecraft;

/** RenderPearl owns the attachment layout. Never mutate a framebuffer supplied by a shader pack. */
public final class IrisExtendRT {
    private static TextureTarget target;
    private static boolean dirty;
    private IrisExtendRT() {}

    public static void beginFrame() {
        dirty = false;
        if (target != null && (!com.sgr792.gwo.compat.IrisCompat.isShaderPackInUse()
                || Minecraft.getInstance().level == null)) clear();
    }

    public static GpuTextureView acquire() {
        var main = Minecraft.getInstance().gameRenderer.mainRenderTarget();
        if (target == null || target.width != main.width || target.height != main.height) {
            clear();
            target = new TextureTarget("GWO HDR emission", main.width, main.height, GpuFormat.RGBA16_FLOAT, null);
        }
        if (!dirty) {
            RenderSystem.getDevice().createCommandEncoder().clearColorTexture(target.getColorTexture(), new org.joml.Vector4f(0.0F));
            dirty = true;
        }
        return target.getColorTextureView();
    }

    public static GpuTextureView consume() {
        if (!dirty) return null;
        dirty = false;
        return target.getColorTextureView();
    }

    public static void clear() {
        if (target != null) target.destroyBuffers();
        target = null;
        dirty = false;
    }
}
