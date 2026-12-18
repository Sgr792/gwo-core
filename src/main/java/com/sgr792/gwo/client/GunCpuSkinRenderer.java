package com.sgr792.gwo.client;

import static com.sgr792.gwo.client.render.context.GunDisplayContext.isFirstPerson;

import com.sgr792.gwo.client.GunBoneVisibilityPolicy.VisibilityContext;
import com.sgr792.gwo.client.animation.AnimationPose;
import com.sgr792.gwo.client.jme.JmeBonePoseSampler;
import com.sgr792.gwo.client.render.context.GunSlotVisibilityState;
import com.sgr792.gwo.client.render.gpu.GltfCpuTriangleRenderer;
import com.sgr792.gwo.client.runtime.ClientModuleTreeCache;
import com.sgr792.gwo.content.GunDefinition;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.sgr792.gwo.client.render.GwoGeometryBatch;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.world.item.ItemDisplayContext;
import java.util.HashMap;
import java.util.Map;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** Existing CPU skinning implementation; route selection remains with the renderer. */
final class GunCpuSkinRenderer {
    private GunCpuSkinRenderer() {}

    static void renderSkinnedTriangles(ClientModuleTreeCache.Snapshot moduleSnapshot, int ammo,
                                               GltfModelCache.NodeMesh nodeMesh,
                                               GltfModelCache.BakedGltfModel model, GunDefinition definition,
                                               GltfModelCache.Skin skin,
                                               AnimationPose animation,
                                               JmeBonePoseSampler sampler,
                                               ItemDisplayContext context,
                                               Map<String, Boolean> hiddenBoneCache,
                                               PoseStack poseStack,
                                               GwoGeometryBatch buffers, int packedLight, int packedOverlay,
                                               RenderType renderType,
                                               com.sgr792.gwo.client.runtime.ReloadMagazineVisual reloadMagazine) {
        VertexConsumer consumer = buffers.getBuffer(renderType);
        PoseStack.Pose pose = poseStack.last();
        Matrix4f meshGlobal = new Matrix4f(nodeMesh.globalTransform());
        Matrix4f inverseMeshGlobal = new Matrix4f(meshGlobal).invert();
        GunDefinition.AnimationVisibility visibilityRules = definition.animationVisibility();
        VisibilityContext visibility = new VisibilityContext(
                visibilityRules, definition.gunBoneVisibility(), GunBoneVisibilityPolicy.occupiedSlots(moduleSnapshot),
                GunSlotVisibilityState.of(definition.gunBoneVisibility(), GunBoneVisibilityPolicy.occupiedSlots(moduleSnapshot)),
                model, skin, ammo, animation, sampler, hiddenBoneCache, isFirstPerson(context), reloadMagazine);
        Map<Integer, Matrix4f> jointMatrices = new HashMap<>();
        for (GltfModelCache.Triangle triangle : nodeMesh.triangles()) {
            if (GunBoneVisibilityPolicy.mixedRigidTriangle(visibilityRules, triangle)) {
                continue;
            }
            if (GunBoneVisibilityPolicy.hiddenByBoneRule(triangle, visibility) && !visibilityRules.scaleHiddenBonesToZero()) {
                continue;
            }
            GltfModelCache.Vertex a = skinnedVertex(triangle.a(), meshGlobal, inverseMeshGlobal, skin,
                    visibility, jointMatrices);
            GltfModelCache.Vertex b = skinnedVertex(triangle.b(), meshGlobal, inverseMeshGlobal, skin,
                    visibility, jointMatrices);
            GltfModelCache.Vertex c = skinnedVertex(triangle.c(), meshGlobal, inverseMeshGlobal, skin,
                    visibility, jointMatrices);
            if (GunBoneVisibilityPolicy.hiddenByAnimation(visibilityRules, triangle, a, b, c)) continue;
            GltfCpuTriangleRenderer.emit(consumer, pose, a, packedLight, packedOverlay);
            GltfCpuTriangleRenderer.emit(consumer, pose, b, packedLight, packedOverlay);
            GltfCpuTriangleRenderer.emit(consumer, pose, c, packedLight, packedOverlay);
            // Entity layers index quads. Collapse the fourth corner for a glTF triangle.
            if (renderType.primitiveTopology() == com.mojang.renderpearl.api.pipeline.PrimitiveTopology.QUADS)
                GltfCpuTriangleRenderer.emit(consumer, pose, c, packedLight, packedOverlay);
        }
    }

    static GltfModelCache.Vertex skinnedVertex(GltfModelCache.Vertex vertex,
                                                       Matrix4f meshGlobal, Matrix4f inverseMeshGlobal,
                                                       GltfModelCache.Skin skin,
                                                       VisibilityContext visibility,
                                                       Map<Integer, Matrix4f> jointMatrices) {
        Vector3f blended = new Vector3f();
        float total = 0.0F;
        for (int i = 0; i < 4; i++) {
            float weight = vertex.weights()[i];
            if (weight <= 0.0F) continue;
            int jointIndex = vertex.joints()[i];
            if (jointIndex < 0 || jointIndex >= skin.joints().size()) continue;
            if (jointIndex >= skin.inverseBindMatrices().size()) continue;
            Vector3f transformed = new Vector3f(vertex.localPosition());
            jointMatrix(jointIndex, inverseMeshGlobal, skin, visibility, jointMatrices).transformPosition(transformed);
            blended.fma(weight, transformed);
            total += weight;
        }
        if (total <= 0.0F) return vertex;
        if (Math.abs(total - 1.0F) > 0.001F) blended.div(total);
        meshGlobal.transformPosition(blended);
        return new GltfModelCache.Vertex(blended, vertex.localPosition(), vertex.normal(), vertex.uv(),
                vertex.joints(), vertex.weights(), vertex.dominantJoint());
    }

    private static Matrix4f jointMatrix(int jointIndex, Matrix4f inverseMeshGlobal,
                                        GltfModelCache.Skin skin,
                                        VisibilityContext visibility, Map<Integer, Matrix4f> jointMatrices) {
        return jointMatrices.computeIfAbsent(jointIndex, index -> {
            String jointName = skin.joints().get(index);
            return new Matrix4f(inverseMeshGlobal)
                    .mul(visibility.sampler().global(jointName, boneName -> GunBoneVisibilityPolicy.shouldScaleBoneToZero(boneName, visibility)))
                    .mul(skin.inverseBindMatrices().get(index));
        });
    }

}
