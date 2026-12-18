package com.sgr792.gwo.client.thirdperson;

import com.mojang.blaze3d.vertex.PoseStack;
import com.sgr792.gwo.content.GunDefinition;
import org.joml.Quaternionf;

public final class ThirdPersonGunPoseTransforms {
    private ThirdPersonGunPoseTransforms() {
    }

    public static void applyAbsolute(PoseStack poseStack, GunDefinition definition, float progress) {
        if (poseStack == null || definition == null || !definition.thirdPersonPose().enabled()) return;
        GunDefinition.ThirdPersonGunPose gun = definition.thirdPersonPose().gun();
        if (gun == null || gun.lowered() == null || gun.raised() == null) return;

        float t = Math.clamp(progress, 0.0F, 1.0F);
        float[] targetTranslation = lerp(gun.lowered().translation(), gun.raised().translation(), t);
        float[] targetRotation = lerp(gun.lowered().rotation(), gun.raised().rotation(), t);

        poseStack.translate(
                targetTranslation[0],
                targetTranslation[1],
                targetTranslation[2]);
        poseStack.rotate(new Quaternionf().rotationXYZ(
                radians(targetRotation[0]),
                radians(targetRotation[1]),
                radians(targetRotation[2])));
        float scale = lerp(gun.lowered().scale(), gun.raised().scale(), t);
        poseStack.scale(scale, scale, scale);
    }

    private static float[] lerp(float[] from, float[] to, float progress) {
        return new float[] {
                lerp(from[0], to[0], progress),
                lerp(from[1], to[1], progress),
                lerp(from[2], to[2], progress)
        };
    }

    private static float lerp(float from, float to, float progress) {
        return from + (to - from) * progress;
    }

    private static float radians(float degrees) {
        return (float) Math.toRadians(degrees);
    }
}
