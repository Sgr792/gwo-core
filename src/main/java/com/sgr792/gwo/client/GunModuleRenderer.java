package com.sgr792.gwo.client;

import static com.sgr792.gwo.client.render.context.GunDisplayContext.isFirstPerson;

import com.sgr792.gwo.client.GunBoneVisibilityPolicy.VisibilityContext;
import com.sgr792.gwo.client.render.context.GunRenderContext;
import com.sgr792.gwo.client.render.context.ModuleBonePose;
import com.sgr792.gwo.client.render.context.ModuleRenderInstance;
import com.sgr792.gwo.client.render.context.ModuleVisualState;
import com.sgr792.gwo.client.render.context.ModuleVisibilityPolicy;
import com.sgr792.gwo.client.render.direct.DirectFramePlan;
import com.sgr792.gwo.client.render.direct.FirstPersonFrameData;
import com.sgr792.gwo.client.render.gpu.GltfRenderMaterial;
import com.sgr792.gwo.client.render.gpu.GltfCpuTriangleRenderer;
import com.sgr792.gwo.client.render.gpu.ModuleGpuRenderer;
import com.sgr792.gwo.client.render.gpu.ModuleCpuRenderer;
import com.sgr792.gwo.client.render.ammo.ModuleAmmoRenderer;
import com.sgr792.gwo.client.render.charm.PlayerAvatarRenderer;
import com.sgr792.gwo.client.render.charm.PlayerAvatarSurfaceResolver;
import com.sgr792.gwo.client.runtime.VisualAmmoState;
import com.sgr792.gwo.compat.IrisCompat;
import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.modular.ModuleTree;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.resources.Identifier;
import java.util.Set;
import org.joml.Matrix4f;

/** Draws attachment bodies, transparent surfaces, avatars and module cartridges. */
final class GunModuleRenderer {
    private GunModuleRenderer() {}

    static void renderModuleOpaqueAtGraphPose(ModuleRenderInstance instance,
                                                      GltfModelCache.BakedGltfModel moduleModel,
                                                      Identifier texture,
                                                      GltfRenderMaterial material,
                                                      ModuleVisualState visualState,
                                                      GunRenderContext renderContext,
                                                      Matrix4f graphPose,
                                                      ModuleBonePose moduleBonePose, boolean modifyScreenRender) {
        PoseStack poseStack = renderContext.poseStack();
        poseStack.pushPose();
        poseStack.mulPose(graphPose);
        ModuleTree.Unit unit = instance.unit();
        GunDefinition.ModuleDefinition module = instance.module();
        DeformableModuleRenderer.render(instance, renderContext, moduleBonePose, modifyScreenRender);
        if (tryRenderStaticBufferedModule(unit, module, moduleModel, material,
                visualState, renderContext, moduleBonePose, modifyScreenRender)) {
            renderPlayerAvatarSurfaces(unit, module, moduleModel, visualState,
                    renderContext, moduleBonePose, modifyScreenRender);
            poseStack.popPose();
            return;
        }
        if (moduleModel.boneMeshModel() != null) {
            renderModuleBoneSegmentsFallback(unit, module, moduleModel, texture,
                    visualState, renderContext, moduleBonePose, modifyScreenRender);
            renderPlayerAvatarSurfaces(unit, module, moduleModel, visualState,
                    renderContext, moduleBonePose, modifyScreenRender);
            poseStack.popPose();
            return;
        }
        for (GltfModelCache.NodeMesh nodeMesh : moduleModel.nodeMeshes()) {
            if (!ModuleVisibilityPolicy.includesModelPart(module, nodeMesh.nodeName(), moduleModel)) continue;
            if (ModuleVisibilityPolicy.hideInModifyScreen(
                    modifyScreenRender, module, nodeMesh.nodeName(), moduleModel)) continue;
            if (ModuleVisibilityPolicy.hideMagazineInHand(
                    module, renderContext, nodeMesh.nodeName(), moduleModel)) continue;
            if (visualState != null && (visualState.transparent(nodeMesh.nodeName(), nodeMesh.nodeName())
                    || visualState.sightOverlayMeshBone(nodeMesh.nodeName(), moduleModel))) continue;
            if (PlayerAvatarSurfaceResolver.surface(module, nodeMesh.nodeName(), nodeMesh.nodeName())
                    != PlayerAvatarSurfaceResolver.Surface.NONE) continue;
            GltfCpuTriangleRenderer.render(nodeMesh.triangles(), texture, poseStack, renderContext.buffers(),
                    renderContext.packedLight(), renderContext.packedOverlay());
        }
        poseStack.popPose();
    }

    static void renderModuleCartridges(ModuleRenderInstance instance,
                                               GltfModelCache.BakedGltfModel moduleModel,
                                               GunRenderContext renderContext,
                                               Matrix4f graphPose,
                                               ModuleBonePose moduleBonePose) {
        ModuleAmmoRenderer.render(instance, moduleModel, renderContext, graphPose, moduleBonePose,
                visualAmmo -> {
                    VisibilityContext visibility = new VisibilityContext(
                            moduleBonePose == null ? null : renderContext.definition().animationVisibility(),
                            renderContext.definition().gunBoneVisibility(),
                            GunBoneVisibilityPolicy.occupiedSlots(renderContext.moduleSnapshot()), renderContext.slotVisibilityState(),
                            moduleModel, null, visualAmmo.ammo(), renderContext.pose(),
                            moduleBonePose == null ? null : moduleBonePose.sampler(),
                            renderContext.visibilityCache(), isFirstPerson(renderContext.displayContext()),
                        com.sgr792.gwo.client.runtime.ReloadMagazineVisual.resolve(renderContext.stack(), renderContext.firstPerson()));
                    return slot -> ModuleVisibilityPolicy.hideMagazineInHand(
                            instance.module(), renderContext, slot.nodeName(), moduleModel)
                            || GunBoneVisibilityPolicy.hiddenBoneWithoutAmmo(slot.nodeName(), visibility);
                });
    }

    static void collectDirectModuleCartridges(FirstPersonFrameData frame,
                                                       int modelIndex,
                                                       DirectFramePlan.ModelPlan modelPlan,
                                                       GltfModelCache.BakedGltfModel moduleModel,
                                                       GunRenderContext renderContext,
                                                       Matrix4f graphPose,
                                                       ModuleBonePose moduleBonePose,
                                                       VisualAmmoState visualAmmo,
                                                       Set<String> occupiedSlots) {
        ModuleAmmoRenderer.collectDirect(frame, modelIndex, modelPlan, moduleModel, renderContext,
                graphPose, moduleBonePose, visualAmmo, resolvedAmmo -> {
                    VisibilityContext visibility = new VisibilityContext(
                            moduleBonePose == null ? null : renderContext.definition().animationVisibility(),
                            renderContext.definition().gunBoneVisibility(), occupiedSlots,
                            renderContext.slotVisibilityState(), moduleModel, null, resolvedAmmo.ammo(),
                            renderContext.pose(), moduleBonePose == null ? null : moduleBonePose.sampler(),
                            renderContext.visibilityCache(), true,
                        com.sgr792.gwo.client.runtime.ReloadMagazineVisual.resolve(renderContext.stack(), renderContext.firstPerson()));
                    return slot -> ModuleVisibilityPolicy.hideMagazineInHand(
                            modelPlan.instance().module(), renderContext, slot.nodeName(), moduleModel)
                            || GunBoneVisibilityPolicy.hiddenBoneWithoutAmmo(slot.nodeName(), visibility);
                });
    }

    static boolean renderModuleBoneSegmentsFallback(ModuleTree.Unit unit,
                                                             GunDefinition.ModuleDefinition module,
                                                             GltfModelCache.BakedGltfModel model,
                                                             Identifier texture,
                                                             ModuleVisualState visualState,
                                                             GunRenderContext renderContext,
                                                             ModuleBonePose moduleBonePose, boolean modifyScreenRender) {
        if (model == null || model.boneMeshModel() == null) return false;
        VisibilityContext visibility = new VisibilityContext(
                moduleBonePose == null ? null : renderContext.definition().animationVisibility(),
                renderContext.definition().gunBoneVisibility(), GunBoneVisibilityPolicy.occupiedSlots(renderContext.moduleSnapshot()),
                renderContext.slotVisibilityState(), model, null, GunBoneVisibilityPolicy.renderAmmo(renderContext.stack()),
                renderContext.pose(), moduleBonePose == null ? null : moduleBonePose.sampler(),
                renderContext.visibilityCache(), isFirstPerson(renderContext.displayContext()),
                        com.sgr792.gwo.client.runtime.ReloadMagazineVisual.resolve(renderContext.stack(), renderContext.firstPerson()));
        return ModuleCpuRenderer.renderOpaque(module, model, texture, visualState, renderContext,
                moduleBonePose, (boneName, meshName) -> !DeformableModuleRenderer.meshes(model).contains(meshName) && moduleBoneVisible(
                        unit, module, visualState, renderContext, boneName, visibility, modifyScreenRender));
    }

    static void renderPlayerAvatarSurfaces(ModuleTree.Unit unit,
                                                   GunDefinition.ModuleDefinition module,
                                                   GltfModelCache.BakedGltfModel model,
                                                   ModuleVisualState visualState,
                                                   GunRenderContext renderContext,
                                                   ModuleBonePose moduleBonePose, boolean modifyScreenRender) {
        if (module == null || model == null || model.boneMeshModel() == null
                || !PlayerAvatarSurfaceResolver.enabled(module)) {
            return;
        }
        VisibilityContext visibility = new VisibilityContext(
                moduleBonePose == null ? null : renderContext.definition().animationVisibility(),
                renderContext.definition().gunBoneVisibility(), GunBoneVisibilityPolicy.occupiedSlots(renderContext.moduleSnapshot()),
                renderContext.slotVisibilityState(), model, null, GunBoneVisibilityPolicy.renderAmmo(renderContext.stack()),
                renderContext.pose(), moduleBonePose == null ? null : moduleBonePose.sampler(),
                renderContext.visibilityCache(), isFirstPerson(renderContext.displayContext()),
                        com.sgr792.gwo.client.runtime.ReloadMagazineVisual.resolve(renderContext.stack(), renderContext.firstPerson()));
        PlayerAvatarRenderer.render(module, model, renderContext, moduleBonePose,
                (boneName, meshName) -> moduleBoneVisible(unit, module, visualState,
                        renderContext, boneName, visibility, modifyScreenRender));
    }

    static void renderModuleTransparentAtGraphPose(ModuleRenderInstance instance,
                                                           GltfModelCache.BakedGltfModel moduleModel,
                                                           ModuleVisualState visualState,
                                                           GunRenderContext renderContext,
                                                           Matrix4f graphPose, boolean modifyScreenRender) {
        PoseStack poseStack = renderContext.poseStack();
        ModuleBonePose moduleBonePose = ModulePoseResolver.moduleAnimationPose(instance.unit(), instance.module(), moduleModel,
                graphPose, renderContext, modifyScreenRender);
        poseStack.pushPose();
        poseStack.mulPose(graphPose);
        ModuleTree.Unit unit = instance.unit();
        GunDefinition.ModuleDefinition module = instance.module();
        renderModuleTransparentNodes(unit, module, moduleModel, visualState, renderContext,
                moduleBonePose, modifyScreenRender);
        poseStack.popPose();
    }

    static com.sgr792.gwo.client.render.gpu.BufferedGltfModelRenderer.BoneSegmentVisibility weightedVisibility(
            ModuleRenderInstance instance, GunRenderContext context, ModuleBonePose pose, boolean modifyScreen) {
        var model = instance.model();
        var module = instance.module();
        var visual = instance.visualState();
        VisibilityContext visibility = new VisibilityContext(
                pose == null ? null : context.definition().animationVisibility(),
                context.definition().gunBoneVisibility(), GunBoneVisibilityPolicy.occupiedSlots(context.moduleSnapshot()),
                context.slotVisibilityState(), model, null, GunBoneVisibilityPolicy.renderAmmo(context.stack()),
                context.pose(), pose == null ? null : pose.sampler(), context.visibilityCache(), context.firstPerson(),
                com.sgr792.gwo.client.runtime.ReloadMagazineVisual.resolve(context.stack(), context.firstPerson()));
        return (bone, mesh) -> moduleBoneVisible(instance.unit(), module, visual, context, bone, visibility, modifyScreen)
                && PlayerAvatarSurfaceResolver.surface(module, bone, mesh) == PlayerAvatarSurfaceResolver.Surface.NONE
                && (visual == null || (!visual.transparent(bone, mesh)
                    && !visual.sightOverlayMeshBone(bone, model) && !visual.sightOverlayMeshBone(mesh, model)));
    }

    static boolean tryRenderStaticBufferedModule(ModuleTree.Unit unit, GunDefinition.ModuleDefinition module,
                                                         GltfModelCache.BakedGltfModel model,
                                                         GltfRenderMaterial material,
                                                         ModuleVisualState visualState,
                                                         GunRenderContext renderContext,
                                                         ModuleBonePose moduleBonePose, boolean modifyScreenRender) {
        if (model == null || model.boneMeshModel() == null) {
            return false;
        }
        VisibilityContext visibility = new VisibilityContext(
                moduleBonePose == null ? null : renderContext.definition().animationVisibility(),
                renderContext.definition().gunBoneVisibility(), GunBoneVisibilityPolicy.occupiedSlots(renderContext.moduleSnapshot()),
                renderContext.slotVisibilityState(), model, null, GunBoneVisibilityPolicy.renderAmmo(renderContext.stack()),
                renderContext.pose(), moduleBonePose == null ? null : moduleBonePose.sampler(),
                renderContext.visibilityCache(), isFirstPerson(renderContext.displayContext()),
                        com.sgr792.gwo.client.runtime.ReloadMagazineVisual.resolve(renderContext.stack(), renderContext.firstPerson()));
        return tryRenderStaticBufferedModuleUbo(unit, module, model, material, visualState,
                renderContext, visibility, moduleBonePose, modifyScreenRender);
    }

    static boolean tryRenderStaticBufferedModuleUbo(ModuleTree.Unit unit,
                                                            GunDefinition.ModuleDefinition module,
                                                            GltfModelCache.BakedGltfModel model,
                                                            GltfRenderMaterial material,
                                                            ModuleVisualState visualState,
                                                            GunRenderContext renderContext,
                                                            VisibilityContext visibility,
                                                            ModuleBonePose moduleBonePose, boolean modifyScreenRender) {
        return ModuleGpuRenderer.renderOpaque(module.id(), model, material, renderContext,
                moduleBonePose,
                boneName -> ModulePoseResolver.moduleBoneGlobal(model, moduleBonePose, boneName),
                (boneName, meshName) -> (model.hasNativePose() || !DeformableModuleRenderer.meshes(model).contains(meshName)) && moduleBoneVisible(unit, module, visualState, renderContext,
                        boneName, visibility, modifyScreenRender)
                        && PlayerAvatarSurfaceResolver.surface(module, boneName, meshName)
                        == PlayerAvatarSurfaceResolver.Surface.NONE
                        && (visualState == null || !visualState.transparent(boneName, meshName))
                        && (visualState == null || !visualState.sightOverlayMeshBone(boneName, model)));
    }

    static void renderModuleTransparentNodes(ModuleTree.Unit unit, GunDefinition.ModuleDefinition module,
                                                     GltfModelCache.BakedGltfModel model,
                                                     ModuleVisualState visualState,
                                                     GunRenderContext renderContext,
                                                     ModuleBonePose moduleBonePose, boolean modifyScreenRender) {
        renderModuleTransparentNodes(unit, module, model, visualState, renderContext, moduleBonePose, modifyScreenRender, false);
    }

    static void renderModuleTransparentNodes(ModuleTree.Unit unit, GunDefinition.ModuleDefinition module,
                                            GltfModelCache.BakedGltfModel model, ModuleVisualState visualState,
                                            GunRenderContext renderContext, ModuleBonePose moduleBonePose,
                                            boolean modifyScreenRender, boolean weightedOnly) {
        if (visualState == null || !visualState.hasTransparentNodes() || model == null) return;
        if (model.boneMeshModel() == null) {
            ModuleCpuRenderer.renderTransparentFallback(module, model, visualState, renderContext, moduleBonePose,
                    entry -> ModuleOpticalPolicy.lensVariantWeight(module, entry, renderContext),
                    nodeName -> ModuleVisibilityPolicy.includesModelPart(module, nodeName, model)
                            && !ModuleVisibilityPolicy.hideInModifyScreen(
                            modifyScreenRender, module, nodeName, model)
                            && !ModuleVisibilityPolicy.hideMagazineInHand(
                            module, renderContext, nodeName, model));
            return;
        }
        VisibilityContext visibility = new VisibilityContext(
                moduleBonePose == null ? null : renderContext.definition().animationVisibility(),
                renderContext.definition().gunBoneVisibility(), GunBoneVisibilityPolicy.occupiedSlots(renderContext.moduleSnapshot()),
                renderContext.slotVisibilityState(), model, null, GunBoneVisibilityPolicy.renderAmmo(renderContext.stack()),
                renderContext.pose(), moduleBonePose == null ? null : moduleBonePose.sampler(),
                renderContext.visibilityCache(), isFirstPerson(renderContext.displayContext()),
                        com.sgr792.gwo.client.runtime.ReloadMagazineVisual.resolve(renderContext.stack(), renderContext.firstPerson()));
        boolean shaderPackInUse = IrisCompat.isShaderPackInUse();
        for (ModuleVisualState.TransparentEntry entry : visualState.transparentEntries()) {
            if (visualState.scopeOpticalEntry(entry)) continue;
            GltfRenderMaterial material = entry.material(shaderPackInUse);
            if (material == null) continue;
            float lensWeight = ModuleOpticalPolicy.lensVariantWeight(module, entry, renderContext);
            if (lensWeight <= 0.001F) continue;
            material = material.withAlpha(material.alpha() * lensWeight);
            GltfRenderMaterial finalMaterial = material;
            ModuleGpuRenderer.renderTransparent(module.id(), model, finalMaterial, renderContext,
                    moduleBonePose,
                    boneName -> ModulePoseResolver.moduleBoneGlobal(model, moduleBonePose, boneName),
                    (boneName, meshName) -> moduleBoneVisible(unit, module, visualState,
                            renderContext, boneName, visibility, modifyScreenRender) && entry.matches(boneName, meshName),
                    weightedOnly, modifyScreenRender);
        }
    }

    static boolean moduleBoneVisible(ModuleTree.Unit unit, GunDefinition.ModuleDefinition module,
                                             ModuleVisualState visualState,
                                             GunRenderContext renderContext, String boneName,
                                             VisibilityContext visibility, boolean modifyScreenRender) {
        if (!ModuleVisibilityPolicy.includesModelPart(module, boneName, visibility.model())) return false;
        if (ModuleVisibilityPolicy.matchesConfiguredBone(
                module, "hide_bones", boneName, visibility.model())) {
            return false;
        }
        if (ModuleVisibilityPolicy.hideInModifyScreen(
                modifyScreenRender, module, boneName, visibility.model())) {
            return false;
        }
        if (ModuleVisibilityPolicy.hideMagazineInHand(
                module, renderContext, boneName, visibility.model())) {
            return false;
        }
        if (ModuleVisibilityPolicy.hideSightLens(unit, module, visualState, boneName)) {
            return false;
        }
        if (visualState != null && visualState.sightOverlayMeshBone(boneName, visibility.model())) {
            return false;
        }
        if (ModuleVisibilityPolicy.matchesConfiguredBone(
                module, "show_bones", boneName, visibility.model())) {
            return true;
        }
        return !GunBoneVisibilityPolicy.hiddenBone(boneName, visibility);
    }

}
