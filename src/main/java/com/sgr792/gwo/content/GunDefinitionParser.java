package com.sgr792.gwo.content;

import static com.sgr792.gwo.content.GunJsonValues.*;

import com.google.gson.JsonObject;
import com.sgr792.gwo.content.GunDefinition.*;
import com.sgr792.gwo.item.FireMode;

import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

import java.util.List;

final class GunDefinitionParser {
    private GunDefinitionParser() {}

    static GunDefinition parse(JsonObject json) {
        String name = requiredString(json, "display_name");
        WeaponType weaponType = WeaponType.parse(string(json, "weapon_type", "firearm"));
        List<FireMode> modes = parseFireModes(json, weaponType);
        SkeletonSettings skeleton = GunVisualDefinitionParser.skeletonSettings(json);
        float animationFps = decimal(json, "animation_fps", 30.0F, 1.0F, 240.0F);
        int magazineSize = integer(json, "magazine_size", 30, 1, 1000);
        GunDisplayDefinitionParser.Settings display =
                GunDisplayDefinitionParser.parse(json, skeleton);
        GunAmmoDefinitionParser.Settings ammo = GunAmmoDefinitionParser.parse(json);
        GunOpticsDefinitionParser.Settings optics = GunOpticsDefinitionParser.parse(json);
        GunReloadDefinitionParser.Settings reload =
                GunReloadDefinitionParser.parse(json, animationFps, magazineSize);
        GunAnimationMachineParser.Settings animationMachine = GunAnimationMachineParser.parse(json);
        GunAnimationDefinitionParser.Settings animation =
                GunAnimationDefinitionParser.parse(json, animationFps);
        CoordinateSystem coordinateSystem =
                CoordinateSystem.parse(string(json, "coordinate_system", "blender_gun"));
        AxisDirection modelForwardAxis =
                AxisDirection.parse(string(json, "model_forward_axis", "x"), "model_forward_axis");
        GunVisualDefinitionParser.validateCoordinateAxes(coordinateSystem, modelForwardAxis);
        MechanicsSettings mechanics = GunMechanicsDefinitionParser.mechanicsSettings(json);
        MeleeSettings melee = GunMechanicsDefinitionParser.meleeSettings(json, mechanics);
        if (weaponType == WeaponType.MELEE) validateMelee(melee);
        return new GunDefinition(
                Component.literal(name),
                weaponType,
                integer(json, "model_data", 0, 0, Integer.MAX_VALUE),
                magazineSize,
                ammo.ammo(),
                decimal(json, "damage", 8.0F, 0.1F, 1000.0F),
                integer(json, "projectiles_per_shot", 1, 1, 64),
                decimal(json, "range", 96.0F, 1.0F, 512.0F),
                ammo.ballistics(),
                ammo.inaccuracy(),
                Math.max(1, (int) Math.ceil(mechanics.fireIntervalMs() / 50.0)),
                mechanics.fireIntervalMs(),
                integer(json, "burst_count", 3, 1, 20),
                integer(json, "burst_interval_ticks", 2, 1, 100),
                Math.max(1, (int) Math.ceil(mechanics.fireIntervalMs() / 50.0)),
                mechanics.fireIntervalMs(),
                mechanics.rpm(),
                mechanics,
                integer(json, "charge_min_ticks", 8, 1, 200),
                integer(json, "charge_max_ticks", 30, 1, 400),
                decimal(json, "charge_damage_bonus", 15.0F, 0.0F, 1000.0F),
                List.copyOf(modes),
                json.has("gltf_model")
                        ? Identifier.tryParse(json.get("gltf_model").getAsString())
                        : null,
                resourceList(json, "animation_sources"),
                resource(json, "texture"),
                resource(json, "normal"),
                resource(json, "specular"),
                resource(json, "roughness"),
                resource(json, "metallic"),
                resource(json, "emissive"),
                decimal(json, "specular_strength", 0.35F, 0.0F, 16.0F),
                decimal(json, "roughness_value", 0.55F, 0.02F, 1.0F),
                decimal(json, "metallic_value", 0.0F, 0.0F, 1.0F),
                decimal(json, "emissive_strength", 0.0F, 0.0F, 16.0F),
                resource(json, "icon_texture"),
                GunVisualDefinitionParser.hudWeaponIcon(json),
                GunEffectDefinitionParser.soundEventSettings(json),
                animationMachine.clips(),
                animationMachine.events(),
                animationMachine.pairedAimActions(),
                animationMachine.machine(),
                skeleton,
                optics.aimReference(),
                optics.cantedAim(),
                coordinateSystem,
                modelForwardAxis,
                decimal(json, "gltf_scale", 1.0F, 0.001F, 1000.0F),
                vector(json, "gltf_translation", new float[] {0, 0, 0}),
                vector(json, "gltf_rotation", new float[] {0, 0, 0}),
                display.firstPerson(),
                display.ground(),
                display.fixed(),
                display.modifyScreen(),
                display.sprinting(),
                display.thirdPerson(),
                display.offhandStowed(),
                booleanValue(json, "first_person_arms", false),
                GunVisualDefinitionParser.armSettings(json),
                GunVisualDefinitionParser.cameraSettings(json),
                GunVisualDefinitionParser.weaponSwaySettings(json),
                GunRecoilDefinitionParser.parse(json),
                melee,
                animation.controller(),
                animation.poseGraph(),
                reload.bones(),
                animation.commands(),
                reload.phases(),
                reload.phaseRules(),
                animation.fireAnimation(),
                GunModuleDefinitionParser.moduleTree(json, animationFps),
                GunEffectDefinitionParser.shellEffectSettings(json),
                GunEffectDefinitionParser.linkEffectSettings(json),
                GunEffectDefinitionParser.muzzleEffectSettings(json),
                GunEffectDefinitionParser.tracerEffectSettings(json),
                GunVisualDefinitionParser.transparentNodes(json),
                GunVisualDefinitionParser.gunBoneVisibility(json),
                GunVisualDefinitionParser.animationVisibility(json),
                GunModuleStateParser.parseCharmCollisionStates(json),
                GunModuleStateParser.parseAmmoSlotStates(json),
                reload.perRound(),
                reload.cycleAction(),
                string(
                        json,
                        "creative_category",
                        weaponType == WeaponType.MELEE ? "melee" : "assault_rifle"),
                integer(json, "creative_sort", 0, -1_000_000, 1_000_000),
                booleanValue(json, "creative_hidden", false),
                TransformationSettings.parse(json),
                EnergyEffects.parse(json),
                AnimatedSurfaceSettings.parse(json));
    }

    private static List<FireMode> parseFireModes(JsonObject json, WeaponType weaponType) {
        List<FireMode> modes = GunMechanicsDefinitionParser.fireModes(json, "fire_modes");
        if (modes.isEmpty()) {
            if (weaponType == WeaponType.FIREARM) {
                throw new IllegalArgumentException("fire_modes cannot be empty for a firearm");
            }
            // The shared content item still needs a stable internal mode, but melee input never
            // reaches the firearm scheduler.
            modes = List.of(FireMode.SEMI);
        }
        return modes;
    }

    private static void validateMelee(MeleeSettings melee) {
        if (!melee.enabled()) {
            throw new IllegalArgumentException("weapon_type melee requires melee.enabled=true");
        }
        if (melee.combo("melee") == null) {
            throw new IllegalArgumentException("weapon_type melee requires melee.combos.primary");
        }
    }
}
