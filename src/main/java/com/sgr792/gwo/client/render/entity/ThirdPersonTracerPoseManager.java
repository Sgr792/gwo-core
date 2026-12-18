package com.sgr792.gwo.client.render.entity;

import com.sgr792.gwo.entity.projectile.BulletEntity;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * Matches an authoritative projectile to the rendered third-person muzzle pose for the same shot.
 * The captured pose affects only the tracer visual; collision, damage and the projectile simulation
 * continue to use the server-authoritative trajectory.
 */
public final class ThirdPersonTracerPoseManager {
    private static final int MAX_PENDING = 64;
    private static final long CAPTURE_LIFE_MS = 750L;
    private static final Map<ShotKey, GunPose> POSES = new LinkedHashMap<>();
    private static final Map<ShotKey, WaitingEntities> WAITING_ENTITIES = new LinkedHashMap<>();

    private ThirdPersonTracerPoseManager() {
    }

    public static void capture(Player shooter, long fireEventId, Vec3 shotDirection,
                               Matrix4f rawMuzzlePose) {
        Minecraft minecraft = Minecraft.getInstance();
        if (shooter == null || fireEventId <= 0L || rawMuzzlePose == null
                || minecraft.level == null) {
            return;
        }
        long now = System.currentTimeMillis();
        prune(now);
        Vector3f relative = rawMuzzlePose.getTranslation(new Vector3f());
        Vec3 camera = minecraft.gameRenderer.mainCamera().position();
        Vec3 muzzleWorld = camera.add(relative.x(), relative.y(), relative.z());
        Vector3f axis = rawMuzzlePose.transformDirection(new Vector3f(1.0F, 0.0F, 0.0F));
        if (axis.lengthSquared() < 1.0E-8F) return;
        Vec3 gunDirection = new Vec3(axis.x(), axis.y(), axis.z()).normalize();
        SniperSmokeRibbon.captureMuzzle(shooter.getId(), fireEventId, muzzleWorld, gunDirection);
        ShotKey key = new ShotKey(shooter.getId(), fireEventId);
        GunPose pose = new GunPose(muzzleWorld, gunDirection,
                shotDirection == null || shotDirection.lengthSqr() < 1.0E-12D
                        ? null : shotDirection.normalize(), now);
        POSES.put(key, pose);
        trim();
        WaitingEntities waiting = WAITING_ENTITIES.remove(key);
        if (waiting == null) return;
        for (int entityId : waiting.entityIds()) {
            if (minecraft.level.getEntity(entityId) instanceof BulletEntity bullet) {
                apply(bullet, pose);
            }
        }
    }

    public static void claim(BulletEntity bullet) {
        Minecraft minecraft = Minecraft.getInstance();
        if (bullet == null || bullet.getShooterId() == 0 || bullet.getFireEventId() <= 0L
                || bullet.getThirdPersonMuzzleOrigin() != null || minecraft.level == null) {
            return;
        }
        long now = System.currentTimeMillis();
        prune(now);
        ShotKey key = new ShotKey(bullet.getShooterId(), bullet.getFireEventId());
        GunPose pose = POSES.get(key);
        if (pose != null) {
            apply(bullet, pose);
            return;
        }
        WaitingEntities waiting = WAITING_ENTITIES.computeIfAbsent(
                key, ignored -> new WaitingEntities(new ArrayList<>(1), now));
        if (!waiting.entityIds().contains(bullet.getId())) {
            waiting.entityIds().add(bullet.getId());
        }
        trim();
    }

    public static void clear() {
        POSES.clear();
        WAITING_ENTITIES.clear();
    }

    static Vec3[] smokeMuzzle(int shooter, long event) {
        prune(System.currentTimeMillis());
        GunPose pose = POSES.get(new ShotKey(shooter, event));
        return pose == null ? null : new Vec3[]{pose.muzzleOrigin(), pose.gunDirection()};
    }

    private static void apply(BulletEntity bullet, GunPose pose) {
        bullet.setThirdPersonMuzzleOrigin(pose.muzzleOrigin());
        bullet.setThirdPersonGunDirection(TracerRenderHelper.spreadAdjustedDirection(
                pose.gunDirection(), pose.shotDirection(), bullet.getDeltaMovement()));
    }

    private static void prune(long now) {
        POSES.values().removeIf(pose -> now - pose.createdAtMs() > CAPTURE_LIFE_MS);
        WAITING_ENTITIES.values().removeIf(waiting -> now - waiting.createdAtMs() > CAPTURE_LIFE_MS);
    }

    private static void trim() {
        trimMap(POSES);
        trimMap(WAITING_ENTITIES);
    }

    private static void trimMap(Map<?, ?> map) {
        while (map.size() > MAX_PENDING) {
            Iterator<?> iterator = map.keySet().iterator();
            iterator.next();
            iterator.remove();
        }
    }

    private record ShotKey(int shooterId, long fireEventId) {
    }

    private record GunPose(Vec3 muzzleOrigin, Vec3 gunDirection, Vec3 shotDirection,
                           long createdAtMs) {
    }

    private record WaitingEntities(List<Integer> entityIds, long createdAtMs) {
    }
}
