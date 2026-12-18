package com.sgr792.gwo.client.armor;

import net.minecraft.client.renderer.rendertype.RenderTypes;

import static com.sgr792.gwo.client.camera.GunCameraRig.eulerXYZ;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.sgr792.gwo.GwoMod;
import com.sgr792.gwo.client.GltfModelCache;
import com.sgr792.gwo.client.animation.AnimationPose;
import com.sgr792.gwo.client.animation.GunAnimationCache;
import com.sgr792.gwo.client.camera.GunCameraAnimationHandler;
import com.sgr792.gwo.client.camera.GunWeaponStatus;
import com.sgr792.gwo.client.jme.JmeBonePoseSampler;
import com.sgr792.gwo.client.render.GwoRenderPass;
import com.sgr792.gwo.client.render.gpu.BufferedGltfModelRenderer;
import com.sgr792.gwo.client.render.gpu.GltfRenderMaterial;
import com.sgr792.gwo.compat.IrisCompat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import com.sgr792.gwo.client.render.GwoGeometryBatch;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.world.entity.player.PlayerSkin;
import net.minecraft.resources.Identifier;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

public final class ArmorPlateFirstPersonRenderer {
    private static final Identifier MODEL = id("gltf/equipment/armor.glb");
    private static final Identifier DIFFUSE = id("textures/equipment/armor.png");
    private static final Identifier NORMAL = id("textures/equipment/armor_n.png");
    private static final Identifier SPECULAR = id("textures/equipment/armor_s.png");
    private static GunAnimationCache.AnimationSet animations;

    private ArmorPlateFirstPersonRenderer() {
    }

    public static void render(PoseStack poseStack, GwoGeometryBatch buffers, int packedLight,
                              float partialTick) {
        GltfModelCache.BakedGltfModel model = GltfModelCache.get(MODEL);
        if (model == null || model.isEmpty() || model.boneMeshModel() == null) return;
        if (animations == null) animations = ClientArmorPlateController.animationSet();
        com.sgr792.gwo.media.RuntimePose nativePose = model.hasNativePose() ? ClientArmorPlateController.nativePose() : null;
        AnimationPose animation = model.hasNativePose() ? null : pose(model, partialTick);
        if (animation == null && nativePose == null) return;

        poseStack.pushPose();
        poseStack.rotate(new Quaternionf().rotationXYZ(0.0F, (float) Math.toRadians(90.0F), 0.0F));
        poseStack.scale(0.075F, 0.075F, 0.075F);
        // The animated camera delta is applied to Minecraft's camera separately. Invert
        // the same current marker here so the authored hand/plate scene stays stable.
        Matrix4f camera = JmeBonePoseSampler.correctMarkerMatrix(cameraMatrix(animation, nativePose, false));
        if (camera != null && camera.isFinite() && Math.abs(camera.determinant()) > 1.0E-8F) {
            poseStack.mulPose(new Matrix4f(camera).invert());
        }

        GwoRenderPass oldPass = BufferedGltfModelRenderer.renderPass();
        BufferedGltfModelRenderer.setRenderPass(GwoRenderPass.FIRST_PERSON);
        try {
            GltfRenderMaterial plate = GltfRenderMaterial.of(DIFFUSE, NORMAL, SPECULAR)
                    .forShaderPack(IrisCompat.isShaderPackInUse());
            if (nativePose != null) {
                if (!BufferedGltfModelRenderer.renderNativeSurfaces(model, plate, nativePose,
                        poseStack.last().pose(), packedLight, (bone, mesh) -> !anyArmMesh(mesh), null))
                    throw new IllegalStateException("Native armor plate draw unavailable");
            } else BufferedGltfModelRenderer.renderBoneMatrices(model, plate, poseStack.last().pose(), packedLight,
                    animation::global, (bone, mesh) -> !anyArmMesh(mesh));

            if (Minecraft.getInstance().player instanceof AbstractClientPlayer player) {
                Identifier skin = player.getSkin().body().texturePath();
                boolean slim = player.getSkin().model() == net.minecraft.world.entity.player.PlayerModelType.SLIM;
                GltfRenderMaterial skinMaterial = GltfRenderMaterial.of(skin);
                if (nativePose != null) {
                    if (!BufferedGltfModelRenderer.renderNativeSurfaces(model, skinMaterial, nativePose,
                            poseStack.last().pose(), packedLight, (bone, mesh) -> armMesh(mesh, slim), null))
                        throw new IllegalStateException("Native armor arm draw unavailable");
                } else BufferedGltfModelRenderer.renderBoneMatrices(model, skinMaterial, poseStack.last().pose(),
                        packedLight, animation::global,
                        (bone, mesh) -> armMesh(mesh, slim), RenderTypes.entityCutout(skin));
            }
        } finally {
            BufferedGltfModelRenderer.setRenderPass(oldPass);
            poseStack.popPose();
        }
    }

    public static void renderCameraSpace(GwoGeometryBatch buffers, int packedLight, float partialTick) {
        PoseStack poseStack = new PoseStack();
        RenderSystem.getModelViewStack().pushMatrix();
        RenderSystem.getModelViewStack().set(poseStack.last().pose());
        try {
            render(poseStack, buffers, packedLight, partialTick);
        } finally {
            RenderSystem.getModelViewStack().popMatrix();
        }
    }

    public static void sampleFirstPersonCamera(float partialTick) {
        GunCameraAnimationHandler.INSTANCE.clear();
        GunWeaponStatus.INSTANCE.clearCameraSample();
        GltfModelCache.BakedGltfModel model = GltfModelCache.get(MODEL);
        if (model == null || model.isEmpty()) return;
        com.sgr792.gwo.media.RuntimePose nativePose = model.hasNativePose() ? ClientArmorPlateController.nativePose() : null;
        AnimationPose animation = model.hasNativePose() ? null : pose(model, partialTick);
        if (animation == null && nativePose == null) return;

        Matrix4f current = JmeBonePoseSampler.correctMarkerMatrix(cameraMatrix(animation, nativePose, false));
        Matrix4f bind = JmeBonePoseSampler.correctMarkerMatrix(cameraMatrix(animation, nativePose, true));
        if (current == null || bind == null || !current.isFinite() || !bind.isFinite()
                || Math.abs(bind.determinant()) <= 1.0E-8F) return;
        // Match GunCameraRig exactly after applying the marker-bone axis correction.
        Quaternionf rotation = new Matrix4f(current).mul(new Matrix4f(bind).invert())
                .getUnnormalizedRotation(new Quaternionf()).normalize();
        Vector3f euler = eulerXYZ(rotation);
        GunCameraAnimationHandler.INSTANCE.setRadians(euler.x, euler.y, euler.z);
        // tag_view remains the authored visual-position reference. As with the default
        // gun camera settings, physical camera translation is disabled unless explicitly
        // configured; the animated tag_camera supplies rotation only.
        GunWeaponStatus.INSTANCE.updateCamera(MODEL, "tag_view", new Vector3f(), 0.0F, 16.0F);
    }

    static void clear() { animations = null; }

    private static Matrix4f cameraMatrix(AnimationPose animation,
            com.sgr792.gwo.media.RuntimePose nativePose, boolean bind) {
        if (nativePose == null) return bind ? animation.bindGlobal("tag_camera") : animation.global("tag_camera");
        try {
            var camera = nativePose.cameraAnchors().camera();
            return camera == null ? null : new Matrix4f().set(bind ? camera.bind() : camera.global());
        } catch (java.io.IOException failure) { throw new java.io.UncheckedIOException(failure); }
    }

    private static AnimationPose pose(GltfModelCache.BakedGltfModel model, float partialTick) {
        if (animations == null) animations = ClientArmorPlateController.animationSet();
        String clipName = ClientArmorPlateController.clipName();
        GunAnimationCache.Clip clip = animations.exactClip(clipName);
        return clip == null ? null : new AnimationPose(model, clip,
                ClientArmorPlateController.clipTimeSeconds(partialTick));
    }

    private static boolean armMesh(String mesh, boolean slim) {
        if (mesh == null) return false;
        String lower = mesh.toLowerCase(java.util.Locale.ROOT);
        if (!anyArmMesh(lower)) return false;
        boolean meshSlim = lower.contains("slim");
        return slim == meshSlim;
    }

    private static boolean anyArmMesh(String mesh) {
        if (mesh == null) return false;
        String lower = mesh.toLowerCase(java.util.Locale.ROOT);
        return lower.contains("leftarm") || lower.contains("rightarm")
                || lower.contains("l_male") || lower.contains("r_male")
                || lower.contains("l_slim") || lower.contains("r_slim");
    }

    private static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, path);
    }
}
