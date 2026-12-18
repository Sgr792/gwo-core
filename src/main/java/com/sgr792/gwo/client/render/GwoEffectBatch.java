package com.sgr792.gwo.client.render;

import com.mojang.blaze3d.ProjectionType;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.sgr792.gwo.client.render.gpu.BoneUniforms;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderPassLayouts;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import org.joml.Matrix4f;

/** Standalone pass outside the game's feature frame. Vertices are already in view space. */
public final class GwoEffectBatch {
    private GwoEffectBatch() {}

    public static void render(String name, Matrix4f projection, GpuTextureView color,
                              GpuTextureView depth, Consumer<GwoGeometryBatch> emit) {
        render(name, projection, ProjectionType.PERSPECTIVE, color, depth, emit);
    }

    public static void render(String name, Matrix4f projection, ProjectionType projectionType,
                              GpuTextureView color, GpuTextureView depth, Consumer<GwoGeometryBatch> emit) {
        var nodes = new SubmitNodeStorage();
        try (var batch = new GwoGeometryBatch(nodes)) {
            emit.accept(batch);
        }
        if (nodes.getSubmitsPerOrder().isEmpty()) return;

        var device = RenderSystem.getDevice();
        var view = RenderSystem.getModelViewStack();
        var previous = RenderSystem.getProjectionMatrixBuffer();
        var type = RenderSystem.getProjectionType();
        view.pushMatrix().identity();
        try {
            if (projection != null) {
                var slice = BoneUniforms.write(device, device.createCommandEncoder(), 64, b -> projection.get(0, b));
                RenderSystem.setProjectionMatrix(slice, projectionType);
            }
            var dispatcher = Minecraft.getInstance().gameRenderer.featureRenderDispatcher();
            try (var frame = dispatcher.prepareFrame(nodes);
                 var pass = device.createCommandEncoder().createRenderPass(
                         () -> name, RenderPassLayouts.COLOR_DEPTH, color, depth)) {
                RenderSystem.bindDefaultUniforms(pass);
                FeatureRenderDispatcher.renderAllFeatures(pass, frame);
            }
        } finally {
            view.popMatrix();
            if (projection != null) RenderSystem.setProjectionMatrix(previous, type);
        }
    }
}
