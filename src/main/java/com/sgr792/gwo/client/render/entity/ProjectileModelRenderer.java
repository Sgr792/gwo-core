package com.sgr792.gwo.client.render.entity;

import net.minecraft.client.renderer.rendertype.RenderTypes;

import com.sgr792.gwo.client.render.gpu.GltfCpuTriangleRenderer;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.sgr792.gwo.client.GltfModelCache;
import com.sgr792.gwo.client.render.GwoRenderPass;
import com.sgr792.gwo.client.render.gpu.BufferedGltfModelRenderer;
import com.sgr792.gwo.client.render.gpu.GltfRenderMaterial;
import com.sgr792.gwo.compat.IrisCompat;
import com.sgr792.gwo.content.AmmoContentRegistry;
import com.sgr792.gwo.content.AmmoDefinition;
import com.sgr792.gwo.entity.projectile.BulletEntity;
import java.util.HashMap;
import java.util.Map;
import com.sgr792.gwo.client.render.GwoGeometryBatch;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;
import org.joml.Matrix4f;
import org.joml.Quaternionf;

/**
 * Renders the optional in-flight model owned by an ammunition definition. Ordinary high-speed
 * rifle ammunition intentionally leaves {@code models.projectile} unset and still uses only the
 * authoritative projectile plus its optional tracer.
 */
public final class ProjectileModelRenderer {
    static final float FIRST_PERSON_MIN_DISTANCE = 1.5F;
    static final float MAX_RENDER_DISTANCE = 32.0F;
    private static final Map<Identifier, Visual> CACHE = new HashMap<>();

    private ProjectileModelRenderer() {
    }

    public static void clear() {
        CACHE.clear();
    }

    public static boolean hasRenderableModel(BulletEntity entity) {
        return entity != null && hasRenderableModel(entity.getAmmoId());
    }

    static boolean hasRenderableModel(Identifier ammoId) {
        return resolve(ammoId) != null;
    }

    public static boolean shouldRender(boolean firstPerson, float cameraDistance) {
        return Float.isFinite(cameraDistance)
                && cameraDistance <= MAX_RENDER_DISTANCE
                && (!firstPerson || cameraDistance >= FIRST_PERSON_MIN_DISTANCE);
    }

    public static boolean render(BulletEntity entity, boolean firstPerson, float cameraDistance,
                                 PoseStack poseStack, GwoGeometryBatch buffers, int packedLight) {
        return render(entity.getAmmoId(), firstPerson, cameraDistance, poseStack, buffers, packedLight);
    }

    static boolean render(Identifier ammoId, boolean firstPerson, float cameraDistance,
                          PoseStack poseStack, GwoGeometryBatch buffers, int packedLight) {
        if (!shouldRender(firstPerson, cameraDistance)) return false;
        Visual visual = resolve(ammoId);
        if (visual == null) return false;

        poseStack.pushPose();
        try {
        float scale = visual.settings().scale();
        poseStack.scale(scale, scale, scale);
        AmmoDefinition.ModelTransform transform = visual.settings().transform();
        poseStack.rotate(visual.rotation());
        poseStack.translate(-transform.originX(), -transform.originY(), -transform.originZ());
        GltfRenderMaterial material = visual.material().forShaderPack(IrisCompat.isShaderPackInUse());
        boolean rendered;
        GwoRenderPass previousPass = BufferedGltfModelRenderer.renderPass();
        boolean restorePass = previousPass != GwoRenderPass.WORLD_ITEM;
        if (restorePass) BufferedGltfModelRenderer.setRenderPass(GwoRenderPass.WORLD_ITEM);
        try (BufferedGltfModelRenderer.DrawSourceScope ignored =
                     BufferedGltfModelRenderer.drawSource("projectile")) {
            if (visual.model().hasNativePose()) {
                rendered = BufferedGltfModelRenderer.renderNativeRest(visual.model(), material,
                        poseStack.last().pose(), packedLight);
            } else if (visual.model().boneMeshModel() != null) {
                rendered = BufferedGltfModelRenderer.renderBoneMatrices(
                        visual.model(), material, poseStack.last().pose(), packedLight,
                        boneName -> {
                            GltfModelCache.NodeInfo info = visual.model().nodeInfo(boneName);
                            return info == null ? new Matrix4f() : new Matrix4f(info.globalTransform());
                        },
                        boneName -> true);
            } else {
                rendered = BufferedGltfModelRenderer.render(
                        visual.model(), material, poseStack.last().pose(), packedLight,
                        (BufferedGltfModelRenderer.BoneMatrixProvider) boneName -> new Matrix4f(),
                        boneName -> true);
            }
        } finally {
            if (restorePass) BufferedGltfModelRenderer.setRenderPass(previousPass);
        }
        if (!rendered && !visual.model().hasNativePose()) {
            renderFallback(visual.model(), material, poseStack, buffers, packedLight);
            rendered = true;
        }
        return rendered;
        } finally { poseStack.popPose(); }
    }

    private static Visual resolve(Identifier ammoId) {
        if (ammoId == null) return null;
        if (CACHE.containsKey(ammoId)) return CACHE.get(ammoId);
        AmmoDefinition ammunition = AmmoContentRegistry.get(ammoId);
        AmmoDefinition.ModelSettings settings = ammunition == null || ammunition.models() == null
                ? null : ammunition.models().projectile();
        if (settings == null || !settings.renderable()) {
            CACHE.put(ammoId, null);
            return null;
        }
        GltfModelCache.BakedGltfModel model = GltfModelCache.get(settings.model());
        if (model == null || model.isEmpty()) {
            CACHE.put(ammoId, null);
            return null;
        }
        GltfRenderMaterial material = new GltfRenderMaterial(
                settings.texture(), settings.normal(), settings.specular(),
                settings.roughness(), settings.metallic(), settings.emissive(),
                settings.specularStrength(), settings.roughnessValue(),
                settings.metallicValue(), settings.emissiveStrength());
        AmmoDefinition.ModelTransform transform = settings.transform();
        Visual visual = new Visual(model, settings, material, new Quaternionf().rotationXYZ(
                (float) Math.toRadians(transform.rotationX()),
                (float) Math.toRadians(transform.rotationY()),
                (float) Math.toRadians(transform.rotationZ())));
        CACHE.put(ammoId, visual);
        return visual;
    }

    private static void renderFallback(GltfModelCache.BakedGltfModel model, GltfRenderMaterial material,
                                       PoseStack poseStack, GwoGeometryBatch buffers, int packedLight) {
        VertexConsumer consumer = buffers.getBuffer(RenderTypes.entityCutout(material.diffuse()));
        PoseStack.Pose pose = poseStack.last();
        for (GltfModelCache.Triangle triangle : model.triangles()) {
            GltfCpuTriangleRenderer.emit(consumer, pose, triangle.a(), packedLight, OverlayTexture.NO_OVERLAY);
            GltfCpuTriangleRenderer.emit(consumer, pose, triangle.b(), packedLight, OverlayTexture.NO_OVERLAY);
            GltfCpuTriangleRenderer.emit(consumer, pose, triangle.c(), packedLight, OverlayTexture.NO_OVERLAY);
        }
    }

    private record Visual(GltfModelCache.BakedGltfModel model,
                          AmmoDefinition.ModelSettings settings,
                          GltfRenderMaterial material, Quaternionf rotation) {
    }
}
