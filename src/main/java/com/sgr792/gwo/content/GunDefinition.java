package com.sgr792.gwo.content;

import static com.sgr792.gwo.content.GunJsonValues.*;

import com.sgr792.gwo.client.runtime.PoseWeightCurve;
import com.sgr792.gwo.item.FireMode;
import com.google.gson.JsonObject;
import java.util.List;
import java.util.Map;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

public record GunDefinition(
        Component displayName,
        WeaponType weaponType,
        int modelData,
        int magazineSize,
        AmmoSettings ammoSettings,
        float damage,
        int projectilesPerShot,
        double range,
        BallisticSettings ballistics,
        InaccuracySettings inaccuracy,
        int shotCooldownTicks,
        int shotCooldownMs,
        int burstCount,
        int burstIntervalTicks,
        int automaticIntervalTicks,
        int automaticIntervalMs,
        int rpm,
        MechanicsSettings mechanics,
        int chargeMinTicks,
        int chargeMaxTicks,
        float chargeDamageBonus,
        List<FireMode> fireModes,
        Identifier gltfModel,
        List<Identifier> animationSources,
        Identifier gltfTexture,
        Identifier gltfNormalTexture,
        Identifier gltfSpecularTexture,
        Identifier gltfRoughnessTexture,
        Identifier gltfMetallicTexture,
        Identifier gltfEmissiveTexture,
        float gltfSpecularStrength,
        float gltfRoughnessValue,
        float gltfMetallicValue,
        float gltfEmissiveStrength,
        Identifier iconTexture,
        Identifier hudWeaponIcon,
        SoundEventSettings soundEvents,
        Map<String, String> animationClips,
        Map<String, String> animationEvents,
        Map<String, String> pairedAimActions,
        AnimationMachine animationMachine,
        SkeletonSettings skeleton,
        AimReferenceSettings aimReference,
        CantedAimSettings cantedAim,
        CoordinateSystem coordinateSystem,
        AxisDirection modelForwardAxis,
        float gltfScale,
        float[] gltfTranslation,
        float[] gltfRotation,
        DisplayTransform firstPersonTransform,
        DisplayTransform groundTransform,
        DisplayTransform fixedTransform,
        DisplayTransform modifyScreenTransform,
        DisplayTransform sprintingTransform,
        ThirdPersonPoseSettings thirdPersonPose,
        OffhandStowedSettings offhandStowed,
        boolean firstPersonArms,
        ArmSettings armSettings,
        CameraSettings cameraSettings,
        WeaponSwaySettings weaponSwaySettings,
        RecoilSettings recoilSettings,
        MeleeSettings melee,
        AnimationController animationController,
        PoseGraphSettings poseGraph,
        ReloadBones reloadBones,
        Map<String, List<AnimationCommand>> animationCommands,
        Map<String, List<ReloadPhase>> reloadPhases,
        Map<String, Map<String, List<AnimationCommand>>> reloadPhaseRules,
        FireAnimationSettings fireAnimation,
        ModuleTree moduleTree,
        ShellEffectSettings shellEffect,
        LinkEffectSettings linkEffect,
        MuzzleEffectSettings muzzleEffect,
        TracerEffectSettings tracerEffect,
        Map<String, TransparentNodeSettings> transparentNodes,
        GunBoneVisibility gunBoneVisibility,
        AnimationVisibility animationVisibility,
        Map<String, String> charmCollisionStates,
        Map<String, String> ammoSlotStates,
        PerRoundReloadSettings perRoundReload,
        PerRoundReloadSettings cycleAction,
        String creativeCategory,
        int creativeSort,
        boolean creativeHidden,
        TransformationSettings transformation, EnergyEffects energyEffects,
        AnimatedSurfaceSettings animatedSurface) {

    public static GunDefinition fromJson(JsonObject json) {
        return GunDefinitionParser.parse(json);
    }

    public record EnergyEffects(int impactColor, boolean inspectSweep, HeatEffects heat) {
        public EnergyEffects(int impactColor, boolean inspectSweep) {
            this(impactColor, inspectSweep, HeatEffects.DISABLED);
        }
        static EnergyEffects parse(JsonObject json) {
            JsonObject value = object(json, "energy_fx");
            Integer color = packedColorOrNull(value, "impact_color");
            return new EnergyEffects(color == null ? 0 : color, booleanValue(value, "inspect_sweep", false),
                    HeatEffects.parse(object(value, "heat")));
        }
    }

    /** Optional cosmetic heat; never changes weapon damage or firing cadence. */
    public record HeatEffects(boolean enabled, List<String> anchors, float perShot,
                              float coolPerSecond, float coldEmission, float hotEmission,
                              float sparkSize, float smokeSize, boolean redShift) {
        public HeatEffects(boolean enabled, List<String> anchors, float perShot, float coolPerSecond,
                           float coldEmission, float hotEmission, float sparkSize, float smokeSize) {
            this(enabled, anchors, perShot, coolPerSecond, coldEmission, hotEmission, sparkSize, smokeSize, false);
        }
        public static final HeatEffects DISABLED = new HeatEffects(false, List.of(), .09F, .12F, 1F, 2.4F, .002F, .018F);
        public HeatEffects { anchors = List.copyOf(anchors); }
        static HeatEffects parse(JsonObject json) {
            var anchors = new java.util.ArrayList<String>();
            if (json.has("anchors")) for (var entry : json.getAsJsonArray("anchors")) {
                String name = entry.getAsString();
                if (!name.isBlank() && !anchors.contains(name) && anchors.size() < 8) anchors.add(name);
            }
            return new HeatEffects(booleanValue(json, "enabled", false), anchors,
                    decimal(json, "per_shot", .09F, .001F, 1F),
                    decimal(json, "cool_per_second", .12F, .01F, 5F),
                    decimal(json, "cold_emission", 1F, 0F, 8F),
                    decimal(json, "hot_emission", 2.4F, 0F, 8F),
                    decimal(json, "spark_size", .002F, .0001F, .02F),
                    decimal(json, "smoke_size", .018F, .001F, .1F), booleanValue(json, "red_shift", false));
        }
    }

    public record TransformationSettings(Identifier target, String state, int durationMs, String displayRoot) {
        static TransformationSettings parse(JsonObject json) {
            if (!json.has("transformation")) return null;
            JsonObject value = json.getAsJsonObject("transformation");
            Identifier target = Identifier.parse(requiredString(value, "target"));
            String state = requiredString(value, "state");
            if (state.isBlank()) throw new IllegalArgumentException("transformation.state cannot be blank");
            return new TransformationSettings(target, state, integer(value, "duration_ms", 1400, 100, 10000),
                    string(value, "display_root", "tag_weapon"));
        }
    }

    public boolean dualWield() { return mechanics != null && mechanics.dualWield(); }

    public record MechanicsSettings(int rpm, int fireIntervalMs, Map<String, Integer> actionCommitMs,
                                    boolean dualWield) {
        public MechanicsSettings(int rpm, int fireIntervalMs, Map<String, Integer> actionCommitMs) {
            this(rpm, fireIntervalMs, actionCommitMs, false);
        }
        public MechanicsSettings {
            actionCommitMs = actionCommitMs == null ? Map.of() : Map.copyOf(actionCommitMs);
        }

        public int commitDelayMs(String key, int fallback) {
            return Math.max(0, actionCommitMs.getOrDefault(key, Math.max(0, fallback)));
        }
    }

    public String animationClip(String stateClip) {
        return animationClips.getOrDefault(stateClip, stateClip);
    }

    public String animationEvent(String stateName) {
        return animationEvents.get(stateName);
    }

    public record DisplayTransform(float[] translation, float[] rotation, float scale, String anchorNode, String cameraNode,
                                   boolean useCameraTransform, RefitCameraSettings previewCamera, String poseClip) {
        public DisplayTransform(float[] translation, float[] rotation, float scale, String anchorNode,
                                String cameraNode, boolean useCameraTransform, RefitCameraSettings previewCamera) {
            this(translation, rotation, scale, anchorNode, cameraNode, useCameraTransform, previewCamera, "");
        }
        public DisplayTransform(float[] translation, float[] rotation, float scale, String anchorNode,
                                String cameraNode, boolean useCameraTransform) {
            this(translation, rotation, scale, anchorNode, cameraNode, useCameraTransform, RefitCameraSettings.DEFAULT);
        }
    }
    public record ThirdPersonPoseSettings(boolean enabled, float raiseSpeed, float lowerSpeed, int shootHoldTicks,
                                          float sprintLowerWeight, ThirdPersonArmPose rightArm,
                                          ThirdPersonArmPose leftArm, ThirdPersonGunPose gun) {}
    public record OffhandStowedSettings(boolean enabled, float[] translation, float[] rotation, float modelRoll,
                                        float scale,
                                        float maxRenderDistance, boolean castShadow) {}
    public record ThirdPersonArmPose(float[] loweredRotation, float[] raisedRotation) {}
    public record ThirdPersonGunPose(DisplayTransform lowered, DisplayTransform raised) {}
    public record SoundEventSettings(Identifier fire, Identifier fireAds,
                                     Identifier fireAuto, Identifier fireAutoAds,
                                     Identifier fireLast, Identifier fireLastAds,
                                     Identifier fireInterrupt, Identifier dryFire,
                                     Identifier dryFireAds,
                                     Map<Identifier, Identifier> remoteOverrides) {
        public SoundEventSettings(Identifier fire, Identifier fireAds,
                                  Identifier fireAuto, Identifier fireAutoAds,
                                  Identifier fireLast, Identifier fireLastAds,
                                  Identifier fireInterrupt, Identifier dryFire,
                                  Identifier dryFireAds) {
            this(fire, fireAds, fireAuto, fireAutoAds, fireLast, fireLastAds,
                    fireInterrupt, dryFire, dryFireAds, Map.of());
        }

        public Identifier remote(Identifier local) {
            return local == null ? null : remoteOverrides.getOrDefault(local, local);
        }
        public SoundEventSettings(Identifier fire, Identifier fireAds,
                                  Identifier fireAuto, Identifier fireAutoAds,
                                  Identifier fireLast, Identifier fireLastAds,
                                  Identifier fireInterrupt, Identifier dryFire) {
            this(fire, fireAds, fireAuto, fireAutoAds, fireLast, fireLastAds,
                    fireInterrupt, dryFire, null);
        }

        public SoundEventSettings(Identifier fire, Identifier fireAds,
                                   Identifier fireLast, Identifier fireLastAds,
                                   Identifier fireInterrupt, Identifier dryFire) {
            this(fire, fireAds, null, null, fireLast, fireLastAds, fireInterrupt, dryFire, null);
        }

        public SoundEventSettings(Identifier fire, Identifier fireAds,
                                   Identifier fireLast, Identifier fireLastAds,
                                   Identifier dryFire) {
            this(fire, fireAds, null, null, fireLast, fireLastAds, null, dryFire, null);
        }

        public Identifier dryFire(boolean aiming) {
            return aiming && dryFireAds != null ? dryFireAds : dryFire;
        }

        public Identifier fire(boolean lastRound, boolean aiming) {
            return fire(lastRound, aiming, false);
        }

        public Identifier fire(boolean lastRound, boolean aiming, boolean automatic) {
            if (lastRound) {
                if (aiming && fireLastAds != null) return fireLastAds;
                return fireLast == null ? fire : fireLast;
            }
            if (automatic) {
                if (aiming && fireAutoAds != null) return fireAutoAds;
                if (fireAuto != null) return fireAuto;
            }
            return aiming && fireAds != null ? fireAds : fire;
        }
    }
    public record SkeletonSettings(String rootBone, String cameraBone, String muzzleBone, String brassBone,
                                   String shellBone, String leftHandBone, String rightHandBone) {}
    public record AimReferenceSettings(boolean enabled, String alignNode, String focusNode,
                                       float ironSightDepthOffset) {
        public AimReferenceSettings {
            if (!Float.isFinite(ironSightDepthOffset)) {
                throw new IllegalArgumentException("iron_sight_depth_offset must be finite");
            }
        }

        public AimReferenceSettings(boolean enabled, String alignNode, String focusNode) {
            this(enabled, alignNode, focusNode, 0.0F);
        }
    }
    public record CantedAimSettings(boolean enabled, String poseNode, String pivotNode,
                                    float[] translation, float[] rotation,
                                    float response, float damping,
                                    float fovMultiplier) {}
    public enum CoordinateSystem {
        BLENDER_GUN("blender_gun"),
        BLENDER("blender");

        private final String id;

        CoordinateSystem(String id) {
            this.id = id;
        }

        public String id() {
            return id;
        }

        static CoordinateSystem parse(String configured) {
            String value = configured == null ? "" : configured.trim().toLowerCase(java.util.Locale.ROOT);
            return switch (value) {
                case "blender_gun" -> BLENDER_GUN;
                case "blender" -> BLENDER;
                default -> throw new IllegalArgumentException(
                        "coordinate_system must be blender_gun or blender");
            };
        }
    }
    public record ShellEffectSettings(boolean enabled, boolean ejectOnFire, String anchorBone,
                                      float lifeSeconds, float[] velocity, float gravity,
                                      float front, float up, float upRandomDeg, float frontRandomDeg,
                                      float shellVelocity, float velocityRandom,
                                      float rotatePitchRandomOffset, float rotateYawRandomOffset,
                                      float rotateYawSpeed, float rotateYawSpeedRandom,
                                      float rotatePitchSpeed, float rotatePitchSpeedRandom) {}
    public record LinkEffectSettings(ShellEffectSettings motion, AmmoDefinition.ModelSettings appearance,
                                     float[] translation, String sourceBone, String directionAnchorBone) {}
    public record MuzzleEffectSettings(boolean enabled, boolean flameEnabled, boolean smokeEnabled,
                                       int flameParticles, int smokeParticles,
                                       float flameSpeed, float smokeSpeed, float spread, float scale,
                                       float flameScale, float smokeScale, float flameAlpha, float smokeAlpha,
                                       MuzzleVisualSettings visual) {
        public MuzzleEffectSettings(boolean enabled, boolean flameEnabled, boolean smokeEnabled,
                                    int flameParticles, int smokeParticles,
                                    float flameSpeed, float smokeSpeed, float spread, float scale,
                                    float flameScale, float smokeScale, float flameAlpha, float smokeAlpha) {
            this(enabled, flameEnabled, smokeEnabled, flameParticles, smokeParticles,
                    flameSpeed, smokeSpeed, spread, scale, flameScale, smokeScale,
                    flameAlpha, smokeAlpha, MuzzleVisualSettings.defaults());
        }

        public MuzzleEffectSettings {
            visual = visual == null ? MuzzleVisualSettings.defaults() : visual;
        }

        public boolean hasVisibleFlame() {
            return enabled && flameEnabled && flameParticles > 0 && flameAlpha > 0.0F;
        }

        public MuzzleEffectSettings withVisibility(boolean enabled, boolean flameEnabled, boolean smokeEnabled) {
            return new MuzzleEffectSettings(enabled, flameEnabled, smokeEnabled,
                    flameParticles, smokeParticles, flameSpeed, smokeSpeed, spread, scale,
                    flameScale, smokeScale, flameAlpha, smokeAlpha, visual);
        }
    }
    public record MuzzleVisualSettings(Identifier flameFrontTexture,
                                       Identifier flameSideTexture,
                                       int flameColumns, int flameRows, int flameFrames,
                                       float flameFps, int flameDurationMs,
                                       float flameFrontScale, float flameSideScale,
                                       Identifier smokePuffTexture,
                                       int smokePuffColumns, int smokePuffRows, int smokePuffFrames,
                                       float smokePuffFps, int smokePuffDurationMs,
                                       Identifier smokeSustainedTexture,
                                       int smokeSustainedColumns, int smokeSustainedRows,
                                       int smokeSustainedFrames,
                                       float smokeSustainedFps, int smokeSustainedDurationMs,
                                       float smokeDensityPerShot, float smokeMaxDensity,
                                       int smokeSustainedShots, float smokeRenderScale,
                                       int smokeMaxParticlesFirstPerson,
                                       float smokeDrag, float smokeBuoyancy,
                                       List<MuzzleFlashLayer> flameLayers,
                                       MuzzleFlashLight flameLight,
                                       MuzzleFlashLod flameLod) {
        private static final MuzzleVisualSettings DEFAULTS = new MuzzleVisualSettings(
                null, null, 4, 2, 8, 160.0F, 50, 1.0F, 1.0F,
                null, 4, 4, 16, 45.0F, 250,
                null, 8, 8, 64, 75.0F, 820,
                0.28F, 1.0F, 3, 3.5F, 24, 2.8F, 0.16F,
                List.of(), MuzzleFlashLight.defaults(), MuzzleFlashLod.defaults());

        public MuzzleVisualSettings(Identifier flameFrontTexture,
                                    Identifier flameSideTexture,
                                    int flameColumns, int flameRows, int flameFrames,
                                    float flameFps, int flameDurationMs,
                                    float flameFrontScale, float flameSideScale,
                                    Identifier smokePuffTexture,
                                    int smokePuffColumns, int smokePuffRows, int smokePuffFrames,
                                    float smokePuffFps, int smokePuffDurationMs,
                                    Identifier smokeSustainedTexture,
                                    int smokeSustainedColumns, int smokeSustainedRows,
                                    int smokeSustainedFrames,
                                    float smokeSustainedFps, int smokeSustainedDurationMs,
                                    float smokeDensityPerShot, float smokeMaxDensity,
                                    int smokeSustainedShots, float smokeRenderScale,
                                    int smokeMaxParticlesFirstPerson,
                                    float smokeDrag, float smokeBuoyancy) {
            this(flameFrontTexture, flameSideTexture, flameColumns, flameRows, flameFrames,
                    flameFps, flameDurationMs, flameFrontScale, flameSideScale,
                    smokePuffTexture, smokePuffColumns, smokePuffRows, smokePuffFrames,
                    smokePuffFps, smokePuffDurationMs, smokeSustainedTexture,
                    smokeSustainedColumns, smokeSustainedRows, smokeSustainedFrames,
                    smokeSustainedFps, smokeSustainedDurationMs, smokeDensityPerShot,
                    smokeMaxDensity, smokeSustainedShots, smokeRenderScale,
                    smokeMaxParticlesFirstPerson, smokeDrag, smokeBuoyancy,
                    List.of(), MuzzleFlashLight.defaults(), MuzzleFlashLod.defaults());
        }

        public MuzzleVisualSettings {
            flameLayers = flameLayers == null ? List.of() : List.copyOf(flameLayers);
            flameLight = flameLight == null ? MuzzleFlashLight.defaults() : flameLight;
            flameLod = flameLod == null ? MuzzleFlashLod.defaults() : flameLod;
        }

        public static MuzzleVisualSettings defaults() {
            return DEFAULTS;
        }

        public boolean hasSequencedFlame() {
            return !flameLayers.isEmpty() || flameFrontTexture != null || flameSideTexture != null;
        }

        public int maxFlameDurationMs() {
            int duration = flameDurationMs;
            for (MuzzleFlashLayer layer : flameLayers) {
                duration = Math.max(duration, layer.startMs() + layer.durationMs());
            }
            return duration;
        }

        public boolean hasStatefulSmoke() {
            return smokePuffTexture != null;
        }
    }
    public enum MuzzleFlashLayerType {
        ENERGY_PULSE,
        SPARKS,
        AXIAL_CORE,
        RADIAL_SIDE,
        FRONT;

        static MuzzleFlashLayerType parse(String configured) {
            String value = configured == null ? "" : configured.trim().toLowerCase(java.util.Locale.ROOT);
            return switch (value) {
                case "energy_pulse" -> ENERGY_PULSE;
                case "sparks" -> SPARKS;
                case "axial_core" -> AXIAL_CORE;
                case "radial_side" -> RADIAL_SIDE;
                case "front" -> FRONT;
                default -> throw new IllegalArgumentException("unknown muzzle flash layer type " + configured);
            };
        }
    }
    public record MuzzleFlashLayer(String name, MuzzleFlashLayerType type, Identifier texture,
                                   int columns, int rows, int frames, float fps,
                                   int startMs, int durationMs,
                                   float width, float length, float offset, int planes,
                                   boolean randomRoll, boolean frameBlend, boolean randomFrame,
                                   float chance,
                                   float alpha, int lodTier, int color) {
        public MuzzleFlashLayer(String name, MuzzleFlashLayerType type, Identifier texture,
                int columns, int rows, int frames, float fps, int startMs, int durationMs,
                float width, float length, float offset, int planes, boolean randomRoll,
                boolean frameBlend, boolean randomFrame, float chance, float alpha, int lodTier) {
            this(name,type,texture,columns,rows,frames,fps,startMs,durationMs,width,length,offset,
                    planes,randomRoll,frameBlend,randomFrame,chance,alpha,lodTier,0xFFFFFFFF);
        }
        public MuzzleFlashLayer {
            name = name == null ? "" : name;
            type = type == null ? MuzzleFlashLayerType.FRONT : type;
            planes = Math.clamp(planes, 1, 6);
            chance = Math.clamp(chance, 0.0F, 1.0F);
            lodTier = Math.clamp(lodTier, 0, 2);
        }
    }
    public record MuzzleFlashLight(float intensity, float radius, int durationMs) {
        private static final MuzzleFlashLight DEFAULTS = new MuzzleFlashLight(2.5F, 4.5F, 100);

        public static MuzzleFlashLight defaults() {
            return DEFAULTS;
        }
    }
    public record MuzzleFlashLod(float fullDistance, float mediumDistance, float maxDistance) {
        private static final MuzzleFlashLod DEFAULTS = new MuzzleFlashLod(12.0F, 32.0F, 64.0F);

        public static MuzzleFlashLod defaults() {
            return DEFAULTS;
        }
    }
    public record TracerEffectSettings(boolean enabled, float sizeMultiplier,
                                       float lengthMultiplier, Integer colorOverride) {}
    public record TransparentNodeSettings(float alpha, boolean depthWrite, boolean depthTest,
                                          boolean doubleSided, Identifier texture,
                                          Identifier emissive, float emissiveStrength,
                                         AnimatedSurfaceSettings animatedSurface, SurfacePbrSettings pbr) {
        public TransparentNodeSettings(float alpha, boolean depthWrite, boolean depthTest, boolean doubleSided,
                                       Identifier texture, Identifier emissive, float emissiveStrength,
                                       AnimatedSurfaceSettings animatedSurface) {
            this(alpha, depthWrite, depthTest, doubleSided, texture, emissive, emissiveStrength, animatedSurface, null);
        }
        public TransparentNodeSettings(float alpha, boolean depthWrite, boolean depthTest, boolean doubleSided,
                                       Identifier texture, Identifier emissive, float emissiveStrength) {
            this(alpha, depthWrite, depthTest, doubleSided, texture, emissive, emissiveStrength, null);
        }
        public TransparentNodeSettings(float alpha, boolean depthWrite, boolean depthTest, boolean doubleSided) {
            this(alpha, depthWrite, depthTest, doubleSided, null, null, 0F);
        }
    }
    /** Optional node-local maps for multi-material meshes; absent preserves legacy surface behavior. */
    public record SurfacePbrSettings(Identifier normal, Identifier specular,
                                     Identifier roughness, Identifier metallic,
                                     float specularStrength, float roughnessValue, float metallicValue) {
        public List<Identifier> textures() {
            return java.util.stream.Stream.of(normal, specular, roughness, metallic)
                    .filter(java.util.Objects::nonNull).toList();
        }
    }
    public record GunBoneVisibility(boolean enabled, Map<String, GunBoneSlotVisibility> slotRules) {}
    public record GunBoneSlotVisibility(List<String> emptyShow, List<String> emptyHide,
                                        List<String> occupiedShow, List<String> occupiedHide) {}
    public record ArmSettings(boolean enabled, Identifier model,
                              String leftHolderBone, String rightHolderBone,
                              Map<String, ArmPose> poses) {}
    public record ArmPose(String leftHolderBone, String rightHolderBone,
                          String leftActionFollowBone, String rightActionFollowBone,
                          float blendTicks) {}
    public record CameraSettings(boolean enabled, float modelFov, float aimFovMultiplier,
                                 float aimSensitivityMultiplier, float aimTransitionSpeed,
                                 float cameraPositionScale,
                                 float cameraPositionMax) {}
    public record WeaponSwaySettings(boolean enabled, WeaponSwayProfile hip,
                                     WeaponSwayProfile ads) {
        public WeaponSwayProfile profile(float aimingProgress) {
            float t = Math.clamp(aimingProgress, 0.0F, 1.0F);
            t = t * t * (3.0F - 2.0F * t);
            return WeaponSwayProfile.lerp(hip, ads, t);
        }
    }
    public record WeaponSwayProfile(float inputGain, float deadzoneDegrees,
                                    float maxAngleDegrees, float stiffness,
                                    float damping, float edgeDamping,
                                    float locationGain, float rollGain) {
        public static WeaponSwayProfile lerp(WeaponSwayProfile hip,
                                             WeaponSwayProfile ads, float amount) {
            float t = Math.clamp(amount, 0.0F, 1.0F);
            return new WeaponSwayProfile(
                    mix(hip.inputGain, ads.inputGain, t),
                    mix(hip.deadzoneDegrees, ads.deadzoneDegrees, t),
                    mix(hip.maxAngleDegrees, ads.maxAngleDegrees, t),
                    mix(hip.stiffness, ads.stiffness, t),
                    mix(hip.damping, ads.damping, t),
                    mix(hip.edgeDamping, ads.edgeDamping, t),
                    mix(hip.locationGain, ads.locationGain, t),
                    mix(hip.rollGain, ads.rollGain, t));
        }

        private static float mix(float from, float to, float amount) {
            return from + (to - from) * amount;
        }
    }
    public record RecoilSettings(boolean enabled, boolean autoRecovery, float blendStart, float blendEnd,
                                 String blendCurve, int recoveryDelayMs, int recoveryDurationMs,
                                 RecoilProfile hip, RecoilProfile ads) {
        public float blend(float aimingProgress) {
            float value = Math.clamp((aimingProgress - blendStart) / (blendEnd - blendStart), 0.0F, 1.0F);
            return "linear".equals(blendCurve) ? value : value * value * (3.0F - 2.0F * value);
        }

        public RecoilProfile profile(float aimingProgress) {
            float amount = blend(aimingProgress);
            if (amount <= 0.0F) return hip;
            if (amount >= 1.0F) return ads;
            return RecoilProfile.lerp(hip, ads, amount);
        }
    }

    public record RecoilProfile(float impulseZ, float leverArmY,
                                float randomPitch, float randomYaw, float randomStart,
                                float randomXChangeRate, float randomYChangeRate,
                                float modelBack, float modelRotate, float rootTranslationScale,
                                float springStiffness, float springDampingKick, float springDampingReturn,
                                float cameraImpactScale, float cameraDirectImpulseScale,
                                float cameraRandomScale, float cameraShakeRoll, float cameraShakeScale,
                                float cameraControlSpeed, float heatRecovery, float stableShots,
                                float defaultStable, float modelPitchDegrees, float sustainedVerticalFraction,
                                float modelShakeDegrees) {
        public static RecoilProfile lerp(RecoilProfile hip, RecoilProfile ads, float amount) {
            float t = Math.clamp(amount, 0.0F, 1.0F);
            return new RecoilProfile(
                    mix(hip.impulseZ, ads.impulseZ, t),
                    mix(hip.leverArmY, ads.leverArmY, t),
                    mix(hip.randomPitch, ads.randomPitch, t),
                    mix(hip.randomYaw, ads.randomYaw, t),
                    mix(hip.randomStart, ads.randomStart, t),
                    mix(hip.randomXChangeRate, ads.randomXChangeRate, t),
                    mix(hip.randomYChangeRate, ads.randomYChangeRate, t),
                    mix(hip.modelBack, ads.modelBack, t),
                    mix(hip.modelRotate, ads.modelRotate, t),
                    mix(hip.rootTranslationScale, ads.rootTranslationScale, t),
                    mix(hip.springStiffness, ads.springStiffness, t),
                    mix(hip.springDampingKick, ads.springDampingKick, t),
                    mix(hip.springDampingReturn, ads.springDampingReturn, t),
                    mix(hip.cameraImpactScale, ads.cameraImpactScale, t),
                    mix(hip.cameraDirectImpulseScale, ads.cameraDirectImpulseScale, t),
                    mix(hip.cameraRandomScale, ads.cameraRandomScale, t),
                    mix(hip.cameraShakeRoll, ads.cameraShakeRoll, t),
                    mix(hip.cameraShakeScale, ads.cameraShakeScale, t),
                    mix(hip.cameraControlSpeed, ads.cameraControlSpeed, t),
                    mix(hip.heatRecovery, ads.heatRecovery, t),
                    mix(hip.stableShots, ads.stableShots, t),
                    mix(hip.defaultStable, ads.defaultStable, t),
                    mix(hip.modelPitchDegrees, ads.modelPitchDegrees, t),
                    mix(hip.sustainedVerticalFraction, ads.sustainedVerticalFraction, t),
                    mix(hip.modelShakeDegrees, ads.modelShakeDegrees, t));
        }

        private static float mix(float from, float to, float amount) {
            return from + (to - from) * amount;
        }
    }
    public record InaccuracySettings(float stand, float move, float sneak, float lie, float aim) {}
    public record BallisticSettings(float muzzleVelocity, float gravity, float drag, float waterDrag,
                                    float lifeSeconds, float hitboxInflation,
                                    float headshotMultiplier, float headshotHeightFraction,
                                    BodyDamageSettings bodyDamage,
                                    List<DamageCurvePoint> damageCurve,
                                    EntityPenetrationSettings penetration) {
        public BallisticSettings {
            bodyDamage = bodyDamage == null
                    ? new BodyDamageSettings(1.0F, 0.9F, 0.75F, 0.7F) : bodyDamage;
            damageCurve = damageCurve == null || damageCurve.isEmpty()
                    ? List.of(new DamageCurvePoint(0.0F, 1.0F))
                    : List.copyOf(damageCurve);
        }
    }
    public record BodyDamageSettings(float chest, float abdomen, float arms, float legs) {}
    public record DamageCurvePoint(float distance, float multiplier, Map<String, Float> locationMultipliers) {
        public DamageCurvePoint(float distance, float multiplier) { this(distance, multiplier, Map.of()); }
        public DamageCurvePoint { locationMultipliers = Map.copyOf(locationMultipliers); }
    }
    public record EntityPenetrationSettings(int maxEntityHits, float speedRetention,
                                            float damageRetention) {}
    public enum WeaponType {
        FIREARM,
        MELEE;

        static WeaponType parse(String value) {
            return switch (value == null ? "" : value.trim().toLowerCase(java.util.Locale.ROOT)) {
                case "melee", "melee_weapon" -> MELEE;
                case "firearm", "gun", "" -> FIREARM;
                default -> throw new IllegalArgumentException("weapon_type must be firearm or melee");
            };
        }
    }

    public record MeleeSettings(boolean enabled, float damage, float range, float angle,
                                float knockback, float impactTime, float chainOpenTime,
                                float duration, Map<String, MeleeCombo> combos) {
        public MeleeSettings {
            combos = combos == null ? Map.of() : Map.copyOf(combos);
        }

        public MeleeSettings(boolean enabled, float damage, float range, float angle,
                             float knockback, float impactTime, float chainOpenTime,
                             float duration) {
            this(enabled, damage, range, angle, knockback, impactTime, chainOpenTime, duration, Map.of());
        }

        public MeleeCombo combo(String actionId) {
            return combos.get(actionId);
        }

        public MeleeAttack attack(String actionId, String animation) {
            MeleeCombo combo = combo(actionId);
            return combo == null ? null : combo.attack(animation);
        }
    }

    public record MeleeCombo(String mode, long resetMs, List<MeleeAttack> attacks, boolean resetOnFinish) {
        public MeleeCombo(String mode, long resetMs, List<MeleeAttack> attacks) {
            this(mode, resetMs, attacks, false);
        }
        public MeleeCombo {
            mode = mode == null ? "ordered" : mode;
            resetMs = Math.max(0L, resetMs);
            attacks = attacks == null ? List.of() : List.copyOf(attacks);
        }

        public MeleeAttack attack(String animation) {
            if (animation == null) return null;
            for (MeleeAttack attack : attacks) {
                MeleeAttack resolved = attack.variant(animation);
                if (resolved != null) return resolved;
            }
            return null;
        }
    }

    public record MeleeAttack(String animation, float duration, float impactTime, float chainOpenTime,
                              float damageMultiplier, float rangeMultiplier, float angleMultiplier,
                              float knockbackMultiplier, List<MeleeAttack> variants) {
        public MeleeAttack(String animation, float duration, float impactTime, float chainOpenTime,
                           float damageMultiplier, float rangeMultiplier, float angleMultiplier,
                           float knockbackMultiplier) {
            this(animation, duration, impactTime, chainOpenTime, damageMultiplier, rangeMultiplier,
                    angleMultiplier, knockbackMultiplier, List.of());
        }
        public MeleeAttack {
            variants = variants == null ? List.of() : List.copyOf(variants);
            if (variants.stream().anyMatch(value -> !value.variants().isEmpty()))
                throw new IllegalArgumentException("Melee attack variants cannot be nested");
        }
        /** A variant belongs to this combo step; selection cannot skip to another step. */
        public MeleeAttack variant(String state) {
            if (animation.equals(state)) return this;
            return variants.stream().filter(value -> value.animation().equals(state)).findFirst().orElse(null);
        }
    }

    public boolean isMeleeWeapon() {
        return weaponType == WeaponType.MELEE;
    }
    public record AnimationController(Map<String, AnimationChannel> channels) {
        public AnimationChannel channel(String stateName) {
            return channels.get(stateName);
        }
    }
    public record PoseGraphSettings(String baseClip, String defaultBlend,
                                    Map<String, PoseGraphLayer> layers,
                                    Map<String, AnimationLoopSettings> persistentLoops) {
        public PoseGraphSettings(String baseClip, String defaultBlend, Map<String, PoseGraphLayer> layers) {
            this(baseClip, defaultBlend, layers, Map.of());
        }
    }
    public record PoseGraphLayer(String channel, List<String> channels, String blend, int priority,
                                 boolean enabled, List<String> boneMask, List<String> excludeBoneMask,
                                 Map<String, String> conditions, int[] actionProgressWeight,
                                 String weightCurve) {
        public PoseGraphLayer(String channel, List<String> channels, String blend, int priority,
                              boolean enabled, List<String> boneMask, List<String> excludeBoneMask,
                              Map<String, String> conditions, int[] actionProgressWeight) {
            this(channel, channels, blend, priority, enabled, boneMask, excludeBoneMask, conditions,
                    actionProgressWeight, "smoothstep");
        }

        public boolean affects(String boneName) {
            if (boneName == null || boneName.isBlank()) return false;
            for (String mask : excludeBoneMask) {
                if (matchesMask(boneName, mask)) return false;
            }
            if (boneMask.isEmpty()) return true;
            for (String mask : boneMask) {
                if (matchesMask(boneName, mask)) return true;
            }
            return false;
        }

        private static boolean matchesMask(String boneName, String mask) {
            return mask != null && !mask.isBlank() && (boneName.equals(mask) || boneName.startsWith(mask));
        }

        public boolean matches(Map<String, String> states) {
            for (Map.Entry<String, String> condition : conditions.entrySet()) {
                if (!matchesCondition(states.get(condition.getKey()), condition.getValue())) {
                    return false;
                }
            }
            return true;
        }

        private static boolean matchesCondition(String actual, String expected) {
            if (expected == null) return actual == null;
            if ("*".equals(expected)) {
                return actual != null && !actual.isBlank();
            }
            if ("!".equals(expected)) {
                return actual == null || actual.isBlank();
            }
            if (expected.startsWith("!") && expected.length() > 1) {
                return actual != null && !actual.equals(expected.substring(1));
            }
            return expected.equals(actual);
        }

        public float actionProgressWeight(int progress) {
            if (actionProgressWeight == null || actionProgressWeight.length < 4) {
                return 1.0F;
            }
            int start = Math.clamp(actionProgressWeight[0], 0, 1000);
            int fullIn = Math.clamp(actionProgressWeight[1], start, 1000);
            int fullOut = Math.clamp(actionProgressWeight[2], fullIn, 1000);
            int end = Math.clamp(actionProgressWeight[3], fullOut, 1000);
            int value = Math.clamp(progress, 0, 1000);
            if (value < start || value > end) return 0.0F;
            if (value >= fullIn && value <= fullOut) return 1.0F;
            if (value < fullIn) {
                float raw = fullIn == start ? 1.0F : (value - start) / (float) (fullIn - start);
                return PoseWeightCurve.require(weightCurve, "pose_graph layer " + channel).apply(raw);
            }
            float raw = end == fullOut ? 1.0F : (end - value) / (float) (end - fullOut);
            return PoseWeightCurve.require(weightCurve, "pose_graph layer " + channel).apply(raw);
        }
    }
    public record AnimationChannel(String clip, String layer, float fadeIn, float fadeOut, boolean loop,
                                    List<String> boneMask, boolean lockFire,
                                    float duration, float speed, boolean keepLastFrame,
                                    float sampleTime,
                                    Map<String, String> stateConditions,
                                    boolean suppressAimAdditive,
                                    boolean suppressEmptyAdditive,
                                     float clipStartTime,
                                     float clipEndTime,
                                     String nextState,
                                     String blend,
                                     String followSourceBone,
                                     List<String> followTargetBones,
                                     boolean preserveAmmoPose, String recoilArmMode) {
        public AnimationChannel {
            recoilArmMode = recoilArmMode == null ? "auto" : recoilArmMode;
            if (!List.of("auto", "follow", "authored").contains(recoilArmMode))
                throw new IllegalArgumentException("recoil_arm_mode must be auto, follow, or authored");
        }
        public AnimationChannel(String clip, String layer, float fadeIn, float fadeOut, boolean loop,
                                List<String> boneMask, boolean lockFire, float duration, float speed,
                                boolean keepLastFrame, float sampleTime, Map<String, String> stateConditions,
                                boolean suppressAimAdditive, boolean suppressEmptyAdditive,
                                float clipStartTime, float clipEndTime, String nextState, String blend,
                                String followSourceBone, List<String> followTargetBones, boolean preserveAmmoPose) {
            this(clip, layer, fadeIn, fadeOut, loop, boneMask, lockFire, duration, speed, keepLastFrame,
                    sampleTime, stateConditions, suppressAimAdditive, suppressEmptyAdditive,
                    clipStartTime, clipEndTime, nextState, blend, followSourceBone, followTargetBones,
                    preserveAmmoPose, "auto");
        }
        public AnimationChannel(String clip, String layer, float fadeIn, float fadeOut, boolean loop,
                                List<String> boneMask, boolean lockFire, float duration, float speed,
                                boolean keepLastFrame, float sampleTime, Map<String, String> stateConditions,
                                boolean suppressAimAdditive, boolean suppressEmptyAdditive,
                                float clipStartTime, float clipEndTime, String nextState, String blend,
                                String followSourceBone, List<String> followTargetBones) {
            this(clip, layer, fadeIn, fadeOut, loop, boneMask, lockFire, duration, speed, keepLastFrame,
                    sampleTime, stateConditions, suppressAimAdditive, suppressEmptyAdditive,
                    clipStartTime, clipEndTime, nextState, blend, followSourceBone, followTargetBones, false);
        }
        public AnimationChannel(String clip, String layer, float fadeIn, float fadeOut, boolean loop,
                                List<String> boneMask, boolean lockFire,
                                float duration, float speed, boolean keepLastFrame,
                                float sampleTime,
                                Map<String, String> stateConditions,
                                boolean suppressAimAdditive, boolean suppressEmptyAdditive) {
            this(clip, layer, fadeIn, fadeOut, loop, boneMask, lockFire, duration, speed, keepLastFrame,
                    sampleTime, stateConditions,
                    suppressAimAdditive, suppressEmptyAdditive, 0.0F, -1.0F, "", "", "", List.of());
        }

        public AnimationChannel(String clip, String layer, float fadeIn, float fadeOut, boolean loop,
                                List<String> boneMask, boolean lockFire,
                                float duration, float speed, boolean keepLastFrame,
                                float sampleTime,
                                Map<String, String> stateConditions,
                                boolean suppressAimAdditive, boolean suppressEmptyAdditive,
                                float clipStartTime, float clipEndTime, String nextState, String blend) {
            this(clip, layer, fadeIn, fadeOut, loop, boneMask, lockFire, duration, speed, keepLastFrame,
                    sampleTime, stateConditions,
                    suppressAimAdditive, suppressEmptyAdditive, clipStartTime, clipEndTime, nextState, blend,
                    "", List.of());
        }

        public boolean affects(String boneName) {
            if (boneMask.isEmpty()) return true;
            for (String mask : boneMask) {
                if (boneName.equals(mask) || boneName.startsWith(mask)) return true;
            }
            return false;
        }

        public boolean matches(Map<String, String> states) {
            for (Map.Entry<String, String> condition : stateConditions.entrySet()) {
                if (!condition.getValue().equals(states.get(condition.getKey()))) {
                    return false;
                }
            }
            return true;
        }
    }
    public record AnimationCommand(float time, String type, List<String> args, String bone, Identifier sound,
                                   String leftHolderBone, String rightHolderBone, float blendTicks,
                                   float duration, String raw) {}
    public record ReloadBones(String magazineInGun, String magazineHandOld, String magazineHandNew) {}
    public record ReloadPhase(String name, float time) {}
    public record PerRoundReloadSettings(boolean enabled, int tubeCapacity, int chamberCapacity,
                                         Map<String, String> clips, Map<String, Integer> frameLengths,
                                         float animationFps, int rechamberDelayMs,
                                         int insertSoundFrame, int insertCommitFrame,
                                         int startCommitFrame, int emptyChamberStartCommitFrame,
                                         int emptyStartCommitFrame,
                                         int rechamberEjectFrame, int rechamberCommitFrame,
                                         int insertCommitMs, int startCommitMs,
                                         int emptyChamberStartCommitMs, int emptyStartCommitMs,
                                         int rechamberEjectMs, int rechamberCommitMs,
                                         String shellPoseClip) {
        public static final List<String> REQUIRED_CLIPS = List.of(
                "start", "insert", "end", "end_rechamber", "empty_chamber_start",
                "empty_start", "empty_chamber_end", "rechamber");

        public PerRoundReloadSettings {
            clips = clips == null ? Map.of() : Map.copyOf(clips);
            frameLengths = frameLengths == null ? Map.of() : Map.copyOf(frameLengths);
            animationFps = Math.max(1.0F, animationFps);
            shellPoseClip = shellPoseClip == null ? "" : shellPoseClip;
        }

        public static PerRoundReloadSettings disabled() {
            return new PerRoundReloadSettings(false, 0, 0, Map.of(), Map.of(), 30.0F,
                    0, 0, 0, 0, 0, 0, 0, 0,
                    0, 0, 0, 0, 0, 0, "");
        }

        public int commitFrame(String phase) {
            return switch (phase == null ? "" : phase) {
                case "start" -> startCommitFrame;
                case "insert" -> insertCommitFrame;
                case "empty_chamber_start" -> emptyChamberStartCommitFrame;
                case "empty_start" -> emptyStartCommitFrame;
                default -> -1;
            };
        }

        public long commitDelayMs(String phase) {
            return switch (phase == null ? "" : phase) {
                case "start" -> startCommitMs;
                case "insert" -> insertCommitMs;
                case "empty_chamber_start" -> emptyChamberStartCommitMs;
                case "empty_start" -> emptyStartCommitMs;
                default -> -1L;
            };
        }

        public String clip(String phase) {
            return clips.getOrDefault(phase, phase == null ? "" : phase);
        }

        public int frameLength(String phase) {
            return Math.max(1, frameLengths.getOrDefault(phase, 1));
        }

        public long fallbackDurationMs(String phase) {
            return Math.max(1L, Math.round(frameLength(phase) * 1000.0F / animationFps));
        }

        public long frameTimeMs(int frame) {
            return Math.max(0L, Math.round(Math.max(0, frame) * 1000.0F / animationFps));
        }
    }
    public record AnimationStateRule(String state, int priority, Map<String, String> conditions,
                                     float transition) {
        public AnimationStateRule {
            state = state == null ? "" : state;
            conditions = conditions == null ? Map.of() : Map.copyOf(conditions);
            transition = Math.clamp(transition, 0.0F, 1.0F);
        }
    }
    public record AnimationMachine(int version, Map<String, AnimationMachineAction> actions,
                                   List<AnimationInterruptRule> interrupts,
                                   com.sgr792.gwo.animation.lua.LuaAnimationProgram script,
                                   Map<String, OperationReadiness.Window> operationReady) {
        public AnimationMachine(int version, Map<String, AnimationMachineAction> actions,
                                List<AnimationInterruptRule> interrupts,
                                com.sgr792.gwo.animation.lua.LuaAnimationProgram script) {
            this(version, actions, interrupts, script, Map.of());
        }
        public AnimationMachine(int version, Map<String, AnimationMachineAction> actions,
                                List<AnimationInterruptRule> interrupts) {
            this(version, actions, interrupts, null);
        }
        public AnimationMachine {
            operationReady = operationReady == null ? Map.of() : Map.copyOf(operationReady);
            if (version != 2) throw new IllegalArgumentException("Unsupported animation_machine version: " + version
                    + "; migrate the content pack to version 2");
            actions = actions == null ? Map.of() : Map.copyOf(actions);
            interrupts = interrupts == null ? List.of() : List.copyOf(interrupts);
        }

        public static AnimationMachine empty() {
            return new AnimationMachine(2, Map.of(), List.of());
        }

        public AnimationMachineAction action(String actionId) {
            return actionId == null ? null : actions.get(actionId);
        }

        public List<AnimationStateRule> variants(String actionId) {
            AnimationMachineAction action = action(actionId);
            return action == null ? List.of() : action.variants();
        }

        public String phaseState(String actionId, String phase, String fallback) {
            if (script != null) return script.call("phase", org.luaj.vm2.LuaValue.valueOf(actionId),
                    org.luaj.vm2.LuaValue.valueOf(phase), org.luaj.vm2.LuaValue.valueOf(fallback == null ? "" : fallback)).checkjstring();
            AnimationMachineAction action = action(actionId);
            if (action == null) return fallback == null ? "" : fallback;
            String state = action.phaseStates().get(phase);
            if (state == null || state.isBlank()) state = action.defaultState();
            return state == null || state.isBlank() ? (fallback == null ? "" : fallback) : state;
        }
    }
    public record AnimationMachineAction(String type, boolean visual, String defaultState,
                                         Map<String, String> phaseStates,
                                         Map<String, String> statePhases,
                                         List<AnimationStateRule> variants,
                                         List<AnimationMachineSequence> sequences,
                                         List<AnimationMachineEvent> events, String preFireMode,
                                         int firstShotDelayMs) {
        public AnimationMachineAction {
            if (firstShotDelayMs < -1 || firstShotDelayMs > 60000) {
                throw new IllegalArgumentException("first_shot_delay_ms must be -1..60000");
            }
            preFireMode = preFireMode == null ? "presentation" : preFireMode;
            if (!List.of("presentation", "per_trigger", "per_shot").contains(preFireMode)) {
                throw new IllegalArgumentException("Unsupported pre_fire_mode: " + preFireMode);
            }
            type = type == null || type.isBlank() ? "finite" : type;
            defaultState = defaultState == null ? "" : defaultState;
            phaseStates = phaseStates == null ? Map.of() : Map.copyOf(phaseStates);
            statePhases = statePhases == null ? Map.of() : Map.copyOf(statePhases);
            variants = variants == null ? List.of() : List.copyOf(variants);
            sequences = sequences == null ? List.of() : List.copyOf(sequences);
            events = events == null ? List.of() : List.copyOf(events);
            if (!"presentation".equals(preFireMode) && (sequences.isEmpty()
                    || sequences.stream().anyMatch(sequence -> sequence.steps().size() < 2
                    || !"fire_pre".equals(sequence.steps().getFirst().state())
                    || !"shot".equals(sequence.steps().get(1).marker())))) {
                throw new IllegalArgumentException("Gated fire needs fire_pre followed by a shot-marked step");
            }
        }
    }
    public record AnimationMachineSequence(int priority, Map<String, String> conditions,
                                           List<AnimationMachineStep> steps) {
        public AnimationMachineSequence {
            conditions = conditions == null ? Map.of() : Map.copyOf(conditions);
            steps = steps == null ? List.of() : List.copyOf(steps);
        }
    }
    public record AnimationMachineStep(String state, String marker, String phase) {
        public AnimationMachineStep(String state, String marker) {
            this(state, marker, "action");
        }

        public AnimationMachineStep {
            state = state == null ? "" : state;
            marker = marker == null || marker.isBlank() ? state : marker;
            phase = phase == null || phase.isBlank() ? "action" : phase;
        }
    }
    public record AnimationMachineEvent(String type, String marker, int offsetMs,
                                        Map<String, String> conditions) {
        public AnimationMachineEvent {
            type = type == null ? "" : type;
            marker = marker == null || marker.isBlank() ? "action" : marker;
            offsetMs = Math.max(0, offsetMs);
            conditions = conditions == null ? Map.of() : Map.copyOf(conditions);
        }
    }
    public record AnimationInterruptRule(String active, String incoming, String decision,
                                         float minProgress, float maxProgress, List<String> phases,
                                         int priority, float transition, String reason) {
        public AnimationInterruptRule {
            active = active == null || active.isBlank() ? "*" : active;
            incoming = incoming == null || incoming.isBlank() ? "*" : incoming;
            decision = decision == null || decision.isBlank() ? "default" : decision;
            minProgress = Math.clamp(minProgress, 0.0F, 1.0F);
            maxProgress = Math.clamp(maxProgress, minProgress, 1.0F);
            phases = phases == null ? List.of() : List.copyOf(phases);
            transition = Math.clamp(transition, 0.0F, 1.0F);
            reason = reason == null ? "" : reason.trim();
        }
    }
    public record FireAnimationSettings(String mode, String clip, float fps,
                                        int preStartFrame, int preEndFrame,
                                        int fireStartFrame, int fireEndFrame,
                                        int postStartFrame, int postEndFrame,
                                        int fireFrame,
                                        float preEnd, float fireTime, float postStart) {
        public boolean stagedClips() {
            return "staged_clips".equalsIgnoreCase(mode) || "three_clip".equalsIgnoreCase(mode);
        }
    }
    public record ModuleTree(Map<String, ModuleDefinition> modules) {
        public boolean enabled() {
            return !modules.isEmpty();
        }
    }
    public record AmmoSettings(Identifier defaultAmmo,
                               List<Identifier> accepted,
                               List<Identifier> acceptedFamilies) {
        public AmmoSettings {
            accepted = accepted == null ? List.of() : List.copyOf(accepted);
            acceptedFamilies = acceptedFamilies == null ? List.of() : List.copyOf(acceptedFamilies);
        }

        public boolean configured() {
            return defaultAmmo != null || !accepted.isEmpty() || !acceptedFamilies.isEmpty();
        }
    }
    public record ModuleDefinition(String id, String type, String slot, boolean defaultInstalled, boolean embedded,
                                   String displayName, String displayNameEn,
                                   Identifier model, Identifier texture,
                                   Identifier normal, Identifier specular,
                                   Identifier emissive, float emissiveStrength,
                                   Identifier iconTexture,
                                   Identifier reticleTexture,
                                   Map<String, TransparentNodeSettings> transparentNodes,
                                   String anchorNode, List<String> dependsOn, List<String> conflictsWith,
                                   List<String> parentSlots, List<String> parentTypes, boolean exclusiveSlot,
                                   Map<String, String> states,
                                   ModuleTransform transform,
                                   ModulePropertyModifiers properties,
                                   Map<String, List<AnimationCommand>> eventActions,
                                   String creativeId,
                                   int creativeSort,
                                    boolean creativeHidden,
                                    OpticModes opticModes) {
        public ModuleDefinition(String id, String type, String slot, boolean defaultInstalled, boolean embedded,
                                String displayName, String displayNameEn,
                                Identifier model, Identifier texture,
                                Identifier normal, Identifier specular,
                                Identifier iconTexture,
                                Identifier reticleTexture,
                                Map<String, TransparentNodeSettings> transparentNodes,
                                String anchorNode, List<String> dependsOn, List<String> conflictsWith,
                                List<String> parentSlots, List<String> parentTypes, boolean exclusiveSlot,
                                Map<String, String> states,
                                ModuleTransform transform,
                                ModulePropertyModifiers properties,
                                Map<String, List<AnimationCommand>> eventActions) {
            this(id, type, slot, defaultInstalled, embedded, displayName, displayNameEn,
                    model, texture, normal, specular, null, 0.0F, iconTexture, reticleTexture, transparentNodes,
                    anchorNode, dependsOn, conflictsWith, parentSlots, parentTypes, exclusiveSlot,
                    states, transform, properties, eventActions, id, 0, false, null);
        }

        public ModuleDefinition(String id, String type, String slot, boolean defaultInstalled, boolean embedded,
                                String displayName, String displayNameEn,
                                Identifier model, Identifier texture,
                                Identifier normal, Identifier specular,
                                Identifier iconTexture,
                                Identifier reticleTexture,
                                Map<String, TransparentNodeSettings> transparentNodes,
                                String anchorNode, List<String> dependsOn, List<String> conflictsWith,
                                List<String> parentSlots, List<String> parentTypes, boolean exclusiveSlot,
                                Map<String, String> states,
                                ModuleTransform transform,
                                ModulePropertyModifiers properties,
                                Map<String, List<AnimationCommand>> eventActions,
                                OpticModes opticModes) {
            this(id, type, slot, defaultInstalled, embedded, displayName, displayNameEn,
                    model, texture, normal, specular, null, 0.0F, iconTexture, reticleTexture, transparentNodes,
                    anchorNode, dependsOn, conflictsWith, parentSlots, parentTypes, exclusiveSlot,
                    states, transform, properties, eventActions, id, 0, false, opticModes);
        }

        public ModuleDefinition(String id, String type, String slot, boolean defaultInstalled, boolean embedded,
                                String displayName, String displayNameEn,
                                Identifier model, Identifier texture,
                                Identifier normal, Identifier specular,
                                Identifier iconTexture,
                                Identifier reticleTexture,
                                Map<String, TransparentNodeSettings> transparentNodes,
                                String anchorNode, List<String> dependsOn, List<String> conflictsWith,
                                List<String> parentSlots, List<String> parentTypes, boolean exclusiveSlot,
                                Map<String, String> states,
                                ModuleTransform transform,
                                ModulePropertyModifiers properties,
                                Map<String, List<AnimationCommand>> eventActions,
                                String creativeId,
                                int creativeSort,
                                boolean creativeHidden) {
            this(id, type, slot, defaultInstalled, embedded, displayName, displayNameEn,
                    model, texture, normal, specular, null, 0.0F, iconTexture, reticleTexture, transparentNodes,
                    anchorNode, dependsOn, conflictsWith, parentSlots, parentTypes, exclusiveSlot,
                    states, transform, properties, eventActions, creativeId, creativeSort, creativeHidden, null);
        }
    }
    public enum OpticModeType {
        REFLEX,
        MAGNIFIED;

        static OpticModeType parse(String value, String path) {
            if (value != null) {
                for (OpticModeType type : values()) {
                    if (type.name().equalsIgnoreCase(value.trim())) return type;
                }
            }
            throw new IllegalArgumentException(path + " must be reflex or magnified");
        }
    }
    public enum OpticLayout {
        FLIP,
        STACKED,
        ELECTRONIC;

        static OpticLayout parse(String value, String path) {
            if (value != null) {
                for (OpticLayout layout : values()) {
                    if (layout.name().equalsIgnoreCase(value.trim())) return layout;
                }
            }
            throw new IllegalArgumentException(path + " must be flip, stacked or electronic");
        }
    }
    public record OpticModeDefinition(String id, OpticModeType type, float zoom,
                                      Map<String, String> states) {
        public OpticModeDefinition {
            id = id == null ? "" : id;
            type = type == null ? OpticModeType.REFLEX : type;
            zoom = Math.clamp(zoom, 1.0F, 64.0F);
            states = states == null ? Map.of() : Map.copyOf(states);
        }

        public String state(String key, String fallback) {
            String value = states.get(key);
            return value == null || value.isBlank() ? fallback : value;
        }
    }
    public record OpticSwitchDefinition(OpticLayout layout, String flipBone, String flipAxis,
                                        float flipDegrees, float transitionSeconds,
                                        float fovTransitionSeconds, float viewTransitionSeconds,
                                        float opticalCommitWeight, String curve) {
        public OpticSwitchDefinition {
            layout = layout == null ? OpticLayout.FLIP : layout;
            flipBone = flipBone == null ? "" : flipBone;
            flipAxis = flipAxis == null || flipAxis.isBlank() ? "+x" : flipAxis;
            flipDegrees = Math.clamp(flipDegrees, -360.0F, 360.0F);
            transitionSeconds = Math.clamp(transitionSeconds, 0.01F, 2.0F);
            fovTransitionSeconds = Math.clamp(fovTransitionSeconds, 0.01F, 2.0F);
            viewTransitionSeconds = Math.clamp(viewTransitionSeconds, 0.01F, 2.0F);
            opticalCommitWeight = Math.clamp(opticalCommitWeight, 0.5F, 1.0F);
            curve = curve == null || curve.isBlank() ? "ease_out_cubic" : curve;
        }
    }
    public record OpticModes(String defaultMode, OpticModeDefinition holo,
                             OpticModeDefinition scope, OpticSwitchDefinition switching) {
        public OpticModes {
            defaultMode = "scope".equalsIgnoreCase(defaultMode) ? "scope" : "holo";
            if (holo == null || scope == null || switching == null) {
                throw new IllegalArgumentException("optic modes require holo, scope and switch definitions");
            }
        }

        public OpticModeDefinition mode(String id) {
            return "scope".equalsIgnoreCase(id) ? scope : holo;
        }
    }
    public record ModuleTransform(float[] translation, float[] rotation, float scale) {}
    public record ModulePropertyModifiers(Map<String, Float> set, Map<String, Float> add,
                                          Map<String, Float> multiply) {
        public boolean empty() {
            return set.isEmpty() && add.isEmpty() && multiply.isEmpty();
        }
    }
    public record AnimationVisibility(boolean enabled, List<String> hideBonePrefixes, List<String> hideBones,
                                      List<String> firstPersonOnlyBones,
                                      float hideBoneMoveDistance, float hidePositionDistance,
                                      float maxTriangleEdge, float maxEdgeStretch,
                                      String ammoBonePrefix, int ammoBoneStartIndex,
                                      boolean rigidBoneRendering, boolean skipMixedBoneTriangles,
                                      boolean scaleHiddenBonesToZero) {
        public boolean matchesBone(String boneName) {
            if (boneName == null || boneName.isBlank()) return false;
            if (hideBones.contains(boneName)) return true;
            for (String prefix : hideBonePrefixes) {
                if (boneName.startsWith(prefix)) return true;
            }
            return false;
        }
    }
}
