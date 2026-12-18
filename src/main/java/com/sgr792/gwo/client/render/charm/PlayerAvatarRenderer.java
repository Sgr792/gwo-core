package com.sgr792.gwo.client.render.charm;

import net.minecraft.client.renderer.rendertype.RenderTypes;
import com.sgr792.gwo.content.ModuleStateValues;

import com.mojang.blaze3d.vertex.PoseStack;
import com.sgr792.gwo.client.GltfModelCache;
import com.sgr792.gwo.client.render.context.GunRenderContext;
import com.sgr792.gwo.client.render.context.ModuleBonePose;
import com.sgr792.gwo.client.render.gpu.BufferedGltfModelRenderer;
import com.sgr792.gwo.client.render.gpu.GltfRenderMaterial;
import com.sgr792.gwo.content.GunDefinition;
import java.util.HashSet;
import java.util.Set;
import java.util.function.BiPredicate;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.client.renderer.rendertype.RenderType;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

/** Submits player-skin head meshes and generated name text for avatar charms. */
public final class PlayerAvatarRenderer {
    private static final Matrix4f IDENTITY_MATRIX = new Matrix4f();

    private PlayerAvatarRenderer() {}

    public static void clearNativeText() {
        if (com.mojang.blaze3d.systems.RenderSystem.isOnRenderThread()) NativeNameplateText.clear();
        else net.minecraft.client.Minecraft.getInstance().execute(NativeNameplateText::clear);
    }

    public static void render(GunDefinition.ModuleDefinition module,
                              GltfModelCache.BakedGltfModel model,
                              GunRenderContext context,
                              ModuleBonePose bonePose,
                              BiPredicate<String, String> visible) {
        if (module == null || model == null || model.boneMeshModel() == null
                || !PlayerAvatarSurfaceResolver.enabled(module)) return;
        GltfRenderMaterial material = GltfRenderMaterial.of(PlayerAvatarSkinCache.texture(module))
                .withoutReflectiveMaps();
        renderHead(module, model, context, bonePose, visible, material);
        renderName(module, model, context, bonePose);
    }

    public static void renderName(GunDefinition.ModuleDefinition module,
                                  GltfModelCache.BakedGltfModel model,
                                  GunRenderContext context,
                                  ModuleBonePose bonePose) {
        String name = module.states().getOrDefault("player_avatar_name", "").trim();
        if (name.isBlank()) return;
        if (model.hasNativePose()) {
            var root = new Matrix4f(context.poseStack().last().pose());
            if (bonePose != null && bonePose.sampler() != null) root.mul(bonePose.anchorCorrection());
            var pose = bonePose == null ? com.sgr792.gwo.client.render.gpu.NativeModelDraw.get(model).restPose() : bonePose.nativePose();
            int light = Boolean.parseBoolean(module.states().getOrDefault("player_avatar_name_emissive", "true"))
                    ? LightCoordsUtil.FULL_BRIGHT : context.packedLight();
            NativeNameplateText.render(model, pose, root, light,
                    (bone, mesh) -> PlayerAvatarSurfaceResolver.surface(module, bone, mesh) == PlayerAvatarSurfaceResolver.Surface.NAME,
                    name, floatState(module, "player_avatar_name_scale", 1.0F));
            return;
        }
        NameplateSurface surface = nameplateSurface(module, model);
        if (surface == null) return;

        PoseStack poseStack = context.poseStack();
        poseStack.pushPose();
        poseStack.mulPose(boneMatrix(model, bonePose, surface.boneName()));
        Matrix4f surfaceMatrix = new Matrix4f();
        surfaceMatrix.setColumn(0, new Vector4f(surface.right(), 0.0F));
        surfaceMatrix.setColumn(1, new Vector4f(surface.down(), 0.0F));
        surfaceMatrix.setColumn(2, new Vector4f(new Vector3f(surface.normal()).negate(), 0.0F));
        surfaceMatrix.setColumn(3, new Vector4f(surface.center(), 1.0F));
        poseStack.mulPose(surfaceMatrix);

        Font font = Minecraft.getInstance().font;
        float fittedScale = Math.min(
                surface.width() * 0.90F / Math.max(1, font.width(name)),
                surface.height() * 0.78F / Math.max(1, font.lineHeight));
        float scale = fittedScale * floatState(module, "player_avatar_name_scale", 1.0F);
        poseStack.scale(scale, scale, scale);
        int light = Boolean.parseBoolean(module.states().getOrDefault(
                "player_avatar_name_emissive", "true"))
                ? LightCoordsUtil.FULL_BRIGHT : context.packedLight();
        context.buffers().submitText(poseStack.last().pose(), name, -font.width(name) * 0.5F,
                -font.lineHeight * 0.5F, 0xFFFFFFFF, light);
        poseStack.popPose();
    }

    private static void renderHead(GunDefinition.ModuleDefinition module,
                                   GltfModelCache.BakedGltfModel model,
                                   GunRenderContext context,
                                   ModuleBonePose bonePose,
                                   BiPredicate<String, String> visible,
                                   GltfRenderMaterial material) {
        try (BufferedGltfModelRenderer.DrawSourceScope ignored = BufferedGltfModelRenderer.drawSource(
                "player_avatar:" + module.id() + ":head")) {
            if(model.hasNativePose()) {
                var root=new Matrix4f(context.poseStack().last().pose());
                if(bonePose!=null&&bonePose.sampler()!=null)root.mul(bonePose.anchorCorrection());
                var pose=bonePose==null?com.sgr792.gwo.client.render.gpu.NativeModelDraw.get(model).restPose():bonePose.nativePose();
                boolean rendered=BufferedGltfModelRenderer.renderNativeSurfaces(model,material,pose,root,context.packedLight(),
                        (bone,mesh)->PlayerAvatarSurfaceResolver.surface(module,bone,mesh)==PlayerAvatarSurfaceResolver.Surface.HEAD,
                        visible::test);
                if(!rendered)throw new IllegalStateException("Native avatar shader route unavailable");
                return;
            }
            BufferedGltfModelRenderer.renderBoneMatrices(model, material,
                    context.poseStack().last().pose(), context.packedLight(),
                    boneName -> boneMatrix(model, bonePose, boneName),
                    (boneName, meshName) -> visible.test(boneName, meshName)
                            && PlayerAvatarSurfaceResolver.surface(module, boneName, meshName)
                            == PlayerAvatarSurfaceResolver.Surface.HEAD,
                    RenderTypes.entityCutout(material.diffuse()));
        }
    }

    private static NameplateSurface nameplateSurface(GunDefinition.ModuleDefinition module,
                                                      GltfModelCache.BakedGltfModel model) {
        if (model == null || model.boneMeshModel() == null) return null;
        for (com.sgr792.gwo.client.model.bone.BoneMeshModel.Segment segment
                : model.boneMeshModel().renderableSegments()) {
            if (PlayerAvatarSurfaceResolver.surface(module, segment.boneName(), segment.meshName())
                    != PlayerAvatarSurfaceResolver.Surface.NAME || segment.vertices().isEmpty()) continue;
            float minU = Float.POSITIVE_INFINITY;
            float maxU = Float.NEGATIVE_INFINITY;
            float minV = Float.POSITIVE_INFINITY;
            float maxV = Float.NEGATIVE_INFINITY;
            for (com.sgr792.gwo.client.model.bone.BoneVertex vertex : segment.vertices()) {
                minU = Math.min(minU, vertex.u());
                maxU = Math.max(maxU, vertex.u());
                minV = Math.min(minV, vertex.v());
                maxV = Math.max(maxV, vertex.v());
            }
            float epsilonU = Math.max(1.0E-5F, (maxU - minU) * 0.02F);
            float epsilonV = Math.max(1.0E-5F, (maxV - minV) * 0.02F);
            Vector3f minUEdge = edgeAverage(segment, minU, true, epsilonU);
            Vector3f maxUEdge = edgeAverage(segment, maxU, true, epsilonU);
            Vector3f minVEdge = edgeAverage(segment, minV, false, epsilonV);
            Vector3f maxVEdge = edgeAverage(segment, maxV, false, epsilonV);
            if (minUEdge == null || maxUEdge == null || minVEdge == null || maxVEdge == null) continue;
            Vector3f right = maxUEdge.sub(minUEdge, new Vector3f());
            Vector3f down = maxVEdge.sub(minVEdge, new Vector3f());
            float width = right.length();
            float height = down.length();
            if (width < 1.0E-5F || height < 1.0E-5F) continue;
            right.div(width);
            down.div(height);
            Vector3f normal = averageNormal(segment);
            if (normal.lengthSquared() < 1.0E-8F) right.cross(down, normal).negate();
            normal.normalize();
            Vector3f center = minUEdge.add(maxUEdge, new Vector3f()).mul(0.5F).fma(0.006F, normal);
            return new NameplateSurface(segment.boneName(), center, right, down, normal, width, height);
        }
        return null;
    }

    private static Vector3f edgeAverage(com.sgr792.gwo.client.model.bone.BoneMeshModel.Segment segment,
                                        float target, boolean uAxis, float epsilon) {
        Vector3f result = new Vector3f();
        int count = 0;
        Set<Integer> sourceIndices = new HashSet<>();
        for (com.sgr792.gwo.client.model.bone.BoneVertex vertex : segment.vertices()) {
            float coordinate = uAxis ? vertex.u() : vertex.v();
            if (Math.abs(coordinate - target) > epsilon || !sourceIndices.add(vertex.sourceIndex())) continue;
            result.add(vertex.x(), vertex.y(), vertex.z());
            count++;
        }
        return count == 0 ? null : result.div(count);
    }

    private static Vector3f averageNormal(com.sgr792.gwo.client.model.bone.BoneMeshModel.Segment segment) {
        Vector3f normal = new Vector3f();
        for (com.sgr792.gwo.client.model.bone.BoneVertex vertex : segment.vertices()) {
            normal.add(vertex.normalX(), vertex.normalY(), vertex.normalZ());
        }
        return normal;
    }

    private static Matrix4f boneMatrix(GltfModelCache.BakedGltfModel model,
                                       ModuleBonePose bonePose, String boneName) {
        Matrix4f matrix;
        if (bonePose != null) {
            matrix = bonePose.global(boneName);
        } else {
            GltfModelCache.NodeInfo info = model == null ? null : model.nodeInfo(boneName);
            matrix = info == null ? IDENTITY_MATRIX : info.globalTransform();
        }
        return new Matrix4f(matrix);
    }

    private static float floatState(GunDefinition.ModuleDefinition module, String key, float fallback) {
        return ModuleStateValues.decimal(module.states(), key, fallback);
    }

    private record NameplateSurface(String boneName, Vector3f center, Vector3f right,
                                    Vector3f down, Vector3f normal, float width, float height) {}
}
