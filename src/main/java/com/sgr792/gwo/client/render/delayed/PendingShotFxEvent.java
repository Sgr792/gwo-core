package com.sgr792.gwo.client.render.delayed;

import com.sgr792.gwo.content.GunDefinition;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/** Fire-thread ingress captured before render-graph marker poses are available. */
public record PendingShotFxEvent(String sourceGunId, long sourceFireEventId, long gameTime,
                                 Vec3 direction, Vec3 rayEndpoint,
                                 GunDefinition.MuzzleEffectSettings muzzleSettings,
                                 Identifier firedAmmoId,
                                 boolean includeTracer, com.sgr792.gwo.item.WeaponHand hand) {
    public PendingShotFxEvent(String sourceGunId, long sourceFireEventId, long gameTime,
                              Vec3 direction, Vec3 rayEndpoint, GunDefinition.MuzzleEffectSettings settings,
                              Identifier ammo, boolean includeTracer) {
        this(sourceGunId, sourceFireEventId, gameTime, direction, rayEndpoint, settings, ammo,
                includeTracer, com.sgr792.gwo.item.WeaponHand.SINGLE);
    }
    public PendingShotFxEvent {
        sourceGunId = sourceGunId == null ? "" : sourceGunId;
    }

    public ShotFxEvent resolve(Matrix4f flashPose, Matrix4f brassPose) {
        return ShotFxEvent.of(sourceGunId, sourceFireEventId, gameTime, direction,
                rayEndpoint, flashPose, brassPose, muzzleSettings, firedAmmoId, includeTracer);
    }
}
