package com.sgr792.gwo.content;

import static com.sgr792.gwo.content.GunJsonValues.*;

import com.google.gson.JsonObject;

/** Parses weapon display transforms without owning their public definition types. */
final class GunDisplayDefinitionParser {
    private GunDisplayDefinitionParser() {
    }

    static Settings parse(JsonObject json, GunDefinition.SkeletonSettings skeleton) {
        GunDefinition.DisplayTransform firstPerson = displayTransform(json, "first_person",
                new GunDefinition.DisplayTransform(
                        new float[] {0, 0, 0},
                        new float[] {0, 0, 0},
                        1.0F,
                        "tag_camera",
                        skeleton.cameraBone(),
                        false));
        GunDefinition.DisplayTransform ground = displayTransform(json, "ground",
                new GunDefinition.DisplayTransform(
                        new float[] {0, 0, 0},
                        new float[] {0, 0, 0},
                        1.0F,
                        skeleton.rootBone(),
                        null,
                        false));
        GunDefinition.DisplayTransform modifyScreen = displayTransform(json, "modify_screen",
                new GunDefinition.DisplayTransform(
                        new float[] {0, 0, 0},
                        new float[] {0, 0, 0},
                        1.0F,
                        skeleton.rootBone(),
                        null,
                        false));
        GunDefinition.DisplayTransform sprinting = displayTransform(json, "sprinting",
                new GunDefinition.DisplayTransform(
                        new float[] {-0.16F, -0.12F, 0.20F},
                        new float[] {-11.459F, 31.513F, 20.054F},
                        1.0F,
                        null,
                        null,
                        false));
        return new Settings(
                firstPerson,
                ground,
                displayTransform(json, "fixed", null),
                modifyScreen,
                sprinting,
                thirdPersonPoseSettings(json, skeleton, firstPerson),
                offhandStowedSettings(json));
    }

    private static GunDefinition.DisplayTransform displayTransform(
            JsonObject json,
            String key,
            GunDefinition.DisplayTransform fallback) {
        if (!json.has(key) || !json.get(key).isJsonObject()) return fallback;
        JsonObject object = json.getAsJsonObject(key);
        return new GunDefinition.DisplayTransform(
                vector(object, "translation", fallback == null ? new float[] {0, 0, 0} : fallback.translation()),
                vector(object, "rotation", fallback == null ? new float[] {0, 0, 0} : fallback.rotation()),
                decimal(object, "scale", fallback == null ? 1.0F : fallback.scale(), 0.001F, 1000.0F),
                stringOrNull(object, "anchor_node", fallback == null ? null : fallback.anchorNode()),
                stringOrNull(object, "camera_node", fallback == null ? null : fallback.cameraNode()),
                booleanValue(object, "use_camera_transform", fallback != null && fallback.useCameraTransform()),
                key.equals("modify_screen") ? RefitCameraSettings.parse(object) : RefitCameraSettings.DEFAULT,
                key.equals("modify_screen") ? string(object, "pose_clip", "") : "");
    }

    private static GunDefinition.ThirdPersonPoseSettings thirdPersonPoseSettings(
            JsonObject json, GunDefinition.SkeletonSettings skeleton, GunDefinition.DisplayTransform firstPerson) {
        JsonObject object = object(json, "third_person_pose");
        boolean enabled = booleanValue(object, "enabled", false);
        // A camera-space rig can opt into third-person rendering with only a grip
        // anchor. Never replace a pack's own (even partial or zero) pose calibration.
        boolean anchorOnly = enabled && !object.has("right_arm") && !object.has("left_arm") && !object.has("gun")
                && "tag_thirdperson_anchor".equals(skeleton.rootBone()) && firstPerson.useCameraTransform()
                && "blender_gun".equals(string(json, "coordinate_system", "blender_gun"))
                && "firearm".equals(string(json, "weapon_type", "firearm"));
        GunDefinition.DisplayTransform loweredFallback = new GunDefinition.DisplayTransform(
                new float[] {0, 0, 0}, new float[] {0, 0, 0}, 1.0F, null, null, false);
        JsonObject gun = object(object, "gun");
        return new GunDefinition.ThirdPersonPoseSettings(
                enabled,
                decimal(object, "raise_speed", 0.22F, 0.001F, 1.0F),
                decimal(object, "lower_speed", 0.16F, 0.001F, 1.0F),
                integer(object, "shoot_hold_ticks", 60, 0, 200),
                decimal(object, "sprint_lower_weight", 1.0F, 0.0F, 1.0F),
                anchorOnly ? new GunDefinition.ThirdPersonArmPose(
                        new float[] {-40, -30, 0}, new float[] {-90, 0, 0}) : thirdPersonArmPose(object, "right_arm"),
                anchorOnly ? new GunDefinition.ThirdPersonArmPose(
                        new float[] {-50, 30, 0}, new float[] {-90, 35, 0}) : thirdPersonArmPose(object, "left_arm"),
                anchorOnly ? new GunDefinition.ThirdPersonGunPose(anchorGrip(), anchorGrip())
                        : new GunDefinition.ThirdPersonGunPose(
                                displayTransform(gun, "lowered", loweredFallback),
                                displayTransform(gun, "raised", loweredFallback)));
    }

    private static GunDefinition.DisplayTransform anchorGrip() {
        // The model supplies the grip in metres. Cancel the generic item yaw
        // and 0.45 display scale, leaving authored gltf_scale and offsets intact.
        return new GunDefinition.DisplayTransform(new float[3], new float[] {0, -90, 0},
                1.0F / 0.45F, null, null, false);
    }

    private static GunDefinition.ThirdPersonArmPose thirdPersonArmPose(JsonObject json, String key) {
        JsonObject object = object(json, key);
        return new GunDefinition.ThirdPersonArmPose(
                vector(object, "lowered_rotation", new float[] {0, 0, 0}),
                vector(object, "raised_rotation", new float[] {0, 0, 0}));
    }

    private static GunDefinition.OffhandStowedSettings offhandStowedSettings(JsonObject json) {
        JsonObject object = object(json, "offhand_stowed");
        return new GunDefinition.OffhandStowedSettings(
                booleanValue(object, "enabled", true),
                vector(object, "translation", new float[] {0.0F, 0.38F, 0.16F}),
                vector(object, "rotation", new float[] {0.0F, 0.0F, 50.0F}),
                decimal(object, "model_roll", 0.0F, -360.0F, 360.0F),
                decimal(object, "scale", 1.0F, 0.001F, 16.0F),
                decimal(object, "max_render_distance", 48.0F, 0.0F, 256.0F),
                booleanValue(object, "cast_shadow", true));
    }


    private static String stringOrNull(JsonObject json, String key, String fallback) {
        String value = json.has(key) ? json.get(key).getAsString() : fallback;
        return value == null || value.isBlank() ? null : value;
    }

    record Settings(
            GunDefinition.DisplayTransform firstPerson,
            GunDefinition.DisplayTransform ground,
            GunDefinition.DisplayTransform fixed,
            GunDefinition.DisplayTransform modifyScreen,
            GunDefinition.DisplayTransform sprinting,
            GunDefinition.ThirdPersonPoseSettings thirdPerson,
            GunDefinition.OffhandStowedSettings offhandStowed) {
    }
}
