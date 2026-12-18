package com.sgr792.gwo.content;

import static com.sgr792.gwo.content.GunJsonValues.*;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.resources.Identifier;

/** Parses ammunition compatibility, projectile ballistics, and weapon inaccuracy. */
final class GunAmmoDefinitionParser {
    private GunAmmoDefinitionParser() {
    }

    static Settings parse(JsonObject json) {
        return new Settings(ammoSettings(json), ballisticSettings(json), inaccuracySettings(json));
    }

    private static GunDefinition.AmmoSettings ammoSettings(JsonObject json) {
        JsonObject object = object(json, "ammo");
        Identifier defaultAmmo = resource(object, "default");
        List<Identifier> accepted = resourceList(object, "accepted");
        List<Identifier> acceptedFamilies = resourceList(object, "accepted_families");
        if (defaultAmmo != null && !accepted.contains(defaultAmmo)) {
            List<Identifier> expanded = new ArrayList<>(accepted);
            expanded.addFirst(defaultAmmo);
            accepted = List.copyOf(expanded);
        }
        return new GunDefinition.AmmoSettings(defaultAmmo, accepted, acceptedFamilies);
    }

    private static GunDefinition.BallisticSettings ballisticSettings(JsonObject json) {
        JsonObject object = object(json, "ballistics");
        JsonObject penetration = object(object, "penetration");
        JsonObject bodyDamage = object(object, "body_damage");
        float previousDistance = -1.0F;
        List<GunDefinition.DamageCurvePoint> damageCurve = new ArrayList<>();
        if (object.has("damage_curve") && object.get("damage_curve").isJsonArray()) {
            for (JsonElement element : object.getAsJsonArray("damage_curve")) {
                if (!element.isJsonObject()) continue;
                JsonObject point = element.getAsJsonObject();
                float distance = decimal(point, "distance", 0.0F, 0.0F, 4096.0F);
                if (distance <= previousDistance) {
                    throw new IllegalArgumentException(
                            "ballistics.damage_curve distances must be strictly increasing");
                }
                java.util.Map<String, Float> locations = new java.util.HashMap<>();
                JsonObject locationObject = object(point, "location_multipliers");
                for (String key : List.of("head", "chest", "abdomen", "arms", "legs")) {
                    if (locationObject.has(key)) locations.put(key, decimal(locationObject, key, 1F, 0F, 100F));
                }
                damageCurve.add(new GunDefinition.DamageCurvePoint(
                        distance,
                        decimal(point, "multiplier", 1.0F, 0.0F, 100.0F), locations));
                previousDistance = distance;
            }
        }
        if (damageCurve.isEmpty()) {
            damageCurve = List.of(new GunDefinition.DamageCurvePoint(0.0F, 1.0F));
        } else {
            damageCurve = List.copyOf(damageCurve);
        }
        return new GunDefinition.BallisticSettings(
                decimal(object, "muzzle_velocity", 500.0F, 1.0F, 4000.0F),
                decimal(object, "gravity", 9.8F, 0.0F, 200.0F),
                decimal(object, "drag", 0.015F, 0.0F, 100.0F),
                decimal(object, "water_drag", 0.60F, 0.0F, 100.0F),
                decimal(object, "life_seconds", 2.5F, 0.05F, 60.0F),
                decimal(object, "hitbox_inflation", 0.12F, 0.0F, 1.0F),
                decimal(object, "headshot_multiplier", 1.5F, 1.0F, 20.0F),
                decimal(object, "headshot_height_fraction", 0.25F, 0.01F, 0.75F),
                new GunDefinition.BodyDamageSettings(
                        decimal(bodyDamage, "chest", 1.0F, 0.0F, 20.0F),
                        decimal(bodyDamage, "abdomen", 0.9F, 0.0F, 20.0F),
                        decimal(bodyDamage, "arms", 0.75F, 0.0F, 20.0F),
                        decimal(bodyDamage, "legs", 0.7F, 0.0F, 20.0F)),
                damageCurve,
                new GunDefinition.EntityPenetrationSettings(
                        integer(penetration, "max_entity_hits", 1, 1, 16),
                        decimal(penetration, "speed_retention", 0.72F, 0.01F, 1.0F),
                        decimal(penetration, "damage_retention", 0.70F, 0.01F, 1.0F)));
    }

    private static GunDefinition.InaccuracySettings inaccuracySettings(JsonObject json) {
        JsonObject object = object(json, "inaccuracy");
        return new GunDefinition.InaccuracySettings(
                decimal(object, "stand", 5.0F, 0.0F, 100.0F),
                decimal(object, "move", 5.75F, 0.0F, 100.0F),
                decimal(object, "sneak", 3.5F, 0.0F, 100.0F),
                decimal(object, "lie", 2.5F, 0.0F, 100.0F),
                decimal(object, "aim", 0.15F, 0.0F, 100.0F));
    }


    record Settings(
            GunDefinition.AmmoSettings ammo,
            GunDefinition.BallisticSettings ballistics,
            GunDefinition.InaccuracySettings inaccuracy) {
    }
}
