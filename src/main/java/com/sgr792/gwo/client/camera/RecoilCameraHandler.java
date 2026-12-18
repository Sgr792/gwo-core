package com.sgr792.gwo.client.camera;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import org.joml.Vector2f;

public final class RecoilCameraHandler {
    public static final RecoilCameraHandler INSTANCE = new RecoilCameraHandler();
    private static final float SCALE = 1.22F;
    private static final float MIN_RECOVERY_DELAY_SECONDS = 0.10F;
    private static final float MAX_RECOVERY_DELAY_SECONDS = 0.12F;
    private float pitchToRecovery;
    private float pitchTotal;
    private float yawToRecovery;
    private float lastPlayerXRot;
    private float lastPlayerYRot;
    private boolean firstFrame = true;
    private final org.joml.Vector3f visualKick = new org.joml.Vector3f();
    private final org.joml.Quaternionf visualRotation = new org.joml.Quaternionf();

    private RecoilCameraHandler() {
    }

    public void update(float deltaSeconds) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) {
            firstFrame = true;
            return;
        }
        if (firstFrame) {
            lastPlayerXRot = player.getXRot();
            lastPlayerYRot = player.getYRot();
            firstFrame = false;
            return;
        }
        float mouseDeltaX = player.getXRot() - lastPlayerXRot;
        float mouseDeltaY = player.getYRot() - lastPlayerYRot;
        Vector2f speed = RecoilHandler.INSTANCE.cameraSpeed();
        float recoilPitchDelta = minecraftPitchDelta(speed.x);
        float recoilYawDelta = speed.y * SCALE;
        boolean autoRecovery = autoRecovery();

        if (autoRecovery) {
            pitchToRecovery += recoilPitchDelta;
            pitchTotal += recoilPitchDelta;
            yawToRecovery += recoilYawDelta;
        } else {
            // Keep the actual recoil impulse, but do not retain recovery debt which could be
            // applied later after switching to another weapon with automatic recovery enabled.
            pitchToRecovery = 0.0F;
            pitchTotal = 0.0F;
            yawToRecovery = 0.0F;
        }

        if (autoRecovery && pitchToRecovery != 0.0F
                && Math.signum(mouseDeltaX) != Math.signum(pitchToRecovery)) {
            float old = pitchToRecovery;
            pitchToRecovery += mouseDeltaX;
            if (Math.signum(pitchToRecovery) != Math.signum(old)) pitchToRecovery = 0.0F;
        }
        if (autoRecovery && yawToRecovery != 0.0F
                && Math.signum(mouseDeltaY) != Math.signum(yawToRecovery)) {
            float old = yawToRecovery;
            yawToRecovery += mouseDeltaY;
            if (Math.signum(yawToRecovery) != Math.signum(old)) yawToRecovery = 0.0F;
        }
        RecoveryTiming timing = recoveryTiming();
        if (autoRecovery && (pitchToRecovery != 0.0F || pitchTotal != 0.0F) && recoveryReady(
                GunWeaponStatus.INSTANCE.secondsFromLastShoot(), timing.delaySeconds())) {
            float recoverySpeed = recoveryFactor(RecoilHandler.INSTANCE.cameraControlSpeed(), deltaSeconds,
                    GunWeaponStatus.INSTANCE.secondsFromLastShoot(), timing);
            float recovery = pitchToRecovery * recoverySpeed;
            pitchToRecovery -= recovery;
            recoilPitchDelta -= recovery;
            pitchTotal -= pitchTotal * recoverySpeed;
        }
        if (autoRecovery && yawToRecovery != 0.0F && recoveryReady(
                GunWeaponStatus.INSTANCE.secondsFromLastShoot(), timing.delaySeconds())) {
            float recovery = yawToRecovery * recoveryFactor(1.0F, deltaSeconds,
                    GunWeaponStatus.INSTANCE.secondsFromLastShoot(), timing);
            yawToRecovery -= recovery;
            recoilYawDelta -= recovery;
        }
        player.setXRot(player.getXRot() + recoilPitchDelta);
        player.setYRot(player.getYRot() + recoilYawDelta);
        lastPlayerXRot = player.getXRot();
        lastPlayerYRot = player.getYRot();
    }

    public void onBobbingView(PoseStack poseStack) {
        RecoilHandler.INSTANCE.sampleCameraShake(visualKick);
        if (visualKick.lengthSquared() != 0.0F) {
            poseStack.rotate(visualRotation.rotationXYZ(visualKick.x, visualKick.y, visualKick.z));
        }
    }

    public void clear() {
        pitchToRecovery = 0.0F;
        pitchTotal = 0.0F;
        yawToRecovery = 0.0F;
        firstFrame = true;
    }

    static float minecraftPitchDelta(float cameraPitchSpeed) {
        return -cameraPitchSpeed * SCALE;
    }

    private static boolean autoRecovery() {
        var definition = RecoilHandler.INSTANCE.activeDefinition();
        return definition == null || definition.recoilSettings().autoRecovery();
    }

    private static RecoveryTiming recoveryTiming() {
        GunWeaponStatus status = GunWeaponStatus.INSTANCE;
        var definition = RecoilHandler.INSTANCE.activeDefinition();
        if (definition == null) {
            return new RecoveryTiming(recoveryDelaySeconds(status.fireIntervalSeconds()), 0.0F);
        }
        var settings = definition.recoilSettings();
        float delay = settings.recoveryDelayMs() >= 0
                ? settings.recoveryDelayMs() / 1000.0F
                : recoveryDelaySeconds(status.fireIntervalSeconds());
        return new RecoveryTiming(delay, settings.recoveryDurationMs() / 1000.0F);
    }

    /**
     * Camera recovery is a presentation timing rule, not the weapon fire-rate lockout.
     * Fast automatic weapons still wait until no new shot arrives for at least 100 ms,
     * while slow pump/bolt weapons are capped at 120 ms instead of inheriting their
     * several-hundred-millisecond mechanical cycle. The shot timer itself prevents
     * recovery between continuously fired rounds, so recoil heat must not gate this.
     */
    static float recoveryDelaySeconds(float fireIntervalSeconds) {
        return Math.clamp(fireIntervalSeconds + 0.005F,
                MIN_RECOVERY_DELAY_SECONDS, MAX_RECOVERY_DELAY_SECONDS);
    }

    static boolean recoveryReady(float secondsFromLastShoot, float delaySeconds) {
        return secondsFromLastShoot > delaySeconds;
    }

    /**
     * Retains the familiar recovery response, but an explicitly configured duration also creates
     * a hard hand-off deadline. That lets a pump shotgun finish lowering before its rechamber
     * animation begins instead of allowing two independent motions to overlap.
     */
    static float recoveryFactor(float controlSpeed, float deltaSeconds, float secondsFromLastShoot,
                                RecoveryTiming timing) {
        float regular = Math.min(0.2F * controlSpeed * deltaSeconds * 20.0F, 1.0F);
        if (timing.durationSeconds() <= 0.0F) return regular;
        float remaining = timing.delaySeconds() + timing.durationSeconds() - secondsFromLastShoot;
        if (remaining <= deltaSeconds) return 1.0F;
        return Math.max(regular, Math.min(deltaSeconds / remaining, 1.0F));
    }

    record RecoveryTiming(float delaySeconds, float durationSeconds) {
    }
}
