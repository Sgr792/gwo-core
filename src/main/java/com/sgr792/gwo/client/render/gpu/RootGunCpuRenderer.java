package com.sgr792.gwo.client.render.gpu;

import net.minecraft.client.renderer.rendertype.RenderTypes;

import com.mojang.blaze3d.vertex.PoseStack;
import com.sgr792.gwo.client.GltfModelCache;
import com.sgr792.gwo.client.arm.SkinnedPlayerArmRenderer;
import com.sgr792.gwo.client.animation.AnimationPose;
import com.sgr792.gwo.client.render.context.GunRenderContext;
import net.minecraft.client.renderer.rendertype.RenderType;

/** Selects and submits the receiver/root model through the CPU compatibility path. */
public final class RootGunCpuRenderer {
    private RootGunCpuRenderer() {}

    public static void render(GunRenderContext context, Support support) {
        GltfModelCache.BakedGltfModel model = context.model();
        AnimationPose animation = context.pose();
        PoseStack poseStack = context.poseStack();
        if ((animation == null || animation.clip() == null)
                && !context.poseSampler().runtimeBacked()
                && !context.visualState().hasTransparentNodes()
                && model.nodeMeshes().stream().noneMatch(mesh -> SkinnedPlayerArmRenderer.isArmMesh(mesh.nodeName()))) {
            GltfCpuTriangleRenderer.render(model.triangles(), context.texture(), poseStack, context.buffers(),
                    context.packedLight(), context.packedOverlay());
            return;
        }
        for (GltfModelCache.NodeMesh nodeMesh : model.nodeMeshes()) {
            if (SkinnedPlayerArmRenderer.isArmMesh(nodeMesh.nodeName())) continue;
            if (context.visualState().transparent(nodeMesh.nodeName(), nodeMesh.nodeName())) continue;
            GltfModelCache.Skin skin = support.skin(model, nodeMesh);
            if (skin != null) {
                support.renderSkinned(context, nodeMesh, skin,
                        RenderTypes.entityCutout(context.texture()));
                continue;
            }
            if (animation == null || !support.hasAnimatedPath(model, animation, nodeMesh)) {
                GltfCpuTriangleRenderer.render(nodeMesh.triangles(), context.texture(), poseStack,
                        context.buffers(), context.packedLight(), context.packedOverlay());
                continue;
            }
            poseStack.pushPose();
            support.applyAnimationPath(poseStack, model, animation, nodeMesh);
            GltfCpuTriangleRenderer.render(nodeMesh.triangles(), context.texture(), poseStack,
                    context.buffers(), context.packedLight(), context.packedOverlay());
            poseStack.popPose();
        }
    }

    public interface Support {
        GltfModelCache.Skin skin(GltfModelCache.BakedGltfModel model, GltfModelCache.NodeMesh nodeMesh);

        void renderSkinned(GunRenderContext context, GltfModelCache.NodeMesh nodeMesh,
                           GltfModelCache.Skin skin, RenderType renderType);

        boolean hasAnimatedPath(GltfModelCache.BakedGltfModel model, AnimationPose animation,
                                GltfModelCache.NodeMesh nodeMesh);

        void applyAnimationPath(PoseStack poseStack, GltfModelCache.BakedGltfModel model,
                                AnimationPose animation, GltfModelCache.NodeMesh nodeMesh);
    }
}
