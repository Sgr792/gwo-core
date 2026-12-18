package com.sgr792.gwo.client.animation;

import com.mojang.blaze3d.vertex.PoseStack;
import com.sgr792.gwo.content.GunDefinition;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Applies side aim after ADS alignment, in camera space rather than in a model bone. */
public final class CantedAimViewTransform {
    private CantedAimViewTransform() {
    }

    public static void apply(PoseStack poseStack, GunDefinition definition, float partialTick,
                             boolean opticAiming, Vector3f modelPivot) {
        if (poseStack == null || definition == null) return;
        GunDefinition.CantedAimSettings settings = definition.cantedAim();
        if (settings == null || !settings.enabled()) return;
        float amount = RuntimeGunState.cantedAimPoseProgress(partialTick);
        if (Math.abs(amount) <= 0.00001F) return;

        float[] rotation = settings.rotation();
        Quaternionf viewRotation = new Quaternionf().rotationXYZ(
                (float) Math.toRadians(component(rotation, 2) * amount),
                (float) Math.toRadians(-component(rotation, 1) * amount),
                (float) Math.toRadians(-component(rotation, 0) * amount));

        Quaternionf basis = poseStack.last().pose()
                .getUnnormalizedRotation(new Quaternionf()).normalize();
        Quaternionf localDelta = new Quaternionf(basis).conjugate()
                .mul(viewRotation)
                .mul(basis)
                .normalize();
        Vector3f pivot = modelPivot == null ? new Vector3f() : new Vector3f(modelPivot);
        poseStack.translate(pivot.x, pivot.y, pivot.z);
        poseStack.rotate(localDelta);
        poseStack.translate(-pivot.x, -pivot.y, -pivot.z);

        float[] translation = settings.translation();
        Vector3f viewOffset = new Vector3f(
                -component(translation, 1) * amount,
                component(translation, 2) * amount,
                -component(translation, 0) * amount);
        if (viewOffset.lengthSquared() > 1.0E-10F) {
            basis.conjugate().transform(viewOffset);
            poseStack.translate(viewOffset.x, viewOffset.y, viewOffset.z);
        }
    }

    private static float component(float[] values, int index) {
        return values != null && index >= 0 && index < values.length ? values[index] : 0.0F;
    }
}
