package com.sgr792.gwo.client.render.entity;

import com.sgr792.gwo.entity.projectile.BulletEntity;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Freezes the first-person muzzle offset at shot time and hands it to the real projectile.
 * It never predicts, advances, collides, or renders a second trajectory.
 */
public final class FirstPersonTracerSnapshotManager {
    private static final int MAX_PENDING = 48;
    private static final long SNAPSHOT_LIFETIME_MS = 1_000L;
    private static final Vec3 DEFAULT_MUZZLE_CAMERA_SPACE = new Vec3(0.0D, -0.15D, -0.35D);
    private static final Map<Long, Snapshot> SNAPSHOTS = new LinkedHashMap<>();

    private FirstPersonTracerSnapshotManager() {
    }

    public static void recordShot(long fireEventId, long requestId, Vec3 shotOrigin,
                                  Vec3 muzzleCameraSpace, Vec3 muzzleDirectionCameraSpace,
                                  Vec3 shotDirection) {
        Minecraft minecraft = Minecraft.getInstance();
        if (fireEventId <= 0L || requestId <= 0L || shotOrigin == null
                || minecraft.level == null || minecraft.player == null) {
            return;
        }
        prune();
        while (SNAPSHOTS.size() >= MAX_PENDING) {
            Iterator<Long> iterator = SNAPSHOTS.keySet().iterator();
            iterator.next();
            iterator.remove();
        }
        Camera camera = minecraft.gameRenderer.mainCamera();
        Quaternionf shotCameraRotation = new Quaternionf(camera.rotation());
        Vec3 selectedMuzzle = muzzleCameraSpace == null
                ? DEFAULT_MUZZLE_CAMERA_SPACE : muzzleCameraSpace;
        SNAPSHOTS.put(fireEventId, new Snapshot(requestId, shotOrigin,
                cameraSpaceToWorldRelative(selectedMuzzle, shotCameraRotation),
                cameraDirectionToWorld(muzzleDirectionCameraSpace, shotCameraRotation),
                normalizedOrNull(shotDirection),
                shotCameraRotation, System.currentTimeMillis()));
    }

    /** Updates only a still-pending shot. Once a projectile claims the snapshot it is immutable. */
    public static boolean captureMuzzle(long fireEventId, Vec3 muzzleCameraSpace,
                                        Vec3 muzzleDirectionCameraSpace) {
        if (muzzleCameraSpace == null) return false;
        Snapshot snapshot = SNAPSHOTS.get(fireEventId);
        if (snapshot == null) return false;
        snapshot.muzzleOffset = cameraSpaceToWorldRelative(
                muzzleCameraSpace, snapshot.shotCameraRotation);
        Vec3 direction = cameraDirectionToWorld(
                muzzleDirectionCameraSpace, snapshot.shotCameraRotation);
        if (direction != null) snapshot.muzzleDirection = direction;
        return true;
    }

    public static void claim(BulletEntity entity) {
        if (entity == null || entity.getFireEventId() <= 0L) return;
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null || entity.getShooterId() != minecraft.player.getId()) return;
        if (entity.getFirstPersonShotOrigin() != null) return;
        prune();
        // Keep the per-shot snapshot available for every projectile carrying the same fire-event id.
        // Rifles still claim it once, while a shotgun's pellets all receive the identical frozen muzzle.
        Snapshot snapshot = SNAPSHOTS.get(entity.getFireEventId());
        if (snapshot != null) {
            entity.setFirstPersonShotOrigin(snapshot.shotOrigin);
            entity.setFirstPersonRenderOffset(snapshot.muzzleOffset);
            entity.setFirstPersonGunDirection(TracerRenderHelper.spreadAdjustedDirection(
                    snapshot.muzzleDirection, snapshot.shotDirection, entity.getDeltaMovement()));
        }
    }

    static Vec3[] smokeMuzzle(long fireEventId) {
        Snapshot snapshot=SNAPSHOTS.get(fireEventId);
        if(snapshot==null)return null;
        return new Vec3[]{snapshot.shotOrigin.add(snapshot.muzzleOffset),
                snapshot.muzzleDirection==null?snapshot.shotDirection:snapshot.muzzleDirection};
    }

    public static void confirm(long fireEventId, boolean tracerVisible) {
        if (!tracerVisible) SNAPSHOTS.remove(fireEventId);
    }

    public static void cancelRequest(long requestId) {
        if (requestId <= 0L) return;
        SNAPSHOTS.values().removeIf(snapshot -> snapshot.requestId == requestId);
    }

    public static void clear() {
        SNAPSHOTS.clear();
    }

    static Vec3 cameraSpaceToWorldRelative(Vec3 cameraSpaceRelative, Quaternionf rotation) {
        if (cameraSpaceRelative == null) return Vec3.ZERO;
        Vector3f offset = cameraSpaceRelative.toVector3f();
        offset.rotate(rotation);
        return new Vec3(offset.x(), offset.y(), offset.z());
    }

    static Vec3 cameraDirectionToWorld(Vec3 cameraDirection, Quaternionf rotation) {
        if (cameraDirection == null || cameraDirection.lengthSqr() < 1.0E-12D) return null;
        return cameraSpaceToWorldRelative(cameraDirection.normalize(), rotation).normalize();
    }

    private static Vec3 normalizedOrNull(Vec3 direction) {
        return direction == null || direction.lengthSqr() < 1.0E-12D
                ? null : direction.normalize();
    }

    private static void prune() {
        long now = System.currentTimeMillis();
        SNAPSHOTS.values().removeIf(
                snapshot -> now - snapshot.createdAtMs > SNAPSHOT_LIFETIME_MS);
    }

    private static final class Snapshot {
        private final long requestId;
        private final Vec3 shotOrigin;
        private Vec3 muzzleOffset;
        private Vec3 muzzleDirection;
        private final Vec3 shotDirection;
        private final Quaternionf shotCameraRotation;
        private final long createdAtMs;
        private Snapshot(long requestId, Vec3 shotOrigin, Vec3 muzzleOffset, Vec3 muzzleDirection,
                         Vec3 shotDirection,
                         Quaternionf shotCameraRotation, long createdAtMs) {
            this.requestId = requestId;
            this.shotOrigin = shotOrigin;
            this.muzzleOffset = muzzleOffset;
            this.muzzleDirection = muzzleDirection;
            this.shotDirection = shotDirection;
            this.shotCameraRotation = shotCameraRotation;
            this.createdAtMs = createdAtMs;
        }
    }
}
