package com.sgr792.gwo.client.render.fx;

import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.minecraft.client.Minecraft;

/** Copies only between equally sized attachments, without binding a global framebuffer. */
final class FlashlightFramebufferState {
    static TextureTarget capture(TextureTarget target, String label, boolean color) {
        var main = Minecraft.getInstance().gameRenderer.mainRenderTarget();
        if (target == null) target = new TextureTarget(label, main.width, main.height,
                GpuFormat.RGBA8_UNORM, GpuFormat.D32_FLOAT);
        target.copyDepthFrom(main);
        if (color) target.copyColorFrom(main);
        return target;
    }

    static TextureTarget captureHand(TextureTarget target, GpuTextureView view) {
        var texture = view.texture();
        int width = texture.getWidth(0), height = texture.getHeight(0);
        if (target == null) target = new TextureTarget("GWO hand light", width, height, null, GpuFormat.D32_FLOAT);
        RenderSystem.getDevice().createCommandEncoder().copyTextureToTexture(texture,
                target.getDepthTexture(), 0, 0, 0, 0, 0, width, height);
        return target;
    }
}
