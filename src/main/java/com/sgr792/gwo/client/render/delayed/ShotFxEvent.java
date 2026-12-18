package com.sgr792.gwo.client.render.delayed;

import com.sgr792.gwo.content.GunDefinition;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/** Immutable snapshot of every first-person effect produced by one actual fire event. */
public record ShotFxEvent(String sourceGunId, long sourceFireEventId, long gameTime,
                          Vec3 direction, Vec3 rayEndpoint,
                          Matrix4f flashPoseSnapshot, Matrix4f brassPoseSnapshot,
                          GunDefinition.MuzzleEffectSettings muzzleSettings,
                          Identifier firedAmmoId,
                          boolean includeTracer) {
    public ShotFxEvent {
        sourceGunId = sourceGunId == null ? "" : sourceGunId;
        flashPoseSnapshot = copy(flashPoseSnapshot);
        brassPoseSnapshot = copy(brassPoseSnapshot);
    }

    public ShotFxEvent(String sourceGunId, long sourceFireEventId, long gameTime,
                       Vec3 direction, Vec3 rayEndpoint, Matrix4f flashPoseSnapshot,
                       Matrix4f brassPoseSnapshot, GunDefinition.MuzzleEffectSettings muzzleSettings) {
        this(sourceGunId, sourceFireEventId, gameTime, direction, rayEndpoint,
                flashPoseSnapshot, brassPoseSnapshot, muzzleSettings, null, true);
    }

    public static ShotFxEvent of(String sourceGunId, long sourceFireEventId,
                                 long gameTime, Vec3 direction) {
        return new ShotFxEvent(sourceGunId, sourceFireEventId, gameTime,
                direction, null, null, null, null, null, true);
    }

    public static ShotFxEvent of(String sourceGunId, long sourceFireEventId,
                                 long gameTime, Vec3 direction, Vec3 rayEndpoint,
                                 Matrix4f flashPose, Matrix4f brassPose,
                                 GunDefinition.MuzzleEffectSettings muzzleSettings) {
        return new ShotFxEvent(sourceGunId, sourceFireEventId, gameTime, direction,
                rayEndpoint, flashPose, brassPose, muzzleSettings, null, true);
    }

    public static ShotFxEvent of(String sourceGunId, long sourceFireEventId,
                                 long gameTime, Vec3 direction, Vec3 rayEndpoint,
                                 Matrix4f flashPose, Matrix4f brassPose,
                                 GunDefinition.MuzzleEffectSettings muzzleSettings,
                                 boolean includeTracer) {
        return new ShotFxEvent(sourceGunId, sourceFireEventId, gameTime, direction,
                rayEndpoint, flashPose, brassPose, muzzleSettings, null, includeTracer);
    }

    public static ShotFxEvent of(String sourceGunId, long sourceFireEventId,
                                 long gameTime, Vec3 direction, Vec3 rayEndpoint,
                                 Matrix4f flashPose, Matrix4f brassPose,
                                 GunDefinition.MuzzleEffectSettings muzzleSettings,
                                 Identifier firedAmmoId, boolean includeTracer) {
        return new ShotFxEvent(sourceGunId, sourceFireEventId, gameTime, direction,
                rayEndpoint, flashPose, brassPose, muzzleSettings, firedAmmoId, includeTracer);
    }

    public Matrix4f flashPose() {
        return copy(flashPoseSnapshot);
    }

    public Matrix4f brassPose() {
        return copy(brassPoseSnapshot);
    }

    public ShotFxEvent withResolvedFx(Vec3 endpoint, Matrix4f flashPose, Matrix4f brassPose,
                                      GunDefinition.MuzzleEffectSettings settings) {
        return new ShotFxEvent(sourceGunId, sourceFireEventId, gameTime, direction,
                endpoint, flashPose, brassPose, settings, firedAmmoId, includeTracer);
    }

    @Override
    public Matrix4f flashPoseSnapshot() {
        return copy(flashPoseSnapshot);
    }

    @Override
    public Matrix4f brassPoseSnapshot() {
        return copy(brassPoseSnapshot);
    }

    private static Matrix4f copy(Matrix4f pose) {
        return pose == null ? null : new Matrix4f(pose);
    }
}
