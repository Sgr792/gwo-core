package com.sgr792.gwo.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.sgr792.gwo.content.GunDefinition;
import net.minecraft.world.item.ItemDisplayContext;
import org.joml.Quaternionf;

public final class GltfDisplayTransforms {
    private GltfDisplayTransforms() {
    }

    public static float thirdPersonDefaultRollRadians() {
        return 0.0F;
    }

    public static void applyContentDisplayTransform(PoseStack poseStack, GunDefinition definition,
                                                     ItemDisplayContext context, boolean modifyScreenRender) {
        GunDefinition.DisplayTransform transform = switch (context) {
            case FIRST_PERSON_RIGHT_HAND, FIRST_PERSON_LEFT_HAND -> definition.firstPersonTransform();
            case THIRD_PERSON_RIGHT_HAND, THIRD_PERSON_LEFT_HAND -> null;
            case GROUND -> definition.groundTransform();
            case FIXED -> modifyScreenRender ? definition.modifyScreenTransform() : definition.fixedTransform();
            default -> null;
        };
        if (transform == null) return;
        float[] translation = transform.translation();
        float[] rotation = transform.rotation();
        poseStack.translate(translation[0], translation[1], translation[2]);
        poseStack.rotate(new Quaternionf().rotationXYZ(
                (float) Math.toRadians(rotation[0]),
                (float) Math.toRadians(rotation[1]),
                (float) Math.toRadians(rotation[2])));
        poseStack.scale(transform.scale(), transform.scale(), transform.scale());
    }

    public static void applyDisplayTransform(PoseStack poseStack, ItemDisplayContext context,
                                              GunDefinition.CoordinateSystem coordinateSystem) {
        boolean blenderGun = coordinateSystem == GunDefinition.CoordinateSystem.BLENDER_GUN;
        switch (context) {
            case GUI -> {
                poseStack.translate(0.5F, 0.5F, 0.5F);
                poseStack.rotate(new Quaternionf().rotationXYZ(0.35F, -0.75F, 0));
                poseStack.scale(0.65F, -0.65F, -0.65F);
            }
            case FIRST_PERSON_RIGHT_HAND -> {
                poseStack.translate(blenderGun ? 0.00F : 0.35F, blenderGun ? 0.95F : 0.25F, blenderGun ? -0.75F : 0.15F);
                poseStack.rotate(new Quaternionf().rotationXYZ(0, 1.57F, 0));
                float scale = blenderGun ? 0.9F : 0.7F;
                poseStack.scale(scale, scale, scale);
            }
            case FIRST_PERSON_LEFT_HAND -> {
                poseStack.translate(blenderGun ? 0.00F : 0.65F, blenderGun ? 0.95F : 0.25F, blenderGun ? -0.75F : 0.15F);
                poseStack.rotate(new Quaternionf().rotationXYZ(0, -1.57F, 0));
                float scale = blenderGun ? 0.9F : 0.7F;
                poseStack.scale(scale, scale, scale);
            }
            case THIRD_PERSON_RIGHT_HAND, THIRD_PERSON_LEFT_HAND -> {
                poseStack.translate(0.5F, 0.45F, 0.5F);
                poseStack.rotate(new Quaternionf().rotationXYZ(0, 1.57F,
                        GltfDisplayTransforms.thirdPersonDefaultRollRadians()));
                poseStack.scale(0.45F, 0.45F, 0.45F);
            }
            case GROUND -> {
                poseStack.translate(0.5F, 0.2F, 0.5F);
                poseStack.scale(0.4F, -0.4F, -0.4F);
            }
            case FIXED -> {
                poseStack.translate(0.5F, 0.5F, 0.48F);
                float scale = blenderGun ? 0.42F : 0.36F;
                poseStack.scale(scale, -scale, -scale);
            }
            default -> {
                poseStack.translate(0.5F, 0.5F, 0.5F);
                poseStack.scale(0.5F, -0.5F, -0.5F);
            }
        }
    }

    public static void applyStowedDisplayTransform(PoseStack poseStack, float modelRollDegrees) {
        // Use the third-person model basis without inheriting hand offsets, active
        // weapon pose deltas or item-frame transforms.
        poseStack.rotate(new Quaternionf().rotationXYZ(
                0.0F, (float) Math.toRadians(90.0F), 0.0F));
        // Apply inside the facing conversion so this remains a roll around the
        // authored gun-forward axis, independent of the player's body axes.
        poseStack.rotate(new Quaternionf().rotationX(
                (float) Math.toRadians(modelRollDegrees)));
        poseStack.scale(0.45F, 0.45F, 0.45F);
    }
}
