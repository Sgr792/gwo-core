package com.sgr792.gwo.content;

import com.google.gson.JsonObject;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.resources.Identifier;
import com.sgr792.gwo.content.GunDefinition.*;
import static com.sgr792.gwo.content.GunJsonValues.*;

/** Behavior-preserving extraction of GunVisualDefinitionParser responsibilities. */
final class GunVisualDefinitionParser {
    private GunVisualDefinitionParser() {}

    static Identifier hudWeaponIcon(JsonObject json) {
        return resource(object(json, "hud"), "weapon_icon");
    }

    static SkeletonSettings skeletonSettings(JsonObject json) {
        JsonObject object = object(json, "skeleton");
        return new SkeletonSettings(
                string(object, "root_bone", "root"),
                string(object, "camera_bone", "tag_view"),
                string(object, "muzzle_bone", "tag_flash"),
                string(object, "brass_bone", "tag_brass"),
                string(object, "shell_bone", "shellEffect"),
                string(object, "left_hand_bone", "sprint_lefthand_bone"),
                string(object, "right_hand_bone", "sprint_righthand_bone"));
    }

    static Map<String, TransparentNodeSettings> transparentNodes(JsonObject json) {
        JsonObject object = object(json, "transparent_nodes");
        Map<String, TransparentNodeSettings> nodes = new HashMap<>();
        object.entrySet().forEach(entry -> {
            if (!entry.getValue().isJsonObject()) return;
            JsonObject node = entry.getValue().getAsJsonObject();
            nodes.put(entry.getKey(), new TransparentNodeSettings(
                    decimal(node, "alpha", 0.3F, 0.0F, 1.0F),
                    booleanValue(node, "depth_write", false),
                    booleanValue(node, "depth_test", true),
                    booleanValue(node, "double_sided", true),
                    resource(node, "texture"), resource(node, "emissive"),
                    decimal(node, "emissive_strength", 1F, 0F, 16F), AnimatedSurfaceSettings.parse(node),
                    surfacePbr(node)));
        });
        return Map.copyOf(nodes);
    }

    private static SurfacePbrSettings surfacePbr(JsonObject node) {
        if (List.of("normal", "specular", "roughness", "metallic", "specular_strength",
                "roughness_value", "metallic_value").stream().noneMatch(node::has)) return null;
        return new SurfacePbrSettings(resource(node, "normal"), resource(node, "specular"),
                resource(node, "roughness"), resource(node, "metallic"),
                decimal(node, "specular_strength", .35F, 0F, 4F),
                decimal(node, "roughness_value", .55F, .01F, 1F),
                decimal(node, "metallic_value", 0F, 0F, 1F));
    }

    static AnimationVisibility animationVisibility(JsonObject json) {
        JsonObject object = object(json, "animation_visibility");
        return new AnimationVisibility(
                booleanValue(object, "enabled", true),
                stringList(object, "hide_bone_prefixes", List.of("j_ammo_")),
                stringList(object, "hide_bones", List.of()),
                stringList(object, "first_person_only_bones", List.of()),
                decimal(object, "hide_bone_move_distance", 12.0F, 0.0F, 10000.0F),
                decimal(object, "hide_position_distance", 16.0F, 0.0F, 10000.0F),
                decimal(object, "max_triangle_edge", 2.5F, 0.0F, 10000.0F),
                decimal(object, "max_edge_stretch", 8.0F, 1.0F, 10000.0F),
                string(object, "ammo_bone_prefix", "j_ammo_"),
                integer(object, "ammo_bone_start_index", 1, 0, 10000),
                booleanValue(object, "rigid_bone_rendering", true),
                booleanValue(object, "skip_mixed_bone_triangles", true),
                booleanValue(object, "scale_hidden_bones_to_zero", true));
    }

    static GunBoneVisibility gunBoneVisibility(JsonObject json) {
        JsonObject object = object(json, "gun_bone_visibility");
        Map<String, GunBoneSlotVisibility> slotRules = new HashMap<>();
        JsonObject empty = object(object, "when_slot_empty");
        JsonObject occupied = object(object, "when_slot_occupied");
        empty.entrySet().forEach(entry -> {
            if (!entry.getValue().isJsonObject()) return;
            JsonObject rule = entry.getValue().getAsJsonObject();
            slotRules.put(entry.getKey(), new GunBoneSlotVisibility(
                    stringList(rule, "show", List.of()),
                    stringList(rule, "hide", List.of()),
                    List.of(),
                    List.of()));
        });
        occupied.entrySet().forEach(entry -> {
            if (!entry.getValue().isJsonObject()) return;
            JsonObject rule = entry.getValue().getAsJsonObject();
            GunBoneSlotVisibility current = slotRules.get(entry.getKey());
            slotRules.put(entry.getKey(), new GunBoneSlotVisibility(
                    current == null ? List.of() : current.emptyShow(),
                    current == null ? List.of() : current.emptyHide(),
                    stringList(rule, "show", List.of()),
                    stringList(rule, "hide", List.of())));
        });
        return new GunBoneVisibility(
                booleanValue(object, "enabled", true),
                Map.copyOf(slotRules));
    }

    static CameraSettings cameraSettings(JsonObject json) {
        JsonObject object = object(json, "camera");
        return new CameraSettings(
                booleanValue(object, "enabled", true),
                decimal(object, "model_fov", 70.0F, 1.0F, 179.0F),
                decimal(object, "aim_fov_multiplier", 1.0F, 0.01F, 4.0F),
                decimal(object, "aim_sensitivity_multiplier", 0.72F, 0.01F, 4.0F),
                decimal(object, "aim_transition_speed", 2.0F, 0.01F, 20.0F),
                decimal(object, "camera_position_scale", 0.0F, 0.0F, 1000.0F),
                decimal(object, "camera_position_max", 16.0F, 0.0F, 1000.0F));
    }

    static WeaponSwaySettings weaponSwaySettings(JsonObject json) {
        JsonObject object = object(json, "weapon_sway");
        return new WeaponSwaySettings(
                booleanValue(object, "enabled", true),
                weaponSwayProfile(object(object, "hip"), defaultHipWeaponSwayProfile()),
                weaponSwayProfile(object(object, "ads"), defaultAdsWeaponSwayProfile()));
    }

    static WeaponSwayProfile weaponSwayProfile(JsonObject object,
                                                        WeaponSwayProfile fallback) {
        float deadzone = decimal(object, "deadzone", fallback.deadzoneDegrees(), 0.0F, 10.0F);
        float maxAngle = decimal(object, "max_angle", fallback.maxAngleDegrees(), 0.01F, 45.0F);
        if (maxAngle < deadzone) {
            throw new IllegalArgumentException("weapon_sway max_angle must be greater than or equal to deadzone");
        }
        return new WeaponSwayProfile(
                decimal(object, "input_gain", fallback.inputGain(), 0.0F, 100.0F),
                deadzone,
                maxAngle,
                decimal(object, "stiffness", fallback.stiffness(), 0.0F, 500.0F),
                decimal(object, "damping", fallback.damping(), 0.0F, 100.0F),
                decimal(object, "edge_damping", fallback.edgeDamping(), 0.0F, 100.0F),
                decimal(object, "location_gain", fallback.locationGain(), 0.0F, 2.0F),
                decimal(object, "roll_gain", fallback.rollGain(), 0.0F, 2.0F));
    }

    static WeaponSwayProfile defaultHipWeaponSwayProfile() {
        return new WeaponSwayProfile(9.0F, 0.18F, 5.5F,
                64.0F, 15.0F, 8.0F, 0.09F, 0.45F);
    }

    static WeaponSwayProfile defaultAdsWeaponSwayProfile() {
        return new WeaponSwayProfile(4.0F, 0.06F, 1.2F,
                80.0F, 18.0F, 10.0F, 0.06F, 0.35F);
    }

    static ArmSettings armSettings(JsonObject json) {
        JsonObject object = object(json, "arms");
        return new ArmSettings(
                booleanValue(object, "enabled", true),
                resource(object, "model"),
                string(object, "left_holder_bone", "LEFT_ARM"),
                string(object, "right_holder_bone", "RIGHT_ARM"),
                armPoses(object));
    }

    static Map<String, ArmPose> armPoses(JsonObject json) {
        JsonObject object = object(json, "poses");
        Map<String, ArmPose> poses = new HashMap<>();
        object.entrySet().forEach(entry -> {
            if (!entry.getValue().isJsonObject()) return;
            JsonObject pose = entry.getValue().getAsJsonObject();
            poses.put(entry.getKey(), new ArmPose(
                    stringOrNull(pose, "left_holder_bone", null),
                    stringOrNull(pose, "right_holder_bone", null),
                    stringOrNull(pose, "left_action_follow_bone", null),
                    stringOrNull(pose, "right_action_follow_bone", null),
                    decimal(pose, "blend_ticks", 4.0F, 0.0F, 200.0F)));
        });
        return Map.copyOf(poses);
    }

    static void validateCoordinateAxes(CoordinateSystem coordinateSystem,
                                               AxisDirection modelForwardAxis) {
        if (coordinateSystem == CoordinateSystem.BLENDER_GUN
                && modelForwardAxis != AxisDirection.POSITIVE_X) {
            throw new IllegalArgumentException(
                    "coordinate_system blender_gun requires model_forward_axis +x");
        }
        if (coordinateSystem == CoordinateSystem.BLENDER && modelForwardAxis.vertical()) {
            throw new IllegalArgumentException(
                    "coordinate_system blender requires a horizontal model_forward_axis (+x, -x, +y, or -y)");
        }
    }

}
