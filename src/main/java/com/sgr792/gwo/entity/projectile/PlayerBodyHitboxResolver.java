package com.sgr792.gwo.entity.projectile;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Server-side oriented proxy hitboxes matching the visible vanilla player body. */
final class PlayerBodyHitboxResolver {
    private static final double MODEL_HEIGHT = 1.8D;
    private static final List<PartBox> PARTS = List.of(
            new PartBox(BodyPart.HEAD, -0.25D, 0.25D, 1.50D, 1.80D, -0.25D, 0.25D),
            new PartBox(BodyPart.CHEST, -0.25D, 0.25D, 0.90D, 1.50D, -0.16D, 0.16D),
            new PartBox(BodyPart.ABDOMEN, -0.24D, 0.24D, 0.66D, 0.90D, -0.16D, 0.16D),
            new PartBox(BodyPart.LEFT_ARM, 0.25D, 0.50D, 0.72D, 1.45D, -0.14D, 0.14D),
            new PartBox(BodyPart.RIGHT_ARM, -0.50D, -0.25D, 0.72D, 1.45D, -0.14D, 0.14D),
            new PartBox(BodyPart.LEFT_LEG, 0.00D, 0.24D, 0.00D, 0.66D, -0.15D, 0.15D),
            new PartBox(BodyPart.RIGHT_LEG, -0.24D, 0.00D, 0.00D, 0.66D, -0.15D, 0.15D));

    private PlayerBodyHitboxResolver() {
    }

    static Optional<Hit> intersect(Player player, Vec3 start, Vec3 end, double requestedInflation) {
        if (player == null) return Optional.empty();
        double yaw = Math.toRadians(player.yBodyRot);
        Vec3 right = new Vec3(Math.cos(yaw), 0.0D, Math.sin(yaw));
        Vec3 forward = new Vec3(-Math.sin(yaw), 0.0D, Math.cos(yaw));
        AABB bounds = player.getBoundingBox();
        boolean horizontal = player.isSwimming() || player.isFallFlying();
        Vec3 origin;
        Vec3 heightAxis;
        Vec3 depthAxis;
        double heightScale;
        if (horizontal) {
            Vec3 look = player.getLookAngle().normalize();
            heightAxis = look.lengthSqr() < 1.0E-8D ? forward : look;
            right = new Vec3(heightAxis.z, 0.0D, -heightAxis.x);
            if (right.lengthSqr() < 1.0E-8D) right = new Vec3(1.0D, 0.0D, 0.0D);
            else right = right.normalize();
            depthAxis = right.cross(heightAxis).normalize();
            origin = bounds.getCenter().subtract(heightAxis.scale(MODEL_HEIGHT * 0.5D));
            heightScale = 1.0D;
        } else {
            heightAxis = new Vec3(0.0D, 1.0D, 0.0D);
            depthAxis = forward;
            origin = new Vec3(player.getX(), bounds.minY, player.getZ());
            heightScale = Math.clamp(bounds.getYsize() / MODEL_HEIGHT, 0.72D, 1.0D);
        }
        return intersect(start, end, origin, right, heightAxis, depthAxis,
                heightScale, Math.min(Math.max(0.0D, requestedInflation), 0.04D));
    }

    static Optional<Hit> intersect(Vec3 start, Vec3 end, Vec3 origin,
                                   Vec3 right, Vec3 heightAxis, Vec3 depthAxis,
                                   double heightScale, double inflation) {
        Vec3 localStart = toLocal(start, origin, right, heightAxis, depthAxis, heightScale);
        Vec3 localEnd = toLocal(end, origin, right, heightAxis, depthAxis, heightScale);
        return PARTS.stream().map(part -> part.intersect(localStart, localEnd, inflation)
                        .map(localHit -> new Hit(part.part(), toWorld(localHit, origin, right,
                                heightAxis, depthAxis, heightScale), start.distanceToSqr(
                                toWorld(localHit, origin, right, heightAxis, depthAxis, heightScale)))))
                .flatMap(Optional::stream)
                .min(Comparator.comparingDouble(Hit::distanceSqr));
    }

    private static Vec3 toLocal(Vec3 point, Vec3 origin, Vec3 right,
                                Vec3 heightAxis, Vec3 depthAxis, double heightScale) {
        Vec3 relative = point.subtract(origin);
        return new Vec3(relative.dot(right), relative.dot(heightAxis) / heightScale,
                relative.dot(depthAxis));
    }

    private static Vec3 toWorld(Vec3 point, Vec3 origin, Vec3 right,
                                Vec3 heightAxis, Vec3 depthAxis, double heightScale) {
        return origin.add(right.scale(point.x))
                .add(heightAxis.scale(point.y * heightScale))
                .add(depthAxis.scale(point.z));
    }

    enum BodyPart {
        HEAD, CHEST, ABDOMEN, LEFT_ARM, RIGHT_ARM, LEFT_LEG, RIGHT_LEG, BODY
    }

    record Hit(BodyPart part, Vec3 location, double distanceSqr) {
    }

    private record PartBox(BodyPart part, double minX, double maxX,
                           double minY, double maxY, double minZ, double maxZ) {
        Optional<Vec3> intersect(Vec3 start, Vec3 end, double inflation) {
            AABB box = new AABB(minX, minY, minZ, maxX, maxY, maxZ).inflate(inflation);
            return box.contains(start) ? Optional.of(start) : box.clip(start, end);
        }
    }
}
