package com.sgr792.gwo.client.render.entity;

import net.minecraft.client.renderer.rendertype.RenderTypes;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.sgr792.gwo.GwoMod;
import com.sgr792.gwo.client.render.entity.model.CommonTracer;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

/** Tracer rendering with view-specific visual origins and authoritative ballistics. */
public final class TracerRenderHelper {
    private static final Identifier TEXTURE = Identifier.fromNamespaceAndPath(
            GwoMod.MOD_ID, "textures/entity/basic_bullet.png");
    private static final Quaternionf TRACER_ROTATION = new Quaternionf();
    private static final double NEAR_VISIBLE_DISTANCE = 2.0D;
    private static final int NEAR_VISIBLE_TICKS = 5;
    private static final double TRAIL_LENGTH_FACTOR = 0.85D;
    private static final double DISTANCE_LENGTH_FACTOR = 0.8D;
    private static final double MUZZLE_CONVERGENCE_DISTANCE = 50.0D;
    private static final float BASE_HALF_WIDTH = 0.005F;

    private TracerRenderHelper() {
    }

    static float trailLength(double speedPerTick, float lengthMultiplier) {
        return Math.max(0.0F, (float) (Math.max(0.0D, speedPerTick)
                * TRAIL_LENGTH_FACTOR * Math.max(0.0F, lengthMultiplier)));
    }

    static float visibleTrailLength(double speedPerTick, double traveledDistance,
                                    float lengthMultiplier) {
        return Math.min(trailLength(speedPerTick, lengthMultiplier),
                Math.max(0.0F, (float) (traveledDistance * DISTANCE_LENGTH_FACTOR)));
    }

    static double traveledDistance(Vec3 ballisticHead, Vec3 frozenOrigin) {
        if (ballisticHead == null || frozenOrigin == null) return 0.0D;
        return ballisticHead.distanceTo(frozenOrigin);
    }

    static float tracerWidthScale(float sizeMultiplier, double distanceToCamera) {
        return BASE_HALF_WIDTH * Math.max(0.01F, sizeMultiplier)
                * (float) Math.max(1.0D, Math.max(0.0D, distanceToCamera) / 3.5D);
    }

    static float firstPersonOffsetReducer(double traveledDistance) {
        return Math.clamp((float) ((MUZZLE_CONVERGENCE_DISTANCE
                - Math.max(0.0D, traveledDistance)) / MUZZLE_CONVERGENCE_DISTANCE),
                0.0F, 1.0F);
    }

    static TracerSegment firstPersonSegment(Vec3 ballisticHead, Vec3 velocity,
                                            Vec3 shotOrigin, Vec3 muzzleOffset,
                                            Vec3 gunDirection,
                                            double maximumLength) {
        if (ballisticHead == null || velocity == null || shotOrigin == null
                || muzzleOffset == null || velocity.lengthSqr() < 1.0E-12D) {
            return null;
        }
        double traveledDistance = ballisticHead.distanceTo(shotOrigin);
        double segmentLength = Math.min(Math.max(0.0D, maximumLength), traveledDistance);
        Vec3 direction = velocity.normalize();
        double tailDistance = Math.max(0.0D, traveledDistance - segmentLength);
        Vec3 ballisticTail = ballisticHead.subtract(direction.scale(segmentLength));
        Vec3 visualHead = firstPersonVisualPoint(ballisticHead, shotOrigin, muzzleOffset,
                gunDirection, traveledDistance);
        Vec3 visualTail = firstPersonVisualPoint(ballisticTail, shotOrigin, muzzleOffset,
                gunDirection, tailDistance);
        return new TracerSegment(
                visualHead, visualTail, visualHead.distanceTo(visualTail), traveledDistance);
    }

    private static Vec3 firstPersonVisualPoint(Vec3 ballisticPoint, Vec3 shotOrigin,
                                               Vec3 muzzleOffset, Vec3 gunDirection,
                                               double traveledDistance) {
        float gunWeight = firstPersonOffsetReducer(traveledDistance);
        if (gunDirection == null || gunDirection.lengthSqr() < 1.0E-12D) {
            return ballisticPoint.add(muzzleOffset.scale(gunWeight));
        }
        Vec3 gunPoint = shotOrigin.add(muzzleOffset)
                .add(gunDirection.normalize().scale(Math.max(0.0D, traveledDistance)));
        return ballisticPoint.scale(1.0D - gunWeight).add(gunPoint.scale(gunWeight));
    }

    static TracerSegment ballisticSegment(Vec3 ballisticHead, Vec3 velocity,
                                          double maximumLength) {
        if (ballisticHead == null || velocity == null || velocity.lengthSqr() < 1.0E-12D) {
            return null;
        }
        double segmentLength = Math.max(0.0D, maximumLength);
        Vec3 tail = ballisticHead.subtract(velocity.normalize().scale(segmentLength));
        return new TracerSegment(ballisticHead, tail, segmentLength, 0.0D);
    }

    static TracerSegment thirdPersonGunSegment(Vec3 muzzleOrigin, Vec3 gunDirection,
                                               double traveledDistance, double maximumLength) {
        if (muzzleOrigin == null || gunDirection == null || gunDirection.lengthSqr() < 1.0E-12D) {
            return null;
        }
        double distance = Math.max(0.0D, traveledDistance);
        double segmentLength = Math.min(Math.max(0.0D, maximumLength), distance);
        Vec3 direction = gunDirection.normalize();
        Vec3 head = muzzleOrigin.add(direction.scale(distance));
        Vec3 tail = head.subtract(direction.scale(segmentLength));
        return new TracerSegment(head, tail, segmentLength, distance);
    }

    /**
     * Applies a projectile's angular spread relative to the shot center onto the rendered gun axis.
     * This keeps third-person tracers attached to the weapon rather than the camera while preserving
     * the distinct direction of every shotgun pellet.
     */
    static Vec3 spreadAdjustedDirection(Vec3 gunDirection, Vec3 shotDirection,
                                        Vec3 projectileVelocity) {
        if (gunDirection == null || gunDirection.lengthSqr() < 1.0E-12D) return null;
        Vec3 gun = gunDirection.normalize();
        if (shotDirection == null || shotDirection.lengthSqr() < 1.0E-12D
                || projectileVelocity == null || projectileVelocity.lengthSqr() < 1.0E-12D) {
            return gun;
        }
        org.joml.Vector3f center = shotDirection.normalize().toVector3f();
        org.joml.Vector3f pellet = projectileVelocity.normalize().toVector3f();
        Quaternionf spreadRotation = new Quaternionf().rotationTo(center, pellet);
        org.joml.Vector3f adjusted = gun.toVector3f().rotate(spreadRotation);
        return new Vec3(adjusted.x(), adjusted.y(), adjusted.z()).normalize();
    }

    static boolean tracerVisible(int ageTicks, double traveledDistance) {
        return ageTicks >= NEAR_VISIBLE_TICKS || traveledDistance > NEAR_VISIBLE_DISTANCE;
    }

    static RenderType tracerRenderType() {
        return TracerRenderTypeHolder.INSTANCE;
    }

    static void applyTracerRotation(PoseStack poses, float yawDegrees, float pitchDegrees) {
        poses.rotate(TRACER_ROTATION.rotationY((float) Math.toRadians(yawDegrees)));
        poses.rotate(TRACER_ROTATION.rotationX((float) Math.toRadians(-pitchDegrees)));
        poses.rotate(TRACER_ROTATION.rotationY((float) Math.PI));
    }

    static void renderTracerModelWithLength(PoseStack poses, VertexConsumer consumer,
                                            double length, double cameraDistance,
                                            float sizeMultiplier, int color) {
        float lengthScale = (float) Math.max(0.0D, length);
        if (lengthScale <= 0.0F) return;
        poses.pushPose();
        float widthScale = tracerWidthScale(sizeMultiplier, cameraDistance);
        poses.translate(0.0F, 0.0F, lengthScale * 0.5F);
        poses.scale(widthScale, widthScale, lengthScale);
        CommonTracer.INSTANCE.renderToBuffer(poses, consumer, LightCoordsUtil.FULL_BRIGHT,
                OverlayTexture.NO_OVERLAY, color);
        poses.popPose();
    }

    static record TracerSegment(Vec3 head, Vec3 tail, double length, double traveledDistance) {
    }

    private static final class TracerRenderTypeHolder {
        private static final RenderType INSTANCE =
                RenderTypes.energySwirl(TEXTURE, 15.0F, 15.0F);
    }
}
