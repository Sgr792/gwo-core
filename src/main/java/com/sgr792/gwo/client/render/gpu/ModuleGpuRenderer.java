package com.sgr792.gwo.client.render.gpu;

import net.minecraft.client.renderer.rendertype.RenderTypes;

import com.sgr792.gwo.client.GltfModelCache;
import com.sgr792.gwo.client.render.context.GunRenderContext;
import com.sgr792.gwo.client.render.context.ModuleBonePose;
import net.minecraft.client.renderer.rendertype.RenderType;

/** Submits modular attachments through their shared buffered GPU path. */
public final class ModuleGpuRenderer {
    private ModuleGpuRenderer() {}

    public static boolean renderOpaque(String moduleId,
                                       GltfModelCache.BakedGltfModel model,
                                       GltfRenderMaterial material,
                                       GunRenderContext context,
                                       ModuleBonePose pose,
                                       BufferedGltfModelRenderer.BoneNameMatrixProvider matrices,
                                       BufferedGltfModelRenderer.BoneSegmentVisibility visible) {
        try (BufferedGltfModelRenderer.DrawSourceScope ignored =
                     BufferedGltfModelRenderer.drawSource("module:" + moduleId)) {
            if (model.hasNativePose()) return renderNative(model, material, context, pose, visible, false);
            return BufferedGltfModelRenderer.renderBoneMatrices(
                    model, material, context.poseStack().last().pose(), context.packedLight(),
                    matrices, visible);
        }
    }

    public static void renderTransparent(String moduleId,
                                         GltfModelCache.BakedGltfModel model,
                                         GltfRenderMaterial material,
                                         GunRenderContext context,
                                         BufferedGltfModelRenderer.BoneNameMatrixProvider matrices,
                                         BufferedGltfModelRenderer.BoneSegmentVisibility visible) {
        renderTransparent(moduleId, model, material, context, null, matrices, visible, false, false);
    }

    public static void renderTransparent(String moduleId, GltfModelCache.BakedGltfModel model,
                                         GltfRenderMaterial material, GunRenderContext context,
                                         ModuleBonePose pose,
                                         BufferedGltfModelRenderer.BoneNameMatrixProvider matrices,
                                         BufferedGltfModelRenderer.BoneSegmentVisibility visible,
                                         boolean weightedOnly, boolean modifyScreen) {
        if (model.hasNativePose()) {
            try (var ignored = BufferedGltfModelRenderer.drawSource("module_transparent:" + moduleId)) {
                renderNative(model, material, context, pose, visible, weightedOnly);
            }
            return;
        }
        boolean weighted = WeightedGltfMeshRenderer.renderMeshes(model, context, material,
                material.diffuse(), name -> visible.visible(name, name), matrices::matrix,
                (bone, mesh) -> !visible.visible(bone, mesh), modifyScreen);
        if (weightedOnly) return;
        try (BufferedGltfModelRenderer.DrawSourceScope ignored =
                     BufferedGltfModelRenderer.drawSource("module_transparent:" + moduleId)) {
            BufferedGltfModelRenderer.renderBoneMatrices(
                    model, material, context.poseStack().last().pose(), context.packedLight(),
                    matrices, (bone, mesh) -> visible.visible(bone, mesh)
                            && !(weighted && WeightedGltfMeshRenderer.deforms(model, mesh)),
                    RenderTypes.entityTranslucent(material.diffuse()));
        }
    }

    private static boolean renderNative(GltfModelCache.BakedGltfModel model, GltfRenderMaterial material,
                                        GunRenderContext context, ModuleBonePose pose,
                                        BufferedGltfModelRenderer.BoneSegmentVisibility visible,boolean weightedOnly) {
        var root = new org.joml.Matrix4f(context.poseStack().last().pose());
        if (pose != null && pose.sampler() != null) root.mul(pose.anchorCorrection());
        var nativePose = pose == null ? NativeModelDraw.get(model).restPose() : pose.nativePose();
        boolean rendered = BufferedGltfModelRenderer.renderNativeSurfaces(model, material, nativePose, root,
                context.packedLight(),(bone,mesh)->!weightedOnly||WeightedGltfMeshRenderer.deforms(model,mesh),visible);
        if (!rendered) throw new IllegalStateException("Native module shader route unavailable");
        return true;
    }
}
