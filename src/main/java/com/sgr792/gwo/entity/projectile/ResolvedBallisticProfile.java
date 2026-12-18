package com.sgr792.gwo.entity.projectile;

import com.sgr792.gwo.content.AmmoDefinition;
import com.sgr792.gwo.content.GunDefinition;
import java.util.List;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * Immutable, per-shot ballistic data. Content values use seconds and blocks/second; this class
 * converts them once into tick units so the server and client execute the same integrator.
 */
public record ResolvedBallisticProfile(
        float damage,
        double muzzleVelocityPerTick,
        double gravityPerTick,
        double airVelocityRetention,
        double waterVelocityRetention,
        int maxLifeTicks,
        double maxDistance,
        float armorPenetration,
        double hitboxInflation,
        float headshotMultiplier,
        float headshotHeightFraction,
        GunDefinition.BodyDamageSettings bodyDamage,
        List<GunDefinition.DamageCurvePoint> damageCurve,
        int maxEntityHits,
        float speedRetention,
        float damageRetention) {
    public static final double TICKS_PER_SECOND = 20.0D;

    public ResolvedBallisticProfile {
        damage = Math.max(0.0F, damage);
        muzzleVelocityPerTick = Math.max(0.0D, muzzleVelocityPerTick);
        gravityPerTick = Math.max(0.0D, gravityPerTick);
        airVelocityRetention = Math.clamp(airVelocityRetention, 0.0D, 1.0D);
        waterVelocityRetention = Math.clamp(waterVelocityRetention, 0.0D, 1.0D);
        maxLifeTicks = Math.max(1, maxLifeTicks);
        maxDistance = Math.max(0.0D, maxDistance);
        armorPenetration = Math.clamp(armorPenetration, 0.0F, 1.0F);
        hitboxInflation = Math.clamp(hitboxInflation, 0.0D, 1.0D);
        headshotMultiplier = Math.max(0.0F, headshotMultiplier);
        headshotHeightFraction = Math.clamp(headshotHeightFraction, 0.01F, 0.75F);
        bodyDamage = bodyDamage == null
                ? new GunDefinition.BodyDamageSettings(1.0F, 0.9F, 0.75F, 0.7F) : bodyDamage;
        damageCurve = damageCurve == null || damageCurve.isEmpty()
                ? List.of(new GunDefinition.DamageCurvePoint(0.0F, 1.0F))
                : List.copyOf(damageCurve);
        maxEntityHits = Math.max(1, maxEntityHits);
        speedRetention = Math.clamp(speedRetention, 0.01F, 1.0F);
        damageRetention = Math.clamp(damageRetention, 0.01F, 1.0F);
    }

    public static ResolvedBallisticProfile resolve(
            GunDefinition definition,
            AmmoDefinition ammunition,
            float charge,
            PropertyResolver properties) {
        GunDefinition.BallisticSettings base = definition.ballistics();
        AmmoDefinition.BallisticModifiers modifiers = ammunition == null
                ? new AmmoDefinition.BallisticModifiers(1.0F, 1.0F, 1.0F, 1.0F,
                        0, 1.0F, 1.0F)
                : ammunition.ballistics();
        float ammoDamage = ammunition == null ? 1.0F : ammunition.damageMultiplier();
        float ammoVelocity = ammunition == null ? 1.0F : ammunition.velocityMultiplier();
        float ammoRange = ammunition == null ? 1.0F : ammunition.rangeMultiplier();
        float armorPenetration = ammunition == null ? 0.0F : ammunition.armorPenetration();

        float damage = properties.resolve("damage",
                (definition.damage() + charge * definition.chargeDamageBonus()) * ammoDamage);
        float muzzleVelocity = properties.resolve("muzzle_velocity",
                base.muzzleVelocity() * ammoVelocity);
        float gravity = properties.resolve("bullet_gravity",
                base.gravity() * modifiers.gravityMultiplier());
        float drag = properties.resolve("bullet_drag",
                base.drag() * modifiers.dragMultiplier());
        float waterDrag = properties.resolve("bullet_water_drag",
                base.waterDrag() * modifiers.waterDragMultiplier());
        float maxDistance = properties.resolve("range", (float) (definition.range() * ammoRange));
        float lifeSeconds = properties.resolve("bullet_life_seconds", base.lifeSeconds());
        float headshotMultiplier = properties.resolve("headshot_multiplier",
                base.headshotMultiplier() * modifiers.headshotMultiplier());
        float hitboxInflation = properties.resolve("bullet_hitbox_inflation", base.hitboxInflation());

        GunDefinition.EntityPenetrationSettings penetration = base.penetration();
        int maxEntityHits = modifiers.maxEntityHits() > 0
                ? modifiers.maxEntityHits() : penetration.maxEntityHits();
        float speedRetention = Math.clamp(
                penetration.speedRetention() * modifiers.speedRetentionMultiplier(), 0.01F, 1.0F);
        float damageRetention = Math.clamp(
                penetration.damageRetention() * modifiers.damageRetentionMultiplier(), 0.01F, 1.0F);
        return new ResolvedBallisticProfile(
                damage,
                muzzleVelocity / TICKS_PER_SECOND,
                gravity / (TICKS_PER_SECOND * TICKS_PER_SECOND),
                retentionPerTick(drag),
                retentionPerTick(waterDrag),
                Math.max(1, Mth.ceil(lifeSeconds * TICKS_PER_SECOND)),
                maxDistance,
                armorPenetration,
                hitboxInflation,
                headshotMultiplier,
                base.headshotHeightFraction(),
                base.bodyDamage(),
                base.damageCurve(),
                maxEntityHits,
                speedRetention,
                damageRetention);
    }

    public Vec3 velocityAfterTick(Vec3 velocity, boolean inWater) {
        double retention = inWater ? waterVelocityRetention : airVelocityRetention;
        return new Vec3(
                velocity.x * retention,
                velocity.y * retention - gravityPerTick,
                velocity.z * retention);
    }

    public float damageMultiplierAt(double distance) {
        if (damageCurve.size() == 1) return damageCurve.getFirst().multiplier();
        GunDefinition.DamageCurvePoint first = damageCurve.getFirst();
        if (distance <= first.distance()) return first.multiplier();
        for (int index = 1; index < damageCurve.size(); index++) {
            GunDefinition.DamageCurvePoint next = damageCurve.get(index);
            if (distance <= next.distance()) {
                GunDefinition.DamageCurvePoint previous = damageCurve.get(index - 1);
                float span = next.distance() - previous.distance();
                if (span <= 1.0E-6F) return next.multiplier();
                float progress = (float) ((distance - previous.distance()) / span);
                return Mth.lerp(progress, previous.multiplier(), next.multiplier());
            }
        }
        return damageCurve.getLast().multiplier();
    }

    /** Each hit-location multiplier takes effect at its distance band's declared start. */
    public float locationMultiplierAt(double distance, String location) {
        GunDefinition.DamageCurvePoint selected = damageCurve.getFirst();
        for (var point : damageCurve) {
            if (distance < point.distance()) break;
            selected = point;
        }
        return selected.locationMultipliers().getOrDefault(location, 1.0F);
    }

    static double retentionPerTick(double dragPerSecond) {
        return Math.exp(-Math.max(0.0D, dragPerSecond) / TICKS_PER_SECOND);
    }

    @FunctionalInterface
    public interface PropertyResolver {
        float resolve(String key, float fallback);
    }
}
