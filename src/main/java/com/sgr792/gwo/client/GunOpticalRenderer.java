package com.sgr792.gwo.client;

import static com.sgr792.gwo.client.render.context.GunDisplayContext.isFirstPerson;

import com.sgr792.gwo.client.camera.GunCameraSystem;
import com.sgr792.gwo.client.camera.GunWeaponStatus;
import com.sgr792.gwo.client.render.context.GunRenderContext;
import com.sgr792.gwo.client.render.context.GunRenderSession;
import com.sgr792.gwo.client.render.context.ModuleRenderPlan;
import com.sgr792.gwo.client.render.context.ModuleRenderPlanResolver;
import com.sgr792.gwo.client.render.context.ModuleRenderInstance;
import com.sgr792.gwo.client.render.context.ModuleVisualState;
import com.sgr792.gwo.client.render.context.ModuleVisibilityPolicy;
import com.sgr792.gwo.client.render.fx.LaserReticle;
import com.sgr792.gwo.client.render.scope.MagnifiedScopePostRenderer;
import com.sgr792.gwo.compat.IrisCompat;
import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.modular.ModuleTree;
import com.sgr792.gwo.modular.HybridSightState;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import com.sgr792.gwo.client.render.GwoGeometryBatch;
import net.minecraft.resources.Identifier;
import org.joml.Matrix4f;

/** Optical capture and deferred decoration submission for the final weapon frame. */
final class GunOpticalRenderer {
    private GunOpticalRenderer() {}

    static void captureProjectedReticle(ModuleTree.Unit unit,
                                                GunDefinition.ModuleDefinition module,
                                                GltfModelCache.BakedGltfModel model,
                                                ModuleVisualState visualState,
                                                GunRenderContext renderContext) {
        Minecraft minecraft = Minecraft.getInstance();
        boolean reflexSight = module != null && (ModuleOpticalPolicy.projectedReticle(module, renderContext)
                || !HybridSightState.isHybrid(module)
                && "red_dot".equalsIgnoreCase(module.states().getOrDefault("sight_type", "")));
        if (minecraft.player == null || !minecraft.options.getCameraType().isFirstPerson()
                || !GunWeaponStatus.INSTANCE.isHoldingGun()
                || module == null || model == null
                || !reflexSight) return;
        if (!ModuleVisibilityPolicy.activeSightModule(unit, module)) {
            return;
        }
        // Use one final-frame path for both vanilla and Iris. The captured transform already
        // contains the complete animated weapon/module graph for this frame.
        String lensNode = ModuleOpticalPolicy.opticalState(module, "lens_node", renderContext, "lens_glass");
        String reticleNode = ModuleOpticalPolicy.opticalState(module, "reticle_node", renderContext, "tag_reticle_attach");
        String depthNode = ModuleOpticalPolicy.opticalState(module, "reticle_depth_node", renderContext,
                ModuleOpticalPolicy.opticalState(module, "reticle_plane_node", renderContext, ""));
        Identifier texture = resource(ModuleOpticalPolicy.opticalState(module, "reticle_texture", renderContext,
                module.states().get("reticle_texture")));
        Matrix4f reticle = opticalTransform(model, reticleNode);
        Matrix4f depth = depthNode.isBlank() ? null : opticalTransform(model, depthNode);
        if (texture == null || reticle == null) return;
        var lensGeometry=MagnifiedScopePostRenderer.geometry(model,lensNode);
        if (lensGeometry.isEmpty()) {
            String[] fallbackNodes = {
                    ModuleOpticalPolicy.opticalState(module, "lens_ads_node", renderContext, "lens_glass_ads"),
                    ModuleOpticalPolicy.opticalState(module, "lens_normal_node", renderContext, "lens_glass"),
                    ModuleOpticalPolicy.opticalState(module, "lens_far_node", renderContext, "lens_glass_far")
            };
            for (String fallbackNode : fallbackNodes) {
                lensGeometry=MagnifiedScopePostRenderer.geometry(model,fallbackNode);
                if (!lensGeometry.isEmpty()) {
                    lensNode = fallbackNode;
                    break;
                }
            }
        }
        if (lensGeometry.isEmpty()) return;
        String rearLensNode = ModuleOpticalPolicy.opticalState(module, "rear_lens_node", renderContext, "rear_lens");
        var rearGeometry=MagnifiedScopePostRenderer.geometry(model,rearLensNode);
        if (rearGeometry.isEmpty()){rearGeometry=lensGeometry;rearLensNode=lensNode;}
        if (GunWeaponStatus.INSTANCE.thermalSightActive() && Boolean.parseBoolean(
                ModuleOpticalPolicy.opticalState(module, "thermal", renderContext, "false"))) {
            float threshold = ModuleOpticalPolicy.opticalFloatState(module, "reticle_ads_threshold", renderContext, 0.90F);
            float fade = ProjectedReticleFrame.adsFade(FirstPersonSightAlignment.sightAimWeight(renderContext.partialTick()), threshold);
            if (fade > 0.01F) {
                com.sgr792.gwo.client.render.scope.ThermalSightRenderer.renderLens(model, rearLensNode, renderContext, fade);
            }
        }
        ProjectedReticleFrame.capture(renderContext.poseStack().last().pose(), lensGeometry.positions(), rearGeometry.positions(),
                reticle, depth, texture,
                ModuleOpticalPolicy.opticalFloatState(module, "reticle_scale", renderContext,
                        visualState == null ? 1.0F : visualState.reticleScale()),
                ModuleOpticalPolicy.opticalFloatState(module, "reticle_virtual_depth", renderContext, 1.0F),
                ModuleOpticalPolicy.opticalFloatState(module, "parallax_strength", renderContext, 1.0F),
                ModuleOpticalPolicy.opticalFloatState(module, "reticle_stabilization", renderContext, 0.68F),
                ModuleOpticalPolicy.opticalFloatState(module, "reticle_response", renderContext, 0.0F),
                FirstPersonSightAlignment.sightAimWeight(renderContext.partialTick()),
                ModuleOpticalPolicy.intState(module, "reticle_preview_texture_width", 256),
                ModuleOpticalPolicy.intState(module, "reticle_preview_texture_height", 256),
                ModuleOpticalPolicy.intState(module, "reticle_preview_u", 0),
                ModuleOpticalPolicy.intState(module, "reticle_preview_v", 0),
                ModuleOpticalPolicy.intState(module, "reticle_preview_width", 256),
                ModuleOpticalPolicy.intState(module, "reticle_preview_height", 256),
                 ModuleOpticalPolicy.opticalFloatState(module, "reticle_edge_fade", renderContext, 0.25F),
                ModuleOpticalPolicy.opticalFloatState(module, "reticle_ads_threshold", renderContext, 0.90F),
                ModuleOpticalPolicy.opticalFloatState(module, "reticle_emissive_strength", renderContext, 1.5F),
                ModuleOpticalPolicy.opticalFloatState(module, "reticle_glow_strength", renderContext, 0.0F),
                ModuleOpticalPolicy.opticalFloatState(module, "reticle_glow_scale", renderContext, 1.8F),model.hasNativePose()
                        ?new ProjectedReticleFrame.NativeLens(model,lensNode,rearLensNode,renderContext.poseStack().last().pose(),com.sgr792.gwo.client.render.HandProjection.matrix()):null);
    }

    static Matrix4f opticalTransform(GltfModelCache.BakedGltfModel model, String name) {
        if (model == null || name == null || name.isBlank()) return null;
        if (model.hasNativePose()) return com.sgr792.gwo.client.render.context.NativeMarkerResolver.resolve(
                com.sgr792.gwo.client.render.gpu.NativeModelDraw.get(model).restPose(), name, false, true);
        var info = model.nodeInfo(name);
        return info == null ? null : new Matrix4f(info.globalTransform());
    }

    static void captureActiveProjectedReticle(GunRenderSession session) {
        LaserReticle.clear();
        if (session == null || session.renderContext() == null) return;
        if (session.graphContext() == null) return;
        GunRenderContext renderContext = session.renderContext();
        String activeSight = GunWeaponStatus.INSTANCE.activeSightId();
        if (activeSight == null || activeSight.isBlank() || "none".equalsIgnoreCase(activeSight)) return;
        var source = FirstPersonSightAlignment.reticleSourceFor(renderContext, GunWeaponStatus.INSTANCE, activeSight);
        if (source == null || source.unit() == null || source.module() == null) return;
        ModuleRenderPlan renderPlan = ModuleRenderPlanResolver.current(renderContext);
        ModuleRenderInstance renderInstance = renderPlan.instance(source.unit());
        if (renderInstance == null || renderInstance.module() != source.module()) return;
        GltfModelCache.BakedGltfModel model = renderInstance.model();
        if (model == null || model.isEmpty()) return;
        Matrix4f modulePose;
        if (HybridSightState.mode(source.module()) == HybridSightState.Mode.ELECTRONIC) {
            // Both electronic modes project onto the same physical glass. Use the housing's
            // draw transform directly: a corrected aim marker has a different basis.
            int index = renderPlan.instanceIndex(source.unit().nodeId());
            modulePose = renderPlan.resolveNodePoseMatrix(index, ModulePoseResolver.moduleRootRenderResolver(renderContext, false));
            if (modulePose == null) return;
        } else {
            String reticleNode = ModuleOpticalPolicy.opticalState(source.module(), "reticle_node", renderContext,
                    source.reticleNode());
            Matrix4f localReticle = opticalTransform(model, reticleNode);
            if (localReticle == null) return;
            com.sgr792.gwo.client.render.context.RenderGraphMarkerResolver.ResolvedMarker resolved =
                    session.resolveIndexedModuleFirstMarker(reticleNode, source.unit().nodeId(), true);
            if (resolved == null || resolved.mainGun()) return;
            Matrix4f inverseLocal = new Matrix4f(localReticle);
            if (Math.abs(inverseLocal.determinant()) < 1.0E-8F) return;
            modulePose = new Matrix4f(resolved.modelMatrix()).mul(inverseLocal.invert());
        }
        ModuleVisualState visualState = renderInstance.visualState();
        renderContext.poseStack().pushPose();
        renderContext.poseStack().mulPose(modulePose);
        captureProjectedReticle(source.unit(), source.module(), model, visualState, renderContext);
        renderContext.poseStack().popPose();
    }

    static void renderMagnifiedScope(ModuleTree.Unit unit,
                                         GunDefinition.ModuleDefinition module,
                                         GltfModelCache.BakedGltfModel model,
                                         ModuleVisualState visualState,
                                         GunRenderContext renderContext) {
        if (module != null && ModuleOpticalPolicy.projectedReticle(module, renderContext)) return;
        if (!isFirstPerson(renderContext.displayContext())
                || !ModuleVisibilityPolicy.activeSightModule(unit, module)) return;
        if (IrisCompat.isRenderingShadowPass() || model == null || module == null) return;
        float progress = GunCameraSystem.renderedAimProgress(renderContext.partialTick());
        float opticalBlend = ModuleOpticalPolicy.scopeBlend(module, renderContext, progress);
        if (opticalBlend <= 0.001F) return;
        String stencilNode = ModuleOpticalPolicy.opticalState(module, "scope_stencil_node", renderContext, "scope_stencil");
        String reticleNode = ModuleOpticalPolicy.opticalState(module, "reticle_node", renderContext, "");
        String frontLensNode = ModuleOpticalPolicy.opticalState(module, "scope_front_lens_node", renderContext,
                ModuleOpticalPolicy.opticalState(module, "lens_node", renderContext, "lens_glass"));
        String rearLensNode = ModuleOpticalPolicy.opticalState(module, "scope_rear_lens_node", renderContext,
                ModuleOpticalPolicy.opticalState(module, "rear_lens_node", renderContext, "lens_glass2"));
        String reliefNode = ModuleOpticalPolicy.opticalState(module, "scope_relief_node", renderContext, "scope_relief");
        String reflectionNode = ModuleOpticalPolicy.opticalState(module, "scope_reflection_node", renderContext, "scope_reflection");
        Identifier reticleTexture = resource(
                ModuleOpticalPolicy.opticalState(module, "reticle_texture", renderContext, ""));
        if (stencilNode.isBlank() || reticleNode.isBlank() || reticleTexture == null) return;

        Matrix4f reticleInfo = opticalTransform(model, reticleNode);
        MagnifiedScopePostRenderer.Geometry stencilGeometry =
                MagnifiedScopePostRenderer.geometry(model, stencilNode);
        MagnifiedScopePostRenderer.Geometry frontLensGeometry =
                MagnifiedScopePostRenderer.geometry(model, frontLensNode);
        MagnifiedScopePostRenderer.Geometry rearLensGeometry =
                MagnifiedScopePostRenderer.geometry(model, rearLensNode);
        MagnifiedScopePostRenderer.Geometry reliefGeometry =
                MagnifiedScopePostRenderer.geometry(model, reliefNode);
        MagnifiedScopePostRenderer.Geometry reflectionGeometry =
                MagnifiedScopePostRenderer.geometry(model, reflectionNode);
        java.util.List<MagnifiedScopePostRenderer.Vertex> stencilVertices = stencilGeometry.vertices();
        if (reticleInfo == null || stencilGeometry.isEmpty()) return;
        Matrix4f modelView = renderContext.poseStack().last().pose();
        Matrix4f projection = com.sgr792.gwo.client.render.HandProjection.matrix();
        MagnifiedScopeOptics.Aperture stencilAperture = stencilGeometry.project(modelView,projection);
        if (!MagnifiedScopeOptics.intersectsViewport(stencilAperture, 0.05F)) return;
        // Virtual depth separates reticle motion from the lens without moving the eye-box mask.
        MagnifiedScopeOptics.Point reticlePoint = MagnifiedScopeOptics.parallaxReticle(
                modelView, reticleInfo, projection,
                ModuleOpticalPolicy.opticalFloatState(module, "reticle_virtual_depth", renderContext, 1.0F),
                ModuleOpticalPolicy.opticalFloatState(module, "parallax_strength", renderContext, 0.85F));
        if (reticlePoint == null) reticlePoint = MagnifiedScopeOptics.aimLockedReticle();
        float reticleRoll = MagnifiedScopeOptics.reticleRoll(modelView,
                reticleInfo, projection)
                * ModuleOpticalPolicy.opticalFloatState(module, "scope_reticle_rotation_follow", renderContext, 1.0F);
        MagnifiedScopeOptics.Aperture frontAperture = frontLensGeometry.project(modelView,projection);
        MagnifiedScopeOptics.Aperture rearAperture = rearLensGeometry.project(modelView,projection);
        MagnifiedScopeOptics.Aperture reliefAperture = reliefGeometry.project(modelView,projection);
        MagnifiedScopeOptics.Aperture physicalAperture = MagnifiedScopeOptics.intersect(
                frontAperture, rearAperture, reliefAperture);
        if (physicalAperture == null) physicalAperture = stencilAperture;
        if (reliefAperture == null) reliefAperture = physicalAperture;
        MagnifiedScopeOptics.Aperture reflectionAperture = reflectionGeometry.project(modelView,projection);
        if (reflectionAperture == null) reflectionAperture = stencilAperture;
        // The authored stencil mesh is the optical opening. Its projected vertices are the
        // single source of truth for scene, reflection, blackout and reticle clipping; applying
        // an independent scalar here detaches those layers from the physical scope model.
        MagnifiedScopeOptics.Aperture opticalAperture = stencilAperture;
        float eyeBoxScale = ModuleOpticalPolicy.opticalFloatState(module, "scope_eye_box_scale", renderContext, 1.05F);
        // The projected pupil belongs to the physical ocular, not to the absolute screen
        // center. ADS calibration can legitimately place the model-authored aperture several
        // dozen pixels away from (0, 0); anchoring the pupil there made normal ADS look almost
        // completely occluded. Real parallax and weapon sway are already measured below from
        // the front/rear lens ray, so keep this silhouette centered on the ocular itself.
        MagnifiedScopeOptics.Aperture eyePupil = MagnifiedScopeOptics.scale(
                opticalAperture, eyeBoxScale);
        MagnifiedScopeOptics.EyeBox eyeBox = frontLensGeometry.eyeBox(rearLensGeometry,
                opticalAperture, eyePupil, modelView,projection,eyeBoxScale,
                ModuleOpticalPolicy.opticalFloatState(module, "scope_eye_relief_start", renderContext, 0.18F),
                ModuleOpticalPolicy.opticalFloatState(module, "scope_eye_relief_strength", renderContext, 1.0F), 1.0F);
        eyeBox = MagnifiedScopeOptics.scaleBlackout(eyeBox,
                ModuleOpticalPolicy.opticalFloatState(module, "scope_blackout_alpha", renderContext, 1.0F));
        eyeBox = MagnifiedScopeOptics.revealEyeBox(eyeBox, opticalBlend);
        float reticleAlpha = MagnifiedScopeOptics.reticleAlpha(progress,
                ModuleOpticalPolicy.opticalFloatState(module, "scope_reticle_fade_start", renderContext, 0.72F),
                ModuleOpticalPolicy.opticalFloatState(module, "scope_reticle_fade_end", renderContext, 0.94F), eyeBox);
        renderContext.buffers().endBatch();
        float reticleScale = visualState == null ? 1.0F : visualState.reticleScale();
        if ("first".equalsIgnoreCase(module.states().getOrDefault(
                "scope_reticle_focal_plane", "second"))) {
            float currentMagnification = 1.0F
                    + (Math.max(1.0F, GunWeaponStatus.INSTANCE.scopeRate()) - 1.0F) * progress;
            reticleScale *= currentMagnification
                    / Math.max(1.0F, GunWeaponStatus.INSTANCE.scopeRate());
        }
        float reticleEnergy = (1.0F - (float) Math.exp(-ModuleOpticalPolicy.opticalFloatState(
                module, "reticle_emissive_strength", renderContext, 1.5F)))
                / (1.0F - (float) Math.exp(-1.5F));
        Identifier reflectionTexture = resource(
                ModuleOpticalPolicy.opticalState(module, "scope_reflection_texture", renderContext, ""));
        float reflectionAlpha = ModuleOpticalPolicy.opticalFloatState(
                module, "scope_reflection_alpha", renderContext, 0.35F);
        float reflectionGrazing = ModuleOpticalPolicy.opticalFloatState(
                module, "scope_reflection_grazing_strength", renderContext, 0.75F);
        // Both vanilla and Iris use the same single-world path. The magnified world
        // is already present in the main target; the model-authored stencil prepass keeps the
        // complete weapon/attachment/arm batch out of the ocular. Only the optical decoration
        // layers are deferred until all hand rendering has completed.
        boolean fixedScreenReticle = Boolean.parseBoolean(
                ModuleOpticalPolicy.opticalState(module, "reticle_fixed_screen_size", renderContext, "false"));
        LaserReticle.capture(reticlePoint.x(), reticlePoint.y());
        MagnifiedScopePostRenderer.queue(new MagnifiedScopePostRenderer.Frame(
                module, opticalAperture, eyeBox,
                java.util.List.copyOf(stencilVertices), new Matrix4f(modelView), new Matrix4f(projection),
                reflectionAperture, opticalBlend, reticlePoint, reticleTexture, reticleScale,
                fixedScreenReticle, reticleAlpha * reticleEnergy, reticleRoll,
                reflectionTexture, reflectionAlpha, reflectionGrazing,
                com.sgr792.gwo.client.render.scope.RangefinderClient.displayText(module, renderContext),
                com.sgr792.gwo.client.render.scope.RangefinderImpactClient.predict(module, renderContext),
                model.hasNativePose()?stencilGeometry:null));
    }

    private static Identifier resource(String value) {
        return value == null || value.isBlank() ? null : Identifier.tryParse(value);
    }

}
