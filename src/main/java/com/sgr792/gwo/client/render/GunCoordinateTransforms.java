package com.sgr792.gwo.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.sgr792.gwo.content.AxisDirection;
import com.sgr792.gwo.content.GunDefinition;
import org.joml.Quaternionf;

/** Central coordinate conversion for every rendered gun scene. */
public final class GunCoordinateTransforms {
    private GunCoordinateTransforms() {
    }

    public static void apply(PoseStack poseStack, GunDefinition.CoordinateSystem coordinateSystem,
                             AxisDirection forwardAxis, boolean cameraSpaceFirstPerson) {
        if (cameraSpaceFirstPerson && coordinateSystem == GunDefinition.CoordinateSystem.BLENDER_GUN) {
            poseStack.rotate(new Quaternionf().rotationXYZ(0.0F, (float) Math.toRadians(90.0F), 0.0F));
            return;
        }
        if (coordinateSystem != GunDefinition.CoordinateSystem.BLENDER) return;

        float zRotation = switch (forwardAxis) {
            case POSITIVE_X -> 90.0F;
            case NEGATIVE_X -> -90.0F;
            case NEGATIVE_Y -> 180.0F;
            case POSITIVE_Y -> 0.0F;
            case POSITIVE_Z, NEGATIVE_Z -> throw new IllegalStateException(
                    "vertical Blender gun forward axis passed validated content parsing");
        };
        // PoseStack post-multiplies transforms. Apply the Z-up conversion first so the
        // authored Z-axis yaw is evaluated first when the final matrix transforms a point.
        poseStack.rotate(new Quaternionf().rotationXYZ((float) Math.toRadians(-90.0F), 0.0F, 0.0F));
        if (zRotation != 0.0F) {
            poseStack.rotate(new Quaternionf().rotationXYZ(
                    0.0F, 0.0F, (float) Math.toRadians(zRotation)));
        }
    }
}
