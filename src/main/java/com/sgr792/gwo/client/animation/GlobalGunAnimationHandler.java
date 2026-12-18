package com.sgr792.gwo.client.animation;

import com.mojang.blaze3d.vertex.PoseStack;
import com.sgr792.gwo.client.camera.GunWeaponStatus;
import com.sgr792.gwo.content.GunDefinition;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

public final class GlobalGunAnimationHandler {
    public static final GlobalGunAnimationHandler INSTANCE = new GlobalGunAnimationHandler();

    private static final MovingInertialHandler MOVING_INERTIAL_HANDLER = new MovingInertialHandler();
    private static final WeaponSwayController WEAPON_SWAY = new WeaponSwayController();
    private static final float PI = (float) Math.PI;
    /** Explicit view-space unit conversion; deliberately independent from content gltf_scale. */
    private static final float VIEW_TRANSLATION_SCALE = 0.075F;
    private static final float WALK_TRANSLATION_SCALE = 0.18F;
    /**
     * View-space centre of the held weapon. Rotating around this point makes
     * the muzzle and stock move in opposite directions instead of rotating the
     * whole gun around the camera. All first-person guns are normalized around
     * tag_view, so this pivot deliberately stays outside content/model scale.
     */
    private static final float WEAPON_SWAY_PIVOT_Y = -0.10F;
    private static final float WEAPON_SWAY_PIVOT_Z = -0.48F;
    private float idleTime;
    private long lastUpdateNanos;
    private float globalScale = 1.0F;
    private float idleScale = 1.0F;
    private float moveInertialScale = 1.0F;
    private float rxPre, ryPre, rzPre, txPre, tyPre, tzPre;
    private float walkTxPre, walkTyPre;
    private float rxPost, ryPost, rzPost, txPost, tyPost, tzPost;
    private float modelRollPost;
    private float cantedMovementBlend;
    private float movementRollPre;
    private GlobalGunAnimationHandler() {
    }

    public void clientTick(LocalPlayer player) {
        if (player != null) {
            MOVING_INERTIAL_HANDLER.handle(player);
            MOVING_INERTIAL_HANDLER.tick60HzEquivalent();
        }
    }

    public void update(float partialTick, LocalPlayer player, GunDefinition definition,
                       String weaponIdentity) {
        long now = System.nanoTime();
        if (lastUpdateNanos == 0L) {
            lastUpdateNanos = now - 1_000_000L;
        }
        float delta = (now - lastUpdateNanos) / 1_000_000_000.0F;
        lastUpdateNanos = now;
        idleTime += delta;
        if (idleTime > PI * 2.6666667F) {
            idleTime = 0.0F;
        }
        globalScale = Math.clamp(GunWeaponStatus.INSTANCE.secondsFromLastShoot() * 5.0F, 0.25F, 1.0F);
        if (player != null && player.isSprinting()) {
            globalScale *= 1.2F;
        }
        moveInertialScale = globalScale;
        idleScale = globalScale;
        globalScale *= 1.0F - GunSprintingHandler.INSTANCE.progress(partialTick);
        if (player == null || definition == null) {
            WEAPON_SWAY.reset();
        } else {
            WEAPON_SWAY.update(delta,
                    player.getViewYRot(partialTick),
                    player.getViewXRot(partialTick),
                    Math.max(GunWeaponStatus.INSTANCE.aimingProgress(partialTick),
                            RuntimeGunState.cantedAimProgress(partialTick)),
                    definition.weaponSwaySettings(),
                    weaponIdentity);
        }
    }

    public void resetWeaponSway() {
        WEAPON_SWAY.reset();
    }

    public void applyPre(PoseStack poseStack, float partialTick, LocalPlayer player, boolean aiming) {
        resetAccumulated();
        float aimingProgress = GunWeaponStatus.INSTANCE.aimingProgress(partialTick);
        cantedMovementBlend = CantedMovementProfile.blend(RuntimeGunState.cantedAimProgress(partialTick));
        calcIdle(aimingProgress);
        calcMoveInertial(partialTick);
        calcMoveBob(partialTick, player);
        calcSprintFlight(partialTick, aimingProgress);
        finalApplyPre(poseStack, aimingProgress, aiming);
        applyWeaponSway(poseStack, WEAPON_SWAY, cantedMovementBlend);
    }

    public void applyPost(PoseStack poseStack, float partialTick, LocalPlayer player, boolean aiming,
                          GunDefinition definition, float translationCompensation) {
        if (GunSprintingHandler.usesProceduralSprint(definition)) {
            calcSprinting(partialTick, player, definition);
        }
        float aimingProgress = GunWeaponStatus.INSTANCE.aimingProgress(partialTick);
        finalApplyPost(poseStack, 1.0F - aimingProgress, 1.0F - aimingProgress,
                translationCompensation);
    }

    static void applyWeaponSway(PoseStack poseStack, WeaponSwayController sway, float cantedBlend) {
        // Scale the rendered pose only. Keep the spring running through aim changes.
        float scale = CantedMovementProfile.turnScale(cantedBlend);
        poseStack.translate(sway.locationX() * scale, sway.locationY() * scale, sway.locationZ() * scale);
        poseStack.translate(0.0F, WEAPON_SWAY_PIVOT_Y, WEAPON_SWAY_PIVOT_Z);
        poseStack.rotate(new Quaternionf().rotateXYZ(
                sway.pitchOffset() * scale, sway.yawOffset() * scale, sway.rollOffset() * scale));
        poseStack.translate(0.0F, -WEAPON_SWAY_PIVOT_Y, -WEAPON_SWAY_PIVOT_Z);
    }

    private void calcMoveInertial(float partialTick) {
        float f = moveInertialScale * moveInertialScale;
        if (!GunSprintingHandler.INSTANCE.flightMotion().ownsVerticalMotion()) {
            tyPre -= MOVING_INERTIAL_HANDLER.getYOffset(partialTick) * f * 0.5F
                    * CantedMovementProfile.verticalScale(cantedMovementBlend);
        }
        addMovementRoll(-MOVING_INERTIAL_HANDLER.getXOffset(partialTick) * (0.35F + f * 0.55F));
    }

    private void calcSprintFlight(float partialTick, float aimingProgress) {
        SprintFlightMotion motion = GunSprintingHandler.INSTANCE.flightMotion();
        float aim = Math.max(aimingProgress, RuntimeGunState.cantedAimProgress(partialTick));
        float weight = 1.0F - Math.clamp(aim, 0.0F, 1.0F);
        tyPre += motion.verticalOffset(partialTick) * weight / VIEW_TRANSLATION_SCALE;
        rxPre += motion.pitchOffset(partialTick) * weight;
    }

    private void calcSprinting(float partialTick, LocalPlayer player, GunDefinition definition) {
        float progress = GunSprintingHandler.INSTANCE.progress(partialTick);
        if (player == null || progress <= 0.0F) {
            return;
        }
        GunDefinition.DisplayTransform transform = definition == null ? null : definition.sprintingTransform();
        float[] translation = transform == null ? new float[] {-0.16F, -0.12F, 0.20F} : transform.translation();
        float[] rotation = transform == null ? new float[] {-11.459F, 31.513F, 20.054F} : transform.rotation();
        float smooth = progress * progress * (3.0F - 2.0F * progress);
        float easeIn = progress * progress;
        txPost += Mth.lerp(smooth, 0.0F, translation[0]);
        tyPost += Mth.lerp(easeIn, 0.0F, translation[1]);
        tzPost += Mth.lerp(easeIn, 0.0F, translation[2]);
        rxPost += Mth.lerp(smooth, 0.0F, (float) Math.toRadians(rotation[0]));
        ryPost += Mth.lerp(easeIn, 0.0F, (float) Math.toRadians(rotation[1]));
        rzPost += Mth.lerp(progress, 0.0F, (float) Math.toRadians(rotation[2]));

        var stride = GunSprintingHandler.INSTANCE.proceduralStride();
        if (stride == null) return;
        float phase = -PI - stride.sample(partialTick);
        float anchor = -PI - stride.anchorPhase();
        float mix = stride.anchorWeight();
        float bob = stride.bob(partialTick) * progress * 3.0F;
        float sin = Mth.lerp(mix, Mth.sin(phase), Mth.sin(anchor)) * bob;
        rxPost -= Mth.lerp(mix, Math.abs(Mth.cos(phase)), Math.abs(Mth.cos(anchor))) * bob * 0.5F;
        rxPost += Mth.lerp(mix, Mth.sin(phase * 2), Mth.sin(anchor * 2)) * 0.15F * bob;
        ryPost -= sin * 0.5F;
        float offset = PI * 0.035F * Math.max(bob, 1.0F);
        tyPost -= Mth.lerp(mix, Math.abs(Mth.cos(phase - offset)), Math.abs(Mth.cos(anchor - offset))) * bob;
        tyPost += 0.3F * bob;
        txPost += sin * 1.25F;
    }

    private void calcIdle(float aimingProgress) {
        float idle = idleTime * 1.5F;
        float f = 1.0F - aimingProgress * 0.75F;
        float sin = Mth.sin(idle);
        float cos = Mth.cos(idle * 0.5F);
        rxPre += Mth.sin(idleTime * 0.75F) * 0.005F * idleScale * f;
        ryPost += cos * 0.009F * idleScale * f;
        txPre -= cos * 0.005F * idleScale * f;
        tyPre += sin * 0.011F * idleScale * f;
        tzPre += sin * 0.0015F * idleScale * f;
    }

    private void calcMoveBob(float partialTick, LocalPlayer player) {
        if (player == null) return;
        var avatar = player.avatarState();
        float distance = avatar.getInterpolatedWalkDistance(1);
        float walkSwing = Math.min(distance - avatar.getInterpolatedWalkDistance(0), 0.25F);
        float walkDist = -(distance + walkSwing * partialTick) * PI;
        float bob = avatar.getInterpolatedBob(partialTick) * globalScale
                * GunSprintingHandler.INSTANCE.groundMotion(partialTick);
        walkTxPre += bob * Mth.sin(walkDist) * 0.07F
                * CantedMovementProfile.horizontalScale(cantedMovementBlend);
        walkTyPre -= bob * (0.5F - Math.abs(Mth.cos(walkDist - PI * 0.1F))) * 0.35F
                * CantedMovementProfile.verticalScale(cantedMovementBlend);
        tzPost += (bob * Math.abs(Mth.sin(walkDist - PI * 0.013F)) * 0.014F + bob * 0.18F)
                * CantedMovementProfile.rotationScale(cantedMovementBlend);
        rxPost += (Math.abs(Mth.cos(walkDist - PI * 0.02F * bob))
                - Math.clamp(-walkDist * bob, 0.0F, 0.3F)) * bob * 0.175F
                * CantedMovementProfile.rotationScale(cantedMovementBlend);
        addMovementRoll(-Math.clamp(Mth.sin(walkDist * 2.0F) * 1.1F, -1.0F, 1.0F) * bob * 0.06F);
    }

    private void addMovementRoll(float roll) {
        modelRollPost += roll * (1.0F - cantedMovementBlend);
        movementRollPre += CantedMovementProfile.viewRoll(roll, cantedMovementBlend);
    }

    private void finalApplyPre(PoseStack poseStack, float aimingProgress, boolean aiming) {
        float f = 1.0F - aimingProgress * 0.65F;
        float f2 = 1.0F - aimingProgress * 0.35F;
        poseStack.translate(txPre * f * VIEW_TRANSLATION_SCALE
                        + walkTxPre * f * WALK_TRANSLATION_SCALE,
                tyPre * f * VIEW_TRANSLATION_SCALE
                        + walkTyPre * f * WALK_TRANSLATION_SCALE,
                tzPre * f * VIEW_TRANSLATION_SCALE);
        poseStack.rotate(new Quaternionf().rotateXYZ(rxPre, ryPre * f2, rzPre * f2));
        if (movementRollPre != 0.0F) {
            poseStack.translate(0.0F, WEAPON_SWAY_PIVOT_Y, WEAPON_SWAY_PIVOT_Z);
            poseStack.rotate(new Quaternionf().rotateZ(movementRollPre));
            poseStack.translate(0.0F, -WEAPON_SWAY_PIVOT_Y, -WEAPON_SWAY_PIVOT_Z);
        }
        if (aiming) {
            finalApplyPost(poseStack, aimingProgress, 0.0F, 1.0F);
        }
    }

    private void finalApplyPost(PoseStack poseStack, float rScale, float tScale,
                                float translationCompensation) {
        if (rScale < 1e-5F && tScale < 1e-5F) {
            return;
        }
        float aiming = 1.0F - rScale;
        float f = (1.0F - aiming * 0.3F) * rScale;
        poseStack.translate(txPost * tScale * VIEW_TRANSLATION_SCALE * translationCompensation,
                tyPost * tScale * VIEW_TRANSLATION_SCALE * translationCompensation,
                tzPost * tScale * VIEW_TRANSLATION_SCALE * translationCompensation);
        poseStack.rotate(new Quaternionf().rotateXYZ(rxPost * f, ryPost * f, rzPost * f * f));
        // The source convention uses Z for semantic post-roll because its gun points along Z.
        // These models point along +X, so apply walk/strafe roll around the actual barrel axis.
        if (modelRollPost != 0.0F) {
            poseStack.rotate(new Quaternionf().rotateXYZ(modelRollPost * f * f, 0.0F, 0.0F));
        }
        rxPost = ryPost = rzPost = 0.0F;
        txPost = tyPost = tzPost = 0.0F;
        modelRollPost = 0.0F;
    }

    private void resetAccumulated() {
        rxPre = 0.0F;
        ryPre = 0.0F;
        rzPre = 0.0F;
        txPre = 0.0F;
        tyPre = 0.0F;
        tzPre = 0.0F;
        movementRollPre = 0.0F;
        walkTxPre = 0.0F;
        walkTyPre = 0.0F;
        rxPost = 0.0F;
        ryPost = 0.0F;
        rzPost = 0.0F;
        txPost = 0.0F;
        tyPost = 0.0F;
        tzPost = 0.0F;
        modelRollPost = 0.0F;
    }

    private static final class MovingInertialHandler {
        private static final float OFFSET_SCALE = 0.2F;
        private static final float MAX_OFFSET = 0.5F;
        private static final float MIN_OFFSET = -0.3F;

        private float lastPlayerYSpeed;
        private float lastPlayerXSpeed;
        private float yAcceleration;
        private float xAcceleration;
        private float yVelocity;
        private float xVelocity;
        private float yOffset;
        private float xOffset;
        private float previousYOffset;
        private float previousXOffset;
        private boolean working;

        private float getYOffset(float partialTick) {
            float offset = Mth.lerp(Math.clamp(partialTick, 0.0F, 1.0F), previousYOffset, yOffset)
                    * OFFSET_SCALE;
            if (offset < 0.0F) {
                offset *= 0.8F;
            }
            return Math.clamp(offset, MIN_OFFSET, MAX_OFFSET);
        }

        private float getXOffset(float partialTick) {
            float offset = Mth.lerp(Math.clamp(partialTick, 0.0F, 1.0F), previousXOffset, xOffset)
                    * OFFSET_SCALE;
            return Math.clamp(offset, MIN_OFFSET, MAX_OFFSET);
        }

        private void handle(LocalPlayer player) {
            float ySpeed = (float) (player.getY() - player.yOld);
            float xSpeed = sidewaysSpeed(player);
            yAcceleration = ySpeed - lastPlayerYSpeed;
            xAcceleration = xSpeed - lastPlayerXSpeed;
            if (yAcceleration < 0.0F) {
                yAcceleration *= 0.5F;
            }
            if (yAcceleration != 0.0F || xAcceleration != 0.0F) {
                working = true;
            }
            lastPlayerYSpeed = ySpeed;
            lastPlayerXSpeed = xSpeed;
        }

        private static float sidewaysSpeed(LocalPlayer player) {
            Vec3 motion = player.getDeltaMovement();
            float yaw = player.getYRot();
            float sideX = (float) Math.cos(Math.toRadians(yaw));
            float sideZ = (float) Math.sin(Math.toRadians(yaw));
            return (float) (motion.x * sideX + motion.z * sideZ);
        }

        private void tick60HzEquivalent() {
            previousXOffset = xOffset;
            previousYOffset = yOffset;
            step();
            step();
            step();
        }

        private void step() {
            if (!working) return;
            xVelocity += xAcceleration * 0.6F;
            yVelocity += yAcceleration * 0.7F;
            yOffset += yVelocity * 0.15F;
            xOffset += xVelocity * 0.12F;
            yVelocity -= yOffset * 0.12F;
            xVelocity -= xOffset * 0.12F;
            yVelocity *= 0.7F;
            xVelocity *= 0.85F;
            if (Math.abs(yVelocity) < 1.0E-5F && Math.abs(yOffset) < 1.0E-5F
                    && Math.abs(yAcceleration) < 1.0E-5F
                    && Math.abs(xVelocity) < 1.0E-5F && Math.abs(xOffset) < 1.0E-5F
                    && Math.abs(xAcceleration) < 1.0E-5F) {
                yVelocity = 0.0F;
                yOffset = 0.0F;
                yAcceleration = 0.0F;
                xVelocity = 0.0F;
                xOffset = 0.0F;
                xAcceleration = 0.0F;
                working = false;
            }
        }
    }
}
