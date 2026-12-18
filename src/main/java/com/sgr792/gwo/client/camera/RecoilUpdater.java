package com.sgr792.gwo.client.camera;

import com.mojang.blaze3d.vertex.PoseStack;
import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.content.AxisDirection;
import com.sgr792.gwo.client.animation.RuntimeGunState;
import net.minecraft.util.Mth;
import org.joml.Vector2f;
import org.joml.Vector3f;

import java.util.SplittableRandom;
import java.util.concurrent.locks.ReentrantLock;

public final class RecoilUpdater {
    private static final float MIN_SUSTAINED_VERTICAL_FRACTION = 0.35F;
    private static final float MIN_TOTAL_VERTICAL_FRACTION = 0.15F;
    private final SplittableRandom random = new SplittableRandom(System.currentTimeMillis());
    // Do not consume gameplay/camera recoil randomness when optional model shake is enabled.
    private final SplittableRandom modelRandom = new SplittableRandom();
    private final Vector2f renderMotion = new Vector2f();
    private final CameraRecoilKick cameraKick = new CameraRecoilKick();
    private final SmoothRecoilNoise noiseX = new SmoothRecoilNoise(3000L + random.nextLong(1000L));
    private final SmoothRecoilNoise noiseY = new SmoothRecoilNoise(5000L + random.nextLong(1000L));
    private final Vector2f cameraSpeed = new Vector2f();
    private final ReentrantLock renderStateLock = new ReentrantLock();

    private RecoilData data;
    private volatile GunDefinition.RecoilProfile currentProfile;
    private float noiseTimerX = random.nextFloat() * 200.0F;
    private float noiseTimerY = random.nextFloat() * 200.0F;
    private float gunDisplacementZ;
    private float gunVelocityZ;
    private float gunDisplacementSide;
    private float gunVelocitySide;
    private float cameraUpSpeed;
    private float cameraRandomPitchSpeed;
    private float cameraRandomYawSpeed;
    private float heat;
    private float previousRenderZ;
    private float currentRenderZ;
    private float previousRenderSide;
    private float currentRenderSide;
    private boolean recoilReturning;
    private long lastRenderPublishNanos = System.nanoTime();

    public void setRecoilData(RecoilData data) {
        if (data == null) {
            clear();
            return;
        }
        if (this.data != null && this.data.definition() == data.definition()) return;
        this.data = data;
        currentProfile = data.profile(0.0F);
        noiseTimerX = random.nextFloat() * 200.0F;
        noiseTimerY = random.nextFloat() * 200.0F;
        clearMotion();
    }

    public void onShoot() {
        if (data == null) return;
        GunWeaponStatus status = GunWeaponStatus.INSTANCE;
        GunDefinition.RecoilProfile profile = updateProfile(effectiveAimProgress(status));
        float dynamic = status.playerDynamicFactor();
        float control = Math.max(0.1F, status.recoilControl() * dynamic);
        float stability = Math.max(0.1F, status.stability() * dynamic);
        float impulseValue = Math.max(0.1F, status.impulse());
        float controlFactor = 1.0F / control;
        float stabilityFactor = 1.0F / stability;
        float delta = Math.min(status.secondsFromLastShoot(), 1.0F) * 22.0F;
        noiseTimerX += delta;
        noiseTimerY += delta;

        float signedImpulseZ = -Math.abs(profile.impulseZ()) * impulseValue;
        float modelImpulseZ = modelBackImpulse(signedImpulseZ, profile.modelBack());
        float lever = profile.leverArmY() * controlFactor;
        float torqueImpulsePitch = lever * signedImpulseZ * profile.modelRotate()
                * (0.6F + heat * 0.4F) * randomRange(0.9F, 1.1F);

        float dynamicRandom = Mth.lerp(heat, profile.randomStart(), 1.0F)
                * stabilityFactor * (float) Math.sqrt(impulseValue);
        float randPitch = (noiseX.sample(noiseTimerX) + randomRange(-0.25F, 0.25F))
                * profile.randomPitch() * dynamicRandom * profile.randomXChangeRate();
        float randYawDir = noiseY.sample(noiseTimerY) + randomRange(-0.25F, 0.25F);
        float randYaw = randYawDir * profile.randomYaw() * dynamicRandom * profile.randomYChangeRate();
        float randPitchCamera = randPitch > 0.0F ? randPitch * 0.7F : randPitch;

        float modelDirection = 0.0F;
        if (profile.modelShakeDegrees() > 0.0F) {
            float strength = 0.65F + modelRandom.nextFloat() * 0.35F;
            modelDirection = modelRandom.nextBoolean() ? strength : -strength;
        }
        addModelImpulse(modelImpulseZ, modelDirection);

        float cameraImpact = cameraImpact(profile, signedImpulseZ, torqueImpulsePitch);
        applyCameraImpulse(cameraImpact,
                randPitchCamera * profile.cameraRandomScale(),
                randYaw * profile.cameraRandomScale(),
                controlFactor, profile);

        float rollAmplitude = (randYawDir > 0.0F ? 0.0002F : -0.0002F)
                * profile.cameraShakeRoll() * profile.cameraShakeScale();
        float aimProgress = effectiveAimProgress(status);
        cameraKick.kick(cameraImpact, CameraRecoilRoll.shotImpulse(rollAmplitude, aimProgress), aimProgress);
    }

    public void update(float deltaSeconds) {
        if (data == null) return;
        GunWeaponStatus status = GunWeaponStatus.INSTANCE;
        GunDefinition.RecoilProfile profile = updateProfile(effectiveAimProgress(status));
        float dynamic = status.playerDynamicFactor();

        updateModelSpring(profile, deltaSeconds);
        publishRenderState(deltaSeconds);

        updateRecoilHeat(status.fireIntervalSeconds(), Math.max(0.1F, status.recoilControl() * dynamic),
                profile.heatRecovery());
    }

    /** One shot impulse, with a signed lateral component. Positions remain continuous during bursts. */
    void addModelImpulse(float impulse, float direction) {
        gunVelocityZ += impulse;
        gunVelocitySide += impulse * Math.clamp(direction, -1.0F, 1.0F);
    }

    /** All model components share stiffness, damping phase and timestep; no second shake oscillator. */
    void updateModelSpring(GunDefinition.RecoilProfile profile, float deltaSeconds) {
        recoilReturning = recoilBackDampingPhase(recoilReturning, gunDisplacementZ, gunVelocityZ);
        float damping = recoilReturning ? profile.springDampingReturn() : profile.springDampingKick();
        gunVelocityZ = (gunVelocityZ - profile.springStiffness() * gunDisplacementZ * deltaSeconds)
                / (1.0F + damping * deltaSeconds);
        gunDisplacementZ += gunVelocityZ * deltaSeconds;
        gunVelocitySide = (gunVelocitySide - profile.springStiffness() * gunDisplacementSide * deltaSeconds)
                / (1.0F + damping * deltaSeconds);
        gunDisplacementSide += gunVelocitySide * deltaSeconds;
    }

    public void applyTransformPost(PoseStack poseStack) {
        if (data == null) return;
        GunDefinition definition = data.definition();
        GunDefinition.RecoilProfile profile = currentProfile;
        if (profile == null) return;
        if (profile.rootTranslationScale() <= 0.0F) return;
        sampleModelMotion();
        float displacement = renderMotion.x;
        Vector3f backOffset = modelBackOffset(definition, displacement * profile.rootTranslationScale());
        poseStack.translate(backOffset.x, backOffset.y, backOffset.z);
        if (profile.modelPitchDegrees() > 0.0F) {
            Vector3f axis = modelPitchAxis(definition);
            if (axis.lengthSquared() > 0.0F) {
                poseStack.rotate(new org.joml.Quaternionf().rotationAxis(
                        (float) Math.toRadians(modelPitchDegrees(profile, displacement)), axis));
            }
        }
        if (profile.modelShakeDegrees() > 0.0F) {
            float radians = (float) Math.toRadians(modelShakeDegrees(profile, displacement, renderMotion.y));
            Vector3f up = definition.coordinateSystem() == GunDefinition.CoordinateSystem.BLENDER
                    ? new Vector3f(0, 0, 1) : new Vector3f(0, 1, 0);
            poseStack.rotate(new org.joml.Quaternionf().rotationAxis(radians, up));
        }
    }

    public Vector2f getCameraSpeed() {
        cameraSpeed.set(cameraUpSpeed + cameraRandomPitchSpeed, cameraRandomYawSpeed);
        return cameraSpeed;
    }

    public float getCamShakeZ(float timeSinceShot) {
        // Keep the caller API, but never use the per-shot timer to restart or truncate the response.
        if (data == null) return 0.0F;
        renderStateLock.lock();
        try {
            float alpha = (System.nanoTime() - lastRenderPublishNanos) / 10_000_000.0F;
            return cameraKick.sampleRoll(alpha);
        } finally {
            renderStateLock.unlock();
        }
    }

    public void sampleCameraShake(Vector3f target) {
        if (data == null) {
            target.zero();
            return;
        }
        renderStateLock.lock();
        try {
            float alpha = (System.nanoTime() - lastRenderPublishNanos) / 10_000_000.0F;
            cameraKick.sample(alpha, target);
        } finally {
            renderStateLock.unlock();
        }
    }

    public float getRecoilHeat() {
        return heat;
    }

    public float cameraControlSpeed() {
        GunDefinition.RecoilProfile profile = currentProfile;
        return profile == null ? 1.0F : profile.cameraControlSpeed();
    }

    public void clear() {
        data = null;
        currentProfile = null;
        clearMotion();
    }

    private GunDefinition.RecoilProfile updateProfile(float aimingProgress) {
        GunDefinition.RecoilProfile profile = data.profile(aimingProgress);
        currentProfile = profile;
        return profile;
    }

    private static float effectiveAimProgress(GunWeaponStatus status) {
        return Math.max(status.aimingProgress(), RuntimeGunState.cantedAimProgress());
    }

    private void clearMotion() {
        gunDisplacementZ = gunVelocityZ = 0.0F;
        gunDisplacementSide = gunVelocitySide = 0.0F;
        recoilReturning = false;
        cameraUpSpeed = cameraRandomPitchSpeed = cameraRandomYawSpeed = 0.0F;
        cameraKick.clear();
        heat = 0.0F;
        previousRenderZ = currentRenderZ = 0.0F;
        previousRenderSide = currentRenderSide = 0.0F;
        lastRenderPublishNanos = System.nanoTime();
    }

    private void publishRenderState(float deltaSeconds) {
        renderStateLock.lock();
        try {
            cameraKick.update(deltaSeconds);
            previousRenderZ = currentRenderZ;
            currentRenderZ = gunDisplacementZ;
            previousRenderSide = currentRenderSide;
            currentRenderSide = gunDisplacementSide;
            lastRenderPublishNanos = System.nanoTime();
        } finally {
            renderStateLock.unlock();
        }
    }

    private void sampleModelMotion() {
        renderStateLock.lock();
        try {
            float alpha = Math.clamp((System.nanoTime() - lastRenderPublishNanos) / 10_000_000.0F, 0.0F, 1.0F);
            renderMotion.set(Mth.lerp(alpha, previousRenderZ, currentRenderZ),
                    Mth.lerp(alpha, previousRenderSide, currentRenderSide));
        } finally {
            renderStateLock.unlock();
        }
    }

    private void updateRecoilHeat(float fireInterval, float control, float recovery) {
        float friction = Math.clamp(-0.35F * (control - 1.0F) + 0.95F, 0.25F, 0.97F);
        cameraUpSpeed *= friction;
        cameraRandomPitchSpeed *= friction;
        cameraRandomYawSpeed *= friction;
        if (Math.abs(cameraUpSpeed) < 0.001F) cameraUpSpeed = 0.0F;
        if (Math.abs(cameraRandomPitchSpeed) < 0.001F) cameraRandomPitchSpeed = 0.0F;
        if (Math.abs(cameraRandomYawSpeed) < 0.001F) cameraRandomYawSpeed = 0.0F;
        if (GunWeaponStatus.INSTANCE.secondsFromLastShoot() > fireInterval + 0.05F) {
            heat = Math.max(0.0F, heat - Math.max(0.1F, recovery * control));
        }
    }

    private void applyCameraImpulse(float base, float randomPitch, float randomYaw, float controlFactor,
                                    GunDefinition.RecoilProfile profile) {
        float stableDuration = profile.stableShots();
        float shotsToStable = Math.clamp(stableDuration * controlFactor, 1.5F, 25.0F);
        float jumpFactor = Math.clamp(GunWeaponStatus.INSTANCE.secondsFromLastJump() * 2.0F, 0.5F, 1.0F);
        heat = Math.min(1.0F, heat + 1.0F / shotsToStable);
        float heatFactor = (float) Math.pow(heat, 0.75F) * (1.0F - profile.defaultStable()) * jumpFactor;
        cameraUpSpeed = sustainedVerticalSpeed(base, heatFactor, profile.sustainedVerticalFraction());
        cameraRandomPitchSpeed = boundedRandomPitchSpeed(
                base, cameraUpSpeed, cameraRandomPitchSpeed + randomPitch * heatFactor);
        cameraRandomYawSpeed += randomYaw * heatFactor;
    }

    static float sustainedVerticalSpeed(float base, float heatFactor) {
        return sustainedVerticalSpeed(base, heatFactor, MIN_SUSTAINED_VERTICAL_FRACTION);
    }

    static float sustainedVerticalSpeed(float base, float heatFactor, float minimumFraction) {
        float positiveBase = Math.max(0.0F, base);
        float heat = Math.clamp(heatFactor, 0.0F, 1.0F);
        return positiveBase * Mth.lerp(
                heat, 1.0F, Math.clamp(minimumFraction, 0.0F, 1.0F));
    }

    static float boundedRandomPitchSpeed(float base, float sustainedSpeed,
                                         float accumulatedRandomSpeed) {
        float minimumTotal = Math.max(0.0F, base) * MIN_TOTAL_VERTICAL_FRACTION;
        return Math.max(accumulatedRandomSpeed, minimumTotal - sustainedSpeed);
    }

    static float modelPitchDegrees(GunDefinition.RecoilProfile profile, float displacement) {
        return profile.modelPitchDegrees() * modelRecoilFraction(profile, displacement);
    }

    static float modelShakeDegrees(GunDefinition.RecoilProfile profile, float displacement, float side) {
        float envelope = modelRecoilFraction(profile, displacement);
        return profile.modelShakeDegrees() * Math.clamp(side / modelRecoilScale(profile), -envelope, envelope);
    }

    private static float modelRecoilFraction(GunDefinition.RecoilProfile profile, float displacement) {
        return Math.clamp(displacement / modelRecoilScale(profile), 0.0F, 1.0F);
    }

    private static float modelRecoilScale(GunDefinition.RecoilProfile profile) {
        // Normalize by the single-shot spring scale; sustained fire cannot grow the visual tilt indefinitely.
        return Math.max(0.001F, Math.abs(profile.impulseZ()) * profile.modelBack()
                / (float) Math.sqrt(Math.max(1.0F, profile.springStiffness())) * 0.55F);
    }

    static Vector3f modelPitchAxis(GunDefinition definition) {
        AxisDirection forward = definition.modelForwardAxis();
        Vector3f up = definition.coordinateSystem() == GunDefinition.CoordinateSystem.BLENDER
                ? new Vector3f(0, 0, 1) : new Vector3f(0, 1, 0);
        Vector3f axis = new Vector3f(forward.x(), forward.y(), forward.z()).cross(up);
        return axis.lengthSquared() > 0 ? axis.normalize() : axis;
    }

    static Vector3f modelBackOffset(GunDefinition definition, float back) {
        AxisDirection axis = definition == null
                ? AxisDirection.POSITIVE_X : definition.modelForwardAxis();
        return new Vector3f(-axis.x() * back, -axis.y() * back, -axis.z() * back);
    }

    /** Ends the model-space recoil spring without discarding the active gun definition. */
    public void cancelMotionForAction() {
        clearMotion();
    }

    static float recoilSpringDamping(GunDefinition.RecoilProfile profile,
                                     float displacement, float velocity) {
        return recoilBackDampingPhase(false, displacement, velocity)
                ? profile.springDampingReturn() : profile.springDampingKick();
    }

    /** Positive camera speed is converted to negative Minecraft pitch, which points upward. */
    static float cameraImpact(GunDefinition.RecoilProfile profile,
                              float signedImpulseZ, float torqueImpulsePitch) {
        return -profile.cameraImpactScale()
                * (torqueImpulsePitch + signedImpulseZ * profile.cameraDirectImpulseScale());
    }

    /** The spring stores a positive backward distance; modelForwardAxis maps it into model space. */
    static float modelBackImpulse(float signedImpulseZ, float modelBack) {
        return Math.abs(signedImpulseZ) * modelBack;
    }

    static boolean recoilBackDampingPhase(boolean returning, float displacement, float velocity) {
        final float epsilon = 1.0E-5F;
        if (Math.abs(displacement) <= epsilon) return Math.abs(velocity) <= epsilon ? false : returning;
        if (Math.abs(velocity) <= epsilon) return returning;
        return displacement * velocity < 0.0F;
    }

    private float randomRange(float min, float max) {
        return min + random.nextFloat() * (max - min);
    }

}
