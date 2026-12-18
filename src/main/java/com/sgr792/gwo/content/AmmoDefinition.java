package com.sgr792.gwo.content;

import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/** A content-pack ammunition variant. Several variants may share one cartridge family. */
public record AmmoDefinition(
        Identifier id,
        Component displayName,
        Identifier family,
        int modelData,
        int maxStackSize,
        int roundsPerItem,
        float damageMultiplier,
        float velocityMultiplier,
        float rangeMultiplier,
        float inaccuracyMultiplier,
        float armorPenetration,
        BallisticModifiers ballistics,
        TracerSettings tracer,
        String inspectionModule,
        VisualModels models) {

    public static AmmoDefinition fromJson(Identifier id, JsonObject json) {
        if (id == null) throw new IllegalArgumentException("ammo id is required");
        String displayName = string(json, "display_name", id.toString());
        Identifier family = resource(json, "family", id);
        return new AmmoDefinition(
                id,
                Component.translatableWithFallback("item." + id.getNamespace() + "." + id.getPath(), displayName),
                family,
                integer(json, "icon_model_data", 0, 0, Integer.MAX_VALUE),
                integer(json, "max_stack_size", 64, 1, 64),
                integer(json, "rounds_per_item", 1, 1, 1024),
                decimal(json, "damage_multiplier", 1.0F, 0.01F, 100.0F),
                decimal(json, "velocity_multiplier", 1.0F, 0.01F, 100.0F),
                decimal(json, "range_multiplier", 1.0F, 0.01F, 100.0F),
                decimal(json, "inaccuracy_multiplier", 1.0F, 0.01F, 100.0F),
                decimal(json, "armor_penetration", 0.0F, 0.0F, 1.0F),
                ballisticModifiers(json),
                tracerSettings(json),
                string(json, "inspection_module", "").trim(),
                visualModels(json));
    }

    private static BallisticModifiers ballisticModifiers(JsonObject json) {
        JsonObject object = object(json, "ballistics");
        return new BallisticModifiers(
                decimal(object, "gravity_multiplier", 1.0F, 0.0F, 100.0F),
                decimal(object, "drag_multiplier", 1.0F, 0.0F, 100.0F),
                decimal(object, "water_drag_multiplier", 1.0F, 0.0F, 100.0F),
                decimal(object, "headshot_multiplier", 1.0F, 0.0F, 20.0F),
                integer(object, "max_entity_hits", 0, 0, 16),
                decimal(object, "speed_retention_multiplier", 1.0F, 0.01F, 10.0F),
                decimal(object, "damage_retention_multiplier", 1.0F, 0.01F, 10.0F),
                integer(object, "block_stick_ticks", 0, 0, 1200),
                object.has("recoverable") && object.get("recoverable").getAsBoolean(),
                explosionSettings(object));
    }

    private static ExplosionSettings explosionSettings(JsonObject ballistics) {
        JsonObject json = object(ballistics, "explosion");
        float power = decimal(json, "power", 0.0F, 0.0F, 8.0F);
        BlastDamageSettings damage = null;
        if (json.has("damage") || json.has("radius") || json.has("damage_curve") || json.has("direct_hit_multiplier")) {
            float radius = decimal(json, "radius", power * 2, 0.01F, 16);
            var curve = new ArrayList<BlastDamagePoint>();
            if (json.has("damage_curve")) {
                for (var value : json.getAsJsonArray("damage_curve")) {
                    var point = value.getAsJsonObject();
                    curve.add(new BlastDamagePoint(decimal(point, "distance", 0, 0, radius),
                            decimal(point, "multiplier", 1, 0, 1)));
                }
            } else {
                curve.add(new BlastDamagePoint(0, 1));
                curve.add(new BlastDamagePoint(radius, 0));
            }
            damage = new BlastDamageSettings(decimal(json, "damage", power * 14 + 1, 0, 10000), radius,
                    decimal(json, "direct_hit_multiplier", 1, 0, 100), curve);
        }
        return new ExplosionSettings(power,
                json.has("damage_blocks") && json.get("damage_blocks").getAsBoolean(), damage);
    }

    /** Opt-in impact explosion. Power uses vanilla explosion units; zero keeps kinetic behavior. */
    public record ExplosionSettings(float power, boolean damageBlocks, BlastDamageSettings damage) {
        public static final ExplosionSettings NONE = new ExplosionSettings(0.0F, false);
        public ExplosionSettings(float power, boolean damageBlocks) { this(power, damageBlocks, null); }
        public ExplosionSettings {
            if (!Float.isFinite(power) || power < 0.0F || power > 8.0F)
                throw new IllegalArgumentException("explosion.power must be between 0 and 8");
        }
        public boolean enabled() { return power > 0.0F || damage != null; }
    }

    public record BlastDamagePoint(float distance, float multiplier) {
        public BlastDamagePoint {
            if (!Float.isFinite(distance) || distance < 0 || !Float.isFinite(multiplier)
                    || multiplier < 0 || multiplier > 1) throw new IllegalArgumentException("Invalid explosion damage point");
        }
    }

    /** Independent blast radius/damage. Gun damage supplies only the direct-hit component. */
    public record BlastDamageSettings(float maxDamage, float radius, float directHitMultiplier,
                                      List<BlastDamagePoint> curve) {
        public BlastDamageSettings {
            if (!Float.isFinite(maxDamage) || maxDamage < 0 || maxDamage > 10000
                    || !Float.isFinite(radius) || radius < .01F || radius > 16
                    || !Float.isFinite(directHitMultiplier) || directHitMultiplier < 0 || directHitMultiplier > 100)
                throw new IllegalArgumentException("Invalid explosion damage/radius/direct multiplier");
            curve = List.copyOf(curve);
            if (curve.size() < 2 || curve.size() > 64 || curve.getFirst().distance() != 0
                    || curve.getFirst().multiplier() != 1 || curve.getLast().distance() != radius
                    || curve.getLast().multiplier() != 0)
                throw new IllegalArgumentException("Explosion curve must start at (0,1) and end at (radius,0)");
            for (int i = 1; i < curve.size(); i++) {
                if (curve.get(i).distance() <= curve.get(i-1).distance()
                        || curve.get(i).multiplier() > curve.get(i-1).multiplier())
                    throw new IllegalArgumentException("Explosion curve distances must increase and multipliers must not increase");
            }
        }
        public float damageAt(double distance, float exposure) {
            if (!Double.isFinite(distance) || !Float.isFinite(exposure) || distance >= radius || exposure <= 0) return 0;
            float multiplier = 1;
            for (int i = 1; i < curve.size(); i++) {
                var end = curve.get(i);
                if (distance <= end.distance()) {
                    var start = curve.get(i-1);
                    double t = Math.max(0, (distance - start.distance()) / (end.distance() - start.distance()));
                    multiplier = (float) (start.multiplier() + t * (end.multiplier() - start.multiplier()));
                    break;
                }
            }
            return maxDamage * multiplier * Math.clamp(exposure, 0, 1);
        }
    }

    private static TracerSettings tracerSettings(JsonObject json) {
        JsonObject object = object(json, "tracer");
        return new TracerSettings(
                integer(object, "count_interval", 0, -1, 127),
                packedColor(object, "color", 0xFFFFEBA0),
                decimal(object, "size_multiplier", 1.0F, 0.01F, 100.0F),
                decimal(object, "length_multiplier", 1.0F, 0.0F, 100.0F),
                object.has("smoke_trail") && object.get("smoke_trail").getAsBoolean());
    }

    private static VisualModels visualModels(JsonObject json) {
        JsonObject models = object(json, "models");
        return new VisualModels(
                model(models, "cartridge"),
                model(models, "casing"),
                model(models, "projectile"));
    }

    static ModelSettings model(JsonObject parent, String key) {
        JsonObject json = object(parent, key);
        Identifier model = resource(json, "model", null);
        Identifier texture = resource(json, "texture", null);
        if (model == null && texture == null && json.entrySet().isEmpty()) return null;
        return new ModelSettings(
                model,
                texture,
                resource(json, "normal", null),
                resource(json, "specular", null),
                resource(json, "roughness", null),
                resource(json, "metallic", null),
                resource(json, "emissive", null),
                decimal(json, "specular_strength", 0.35F, 0.0F, 16.0F),
                decimal(json, "roughness_value", 0.45F, 0.02F, 1.0F),
                decimal(json, "metallic_value", 0.8F, 0.0F, 1.0F),
                decimal(json, "emissive_strength", 0.0F, 0.0F, 16.0F),
                decimal(json, "scale", 1.0F, 0.001F, 1000.0F),
                ModelTransform.fromJson(object(json, "transform")));
    }

    private static JsonObject object(JsonObject json, String key) {
        return json != null && json.has(key) && json.get(key).isJsonObject()
                ? json.getAsJsonObject(key) : new JsonObject();
    }

    private static String string(JsonObject json, String key, String fallback) {
        return json.has(key) && json.get(key).isJsonPrimitive() ? json.get(key).getAsString() : fallback;
    }

    private static Identifier resource(JsonObject json, String key, Identifier fallback) {
        Identifier value = json.has(key) && json.get(key).isJsonPrimitive()
                ? Identifier.tryParse(json.get(key).getAsString()) : null;
        return value == null ? fallback : value;
    }

    private static int integer(JsonObject json, String key, int fallback, int min, int max) {
        int value = json.has(key) && json.get(key).isJsonPrimitive() ? json.get(key).getAsInt() : fallback;
        if (value < min || value > max) {
            throw new IllegalArgumentException(key + " must be between " + min + " and " + max);
        }
        return value;
    }

    private static float decimal(JsonObject json, String key, float fallback, float min, float max) {
        float value = json.has(key) && json.get(key).isJsonPrimitive() ? json.get(key).getAsFloat() : fallback;
        if (!Float.isFinite(value) || value < min || value > max) {
            throw new IllegalArgumentException(key + " must be between " + min + " and " + max);
        }
        return value;
    }

    private static int packedColor(JsonObject json, String key, int fallback) {
        if (!json.has(key) || !json.get(key).isJsonPrimitive()) return fallback;
        String value = json.get(key).getAsString().trim();
        if (value.startsWith("#")) value = value.substring(1);
        try {
            if (value.length() == 6) return 0xFF000000 | Integer.parseUnsignedInt(value, 16);
            if (value.length() == 8) return (int) Long.parseLong(value, 16);
        } catch (NumberFormatException ignored) {
        }
        throw new IllegalArgumentException(key + " must be #RRGGBB or #AARRGGBB");
    }

    /** Visual resources owned by this ammunition variant, independent of any gun or magazine. */
    public record VisualModels(ModelSettings cartridge, ModelSettings casing, ModelSettings projectile) {
        public VisualModels(ModelSettings cartridge, ModelSettings casing) {
            this(cartridge, casing, null);
        }
    }

    /**
     * Ballistic modifiers owned by an ammunition variant. A zero maxEntityHits value inherits
     * the gun's penetration setting; positive values replace it.
     */
    public record BallisticModifiers(
            float gravityMultiplier,
            float dragMultiplier,
            float waterDragMultiplier,
            float headshotMultiplier,
            int maxEntityHits,
            float speedRetentionMultiplier,
            float damageRetentionMultiplier, int blockStickTicks, boolean recoverable,
            ExplosionSettings explosion) {
        public BallisticModifiers {
            explosion = explosion == null ? ExplosionSettings.NONE : explosion;
            if (explosion.enabled() && (recoverable || blockStickTicks > 0))
                throw new IllegalArgumentException("explosive ammunition cannot stick or be recovered");
        }
        public BallisticModifiers(float gravityMultiplier, float dragMultiplier, float waterDragMultiplier,
                                  float headshotMultiplier, int maxEntityHits, float speedRetentionMultiplier,
                                  float damageRetentionMultiplier, int blockStickTicks, boolean recoverable) {
            this(gravityMultiplier, dragMultiplier, waterDragMultiplier, headshotMultiplier, maxEntityHits,
                    speedRetentionMultiplier, damageRetentionMultiplier, blockStickTicks, recoverable,
                    ExplosionSettings.NONE);
        }
        public BallisticModifiers(float gravityMultiplier, float dragMultiplier, float waterDragMultiplier,
                                  float headshotMultiplier, int maxEntityHits, float speedRetentionMultiplier,
                                  float damageRetentionMultiplier, int blockStickTicks) {
            this(gravityMultiplier, dragMultiplier, waterDragMultiplier, headshotMultiplier, maxEntityHits,
                    speedRetentionMultiplier, damageRetentionMultiplier, blockStickTicks, false);
        }
        public BallisticModifiers(float gravityMultiplier, float dragMultiplier, float waterDragMultiplier,
                                  float headshotMultiplier, int maxEntityHits, float speedRetentionMultiplier,
                                  float damageRetentionMultiplier) {
            this(gravityMultiplier, dragMultiplier, waterDragMultiplier, headshotMultiplier, maxEntityHits,
                    speedRetentionMultiplier, damageRetentionMultiplier, 0);
        }
    }

    /** Tracer cadence and appearance owned by the ammunition type. */
    public record TracerSettings(int countInterval, int color,
                                 float sizeMultiplier, float lengthMultiplier, boolean smokeTrail) {
        public TracerSettings(int countInterval, int color, float sizeMultiplier, float lengthMultiplier) {
            this(countInterval, color, sizeMultiplier, lengthMultiplier, false);
        }
    }

    /** One static GLB and its GWO PBR material. Missing entries are allowed during content migration. */
    public record ModelSettings(
            Identifier model,
            Identifier texture,
            Identifier normal,
            Identifier specular,
            Identifier roughness,
            Identifier metallic,
            Identifier emissive,
            float specularStrength,
            float roughnessValue,
            float metallicValue,
            float emissiveStrength,
            float scale,
            ModelTransform transform) {
        public ModelSettings(Identifier model, Identifier texture, Identifier normal,
                             Identifier specular, Identifier roughness, Identifier metallic,
                             Identifier emissive, float specularStrength, float roughnessValue,
                             float metallicValue, float emissiveStrength, float scale) {
            this(model, texture, normal, specular, roughness, metallic, emissive, specularStrength,
                    roughnessValue, metallicValue, emissiveStrength, scale, ModelTransform.IDENTITY);
        }

        public boolean renderable() {
            return model != null && texture != null;
        }
    }

    /** Model-space pivot and XYZ Euler degrees; used only by in-flight projectile rendering. */
    public record ModelTransform(float originX, float originY, float originZ,
                                 float rotationX, float rotationY, float rotationZ) {
        public static final ModelTransform IDENTITY = new ModelTransform(0, 0, 0, 0, 0, 0);

        static ModelTransform fromJson(JsonObject json) {
            JsonObject origin = object(json, "origin"), rotation = object(json, "rotation");
            return new ModelTransform(decimal(origin, "x", 0, -10000, 10000),
                    decimal(origin, "y", 0, -10000, 10000), decimal(origin, "z", 0, -10000, 10000),
                    decimal(rotation, "x", 0, -360, 360), decimal(rotation, "y", 0, -360, 360),
                    decimal(rotation, "z", 0, -360, 360));
        }
    }
}
