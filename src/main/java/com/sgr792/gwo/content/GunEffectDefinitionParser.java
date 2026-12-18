package com.sgr792.gwo.content;

import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.resources.Identifier;
import com.sgr792.gwo.content.GunDefinition.*;
import static com.sgr792.gwo.content.GunJsonValues.*;

/** Behavior-preserving extraction of GunEffectDefinitionParser responsibilities. */
final class GunEffectDefinitionParser {
    private GunEffectDefinitionParser() {}

    static SoundEventSettings soundEventSettings(JsonObject json) {
        JsonObject object = object(json, "sound_events");
        var remote = new java.util.HashMap<Identifier, Identifier>();
        object(object, "remote_overrides").entrySet().forEach(entry -> remote.put(
                Identifier.parse(entry.getKey()), Identifier.parse(entry.getValue().getAsString())));
        return new SoundEventSettings(
                resource(object, "fire"),
                resource(object, "fire_ads"),
                resource(object, "fire_auto"),
                resource(object, "fire_auto_ads"),
                resource(object, "fire_last"),
                resource(object, "fire_last_ads"),
                resource(object, "fire_interrupt"),
                resource(object, "dry_fire"),
                resource(object, "dry_fire_ads"), java.util.Map.copyOf(remote));
    }

    static ShellEffectSettings shellEffectSettings(JsonObject json) {
        JsonObject object = object(json, "shell_effect");
        return new ShellEffectSettings(
                booleanValue(object, "enabled", true),
                booleanValue(object, "eject_on_fire", true),
                stringOrNull(object, "anchor_bone", null),
                decimal(object, "life_seconds", 0.5F, 0.05F, 30.0F),
                vector(object, "velocity", new float[] {6.0F, 0.0F, 0.0F}),
                decimal(object, "gravity", 18.0F, 0.0F, 1000.0F),
                decimal(object, "front", 15.0F, -360.0F, 360.0F),
                decimal(object, "up", 25.0F, -360.0F, 360.0F),
                decimal(object, "up_random_deg", 20.0F, 0.0F, 360.0F),
                decimal(object, "front_random_deg", 5.0F, 0.0F, 360.0F),
                decimal(object, "shell_velocity", 6.0F, 0.0F, 1000.0F),
                decimal(object, "velocity_random", 0.2F, 0.0F, 10.0F),
                decimal(object, "rotate_pitch_random_offset", 10.0F, 0.0F, 3600.0F),
                decimal(object, "rotate_yaw_random_offset", 90.0F, 0.0F, 3600.0F),
                decimal(object, "rotate_yaw_speed", 3600.0F, -10000.0F, 10000.0F),
                decimal(object, "rotate_yaw_speed_random", 0.25F, 0.0F, 10.0F),
                decimal(object, "rotate_pitch_speed", 360.0F, -10000.0F, 10000.0F),
                decimal(object, "rotate_pitch_speed_random", 0.8F, 0.0F, 10.0F));
    }

    static LinkEffectSettings linkEffectSettings(JsonObject json) {
        JsonObject link = object(json, "link_effect");
        if (link.entrySet().isEmpty() || !booleanValue(link, "enabled", true)) return null;
        String sourceBone = stringOrNull(link, "source_bone", null);
        JsonObject appearanceJson = new JsonObject();
        for (String key : List.of("texture", "normal", "specular", "roughness", "metallic",
                "emissive", "specular_strength", "roughness_value", "metallic_value", "emissive_strength")) {
            if (json.has(key)) appearanceJson.add(key, json.get(key).deepCopy());
        }
        if (json.has("gltf_model")) appearanceJson.add("model", json.get("gltf_model").deepCopy());
        JsonObject appearanceWrapper = new JsonObject();
        appearanceWrapper.add("appearance", appearanceJson);
        AmmoDefinition.ModelSettings appearance = AmmoDefinition.model(appearanceWrapper, "appearance");
        if (appearance == null || !appearance.renderable()
                || sourceBone == null || sourceBone.isBlank()
                || stringOrNull(link, "anchor_bone", null) == null) {
            throw new IllegalArgumentException("link_effect requires source_bone, anchor_bone and a renderable gun model");
        }
        JsonObject wrapper = new JsonObject();
        wrapper.add("shell_effect", link);
        return new LinkEffectSettings(shellEffectSettings(wrapper), appearance,
                vector(link, "translation", new float[]{0, 0, 0}), sourceBone,
                stringOrNull(link, "direction_anchor_bone", stringOrNull(link, "anchor_bone", null)));
    }

    static MuzzleEffectSettings muzzleEffectSettings(JsonObject json) {
        JsonObject muzzleFlash = object(json, "muzzle_flash");
        JsonObject muzzleSmoke = object(json, "muzzle_smoke");
        boolean flameEnabled = booleanValue(muzzleFlash, "enabled", true);
        boolean smokeEnabled = booleanValue(muzzleSmoke, "enabled", true);
        return new MuzzleEffectSettings(
                flameEnabled || smokeEnabled,
                flameEnabled,
                smokeEnabled,
                integer(muzzleFlash, "flame_particles", 4, 0, 64),
                integer(muzzleSmoke, "smoke_particles", 6, 0, 64),
                decimal(muzzleFlash, "flame_speed", 0.075F, 0.0F, 10.0F),
                decimal(muzzleSmoke, "smoke_speed", 0.028F, 0.0F, 10.0F),
                decimal(muzzleSmoke, "spread", 0.018F, 0.0F, 10.0F),
                decimal(muzzleFlash, "scale", 2.0F, 0.001F, 1000.0F),
                decimal(muzzleFlash, "flame_scale", 1.0F, 0.001F, 1000.0F),
                decimal(muzzleSmoke, "smoke_scale", 1.0F, 0.001F, 1000.0F),
                decimal(muzzleFlash, "flame_alpha", 0.9F, 0.0F, 1.0F),
                decimal(muzzleSmoke, "smoke_alpha", 1.0F, 0.0F, 1.0F),
                muzzleVisualSettings(muzzleFlash, muzzleSmoke));
    }

    static MuzzleVisualSettings muzzleVisualSettings(JsonObject muzzleFlash, JsonObject muzzleSmoke) {
        return new MuzzleVisualSettings(
                resource(muzzleFlash, "flame_front_texture"),
                resource(muzzleFlash, "flame_side_texture"),
                integer(muzzleFlash, "flame_columns", 4, 1, 64),
                integer(muzzleFlash, "flame_rows", 2, 1, 64),
                integer(muzzleFlash, "flame_frames", 8, 1, 4096),
                decimal(muzzleFlash, "flame_fps", 160.0F, 1.0F, 1000.0F),
                integer(muzzleFlash, "flame_duration_ms", 50, 1, 2000),
                decimal(muzzleFlash, "flame_front_scale", 1.0F, 0.001F, 100.0F),
                decimal(muzzleFlash, "flame_side_scale", 1.0F, 0.001F, 100.0F),
                resource(muzzleSmoke, "smoke_puff_texture"),
                integer(muzzleSmoke, "smoke_puff_columns", 4, 1, 64),
                integer(muzzleSmoke, "smoke_puff_rows", 4, 1, 64),
                integer(muzzleSmoke, "smoke_puff_frames", 16, 1, 4096),
                decimal(muzzleSmoke, "smoke_puff_fps", 45.0F, 1.0F, 1000.0F),
                integer(muzzleSmoke, "smoke_puff_duration_ms", 250, 1, 5000),
                resource(muzzleSmoke, "smoke_sustained_texture"),
                integer(muzzleSmoke, "smoke_sustained_columns", 8, 1, 64),
                integer(muzzleSmoke, "smoke_sustained_rows", 8, 1, 64),
                integer(muzzleSmoke, "smoke_sustained_frames", 64, 1, 4096),
                decimal(muzzleSmoke, "smoke_sustained_fps", 75.0F, 1.0F, 1000.0F),
                integer(muzzleSmoke, "smoke_sustained_duration_ms", 820, 1, 5000),
                decimal(muzzleSmoke, "smoke_density_per_shot", 0.28F, 0.001F, 10.0F),
                decimal(muzzleSmoke, "smoke_max_density", 1.0F, 0.001F, 10.0F),
                integer(muzzleSmoke, "smoke_sustained_shots", 3, 1, 100),
                decimal(muzzleSmoke, "smoke_render_scale", 3.5F, 0.001F, 100.0F),
                integer(muzzleSmoke, "smoke_max_particles_first_person", 24, 1, 32),
                decimal(muzzleSmoke, "smoke_drag", 2.8F, 0.0F, 20.0F),
                decimal(muzzleSmoke, "smoke_buoyancy", 0.16F, 0.0F, 4.0F),
                muzzleFlashLayers(muzzleFlash),
                muzzleFlashLight(muzzleFlash),
                muzzleFlashLod(muzzleFlash));
    }

    static List<MuzzleFlashLayer> muzzleFlashLayers(JsonObject muzzleFlash) {
        if (!muzzleFlash.has("layers") || !muzzleFlash.get("layers").isJsonArray()) return List.of();
        List<MuzzleFlashLayer> layers = new ArrayList<>();
        int[] index = {0};
        muzzleFlash.getAsJsonArray("layers").forEach(element -> {
            if (!element.isJsonObject()) return;
            JsonObject layer = element.getAsJsonObject();
            Identifier texture = resource(layer, "texture");
            MuzzleFlashLayerType type = MuzzleFlashLayerType.parse(string(layer, "type", "front"));
            if (texture == null && type != MuzzleFlashLayerType.ENERGY_PULSE && type != MuzzleFlashLayerType.SPARKS) return;
            int layerIndex = index[0]++;
            layers.add(new MuzzleFlashLayer(
                    string(layer, "name", "layer_" + layerIndex),
                    type,
                    texture,
                    integer(layer, "columns", 1, 1, 64),
                    integer(layer, "rows", 1, 1, 64),
                    integer(layer, "frames", 1, 1, 4096),
                    decimal(layer, "fps", 120.0F, 1.0F, 1000.0F),
                    integer(layer, "start_ms", 0, 0, 2000),
                    integer(layer, "duration_ms", 60, 1, 2000),
                    decimal(layer, "width", 1.0F, 0.001F, 100.0F),
                    decimal(layer, "length", 1.0F, 0.001F, 100.0F),
                    decimal(layer, "offset", 0.0F, -100.0F, 100.0F),
                    integer(layer, "planes", type == MuzzleFlashLayerType.FRONT ? 1 : 2, 1, 6),
                    booleanValue(layer, "random_roll", type == MuzzleFlashLayerType.FRONT),
                    booleanValue(layer, "frame_blend", true),
                    booleanValue(layer, "random_frame", false),
                    decimal(layer, "chance", 1.0F, 0.0F, 1.0F),
                    decimal(layer, "alpha", 1.0F, 0.0F, 1.0F),
                    integer(layer, "lod_tier", type == MuzzleFlashLayerType.FRONT ? 0 : 1, 0, 2),
                    packedColorOrNull(layer, "color") == null ? 0xFFFFFFFF : packedColorOrNull(layer, "color")));
        });
        return List.copyOf(layers);
    }

    static MuzzleFlashLight muzzleFlashLight(JsonObject muzzleFlash) {
        JsonObject light = object(muzzleFlash, "light");
        return new MuzzleFlashLight(
                decimal(light, "intensity", 2.5F, 0.0F, 20.0F),
                decimal(light, "radius", 4.5F, 0.0F, 32.0F),
                integer(light, "duration_ms", 100, 1, 1000));
    }

    static MuzzleFlashLod muzzleFlashLod(JsonObject muzzleFlash) {
        JsonObject lod = object(muzzleFlash, "lod");
        float fullDistance = decimal(lod, "full_distance", 12.0F, 0.0F, 256.0F);
        float mediumDistance = decimal(lod, "medium_distance", 32.0F, fullDistance, 512.0F);
        return new MuzzleFlashLod(
                fullDistance,
                mediumDistance,
                decimal(lod, "max_distance", 64.0F, mediumDistance, 1024.0F));
    }

    static TracerEffectSettings tracerEffectSettings(JsonObject json) {
        JsonObject object = object(json, "bullet_tracer");
        return new TracerEffectSettings(
                booleanValue(object, "enabled", true),
                decimal(object, "size_multiplier", 1.0F, 0.01F, 100.0F),
                decimal(object, "length_multiplier", 1.0F, 0.0F, 100.0F),
                packedColorOrNull(object, "color"));
    }

}
