package com.sgr792.gwo.client.render;

import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.Projection;
import org.joml.Matrix4f;

/** Matches GameRenderer.render3dHud, including reverse Z and the active device clip range. */
public final class HandProjection {
    private HandProjection() {}

    private static GpuTextureView handDepth;

    public static GpuTextureView setDepth(GpuTextureView depth) {
        var previous = handDepth;
        handDepth = depth;
        return previous;
    }

    public static GpuTextureView depth() {
        return handDepth != null ? handDepth :
                Minecraft.getInstance().gameRenderer.mainRenderTarget().getDepthTextureView();
    }

    public static Matrix4f matrix() {
        var state = Minecraft.getInstance().gameRenderer.gameRenderState();
        var camera = state.levelRenderState.cameraRenderState;
        var window = state.windowRenderState;
        var projection = new Projection();
        projection.setupPerspective(0.05F, camera.depthFar, camera.hudFov, window.width, window.height);
        return projection.getMatrix(new Matrix4f());
    }
}
