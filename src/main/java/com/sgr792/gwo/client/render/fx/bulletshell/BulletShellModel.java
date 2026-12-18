package com.sgr792.gwo.client.render.fx.bulletshell;

import net.minecraft.client.renderer.rendertype.RenderTypes;

import com.sgr792.gwo.client.render.gpu.GltfCpuTriangleRenderer;
import com.mojang.blaze3d.vertex.PoseStack;
import com.sgr792.gwo.client.GltfModelCache;
import com.sgr792.gwo.client.render.direct.DirectRendererGuard;
import com.sgr792.gwo.client.render.gpu.BufferedGltfModelRenderer;
import com.sgr792.gwo.client.render.gpu.GltfRenderMaterial;
import com.sgr792.gwo.client.render.gpu.GwoFirstPersonDirectRenderer;
import java.util.HashMap;
import java.util.Map;
import java.util.List;
import com.sgr792.gwo.client.model.bone.BoneMeshModel;
import com.sgr792.gwo.client.render.GwoGeometryBatch;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;
import org.joml.Matrix4f;

public final class BulletShellModel {
    private static final int MAX_INSTANCES = 20;
    private static final Matrix4f IDENTITY = new Matrix4f();
    private static final BufferedGltfModelRenderer.BoneNameVisibility ALL_VISIBLE = ignored -> true;
    private static final Map<Identifier, BulletShellModel> CACHE = new HashMap<>();
    private static final Map<PartKey, BulletShellModel> PART_CACHE = new HashMap<>();

    private final Identifier modelId;
    private final GltfModelCache.BakedGltfModel model;
    private final BoneMeshModel part;
    private final String nativePartBone;
    private final Matrix4f[] instancePoses = new Matrix4f[MAX_INSTANCES];
    private final GltfRenderMaterial[] instanceMaterials = new GltfRenderMaterial[MAX_INSTANCES];
    private final PoseStack fallbackPose = new PoseStack();
    private final BufferedGltfModelRenderer.BoneNameMatrixProvider nodeMatrixProvider = this::nodeMatrix;
    private int instanceCount;

    private BulletShellModel(Identifier modelId) {
        this(modelId, null);
    }

    private BulletShellModel(Identifier modelId, String sourceBone) {
        this.modelId = modelId;
        this.model = GltfModelCache.get(modelId);
        var bone = sourceBone == null || model == null || model.boneMeshModel() == null
                ? null : model.boneMeshModel().bone(sourceBone);
        this.nativePartBone = model != null && model.hasNativePose() ? sourceBone : null;
        this.part = sourceBone == null || nativePartBone != null ? null
                : bone == null ? new BoneMeshModel(null, List.of())
                : new BoneMeshModel(bone, List.of(bone));
        for (int i = 0; i < instancePoses.length; i++) {
            instancePoses[i] = new Matrix4f();
        }
    }

    public static BulletShellModel get(Identifier modelId) {
        if (modelId == null) return null;
        return CACHE.computeIfAbsent(modelId, BulletShellModel::new);
    }

    public static void clear() {
        CACHE.clear();
        PART_CACHE.clear();
    }

    public static BulletShellModel get(Identifier modelId, String sourceBone) {
        if (modelId == null || sourceBone == null || sourceBone.isBlank()) return null;
        return PART_CACHE.computeIfAbsent(new PartKey(modelId, sourceBone),
                key -> new BulletShellModel(key.model(), key.bone()));
    }

    private record PartKey(Identifier model, String bone) {}

    public Identifier modelId() {
        return modelId;
    }

    public boolean valid() {
        return model != null && !model.isEmpty() && (part == null || !part.isEmpty())
                && (nativePartBone == null || model.boneMeshModel().renderableSegments().stream().anyMatch(
                segment -> nativePartBone.equals(segment.boneName()) && !model.nativeDeformingMeshes().contains(segment.meshName())));
    }

    public void addInstance(Matrix4f pose, GltfRenderMaterial material) {
        if (!valid() || pose == null || material == null || material.diffuse() == null
                || instanceCount >= instancePoses.length) return;
        instancePoses[instanceCount].set(pose);
        instanceMaterials[instanceCount] = material;
        instanceCount++;
    }

    public void renderInstances(GwoGeometryBatch buffers, int packedLight) {
        if (instanceCount == 0) return;
        try {
            if (instanceCount > 1 && !model.hasNativePose() && DirectRendererGuard.active() && sameMaterial()) {
                BoneMeshModel mesh = part == null ? model.boneMeshModel() : part;
                if (GwoFirstPersonDirectRenderer.renderDetachedModels(this, mesh, instanceMaterials[0],
                        instancePoses, instanceCount, part == null ? this::nodeMatrix : ignored -> IDENTITY,
                        packedLight)) return;
            }
            for (int i = 0; i < instanceCount; i++) {
                render(instancePoses[i], buffers, instanceMaterials[i], packedLight);
            }
        } finally {
            for (int i = 0; i < instanceCount; i++) {
                instanceMaterials[i] = null;
            }
            instanceCount = 0;
        }
    }

    private boolean sameMaterial() {
        for (int i = 1; i < instanceCount; i++) {
            if (instanceMaterials[i] != instanceMaterials[0]) return false;
        }
        return true;
    }

    private void render(Matrix4f poseMatrix, GwoGeometryBatch buffers, GltfRenderMaterial material, int packedLight) {
        if (!valid() || material == null || material.diffuse() == null) return;
        if (part != null) {
            renderPart(poseMatrix, buffers, material, packedLight);
            return;
        }
        if (model.hasNativePose()) {
            if (DirectRendererGuard.active()) {
                GwoFirstPersonDirectRenderer.renderDetachedNativeModel(model, material, poseMatrix, packedLight, nativePartBone);
            } else {
                try (BufferedGltfModelRenderer.DrawSourceScope ignored = BufferedGltfModelRenderer.drawSource("shell")) {
                    BufferedGltfModelRenderer.renderNativeRest(model, material, poseMatrix, packedLight, nativePartBone);
                }
            }
            return;
        }
        if (model.boneMeshModel() != null
                && DirectRendererGuard.active()
                && GwoFirstPersonDirectRenderer.renderDetachedModel(this, model.boneMeshModel(),
                material, poseMatrix, this::nodeMatrix, packedLight)) {
            return;
        }
        // Detached shells are an FX pass, but they still execute while the first-person
        // backend scope is active. If the direct draw above cannot handle this model,
        // use CPU vertices instead of re-entering the buffered GLB submitter.
        if (model.boneMeshModel() != null
                && !DirectRendererGuard.active()) {
            try (BufferedGltfModelRenderer.DrawSourceScope ignored = BufferedGltfModelRenderer.drawSource("shell")) {
                if (BufferedGltfModelRenderer.renderBoneMatrices(model, material,
                        poseMatrix, packedLight,
                        nodeMatrixProvider, ALL_VISIBLE)) {
                    return;
                }
            }
        }
        var consumer = buffers.getBuffer(RenderTypes.entityCutout(material.diffuse()));
        fallbackPose.last().pose().set(poseMatrix);
        PoseStack.Pose pose = fallbackPose.last();
        for (GltfModelCache.Triangle triangle : model.triangles()) {
            GltfCpuTriangleRenderer.emit(consumer, pose, triangle.a(), packedLight, OverlayTexture.NO_OVERLAY);
            GltfCpuTriangleRenderer.emit(consumer, pose, triangle.b(), packedLight, OverlayTexture.NO_OVERLAY);
            GltfCpuTriangleRenderer.emit(consumer, pose, triangle.c(), packedLight, OverlayTexture.NO_OVERLAY);
        }
    }

    private Matrix4f nodeMatrix(String boneName) {
        GltfModelCache.NodeInfo info = model.nodeInfo(boneName);
        return info == null ? IDENTITY : info.globalTransform();
    }

    private void renderPart(Matrix4f poseMatrix, GwoGeometryBatch buffers,
                            GltfRenderMaterial material, int packedLight) {
        if (DirectRendererGuard.active() && GwoFirstPersonDirectRenderer.renderDetachedModel(
                this, part, material, poseMatrix, ignored -> IDENTITY, packedLight)) return;
        if (!DirectRendererGuard.active() && BufferedGltfModelRenderer.renderBoneMeshModel(
                this, part, material, poseMatrix, packedLight, ignored -> IDENTITY,
                (bone, mesh) -> true, RenderTypes.entityCutout(material.diffuse()))) return;
        var consumer = buffers.getBuffer(RenderTypes.entityCutout(material.diffuse()));
        fallbackPose.last().pose().set(poseMatrix);
        poseMatrix.normal(fallbackPose.last().normal());
        for (var segment : part.renderableSegments()) {
            for (var vertex : segment.vertices()) {
                consumer.addVertex(fallbackPose.last(), vertex.x(), vertex.y(), vertex.z())
                        .setColor(255, 255, 255, 255).setUv(vertex.u(), vertex.v())
                        .setOverlay(OverlayTexture.NO_OVERLAY).setLight(packedLight)
                        .setNormal(fallbackPose.last(), vertex.normalX(), vertex.normalY(), vertex.normalZ());
            }
        }
    }

}
