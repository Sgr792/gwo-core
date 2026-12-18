package com.sgr792.gwo.client.render.fx.muzzleFlash;

import com.mojang.blaze3d.vertex.PoseStack;
import com.sgr792.gwo.client.jme.JmeBonePoseSampler;
import com.sgr792.gwo.client.render.context.FirstPersonGunRenderContext;
import com.sgr792.gwo.client.render.context.RenderGraphMarkerResolver;
import com.sgr792.gwo.client.runtime.ClientModuleTreeCache;
import com.sgr792.gwo.content.GunDefinition;
import java.util.Map;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

public final class MuzzleEffectResolver {

    private MuzzleEffectResolver() {
    }

    public static MuzzleEffect resolve(ItemStack stack, GunDefinition definition,
                                       JmeBonePoseSampler sampler, PoseStack poseStack) {
        Matrix4f gunPose = poseStack == null ? null : poseStack.last().pose();
        return resolve(stack, definition, sampler, gunPose);
    }

    public static MuzzleEffect resolve(ItemStack stack, GunDefinition definition,
                                       JmeBonePoseSampler sampler, Matrix4f gunPose) {
        return resolve(stack, definition, sampler, null, gunPose);
    }

    public static MuzzleEffect resolve(ItemStack stack, GunDefinition definition,
                                       JmeBonePoseSampler sampler, FirstPersonGunRenderContext graphContext,
                                       Matrix4f gunPose) {
        GunDefinition.MuzzleEffectSettings settings = effectiveSettings(stack, definition);
        Matrix4f rawPose = currentMuzzlePose(definition, sampler, graphContext, gunPose);
        return fromSnapshot(rawPose, settings);
    }

    public static MuzzleEffect resolve(ItemStack stack, GunDefinition definition,
                                       JmeBonePoseSampler sampler, FirstPersonGunRenderContext graphContext,
                                       Matrix4f gunPose, GunDefinition.MuzzleEffectSettings capturedSettings) {
        Matrix4f rawPose = currentMuzzlePose(definition, sampler, graphContext, gunPose);
        return fromSnapshot(rawPose, capturedSettings);
    }

    public static MuzzleEffect fromSnapshot(Matrix4f rawPose,
                                            GunDefinition.MuzzleEffectSettings settings) {
        if (rawPose == null) {
            return MuzzleEffect.hidden(settings, null);
        }
        if (settings != null && !settings.enabled()) {
            return MuzzleEffect.hidden(settings, rawPose);
        }
        return new MuzzleEffect(settings, currentEffectPose(rawPose), rawPose, true);
    }

    public static GunDefinition.MuzzleEffectSettings effectiveSettings(ItemStack stack, GunDefinition definition) {
        GunDefinition.MuzzleEffectSettings base = definition == null ? null : definition.muzzleEffect();
        if (stack == null || stack.isEmpty() || definition == null || !definition.moduleTree().enabled()) {
            return base;
        }
        ClientModuleTreeCache.Snapshot snapshot = ClientModuleTreeCache.get(stack);
        for (var unit : snapshot.units()) {
            if (!"muzzle".equalsIgnoreCase(unit.slotName()) && !"muzzle".equalsIgnoreCase(unit.type())) {
                continue;
            }
            GunDefinition.ModuleDefinition module = definition.moduleTree().modules().get(unit.moduleId());
            if (module == null) continue;
            Map<String, String> states = module.states();
            boolean flashOverride = booleanState(states, "muzzle_flash_override", false);
            boolean smokeOverride = booleanState(states, "muzzle_smoke_override", false);
            if (!flashOverride && !smokeOverride) continue;
            boolean flameEnabled = flashOverride
                    ? booleanState(states, "muzzle_flash_enabled", base == null || base.flameEnabled())
                    : base == null || base.flameEnabled();
            boolean smokeEnabled = smokeOverride
                    ? booleanState(states, "muzzle_smoke_enabled", base == null || base.smokeEnabled())
                    : base == null || base.smokeEnabled();
            GunDefinition.MuzzleVisualSettings visual = resolveVisualSettings(states,
                    base == null ? GunDefinition.MuzzleVisualSettings.defaults() : base.visual(),
                    flashOverride, smokeOverride);
            return new GunDefinition.MuzzleEffectSettings(
                    flameEnabled || smokeEnabled,
                    flameEnabled,
                    smokeEnabled,
                    flashOverride
                            ? intState(states, "muzzle_flash_flame_particles", base == null ? 4 : base.flameParticles())
                            : base == null ? 4 : base.flameParticles(),
                    smokeOverride
                            ? intState(states, "muzzle_smoke_particles", base == null ? 3 : base.smokeParticles())
                            : base == null ? 3 : base.smokeParticles(),
                    flashOverride
                            ? floatState(states, "muzzle_flash_flame_speed", base == null ? 0.075F : base.flameSpeed())
                            : base == null ? 0.075F : base.flameSpeed(),
                    smokeOverride
                            ? floatState(states, "muzzle_smoke_speed", base == null ? 0.028F : base.smokeSpeed())
                            : base == null ? 0.028F : base.smokeSpeed(),
                    smokeOverride
                            ? floatState(states, "muzzle_smoke_spread", base == null ? 0.018F : base.spread())
                            : base == null ? 0.018F : base.spread(),
                    flashOverride
                            ? floatState(states, "muzzle_flash_scale", base == null ? 2.0F : base.scale())
                            : base == null ? 2.0F : base.scale(),
                    flashOverride
                            ? floatState(states, "muzzle_flash_flame_scale", base == null ? 2.0F : base.flameScale())
                            : base == null ? 2.0F : base.flameScale(),
                    smokeOverride
                            ? floatState(states, "muzzle_smoke_scale", base == null ? 1.0F : base.smokeScale())
                            : base == null ? 1.0F : base.smokeScale(),
                    flashOverride
                            ? floatState(states, "muzzle_flash_flame_alpha", base == null ? 0.9F : base.flameAlpha())
                            : base == null ? 0.9F : base.flameAlpha(),
                    smokeOverride
                            ? floatState(states, "muzzle_smoke_alpha", base == null ? 1.0F : base.smokeAlpha())
                            : base == null ? 1.0F : base.smokeAlpha(),
                    visual);
        }
        return base;
    }

    public static MuzzleEmission emission(GunDefinition.MuzzleEffectSettings settings) {
        boolean flame = settings == null || settings.hasVisibleFlame();
        boolean smoke = settings == null || settings.enabled() && settings.smokeEnabled()
                && settings.smokeParticles() > 0 && settings.smokeAlpha() > 0.0F;
        return new MuzzleEmission(flame, smoke, flame,
                flame ? settings == null ? 0.9F : settings.flameAlpha() : 0.0F,
                smoke ? settings == null ? 1.0F : settings.smokeAlpha() : 0.0F);
    }

    public static Vector3f muzzleLightPosition(Matrix4f rawMuzzlePose) {
        if (rawMuzzlePose == null) return null;
        Matrix4f lightPose = new Matrix4f(rawMuzzlePose);
        lightPose.translate(0.0F, 0.0625F, -0.0625F);
        Vector3f position = lightPose.getTranslation(new Vector3f());
        position.x = 0.0F;
        return position;
    }

    private static Matrix4f muzzlePose(GunDefinition definition, JmeBonePoseSampler sampler,
                                       FirstPersonGunRenderContext graphContext) {
        String configured = definition == null ? null : definition.skeleton().muzzleBone();
        RenderGraphMarkerResolver.ResolvedMarker graphResolved =
                RenderGraphMarkerResolver.resolveIndexedModuleFirst(graphContext, sampler, configured,
                        preferredMuzzleNode(graphContext, configured), false);
        if (graphResolved != null) {
            Matrix4f matrix = new Matrix4f(graphResolved.modelMatrix());

            return matrix;
        }

        return null;
    }

    private static String preferredMuzzleNode(FirstPersonGunRenderContext graphContext, String boneName) {
        if (graphContext == null || graphContext.moduleRenderPlan() == null || boneName == null || boneName.isBlank()) {
            return null;
        }
        return graphContext.moduleRenderPlan().preferredMarkerNode(boneName, "muzzle", "barrel");
    }

    private static Matrix4f currentMuzzlePose(GunDefinition definition,
                                              JmeBonePoseSampler sampler,
                                              FirstPersonGunRenderContext graphContext,
                                              Matrix4f gunPose) {
        Matrix4f muzzlePose = muzzlePose(definition, sampler, graphContext);
        if (muzzlePose == null) return null;
        Matrix4f result = gunPose == null
                ? new Matrix4f(muzzlePose)
                : new Matrix4f(gunPose).mul(muzzlePose);

        return result;
    }

    private static Matrix4f currentEffectPose(Matrix4f rawMuzzlePose) {
        Matrix4f initialPose = new Matrix4f(rawMuzzlePose);
        normalizeEffectScale(initialPose, 1.0F);
        alignGcrMuzzleEffectToPositiveX(initialPose);
        return initialPose;
    }

    private static void normalizeEffectScale(Matrix4f pose, float scale) {
        Vector3f translation = pose.getTranslation(new Vector3f());
        Quaternionf rotation = pose.getUnnormalizedRotation(new Quaternionf()).normalize();
        pose.identity()
                .translationRotateScale(translation, rotation, Math.max(0.001F, scale));
    }

    private static void alignGcrMuzzleEffectToPositiveX(Matrix4f pose) {
        pose.rotate(new Quaternionf().rotationY((float) Math.toRadians(-90.0F)));
    }

    private static boolean booleanState(Map<String, String> states, String key, boolean fallback) {
        String value = states.get(key);
        return value == null || value.isBlank() ? fallback : Boolean.parseBoolean(value);
    }

    private static int intState(Map<String, String> states, String key, int fallback) {
        String value = states.get(key);
        if (value == null || value.isBlank()) return fallback;
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private static float floatState(Map<String, String> states, String key, float fallback) {
        String value = states.get(key);
        if (value == null || value.isBlank()) return fallback;
        try {
            return Float.parseFloat(value);
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private static GunDefinition.MuzzleVisualSettings resolveVisualSettings(
            Map<String, String> states, GunDefinition.MuzzleVisualSettings base,
            boolean flashOverride, boolean smokeOverride) {
        return new GunDefinition.MuzzleVisualSettings(
                flashOverride
                        ? resourceState(states, "muzzle_flash_flame_front_texture", base.flameFrontTexture())
                        : base.flameFrontTexture(),
                flashOverride
                        ? resourceState(states, "muzzle_flash_flame_side_texture", base.flameSideTexture())
                        : base.flameSideTexture(),
                flashOverride ? intState(states, "muzzle_flash_flame_columns", base.flameColumns())
                        : base.flameColumns(),
                flashOverride ? intState(states, "muzzle_flash_flame_rows", base.flameRows())
                        : base.flameRows(),
                flashOverride ? intState(states, "muzzle_flash_flame_frames", base.flameFrames())
                        : base.flameFrames(),
                flashOverride ? floatState(states, "muzzle_flash_flame_fps", base.flameFps())
                        : base.flameFps(),
                flashOverride ? intState(states, "muzzle_flash_flame_duration_ms", base.flameDurationMs())
                        : base.flameDurationMs(),
                flashOverride ? floatState(states, "muzzle_flash_flame_front_scale", base.flameFrontScale())
                        : base.flameFrontScale(),
                flashOverride ? floatState(states, "muzzle_flash_flame_side_scale", base.flameSideScale())
                        : base.flameSideScale(),
                smokeOverride ? resourceState(states, "muzzle_smoke_puff_texture", base.smokePuffTexture())
                        : base.smokePuffTexture(),
                smokeOverride ? intState(states, "muzzle_smoke_puff_columns", base.smokePuffColumns())
                        : base.smokePuffColumns(),
                smokeOverride ? intState(states, "muzzle_smoke_puff_rows", base.smokePuffRows())
                        : base.smokePuffRows(),
                smokeOverride ? intState(states, "muzzle_smoke_puff_frames", base.smokePuffFrames())
                        : base.smokePuffFrames(),
                smokeOverride ? floatState(states, "muzzle_smoke_puff_fps", base.smokePuffFps())
                        : base.smokePuffFps(),
                smokeOverride
                        ? intState(states, "muzzle_smoke_puff_duration_ms", base.smokePuffDurationMs())
                        : base.smokePuffDurationMs(),
                smokeOverride
                        ? resourceState(states, "muzzle_smoke_sustained_texture",
                        base.smokeSustainedTexture())
                        : base.smokeSustainedTexture(),
                smokeOverride
                        ? intState(states, "muzzle_smoke_sustained_columns", base.smokeSustainedColumns())
                        : base.smokeSustainedColumns(),
                smokeOverride
                        ? intState(states, "muzzle_smoke_sustained_rows", base.smokeSustainedRows())
                        : base.smokeSustainedRows(),
                smokeOverride
                        ? intState(states, "muzzle_smoke_sustained_frames", base.smokeSustainedFrames())
                        : base.smokeSustainedFrames(),
                smokeOverride
                        ? floatState(states, "muzzle_smoke_sustained_fps", base.smokeSustainedFps())
                        : base.smokeSustainedFps(),
                smokeOverride
                        ? intState(states, "muzzle_smoke_sustained_duration_ms",
                        base.smokeSustainedDurationMs())
                        : base.smokeSustainedDurationMs(),
                smokeOverride
                        ? floatState(states, "muzzle_smoke_density_per_shot", base.smokeDensityPerShot())
                        : base.smokeDensityPerShot(),
                smokeOverride
                        ? floatState(states, "muzzle_smoke_max_density", base.smokeMaxDensity())
                        : base.smokeMaxDensity(),
                smokeOverride
                        ? intState(states, "muzzle_smoke_sustained_shots", base.smokeSustainedShots())
                        : base.smokeSustainedShots(),
                smokeOverride
                        ? floatState(states, "muzzle_smoke_render_scale", base.smokeRenderScale())
                        : base.smokeRenderScale(),
                smokeOverride
                        ? intState(states, "muzzle_smoke_max_particles_first_person",
                        base.smokeMaxParticlesFirstPerson())
                        : base.smokeMaxParticlesFirstPerson(),
                smokeOverride ? floatState(states, "muzzle_smoke_drag", base.smokeDrag())
                        : base.smokeDrag(),
                smokeOverride ? floatState(states, "muzzle_smoke_buoyancy", base.smokeBuoyancy())
                        : base.smokeBuoyancy(),
                base.flameLayers(),
                base.flameLight(),
                base.flameLod());
    }

    private static Identifier resourceState(Map<String, String> states, String key,
                                                  Identifier fallback) {
        String value = states.get(key);
        if (value == null || value.isBlank()) return fallback;
        Identifier parsed = Identifier.tryParse(value);
        return parsed == null ? fallback : parsed;
    }

    public record MuzzleEffect(GunDefinition.MuzzleEffectSettings settings, Matrix4f pose,
                               Matrix4f rawPose, boolean visible) {
        private static MuzzleEffect hidden(GunDefinition.MuzzleEffectSettings settings, Matrix4f rawPose) {
            return new MuzzleEffect(settings, null, rawPose, false);
        }
    }

    public record MuzzleEmission(boolean flame, boolean smoke, boolean light,
                                 float flameAlpha, float smokeAlpha) {
    }
}
