package com.sgr792.gwo.modular;

import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.item.GunData;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

/**
 * Server-authoritative projectile inaccuracy.
 *
 * <p>Exactly one stance is selected for every shot. There is no bloom cache and no stacking
 * of movement, crouch, airborne or fire-mode multipliers.</p>
 */
public final class GunSpreadSystem {
    static final float FULLY_AIMED_THRESHOLD = 0.999F;
    static final double MOVE_SPEED_THRESHOLD = 0.05D;
    static final double VANILLA_INACCURACY_SCALE = 0.0172275D;

    private GunSpreadSystem() {
    }

    public static float resolve(ServerPlayer player, ItemStack gun, GunDefinition definition,
                                float ammunitionMultiplier, float aimingProgress) {
        if (player == null || gun == null || definition == null) return 0.0F;
        InaccuracyType type = select(
                aimingProgress,
                player.getPose(),
                player.isSwimming(),
                player.getDeltaMovement().length());
        CompoundTag properties = GunData.propertiesTag(gun);
        float fallback = value(definition.inaccuracy(), type);
        float configured = properties.contains(type.propertyKey())
                ? properties.getFloatOr(type.propertyKey(), 0F) : fallback;
        return Math.max(0.0F, configured) * Math.max(0.0F, ammunitionMultiplier);
    }

    static InaccuracyType select(float aimingProgress, Pose pose,
                                 boolean swimming, double movementSpeed) {
        if (aimingProgress >= FULLY_AIMED_THRESHOLD) return InaccuracyType.AIM;
        if (!swimming && pose == Pose.SWIMMING) return InaccuracyType.LIE;
        if (pose == Pose.CROUCHING) return InaccuracyType.SNEAK;
        if (movementSpeed > MOVE_SPEED_THRESHOLD) return InaccuracyType.MOVE;
        return InaccuracyType.STAND;
    }

    static float value(GunDefinition.InaccuracySettings settings, InaccuracyType type) {
        if (settings == null || type == null) return 0.0F;
        return switch (type) {
            case STAND -> settings.stand();
            case MOVE -> settings.move();
            case SNEAK -> settings.sneak();
            case LIE -> settings.lie();
            case AIM -> settings.aim();
        };
    }

    /**
     * Applies the triangular random deflection used by the normal projectile path.
     */
    public static Vec3 sample(Vec3 forward, float inaccuracy, RandomSource random) {
        if (forward == null || forward.lengthSqr() <= 1.0E-12D) return Vec3.ZERO;
        Vec3 direction = forward.normalize();
        if (inaccuracy <= 0.0F || random == null) return direction;
        double deviation = VANILLA_INACCURACY_SCALE * inaccuracy;
        return new Vec3(
                direction.x + random.triangle(0.0D, deviation),
                direction.y + random.triangle(0.0D, deviation),
                direction.z + random.triangle(0.0D, deviation)
        ).normalize();
    }

    enum InaccuracyType {
        STAND("inaccuracy_stand"),
        MOVE("inaccuracy_move"),
        SNEAK("inaccuracy_sneak"),
        LIE("inaccuracy_lie"),
        AIM("inaccuracy_aim");

        private final String propertyKey;

        InaccuracyType(String propertyKey) {
            this.propertyKey = propertyKey;
        }

        String propertyKey() {
            return propertyKey;
        }
    }
}
