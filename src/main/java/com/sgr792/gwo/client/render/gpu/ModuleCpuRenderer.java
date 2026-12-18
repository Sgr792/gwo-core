package com.sgr792.gwo.client.render.gpu;

import net.minecraft.client.renderer.rendertype.RenderTypes;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.sgr792.gwo.client.GltfModelCache;
import com.sgr792.gwo.client.render.charm.PlayerAvatarSurfaceResolver;
import com.sgr792.gwo.client.render.context.GunRenderContext;
import com.sgr792.gwo.client.render.context.ModuleBonePose;
import com.sgr792.gwo.client.render.context.ModuleVisualState;
import com.sgr792.gwo.compat.IrisCompat;
import com.sgr792.gwo.content.GunDefinition;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.resources.Identifier;
import org.joml.Matrix4f;

/** Compatibility-path rendering for modular attachments. */
public final class ModuleCpuRenderer {
    private ModuleCpuRenderer() {}

    public static boolean renderOpaque(GunDefinition.ModuleDefinition module,
                                       GltfModelCache.BakedGltfModel model,
                                       Identifier texture,
                                       ModuleVisualState visualState,
                                       GunRenderContext context,
                                       ModuleBonePose bonePose,
                                       BiPredicate<String, String> visible) {
        if (model == null || model.boneMeshModel() == null) return false;
        VertexConsumer consumer = context.buffers().getBuffer(RenderTypes.entityCutout(texture));
        PoseStack poseStack = context.poseStack();
        boolean rendered = false;
        for (com.sgr792.gwo.client.model.bone.BoneMeshModel.Segment segment
                : model.boneMeshModel().renderableSegments()) {
            String boneName = segment.boneName();
            String meshName = segment.meshName();
            if (!visible.test(boneName, meshName)) continue;
            if (PlayerAvatarSurfaceResolver.surface(module, boneName, meshName)
                    != PlayerAvatarSurfaceResolver.Surface.NONE) continue;
            if (visualState != null && (visualState.transparent(boneName, meshName)
                    || visualState.sightOverlayMeshBone(boneName, model)
                    || visualState.sightOverlayMeshBone(meshName, model))) continue;
            com.sgr792.gwo.client.model.bone.BoneModelData bone =
                    model.boneMeshModel().bone(segment.boneId());
            GltfModelCache.NodeInfo nodeInfo = model.nodeInfo(boneName);
            Matrix4f boneMatrix = bonePose != null
                    ? bonePose.global(boneName)
                    : nodeInfo != null ? nodeInfo.globalTransform()
                    : bone == null ? new Matrix4f() : bone.bindGlobal();
            poseStack.pushPose();
            poseStack.mulPose(boneMatrix);
            PoseStack.Pose pose = poseStack.last();
            for (com.sgr792.gwo.client.model.bone.BoneVertex vertex : segment.vertices()) {
                consumer.addVertex(pose, vertex.x(), vertex.y(), vertex.z())
                        .setColor(255, 255, 255, 255)
                        .setUv(vertex.u(), vertex.v())
                        .setOverlay(context.packedOverlay())
                        .setLight(context.packedLight())
                        .setNormal(pose, vertex.normalX(), vertex.normalY(), vertex.normalZ());
            }
            poseStack.popPose();
            rendered |= !segment.vertices().isEmpty();
        }
        return rendered;
    }

    public static void renderTransparentFallback(GunDefinition.ModuleDefinition module,
                                                 GltfModelCache.BakedGltfModel model,
                                                 ModuleVisualState visualState,
                                                 GunRenderContext context, ModuleBonePose bonePose,
                                                 LensWeight lensWeight,
                                                 Predicate<String> visible) {
        for (ModuleVisualState.TransparentEntry entry : visualState.transparentEntries()) {
            if (visualState.scopeOpticalEntry(entry)) continue;
            GltfRenderMaterial material = entry.material(IrisCompat.isShaderPackInUse());
            if (material == null) continue;
            float weight = lensWeight.weight(entry);
            if (weight <= 0.001F) continue;
            material = material.withAlpha(material.alpha() * weight);
            RenderType renderType = RenderTypes.entityTranslucent(material.diffuse());
            boolean weighted = WeightedGltfMeshRenderer.renderMeshes(model, context, material, material.diffuse(),
                    name -> visible.test(name) && entry.matches(name, name),
                    name -> bonePose != null ? bonePose.global(name) : model.nodeInfo(name).globalTransform(),
                    (bone, mesh) -> !visible.test(bone),
                    BufferedGltfModelRenderer.renderPass() == com.sgr792.gwo.client.render.GwoRenderPass.MODIFY_SCREEN);
            for (GltfModelCache.NodeMesh nodeMesh : model.nodeMeshes()) {
                if (!visible.test(nodeMesh.nodeName())) continue;
                if (weighted && WeightedGltfMeshRenderer.deforms(nodeMesh)) continue;
                if (entry.matches(nodeMesh.nodeName(), nodeMesh.nodeName())) {
                    GltfCpuTriangleRenderer.render(nodeMesh.triangles(), renderType, context.poseStack(),
                            context.buffers(), context.packedLight(), context.packedOverlay());
                }
            }
        }
    }

    @FunctionalInterface
    public interface LensWeight {
        float weight(ModuleVisualState.TransparentEntry entry);
    }
}
