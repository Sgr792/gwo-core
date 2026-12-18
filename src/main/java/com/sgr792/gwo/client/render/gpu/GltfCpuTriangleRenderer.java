package com.sgr792.gwo.client.render.gpu;

import net.minecraft.client.renderer.rendertype.RenderTypes;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.sgr792.gwo.client.GltfModelCache;
import com.sgr792.gwo.client.render.GwoGeometryBatch;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.resources.Identifier;

/** Shared compatibility-path submission for decoded glTF triangles. */
public final class GltfCpuTriangleRenderer {
    private GltfCpuTriangleRenderer() {}

    public static void render(Iterable<GltfModelCache.Triangle> triangles, Identifier texture,
                              PoseStack poseStack, GwoGeometryBatch buffers,
                              int packedLight, int packedOverlay) {
        render(triangles, RenderTypes.entityCutout(texture), poseStack, buffers,
                packedLight, packedOverlay);
    }

    public static void render(Iterable<GltfModelCache.Triangle> triangles, RenderType renderType,
                              PoseStack poseStack, GwoGeometryBatch buffers,
                              int packedLight, int packedOverlay) {
        render(triangles, renderType, poseStack, buffers, packedLight, packedOverlay, 1.0F);
    }

    public static void render(Iterable<GltfModelCache.Triangle> triangles, RenderType renderType,
                              PoseStack poseStack, GwoGeometryBatch buffers,
                              int packedLight, int packedOverlay, float alpha) {
        render(triangles, renderType, poseStack, buffers, packedLight, packedOverlay,
                255, 255, 255, Math.round(Math.clamp(alpha, 0.0F, 1.0F) * 255.0F));
    }

    public static void render(Iterable<GltfModelCache.Triangle> triangles, RenderType renderType,
                              PoseStack poseStack, GwoGeometryBatch buffers,
                              int packedLight, int packedOverlay,
                              int red, int green, int blue, int alpha) {
        BufferedGltfModelRenderer.invalidateBatchAdjacency();
        VertexConsumer consumer = buffers.getBuffer(renderType);
        PoseStack.Pose pose = poseStack.last();
        for (GltfModelCache.Triangle triangle : triangles) {
            emit(consumer, pose, triangle.a(), packedLight, packedOverlay, red, green, blue, alpha);
            emit(consumer, pose, triangle.b(), packedLight, packedOverlay, red, green, blue, alpha);
            emit(consumer, pose, triangle.c(), packedLight, packedOverlay, red, green, blue, alpha);
            // Entity layers index quads. Collapse the fourth corner for a glTF triangle.
            if (renderType.primitiveTopology() == com.mojang.renderpearl.api.pipeline.PrimitiveTopology.QUADS)
                emit(consumer, pose, triangle.c(), packedLight, packedOverlay, red, green, blue, alpha);
        }
    }

    public static void emit(VertexConsumer consumer, PoseStack.Pose pose, GltfModelCache.Vertex vertex,
                            int packedLight, int packedOverlay) {
        emit(consumer, pose, vertex, packedLight, packedOverlay, 255, 255, 255, 255);
    }

    public static void emit(VertexConsumer consumer, PoseStack.Pose pose, GltfModelCache.Vertex vertex,
                            int packedLight, int packedOverlay,
                            int red, int green, int blue, int alpha) {
        consumer.addVertex(pose, vertex.position().x, vertex.position().y, vertex.position().z)
                .setColor(red, green, blue, alpha)
                .setUv(vertex.uv().x, vertex.uv().y)
                .setOverlay(packedOverlay)
                .setLight(packedLight)
                .setNormal(pose, vertex.normal().x, vertex.normal().y, vertex.normal().z);
    }
}
