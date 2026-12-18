package com.sgr792.gwo.client;

import net.minecraft.client.renderer.rendertype.RenderTypes;

import com.sgr792.gwo.client.animation.GunDrawHolsterHandler;

import com.sgr792.gwo.client.GunBoneVisibilityPolicy.VisibilityContext;

import static com.sgr792.gwo.client.render.context.GunDisplayContext.isFirstPerson;
import static com.sgr792.gwo.client.GltfDisplayTransforms.applyContentDisplayTransform;
import static com.sgr792.gwo.client.GltfDisplayTransforms.applyDisplayTransform;
import static com.sgr792.gwo.client.GltfDisplayTransforms.applyStowedDisplayTransform;
import static com.sgr792.gwo.client.render.context.GunDisplayContext.isThirdPerson;
import static com.sgr792.gwo.client.render.context.GunDisplayContext.isWorldDisplayContext;

import com.sgr792.gwo.client.animation.GunAnimationCache;
import com.sgr792.gwo.client.animation.GunAnimationSetCache;
import com.sgr792.gwo.client.animation.AnimationPose;
import com.sgr792.gwo.client.animation.CantedAimViewTransform;
import com.sgr792.gwo.client.animation.GlobalGunAnimationHandler;
import com.sgr792.gwo.client.animation.GunAnimationStateMachine;
import com.sgr792.gwo.client.camera.GunCameraAnimationHandler;
import com.sgr792.gwo.client.camera.GunCameraRig;
import com.sgr792.gwo.client.camera.GunCameraSystem;
import com.sgr792.gwo.client.camera.GunWeaponStatus;
import com.sgr792.gwo.client.jme.JmeBonePoseSampler;
import com.sgr792.gwo.client.render.context.GunRenderContext;
import com.sgr792.gwo.client.render.preview.RefitPreviewCamera;
import com.sgr792.gwo.client.render.context.GunRenderObject;
import com.sgr792.gwo.client.render.context.GunRenderObjectCache;
import com.sgr792.gwo.client.render.context.GunRenderMaterialResolver;
import com.sgr792.gwo.client.render.context.GunRenderSession;
import com.sgr792.gwo.client.render.context.GunRenderStatusCache;
import com.sgr792.gwo.client.render.context.GunVisualState;
import com.sgr792.gwo.client.render.context.FirstPersonRenderContext;
import com.sgr792.gwo.client.render.context.FirstPersonGunRenderContext;
import com.sgr792.gwo.client.render.context.FirstPersonRenderCommandCollector;
import com.sgr792.gwo.client.render.context.FirstPersonRenderCoordinator;
import com.sgr792.gwo.client.render.context.GltfRenderDispatch;
import com.sgr792.gwo.client.render.context.BoneIndexTable;
import com.sgr792.gwo.client.render.context.ModuleBonePose;
import com.sgr792.gwo.client.render.context.ModuleRenderPlanCache;
import com.sgr792.gwo.client.render.context.ModuleRenderPlan;
import com.sgr792.gwo.client.render.context.ModuleRenderPlanResolver;
import com.sgr792.gwo.client.render.context.ModuleRenderCoordinator;
import com.sgr792.gwo.client.render.context.ModuleRenderInstance;
import com.sgr792.gwo.client.render.context.ModuleRenderNode;
import com.sgr792.gwo.client.render.context.ModuleVisualState;
import com.sgr792.gwo.client.render.context.ModuleVisibilityPolicy;
import com.sgr792.gwo.client.render.context.PoseFrameView;
import com.sgr792.gwo.client.render.context.RenderFramePipeline;
import com.sgr792.gwo.client.render.command.RenderCommandPass;
import com.sgr792.gwo.client.render.command.RenderCommandQueue;
import com.sgr792.gwo.client.render.GwoRenderPass;
import com.sgr792.gwo.client.render.warmup.GwoRenderWarmup;
import com.sgr792.gwo.client.render.GunCoordinateTransforms;
import com.sgr792.gwo.client.render.WeaponAimReference;
import com.sgr792.gwo.client.render.gpu.BufferedGltfModelRenderer;
import com.sgr792.gwo.client.render.direct.CompiledWeaponScene;
import com.sgr792.gwo.client.render.direct.DirectFramePlan;
import com.sgr792.gwo.client.render.direct.FirstPersonFrameData;
import com.sgr792.gwo.client.render.gpu.GltfRenderMaterial;
import com.sgr792.gwo.client.render.gpu.GltfCpuTriangleRenderer;
import com.sgr792.gwo.client.render.gpu.GunTransparentNodeRenderer;
import com.sgr792.gwo.client.render.gpu.GwoFirstPersonDirectRenderer;
import com.sgr792.gwo.client.render.gpu.RootGunGpuRenderer;
import com.sgr792.gwo.client.render.gpu.RootGunCpuRenderer;
import com.sgr792.gwo.client.render.ammo.ModuleAmmoRenderer;
import com.sgr792.gwo.client.render.ammo.RootAmmoRenderer;
import com.sgr792.gwo.client.render.fx.muzzleFlash.MuzzleEffectResolver;
import com.sgr792.gwo.client.render.fx.LaserModuleRenderer;
import com.sgr792.gwo.client.render.fx.muzzleFlash.ThirdPersonMuzzleFlashRenderer;
import com.sgr792.gwo.client.render.charm.PlayerAvatarRenderer;
import com.sgr792.gwo.client.render.charm.PlayerAvatarSkinCache;
import com.sgr792.gwo.client.render.scope.MagnifiedScopePostRenderer;
import com.sgr792.gwo.client.render.scope.ScopeStencilRenderer;
import com.sgr792.gwo.client.runtime.ClientModuleTreeCache;
import com.sgr792.gwo.client.runtime.RuntimeBoneRenderStatus;
import com.sgr792.gwo.client.runtime.VisualAmmoState;
import com.sgr792.gwo.client.thirdperson.ThirdPersonGunRenderState;
import com.sgr792.gwo.client.thirdperson.ThirdPersonDualGrip;
import com.sgr792.gwo.client.thirdperson.ThirdPersonRenderOwner;
import com.sgr792.gwo.client.thirdperson.ThirdPersonGunPoseTransforms;
import com.sgr792.gwo.client.thirdperson.ThirdPersonAnimationLod;
import com.sgr792.gwo.client.thirdperson.StowedGunRenderContext;
import com.sgr792.gwo.compat.IrisCompat;
import com.sgr792.gwo.content.WeaponContentRegistry;
import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.item.GunData;
import com.sgr792.gwo.modular.ModuleTree;
import com.sgr792.gwo.modular.HybridSightState;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import com.sgr792.gwo.client.render.GwoGeometryBatch;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import java.util.HashMap;
import java.util.Set;
import java.util.function.Function;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

public final class GltfGunRenderer {
    private static final Identifier WHITE_TEXTURE = Identifier.withDefaultNamespace("textures/misc/white.png");
    private static final Matrix4f IDENTITY_MATRIX = new Matrix4f();
    private static boolean modifyScreenRender;
    private static final ThreadLocal<GunRenderObject> RENDER_OBJECT_OVERRIDE = new ThreadLocal<>();
    private static final RootGunCpuRenderer.Support ROOT_GUN_CPU_SUPPORT = new RootGunCpuRenderer.Support() {
        @Override
        public GltfModelCache.Skin skin(GltfModelCache.BakedGltfModel model,
                                        GltfModelCache.NodeMesh nodeMesh) {
            return GltfGunRenderer.skin(model, nodeMesh);
        }

        @Override
        public void renderSkinned(GunRenderContext context, GltfModelCache.NodeMesh nodeMesh,
                                  GltfModelCache.Skin skin, RenderType renderType) {
            renderRootSkinnedNode(context, nodeMesh, skin, renderType);
        }

        @Override
        public boolean hasAnimatedPath(GltfModelCache.BakedGltfModel model, AnimationPose animation,
                                       GltfModelCache.NodeMesh nodeMesh) {
            return GltfGunRenderer.hasAnimatedPath(model, animation, nodeMesh);
        }

        @Override
        public void applyAnimationPath(PoseStack poseStack, GltfModelCache.BakedGltfModel model,
                                       AnimationPose animation, GltfModelCache.NodeMesh nodeMesh) {
            GltfGunRenderer.applyAnimationPath(poseStack, model, animation, nodeMesh);
        }
    };
    private static final ModuleRenderCoordinator.Support MODULE_RENDER_SUPPORT =
            new ModuleRenderCoordinator.Support() {
                @Override
                public Function<String, Matrix4f> rootResolver(GunRenderContext context) {
                    return ModulePoseResolver.moduleRootRenderResolver(context, modifyScreenRender);
                }

                @Override
                public void renderOpaqueNode(ModuleRenderNode node, ModuleRenderPlan plan,
                                             GunRenderContext context,
                                             Function<String, Matrix4f> rootResolver) {
                    renderModuleOpaqueGraphNode(node, plan, context, rootResolver);
                }

                @Override
                public void renderTransparentNode(ModuleRenderNode node, ModuleRenderPlan plan,
                                                  GunRenderContext context,
                                                  Function<String, Matrix4f> rootResolver) {
                    renderModuleTransparentGraphNode(node, plan, context, rootResolver);
                }

                @Override
                public void renderMagnifiedScopeNode(ModuleRenderNode node, ModuleRenderPlan plan,
                                                     GunRenderContext context,
                                                     Function<String, Matrix4f> rootResolver) {
                    renderMagnifiedScopeGraphNode(node, plan, context, rootResolver);
                }
            };
    private static final FirstPersonRenderCoordinator.Support FIRST_PERSON_RENDER_SUPPORT =
            new FirstPersonRenderCoordinator.Support() {
                @Override
                public ScopeStencilRenderer.Target resolveScopeStencilTarget(
                        GunRenderContext context, FirstPersonFrameData frame) {
                    return GltfGunRenderer.resolveScopeStencilTarget(context, frame);
                }

                @Override
                public void renderModuleSpecials(GunRenderSession session, FirstPersonFrameData frame,
                                                 GwoFirstPersonDirectRenderer.DirectFrameScope direct) {
                    renderDirectModuleSpecials(session, frame, direct);
                }

                @Override
                public void renderWeightedModuleTransparents(GunRenderSession session, FirstPersonFrameData frame,
                                                              GwoFirstPersonDirectRenderer.DirectFrameScope direct) {
                    GunRenderContext context = session.renderContext();
                    for (var model : context.renderObject().directFramePlan().weightedModels()) {
                        var instance = model.instance();
                        Matrix4f root = frame.modelRootMatrix(model.modelIndex());
                        ModuleBonePose pose = frame.modulePoseResolved(model.modelIndex())
                                ? (ModuleBonePose) frame.modulePoseData(model.modelIndex())
                                : ModulePoseResolver.moduleAnimationPose(instance.unit(), instance.module(), instance.model(), root, context, modifyScreenRender);
                        direct.barrier();
                        context.poseStack().pushPose();
                        try {
                            context.poseStack().mulPose(root);
                            GunModuleRenderer.renderModuleTransparentNodes(instance.unit(), instance.module(), instance.model(),
                                    instance.visualState(), context, pose, modifyScreenRender, true);
                        } finally { context.poseStack().popPose(); }
                    }
                }

                @Override
                public Function<String, Matrix4f> moduleRootResolver(GunRenderContext context) {
                    return ModulePoseResolver.moduleRootRenderResolver(context, modifyScreenRender);
                }

                @Override
                public void renderMagnifiedScopeNode(ModuleRenderNode node, ModuleRenderPlan plan,
                                                     GunRenderContext context,
                                                     Function<String, Matrix4f> rootResolver) {
                    renderMagnifiedScopeGraphNode(node, plan, context, rootResolver);
                }
            };
    public GltfGunRenderer() {
    }

    public void renderFirstPersonCameraSpace(ItemStack stack, PoseStack poseStack, GwoGeometryBatch buffers,
                                             int packedLight, int packedOverlay) {
        renderGun(stack, ItemDisplayContext.FIRST_PERSON_RIGHT_HAND, poseStack, buffers, packedLight, packedOverlay,
                true, 1.0F);
    }

    public void renderFirstPersonCameraSpace(ItemStack stack, PoseStack poseStack, GwoGeometryBatch buffers,
                                             int packedLight, int packedOverlay, float partialTick) {
        renderGun(stack, ItemDisplayContext.FIRST_PERSON_RIGHT_HAND, poseStack, buffers, packedLight, packedOverlay,
                true, partialTick);
    }

    public void renderByItem(ItemStack stack, ItemDisplayContext context, PoseStack poseStack,
                             GwoGeometryBatch buffers, int packedLight, int packedOverlay) {
        renderGun(stack, context, poseStack, buffers, packedLight, packedOverlay, false, 1.0F);
    }

    private GunAnimationCache.AnimationSet tableIdle;

    void renderWorkbenchTable(ItemStack stack, PoseStack poses, GwoGeometryBatch buffers,
                              int light, int overlay, GunAnimationCache.AnimationSet idle) {
        var previous = tableIdle;
        tableIdle = idle;
        try {
            renderByItem(stack, ItemDisplayContext.FIXED, poses, buffers, light, overlay);
        } finally {
            tableIdle = previous;
        }
    }

    public void renderModifyScreen(ItemStack stack, PoseStack poseStack, GwoGeometryBatch buffers,
                                   int packedLight, int packedOverlay, float partialTick) {
        renderModifyScreen(stack, null, poseStack, buffers, packedLight, packedOverlay, partialTick);
    }

    public void renderModifyScreen(ItemStack stack, GunRenderObject renderObject, PoseStack poseStack,
                                   GwoGeometryBatch buffers, int packedLight, int packedOverlay, float partialTick) {
        renderModifyScreen(stack, renderObject, poseStack, buffers, packedLight, packedOverlay, partialTick, null);
    }

    private RefitPreviewCamera refitPreviewCamera;

    public void renderModifyScreen(ItemStack stack, GunRenderObject renderObject, PoseStack poseStack,
                                   GwoGeometryBatch buffers, int packedLight, int packedOverlay, float partialTick,
                                   RefitPreviewCamera camera) {
        var previousCamera = this.refitPreviewCamera;
        this.refitPreviewCamera = camera;
        boolean previous = this.modifyScreenRender;
        GwoRenderPass previousPass = BufferedGltfModelRenderer.renderPass();
        GunRenderObject previousObject = RENDER_OBJECT_OVERRIDE.get();
        this.modifyScreenRender = true;
        if (renderObject == null) {
            RENDER_OBJECT_OVERRIDE.remove();
        } else {
            RENDER_OBJECT_OVERRIDE.set(renderObject);
        }
        BufferedGltfModelRenderer.setRenderPass(GwoRenderPass.MODIFY_SCREEN);
        try {
            renderGun(stack, ItemDisplayContext.FIXED, poseStack, buffers, packedLight, packedOverlay,
                    false, partialTick);
        } finally {
            this.refitPreviewCamera = previousCamera;
            BufferedGltfModelRenderer.setRenderPass(previousPass);
            if (previousObject == null) {
                RENDER_OBJECT_OVERRIDE.remove();
            } else {
                RENDER_OBJECT_OVERRIDE.set(previousObject);
            }
            this.modifyScreenRender = previous;
        }
    }

    private void renderGun(ItemStack stack, ItemDisplayContext context, PoseStack poseStack,
                           GwoGeometryBatch buffers, int packedLight, int packedOverlay,
                           boolean cameraSpaceFirstPerson, float partialTick) {

            renderGunProfiledWithPassRouting(stack, context, poseStack, buffers, packedLight, packedOverlay,
                    cameraSpaceFirstPerson, partialTick);

    }

    private void renderGunProfiledWithPassRouting(ItemStack stack, ItemDisplayContext context,
                                                  PoseStack poseStack, GwoGeometryBatch buffers,
                                                  int packedLight, int packedOverlay,
                                                  boolean cameraSpaceFirstPerson, float partialTick) {
        if (isFirstPerson(context)) {
            renderGunProfiledWithPass(stack, context, poseStack, buffers, packedLight, packedOverlay,
                    cameraSpaceFirstPerson, partialTick);
            return;
        }
        GwoRenderPass previousPass = BufferedGltfModelRenderer.renderPass();
        BufferedGltfModelRenderer.setRenderPass(
                com.sgr792.gwo.client.render.context.GunDisplayContext.renderPass(
                        context, StowedGunRenderContext.active(), modifyScreenRender));
        try {
            renderGunProfiledWithPass(stack, context, poseStack, buffers, packedLight, packedOverlay,
                    cameraSpaceFirstPerson, partialTick);
        } finally {
            BufferedGltfModelRenderer.setRenderPass(previousPass);
        }
    }

    private void renderGunProfiledWithPass(ItemStack stack, ItemDisplayContext context, PoseStack poseStack,
                                           GwoGeometryBatch buffers, int packedLight, int packedOverlay,
                                           boolean cameraSpaceFirstPerson, float partialTick) {
        var definition = WeaponContentRegistry.get(GunData.contentId(stack));
        String moduleId = GunData.moduleId(stack);
        if (definition != null && moduleId != null && !moduleId.isBlank()) {
            GunDefinition.ModuleDefinition module = definition.moduleTree().modules().get(moduleId);
            Identifier iconTexture = module == null || module.iconTexture() == null
                    ? WHITE_TEXTURE
                    : module.iconTexture();
            renderFlatIcon(iconTexture, poseStack, buffers, packedLight, packedOverlay);
            return;
        }
        if (definition == null || definition.gltfModel() == null) {
            return;
        }

        Identifier texture = definition.gltfTexture() == null ? WHITE_TEXTURE : definition.gltfTexture();
        if (!isWorldDisplayContext(context)) {
            Identifier iconTexture = definition.iconTexture() == null ? texture : definition.iconTexture();
            renderFlatIcon(iconTexture, poseStack, buffers, packedLight, packedOverlay);
            return;
        }

        if (isFirstPerson(context)) {
            if (!GwoRenderWarmup.allowFirstPersonRender(stack)) return;
        }

        // A newly visible item frame can contain a large model unrelated to the held gun.
        // Show its item icon while the existing background decoder prepares the geometry.
        var model = !isFirstPerson(context)
                ? GltfModelCache.getGunIfReady(definition.gltfModel())
                : GltfModelCache.getGun(definition.gltfModel());
        if (model == null || model.isEmpty()) {
            Identifier iconTexture = definition.iconTexture() == null ? texture : definition.iconTexture();
            renderFlatIcon(iconTexture, poseStack, buffers, packedLight, packedOverlay);
            return;
        }

        boolean table = tableIdle != null && context == ItemDisplayContext.FIXED;
        GunRenderObject overrideObject = RENDER_OBJECT_OVERRIDE.get();
        boolean firstPerson = isFirstPerson(context);
        GunAnimationCache.AnimationSet animationSet = firstPerson ? animationSet(model, definition)
                : table ? tableIdle : StaticGunDisplay.animations(model, definition, modifyScreenRender);
        if (!firstPerson && (animationSet == null || (overrideObject == null &&
                !StaticGunDisplay.assembliesReady(model, definition, ClientModuleTreeCache.get(stack))))) {
            renderFlatIcon(definition.iconTexture() == null ? texture : definition.iconTexture(),
                    poseStack, buffers, packedLight, packedOverlay);
            return;
        }
        if (firstPerson) {
            try (var firstPersonContext = FirstPersonRenderContext.create(stack, definition, model, animationSet,
                    texture, context, poseStack, buffers, packedLight, packedOverlay, partialTick)) {
                drawSession(firstPersonContext.session(), null, cameraSpaceFirstPerson);
            }
            return;
        }

        AnimationPose animation;
        JmeBonePoseSampler poseSampler;
        if (!modifyScreenRender && isThirdPerson(context) && ThirdPersonRenderOwner.currentEntity() != null) {
            animation = animationPose(stack, model, definition, context, animationSet);
            poseSampler = createPoseSampler(stack, model, animation);
        } else {
            var view = table ? StaticGunDisplay.View.TABLE : modifyScreenRender
                    ? StaticGunDisplay.View.PREVIEW : StaticGunDisplay.View.WORLD;
            var fixed = StaticGunDisplay.of(model, definition).pose(view, model, () -> table
                    ? com.sgr792.gwo.client.animation.GunFormDisplayPose.workbench(model, definition, animationSet)
                    : animationPose(stack, model, definition, context, animationSet));
            animation = fixed.animation();
            poseSampler = fixed.sampler();
        }
        boolean useOverrideObject = overrideObject != null
                && overrideObject.definition() == definition
                && overrideObject.model() == model;
        ThirdPersonGunRenderState thirdPersonState = isThirdPerson(context)
                ? ThirdPersonGunRenderState.of(ThirdPersonRenderOwner.current(), stack, definition,
                partialTick, model, texture)
                : null;
        ClientModuleTreeCache.Snapshot moduleSnapshot = useOverrideObject ? overrideObject.moduleSnapshot()
                : thirdPersonState != null ? thirdPersonState.moduleSnapshot()
                : ClientModuleTreeCache.get(stack);
        GunRenderObject renderObject = useOverrideObject ? overrideObject
                : thirdPersonState != null ? thirdPersonState.renderObject()
                : GunRenderObjectCache.get(definition, moduleSnapshot, model, texture, "non_first_person", () -> {});
        GunRenderStatusCache statusCache = statusCache(renderObject.modularModel().boneIndex(), poseSampler);
        ModuleRenderPlan moduleRenderPlan = renderObject.moduleRenderPlan();
        FirstPersonGunRenderContext graphContext = renderObject.firstPersonGunContext();
        GunRenderContext renderContext = new GunRenderContext(stack, definition, model, context, animation,
                animationSet, poseSampler, texture, statusCache, renderObject, renderObject.visualState(),
                renderObject.slotVisibilityState(),
                graphContext,
                new HashMap<>(), moduleSnapshot,
                moduleRenderPlan, poseStack, buffers, packedLight, packedOverlay, partialTick);
        GunRenderSession renderSession = GunRenderSession.of(stack, definition, texture, model, animationSet,
                null, null, animation, poseSampler, statusCache, moduleSnapshot, moduleRenderPlan, graphContext,
                renderContext);
        drawSession(renderSession, thirdPersonState, cameraSpaceFirstPerson);
    }

    private void drawSession(GunRenderSession renderSession, ThirdPersonGunRenderState thirdPersonState,
                             boolean cameraSpaceFirstPerson) {
        PoseStack poseStack = renderSession.renderContext().poseStack();
        poseStack.pushPose();
        try {
            applyViewTransforms(renderSession, thirdPersonState, cameraSpaceFirstPerson);
            submitRenderPasses(renderSession, thirdPersonState);
        } finally {
            poseStack.popPose();
        }
    }

    private void applyViewTransforms(GunRenderSession renderSession, ThirdPersonGunRenderState thirdPersonState,
                                     boolean cameraSpaceFirstPerson) {
        GunRenderContext renderContext = renderSession.renderContext();
        PoseStack poseStack = renderContext.poseStack();
        ItemDisplayContext context = renderContext.displayContext();
        float partialTick = renderContext.partialTick();
        GunDefinition definition = renderSession.definition();
        ItemStack stack = renderSession.stack();
        JmeBonePoseSampler poseSampler = renderSession.poseSampler();
        boolean stowed = StowedGunRenderContext.active();
        boolean cameraAnchor = !stowed && GunCameraRig.enabled(renderSession.definition(), context);
        boolean strictFirstPersonCameraAnchor = isFirstPerson(context) && (cameraSpaceFirstPerson || cameraAnchor);
        // View-space procedural motion is fully resolved before any content/model transform.
        // Changing gltf_scale can no longer change walk bob, jump inertia, sway or sprint bob.
        if (isFirstPerson(context)) {
            var reference = definition.aimReference();
            GunWeaponStatus status = GunWeaponStatus.INSTANCE;
            float ironOffset = reference.enabled() ? reference.ironSightDepthOffset() : 0.0F;
            if (ironOffset != 0.0F || status.opticDepthOffset() != 0.0F) {
                float depth = WeaponAimReference.sightDepth(ironOffset, status.opticDepthOffset(),
                        status.opticAimProgress(partialTick), status.activeSightId(), status.reticleNode());
                poseStack.translate(0.0F, 0.0F, -depth);
            }
            boolean aiming = isAimingGun(renderSession.stack());
            GlobalGunAnimationHandler.INSTANCE.applyPre(poseStack, partialTick,
                    Minecraft.getInstance().player, aiming);
        }
        if (!strictFirstPersonCameraAnchor && !modifyScreenRender) {
            if (stowed) {
                applyStowedDisplayTransform(poseStack,
                        renderSession.definition().offhandStowed().modelRoll());
            } else {
                applyDisplayTransform(poseStack, context, renderSession.definition().coordinateSystem());
            }
        }
        GunCoordinateTransforms.apply(poseStack, renderSession.definition().coordinateSystem(),
                renderSession.definition().modelForwardAxis(),
                strictFirstPersonCameraAnchor);
        if (!stowed && (!cameraAnchor || strictFirstPersonCameraAnchor)) {
            applyContentDisplayTransform(poseStack, renderSession.definition(), context, modifyScreenRender);
            applyThirdPersonProceduralPose(poseStack, thirdPersonState, context);
        }
        float[] translation = renderSession.definition().gltfTranslation();
        float[] rotation = renderSession.definition().gltfRotation();
        poseStack.translate(translation[0], translation[1], translation[2]);
        poseStack.rotate(new Quaternionf().rotationXYZ(
                (float) Math.toRadians(rotation[0]),
                (float) Math.toRadians(rotation[1]),
                (float) Math.toRadians(rotation[2])));
        poseStack.scale(renderSession.definition().gltfScale(), renderSession.definition().gltfScale(), renderSession.definition().gltfScale());
        if (stowed) {
            applyStowedAnchorTransform(poseStack, renderSession.renderContext(),
                    renderSession.renderContext().poseSampler());
        } else {
            applyAnchorTransform(poseStack, renderSession.renderContext(), renderSession.renderContext().poseSampler());
        }
        if (cameraAnchor && !strictFirstPersonCameraAnchor) {
            applyContentDisplayTransform(poseStack, renderSession.definition(), context, modifyScreenRender);
            applyThirdPersonProceduralPose(poseStack, thirdPersonState, context);
        }
        if ((isThirdPerson(context) || stowed) && !modifyScreenRender) {
            var grip = ThirdPersonDualGrip.current(stack);
            if (grip != null) grip.apply(poseSampler, poseStack.last().pose());
        }
        if (modifyScreenRender && this.refitPreviewCamera != null) {
            this.refitPreviewCamera.apply(renderSession.renderContext());
        }
        if (isFirstPerson(context)) {
            float gltfScale = Math.max(1.0E-6F, Math.abs(renderSession.definition().gltfScale()));
            float postTranslationCompensation = 1.0F / gltfScale;
            boolean aiming = isAimingGun(renderSession.stack());
            GlobalGunAnimationHandler.INSTANCE.applyPost(poseStack, partialTick,
                    Minecraft.getInstance().player, aiming, renderSession.definition(),
                    postTranslationCompensation);
            // Build the complete ordinary ADS pose first, including camera/reticle alignment and
            // procedural post transforms. Canted aim then tilts that resolved aiming state as one
            // unit; it must never rotate an idle-space or partially aligned weapon matrix.
            CantedAimViewTransform.apply(poseStack, renderSession.definition(), partialTick,
                    GunWeaponStatus.INSTANCE.isOpticAiming(),
                    FirstPersonSightAlignment.cantedAimPivot(renderSession.renderContext()));
            GunWeaponStatus.INSTANCE.updateVisualFirstPersonGunPosition(
                    poseStack.last().pose().getTranslation(new Vector3f()));
            GunCameraSystem.applyModelRecoil(poseStack, renderSession.definition());
            GunOpticalRenderer.captureActiveProjectedReticle(renderSession);
        }
    }

    private static void submitRenderPasses(GunRenderSession renderSession, ThirdPersonGunRenderState thirdPersonState) {
        FirstPersonFrameData directFrame = null;
        GroundWeaponPlacement.apply(renderSession.renderContext());
        if (renderSession.firstPerson()) {
            renderSession.firstPersonContext().recordFirstPersonParts();
            directFrame = prepareDirectFrameData(renderSession);
        }

        try (var heat = com.sgr792.gwo.client.render.fx.WeaponHeatEffects.begin(
                renderSession.renderContext(), renderSession.firstPerson()
                        ? com.sgr792.gwo.client.render.fx.WeaponHeatEffects.localOwner()
                        : thirdPersonState == null || modifyScreenRender ? null : thirdPersonState.ownerId())) {
            if (renderSession.firstPerson()) {
                FirstPersonRenderCoordinator.render(renderSession, directFrame, FIRST_PERSON_RENDER_SUPPORT);
                return;
            }
            renderBufferedScene(renderSession, thirdPersonState);
        }
    }

    private static void renderBufferedScene(GunRenderSession renderSession, ThirdPersonGunRenderState thirdPersonState) {
        RenderCommandQueue commandQueue = renderSession.graphContext() == null
                ? new RenderCommandQueue()
                : renderSession.graphContext().commandQueue();
        RenderFramePipeline.execute(new RenderFramePipeline.Tasks() {
            @Override
            public void beginFrame() {
                commandQueue.beginFrame();
            }

            @Override
            public void collectRenderCommands() {
                PoseFrameView.Lease frameLease = renderSession.poseViewLease();
                FirstPersonRenderCommandCollector.collect(commandQueue, renderSession.graphContext(), frameLease,
                        false, false,
                        ignored -> renderModel(renderSession.renderContext()),
                        ignored -> renderModulesOpaque(renderSession.renderContext()),
                        ignored -> {}, ignored -> {},
                        ignored -> renderTransparentNodes(renderSession.renderContext()),
                        ignored -> renderModulesTransparent(renderSession.renderContext()),
                        ignored -> renderBufferedEffects(renderSession, thirdPersonState));
            }

            @Override
            public void renderOpaque() {
                commandQueue.execute(RenderCommandPass.OPAQUE);
            }

            @Override
            public void renderTransparent() {
                commandQueue.execute(RenderCommandPass.TRANSPARENT);
            }

            @Override
            public void renderFx() {
                commandQueue.execute(RenderCommandPass.FX);
            }

            @Override
            public void endFrame() {
                commandQueue.endFrame();
            }
        });
    }

    private static void renderBufferedEffects(GunRenderSession renderSession, ThirdPersonGunRenderState thirdPersonState) {
        if (isThirdPerson(renderSession.renderContext().displayContext()) && !modifyScreenRender) {
            com.sgr792.gwo.client.render.fx.WeaponHeatRenderer.render(renderSession.renderContext(),
                    renderSession.renderContext().poseStack().last().pose(),
                    thirdPersonState == null ? null : thirdPersonState.ownerId());
            LaserModuleRenderer.captureThirdPerson(renderSession,
                    thirdPersonState == null ? null : thirdPersonState.ownerId());
            com.sgr792.gwo.client.render.fx.FlashlightModuleRenderer.captureThirdPerson(renderSession,
                    thirdPersonState == null ? null : thirdPersonState.ownerId());
        }
        renderThirdPersonMuzzleFlash(renderSession.renderContext(), thirdPersonState);
    }

    private static void renderDirectModuleSpecials(GunRenderSession session,
                                                   FirstPersonFrameData frame,
                                                   GwoFirstPersonDirectRenderer.DirectFrameScope direct) {
        if (session == null || frame == null || session.moduleRenderPlan() == null) return;
        GunRenderContext context = session.renderContext();
        for (DirectFramePlan.ModelPlan modelPlan : context.renderObject().directFramePlan().specialModels()) {
            int modelIndex = modelPlan.modelIndex();
            ModuleRenderInstance instance = modelPlan.instance();
            if (!instance.model().hasNativePose() && !DeformableModuleRenderer.meshes(instance.model()).isEmpty()) {
                Matrix4f springRoot = frame.modelRootMatrix(modelIndex);
                ModuleBonePose springPose = frame.modulePoseResolved(modelIndex)
                    ? (ModuleBonePose) frame.modulePoseData(modelIndex)
                    : ModulePoseResolver.moduleAnimationPose(instance.unit(), instance.module(), instance.model(), springRoot, context, modifyScreenRender);
                direct.barrier();
                context.poseStack().pushPose();
                try {
                    context.poseStack().mulPose(springRoot);
                    DeformableModuleRenderer.render(instance, context, springPose, modifyScreenRender);
                } finally { context.poseStack().popPose(); }
            }
            if (!modelPlan.playerAvatar()) continue;
            Matrix4f graphPose = frame.modelRootMatrix(modelIndex);
            ModuleBonePose bonePose = frame.modulePoseResolved(modelIndex)
                    ? (ModuleBonePose) frame.modulePoseData(modelIndex)
                    : ModulePoseResolver.moduleAnimationPose(instance.unit(), instance.module(), instance.model(), graphPose, context, modifyScreenRender);
            GltfRenderMaterial avatar = GltfRenderMaterial.of(PlayerAvatarSkinCache.texture(instance.module()))
                    .withoutReflectiveMaps().withTransparency(1.0F, true, true, true);
            direct.renderSpecial(CompiledWeaponScene.SpecialKind.PLAYER_AVATAR, modelIndex, avatar);
            direct.barrier();
            context.poseStack().pushPose();
            try {
                context.poseStack().mulPose(graphPose);
                PlayerAvatarRenderer.renderName(instance.module(), instance.model(), context, bonePose);
            } finally {
                context.poseStack().popPose();
            }
        }
    }

    private static void renderThirdPersonMuzzleFlash(GunRenderContext renderContext,
                                                     ThirdPersonGunRenderState thirdPersonState) {
        if (!isThirdPerson(renderContext.displayContext()) || modifyScreenRender) return;
        if (renderContext.definition().dualWield()) {
            ThirdPersonMuzzleFlashRenderer.renderDual(thirdPersonState == null ? null : thirdPersonState.ownerId(),
                    renderContext.stack(), renderContext.definition(), renderContext.poseSampler(),
                    renderContext.firstPersonGunContext(), renderContext.poseStack().last().pose(), renderContext.buffers());
            return;
        }
        MuzzleEffectResolver.MuzzleEffect effect = MuzzleEffectResolver.resolve(
                renderContext.stack(), renderContext.definition(), renderContext.poseSampler(),
                renderContext.firstPersonGunContext(), renderContext.poseStack().last().pose(),
                thirdPersonState == null ? null : thirdPersonState.muzzleModifierState());
        if (effect.rawPose() == null) {
            ThirdPersonMuzzleFlashRenderer.discardPending(
                    thirdPersonState == null ? null : thirdPersonState.ownerId(), renderContext.stack());
            return;
        }
        ThirdPersonMuzzleFlashRenderer.render(thirdPersonState == null ? null : thirdPersonState.ownerId(),
                renderContext.stack(), effect, renderContext.buffers(), renderContext.definition());
    }

    private static void applyThirdPersonProceduralPose(PoseStack poseStack,
                                                       ThirdPersonGunRenderState thirdPersonState,
                                                       ItemDisplayContext context) {
        if (context != ItemDisplayContext.THIRD_PERSON_RIGHT_HAND
                && context != ItemDisplayContext.THIRD_PERSON_LEFT_HAND) {
            return;
        }
        if (thirdPersonState == null || !thirdPersonState.active()) {
            return;
        }
        ThirdPersonGunPoseTransforms.applyAbsolute(poseStack, thirdPersonState.definition(),
                thirdPersonState.poseProgress());
    }

    private static boolean isAimingGun(ItemStack stack) {
        Minecraft minecraft = Minecraft.getInstance();
        return minecraft.player != null
                && GunWeaponStatus.INSTANCE.isAiming()
                && ItemStack.isSameItemSameComponents(minecraft.player.getMainHandItem(), stack);
    }

    private static GunAnimationCache.AnimationSet animationSet(GltfModelCache.BakedGltfModel model, GunDefinition definition) {
        return GunAnimationSetCache.resolve(model, definition);
    }

    private static AnimationPose animationPose(ItemStack stack, GltfModelCache.BakedGltfModel model,
                                               GunDefinition definition, ItemDisplayContext context,
                                               GunAnimationCache.AnimationSet animationSet) {
        boolean stowed = StowedGunRenderContext.active();
        if (GunRenderPoseMode.usesStaticDisplayPose(context, modifyScreenRender, stowed)) {
            if (modifyScreenRender) return com.sgr792.gwo.client.animation.GunFormDisplayPose.preview(model, definition, animationSet);
            return com.sgr792.gwo.client.animation.GunFormDisplayPose.create(model, definition, animationSet);
        }
        if (GunRenderPoseMode.usesStaticThirdPersonBase(context)) {
            return com.sgr792.gwo.client.animation.GunFormDisplayPose.create(model, definition, animationSet);
        }
        if (!isFirstPerson(context)) {
            return AnimationPose.resolve(() -> stack, model, definition, context, animationSet);
        }
        String baseState = "idle";
        GunAnimationCache.Clip clip = animationSet.clip(definition.animationClip(baseState));
        return new AnimationPose(model, clip, GunAnimationStateMachine.worldSeconds());
    }

    private static JmeBonePoseSampler createPoseSampler(ItemStack stack, GltfModelCache.BakedGltfModel model,
                                                         AnimationPose animation) {
        boolean paired = ThirdPersonDualGrip.current(stack) != null;
        boolean stowedPair = paired && StowedGunRenderContext.active();
        String part = stowedPair ? "stowed_dual_receiver" : paired ? "held_dual_receiver" : "receiver";
        return ThirdPersonAnimationLod.sampler(part, ThirdPersonRenderOwner.currentEntity(),
                GunData.identityId(stack), model, animation);
    }

    private static GunRenderStatusCache statusCache(BoneIndexTable boneIndex,
                                                    JmeBonePoseSampler sampler) {
        return GunRenderStatusCache.fromSampler(boneIndex, sampler);
    }

    public static void sampleFirstPersonCamera(ItemStack stack) {
        sampleFirstPersonCamera(stack, 1.0F);
    }

    public static void sampleFirstPersonCamera(ItemStack stack, float partialTick) {
        GunCameraAnimationHandler.INSTANCE.clear();
        GunWeaponStatus.INSTANCE.clearCameraSample();
        if (!Minecraft.getInstance().options.getCameraType().isFirstPerson()) {
            return;
        }
        // Camera.setup also samples here, independently of RenderFrame.Pre.
        // Both entry points must follow the hand renderer's outgoing holster owner.
        if (GunDrawHolsterHandler.INSTANCE.shouldRenderLockedStack()) {
            stack = GunDrawHolsterHandler.INSTANCE.renderLockedStack();
        } else if (GunDrawHolsterHandler.INSTANCE.hasPendingDraw()) {
            // The incoming gun has not acquired the animation clock yet. Camera sampling
            // must not bind it ahead of the draw event that performs the handoff.
            return;
        }
        var definition = WeaponContentRegistry.get(GunData.contentId(stack));
        if (definition == null || definition.gltfModel() == null) {
            return;
        }
        if (!GwoRenderWarmup.allowFirstPersonRender(stack)) {
            return;
        }
        var model = GltfModelCache.getGun(definition.gltfModel());
        if (model.isEmpty()) {
            return;
        }
        GunAnimationCache.AnimationSet animationSet = animationSet(model, definition);
        try (var view = FirstPersonRenderContext.poseFrame(stack, definition, model, animationSet,
                definition.gltfTexture() == null ? WHITE_TEXTURE : definition.gltfTexture(), partialTick)) {
            JmeBonePoseSampler sampler = view.poseSampler();
            FirstPersonGunRenderContext graphContext = view.owner().firstPersonGunContext();
            GunCameraRig.CameraSample camera = GunCameraRig.sample(graphContext, sampler,
                    definition.firstPersonTransform(), definition.cameraSettings().cameraPositionScale());
            GunCameraAnimationHandler.INSTANCE.setRadians(camera.pitch(), camera.yaw(), camera.roll());
            GunWeaponStatus.INSTANCE.updateCamera(GunData.contentId(stack), camera.nodeName(), camera.localOffset(),
                    isAimingGun(stack) ? 1.0F : 0.0F, definition.cameraSettings().cameraPositionMax());
            updateMuzzleStatus(definition, sampler, graphContext);
        }
    }

    public static void clearFirstPersonPoseFrame() {
        if (com.mojang.blaze3d.systems.RenderSystem.isOnRenderThread()) StaticGunDisplay.clear();
        else net.minecraft.client.Minecraft.getInstance().execute(StaticGunDisplay::clear);
        FirstPersonRenderContext.clearFrame();
        GunRenderObjectCache.clear();
        ModuleRenderPlanCache.clear();
        GunBoneVisibilityPolicy.clearModelCache();
        GroundWeaponPlacement.clear();
        MagnifiedScopePostRenderer.clearGeometryCache();
        ModuleAmmoRenderer.clear();
        RootAmmoRenderer.clear();
        FirstPersonSightAlignment.clearCalibration();
    }

    /**
     * Drops only the generation-private animated pose after a finite action ends. Static model,
     * module and optical calibration caches remain valid; the next render resamples the current
     * ADS graph instead of retaining a persistent sampler initialized from the action tail.
     */
    public static void invalidateFirstPersonDynamicPose() {
        FirstPersonRenderContext.clearFrame();
        FirstPersonSightAlignment.invalidateDynamicPose();
    }

    private static void updateMuzzleStatus(GunDefinition definition, JmeBonePoseSampler sampler,
                                           FirstPersonGunRenderContext graphContext) {
        String configured = definition.skeleton().muzzleBone();
        var marker = com.sgr792.gwo.client.render.context.RenderGraphMarkerResolver.resolveModuleFirst(
                graphContext, sampler, configured, null, true);
        if (marker == null) return;
        Vector3f position = marker.matrix().getTranslation(new Vector3f());
        GunWeaponStatus.INSTANCE.updateMuzzle(position);
    }

    private static void renderModel(GunRenderContext renderContext) {
        GltfRenderDispatch.dispatchMain(new GltfRenderDispatch.MainDriver() {
            @Override public boolean renderBuffered() { return tryRenderBufferedModelUbo(renderContext); }
            @Override public boolean strictRuntimeOnly() { return strictBoneRuntimeModel(renderContext.model()); }
            @Override public void renderCpuFallback() { renderModelCpuFallback(renderContext); }
        });
        renderRootCartridges(renderContext);
    }

    /** Draws complete cartridges on ammo markers owned directly by the receiver/root gun. */
    private static void renderRootCartridges(GunRenderContext renderContext) {
        RootAmmoRenderer.render(renderContext, visualAmmo -> {
            VisibilityContext visibility = new VisibilityContext(
                    renderContext.definition().animationVisibility(), renderContext.definition().gunBoneVisibility(),
                    GunBoneVisibilityPolicy.occupiedSlots(renderContext.moduleSnapshot()), renderContext.slotVisibilityState(),
                    renderContext.model(), null, visualAmmo.ammo(), renderContext.pose(), renderContext.poseSampler(),
                    renderContext.visibilityCache(), isFirstPerson(renderContext.displayContext()),
                        com.sgr792.gwo.client.runtime.ReloadMagazineVisual.resolve(renderContext.stack(), renderContext.firstPerson()));
            return slot -> GunBoneVisibilityPolicy.hiddenRootCartridgeSlot(slot, visibility, renderContext);
        });
    }

    private static void renderModelCpuFallback(GunRenderContext renderContext) {
        RootGunCpuRenderer.render(renderContext, ROOT_GUN_CPU_SUPPORT);
    }

    private static void renderRootSkinnedNode(GunRenderContext context,
                                              GltfModelCache.NodeMesh nodeMesh,
                                              GltfModelCache.Skin skin,
                                              RenderType renderType) {
        GunCpuSkinRenderer.renderSkinnedTriangles(context.moduleSnapshot(), GunBoneVisibilityPolicy.renderAmmo(context.stack()), nodeMesh, context.model(),
                context.definition(), skin, context.pose(), context.poseSampler(), context.displayContext(),
                context.visibilityCache(), context.poseStack(), context.buffers(), context.packedLight(),
                context.packedOverlay(), renderType,
                com.sgr792.gwo.client.runtime.ReloadMagazineVisual.resolve(context.stack(), context.firstPerson()));
    }

    private static boolean tryRenderBufferedModelUbo(GunRenderContext renderContext) {
        GltfModelCache.BakedGltfModel model = renderContext.model();
        GunDefinition definition = renderContext.definition();
        if (model.hasNativePose()) return tryRenderBufferedBoneModel(renderContext);
        GltfModelCache.Skin skin = model.skin(0);
        boolean rigid = definition.animationVisibility() != null
                && definition.animationVisibility().rigidBoneRendering();
        return GltfRenderDispatch.dispatchBuffered(model.boneMeshModel() != null, rigid, skin != null,
                () -> tryRenderBufferedBoneModel(renderContext),
                () -> tryRenderBufferedSkinModel(renderContext, skin));
    }

    private static boolean tryRenderBufferedBoneModel(GunRenderContext renderContext) {
        ItemStack stack = renderContext.stack();
        GltfModelCache.BakedGltfModel model = renderContext.model();
        GunDefinition definition = renderContext.definition();
        AnimationPose animation = renderContext.pose();
        JmeBonePoseSampler sampler = renderContext.poseSampler();
        GltfRenderMaterial material = GunRenderMaterialResolver.resolve(
                renderContext, IrisCompat.isShaderPackInUse());
        int ammo = GunBoneVisibilityPolicy.renderAmmo(stack);
        VisibilityContext visibility = new VisibilityContext(
                definition.animationVisibility(), definition.gunBoneVisibility(),
                GunBoneVisibilityPolicy.occupiedSlots(renderContext.moduleSnapshot()),
                renderContext.slotVisibilityState(), model, model.skin(0), ammo, animation, sampler,
                renderContext.visibilityCache(), isFirstPerson(renderContext.displayContext()),
                        com.sgr792.gwo.client.runtime.ReloadMagazineVisual.resolve(renderContext.stack(), renderContext.firstPerson()));
        return RootGunGpuRenderer.renderBone(renderContext, material,
                (boneName, meshName) -> !GunBoneVisibilityPolicy.hiddenBone(boneName, visibility)
                        && !renderContext.visualState().transparent(boneName, meshName));
    }

    private static boolean tryRenderBufferedSkinModel(GunRenderContext renderContext, GltfModelCache.Skin skin) {
        GltfModelCache.BakedGltfModel model = renderContext.model();
        GunDefinition definition = renderContext.definition();
        AnimationPose animation = renderContext.pose();
        JmeBonePoseSampler sampler = renderContext.poseSampler();
        GltfRenderMaterial material = GunRenderMaterialResolver.resolve(
                renderContext, IrisCompat.isShaderPackInUse());
        int ammo = GunBoneVisibilityPolicy.renderAmmo(renderContext.stack());
        VisibilityContext visibility = new VisibilityContext(
                definition.animationVisibility(), definition.gunBoneVisibility(),
                GunBoneVisibilityPolicy.occupiedSlots(renderContext.moduleSnapshot()),
                renderContext.slotVisibilityState(), model, skin, ammo, animation, sampler,
                renderContext.visibilityCache(), isFirstPerson(renderContext.displayContext()),
                        com.sgr792.gwo.client.runtime.ReloadMagazineVisual.resolve(renderContext.stack(), renderContext.firstPerson()));
        BufferedGltfModelRenderer.RuntimeStatusProvider statusProvider =
                joint -> joint < 0 || joint >= skin.joints().size()
                        ? null
                        : renderContext.statusCache().status(skin.joints().get(joint));
        return RootGunGpuRenderer.renderSkin(renderContext, material, skin, statusProvider,
                joint -> !GunBoneVisibilityPolicy.hiddenSection(joint, skin, visibility));
    }

    private static void renderTransparentNodes(GunRenderContext renderContext) {
        if (!renderContext.visualState().hasTransparentNodes()) return;
        GltfModelCache.BakedGltfModel model = renderContext.model();
        if (model == null) return;
        if (model.boneMeshModel() == null) {
            renderFallbackTransparentNodes(renderContext);
            return;
        }
        VisibilityContext visibility = visibilityContext(renderContext);
        GunTransparentNodeRenderer.render(renderContext, IrisCompat.isShaderPackInUse(),
                boneName -> GunBoneVisibilityPolicy.hiddenBone(boneName, visibility));
    }

    private static void renderFallbackTransparentNodes(GunRenderContext renderContext) {
        GltfModelCache.BakedGltfModel model = renderContext.model();
        AnimationPose animation = renderContext.pose();
        for (GunVisualState.TransparentEntry entry : renderContext.visualState().transparentEntries()) {
            GltfRenderMaterial material = entry.material(IrisCompat.isShaderPackInUse());
            if (material == null) continue;
            RenderType renderType = RenderTypes.entityTranslucent(material.diffuse());
            for (GltfModelCache.NodeMesh nodeMesh : model.nodeMeshes()) {
                if (!entry.matches(nodeMesh.nodeName(), nodeMesh.nodeName())) continue;
                GltfModelCache.Skin skin = skin(model, nodeMesh);
                if (skin != null) {
                    GunCpuSkinRenderer.renderSkinnedTriangles(renderContext.moduleSnapshot(), GunBoneVisibilityPolicy.renderAmmo(renderContext.stack()), nodeMesh, model,
                            renderContext.definition(), skin, animation,
                            renderContext.poseSampler(), renderContext.displayContext(),
                            renderContext.visibilityCache(), renderContext.poseStack(), renderContext.buffers(),
                            renderContext.packedLight(), renderContext.packedOverlay(), renderType,
                            com.sgr792.gwo.client.runtime.ReloadMagazineVisual.resolve(
                                    renderContext.stack(), renderContext.firstPerson()));
                    continue;
                }
                boolean animated = animation != null && hasAnimatedPath(model, animation, nodeMesh);
                if (animated) {
                    renderContext.poseStack().pushPose();
                    applyAnimationPath(renderContext.poseStack(), model, animation, nodeMesh);
                }
                GltfCpuTriangleRenderer.render(nodeMesh.triangles(), renderType,
                        renderContext.poseStack(), renderContext.buffers(),
                        renderContext.packedLight(), renderContext.packedOverlay());
                if (animated) renderContext.poseStack().popPose();
            }
        }
    }

    private static VisibilityContext visibilityContext(GunRenderContext renderContext) {
        ItemStack stack = renderContext.stack();
        GltfModelCache.BakedGltfModel model = renderContext.model();
        GunDefinition definition = renderContext.definition();
        return new VisibilityContext(
                definition.animationVisibility(), definition.gunBoneVisibility(),
                GunBoneVisibilityPolicy.occupiedSlots(renderContext.moduleSnapshot()),
                renderContext.slotVisibilityState(),
                model, model.skin(0), GunBoneVisibilityPolicy.renderAmmo(stack), renderContext.pose(), renderContext.poseSampler(),
                renderContext.visibilityCache(), isFirstPerson(renderContext.displayContext()),
                        com.sgr792.gwo.client.runtime.ReloadMagazineVisual.resolve(renderContext.stack(), renderContext.firstPerson()));
    }

    public static void clearScopeStencilAttachmentsOnRenderThread() {
        ScopeStencilRenderer.clearAttachmentsOnRenderThread();
    }

    /**
     * Publishes the complete dynamic half of the compiled scene without creating render commands.
     * This is called only by the mutually exclusive DIRECT first-person route.
     */
    private static FirstPersonFrameData prepareDirectFrameData(GunRenderSession session) {
        if (session == null || !session.firstPerson() || session.renderContext() == null) return null;
        GunRenderContext context = session.renderContext();
        GunRenderObject renderObject = context.renderObject();
        CompiledWeaponScene scene = renderObject == null ? CompiledWeaponScene.EMPTY
                : renderObject.compiledWeaponScene();
        if (scene.empty()) return null;
        DirectFramePlan directPlan = renderObject.directFramePlan();
        VisualAmmoState visualAmmo = VisualAmmoState.resolve(context.stack());
        Set<String> occupiedSlots = directPlan.occupiedSlots();
        var reloadMagazineVisual = com.sgr792.gwo.client.runtime.ReloadMagazineVisual.resolve(context.stack(), context.firstPerson());
        float aimProgress = GunCameraSystem.renderedAimProgress(context.partialTick());

        FirstPersonFrameData frame = scene.frameData();
        frame.begin(context.poseStack().last().pose(),
                GunWeaponStatus.INSTANCE.poseStructuralStateGeneration(), context.packedLight(),
                visualAmmo, occupiedSlots, aimProgress);
        VisibilityContext receiverVisibility = new VisibilityContext(
                context.definition().animationVisibility(), context.definition().gunBoneVisibility(),
                occupiedSlots, context.slotVisibilityState(), context.model(), context.model().skin(0),
                visualAmmo.ammo(), context.pose(), context.poseSampler(), context.visibilityCache(), true,
                    reloadMagazineVisual);
        CompiledWeaponScene.ModelDescriptor[] models = scene.models();
        if (models.length == 0 || models[0].source() != CompiledWeaponScene.SourceKind.RECEIVER) return null;

        CompiledWeaponScene.ModelDescriptor receiver = models[0];
        frame.setModelRoot(receiver.index(), IDENTITY_MATRIX);
        if (receiver.model().hasNativePose()) {
            frame.setNativePose(receiver.index(), context.statusCache()::nativePose,
                    (bone, mesh) -> !GunBoneVisibilityPolicy.hiddenBone(bone, receiverVisibility));
        } else for (int local : receiver.modularModel().compiledModel().rigidPaletteBones()) {
            String boneName = receiver.modularModel().boneIndex().name(local);
            RuntimeBoneRenderStatus status = context.statusCache().status(local);
            GltfModelCache.NodeInfo bindNode = status == null ? receiver.model().nodeInfo(boneName) : null;
            Matrix4f matrix = status != null ? status.global()
                    : bindNode == null ? IDENTITY_MATRIX : bindNode.globalTransform();
            boolean visible = status != null && status.visible()
                    && !GunBoneVisibilityPolicy.hiddenBone(boneName, receiverVisibility);
            frame.setBone(receiver.boneBase() + local, matrix, visible);
        }
        collectDirectRootCartridges(frame, receiver.index(), context, receiverVisibility, visualAmmo);

        ModuleRenderPlan plan = session.moduleRenderPlan();
        Function<String, Matrix4f> rootResolver = ModulePoseResolver.moduleRootRenderResolver(context, modifyScreenRender);
        for (int modelIndex = 1; modelIndex < models.length; modelIndex++) {
            CompiledWeaponScene.ModelDescriptor descriptor = models[modelIndex];
            DirectFramePlan.ModelPlan modelPlan = directPlan.model(modelIndex);
            ModuleRenderInstance instance = modelPlan == null ? null : modelPlan.instance();
            if (instance == null) return null;
            Matrix4f graphPose = plan.resolveNodePoseMatrix(modelPlan.moduleInstanceIndex(), rootResolver);
            if (graphPose == null) return null;
            frame.setModelRoot(modelIndex, graphPose);
            ModuleBonePose bonePose = ModulePoseResolver.moduleAnimationPose(instance.unit(), instance.module(),
                    instance.model(), graphPose, context, modifyScreenRender);
            frame.setModulePoseData(modelIndex, bonePose);
            VisibilityContext moduleVisibility = new VisibilityContext(
                    bonePose == null ? null : context.definition().animationVisibility(),
                    context.definition().gunBoneVisibility(), occupiedSlots,
                    context.slotVisibilityState(), instance.model(), null, visualAmmo.ammo(),
                    context.pose(), bonePose == null ? null : bonePose.sampler(),
                    context.visibilityCache(), true,
                    reloadMagazineVisual);
            if (descriptor.model().hasNativePose()) {
                if (bonePose != null) bonePose.requireNativeDrawCompatible();
                if (bonePose != null && bonePose.sampler() != null) {
                    frame.setModelRoot(modelIndex, new Matrix4f(graphPose).mul(bonePose.anchorCorrection()));
                    frame.setNativePose(modelIndex, bonePose::nativePose,
                            (bone, mesh) -> GunModuleRenderer.moduleBoneVisible(instance.unit(), instance.module(),
                                    instance.visualState(), context, bone, moduleVisibility, modifyScreenRender));
                } else {
                    frame.setNativePose(modelIndex,
                            () -> bonePose == null ? com.sgr792.gwo.client.render.gpu.NativeModelDraw.get(instance.model()).restPose() : bonePose.nativePose(),
                            (bone, mesh) -> GunModuleRenderer.moduleBoneVisible(instance.unit(), instance.module(),
                                    instance.visualState(), context, bone, moduleVisibility, modifyScreenRender));
                }
            } else {
                boolean hideMagazine = ModuleVisibilityPolicy.hideMagazineForAction(instance.module(), context.firstPerson());
                boolean hideLens = ModuleVisibilityPolicy.hideLensWhileAiming(instance.unit(), instance.module());
                for (int local : descriptor.modularModel().compiledModel().rigidPaletteBones()) {
                    String boneName = descriptor.modularModel().boneIndex().name(local);
                    GltfModelCache.NodeInfo bindNode = bonePose == null ? instance.model().nodeInfo(boneName) : null;
                    int slot = descriptor.boneBase() + local;
                    Matrix4f matrix = bonePose != null ? bonePose.globalInto(boneName, frame.localBoneMatrix(slot))
                            : bindNode == null ? IDENTITY_MATRIX : bindNode.globalTransform();
                    var rule = directPlan.boneRule(modelIndex, local);
                    boolean visible = !rule.hidden(modifyScreenRender, hideMagazine, hideLens)
                            && (rule.forceVisible() || !GunBoneVisibilityPolicy.hiddenBone(boneName, moduleVisibility));
                    frame.setBone(slot, matrix, visible);
                }
            }
            GunModuleRenderer.collectDirectModuleCartridges(frame, modelIndex, modelPlan, instance.model(),
                    context, graphPose, bonePose, visualAmmo, occupiedSlots);
        }
        for (CompiledWeaponScene.DrawDescriptor draw : scene.transparentDraws()) {
            ModuleVisualState.TransparentEntry entry = directPlan.transparentEntry(draw.index());
            DirectFramePlan.ModelPlan modelPlan = directPlan.model(draw.modelIndex());
            ModuleRenderInstance instance = modelPlan == null ? null : modelPlan.instance();
            if (entry != null && instance != null) frame.setTransparentAlpha(draw.index(),
                    ModuleOpticalPolicy.lensVariantWeight(instance.module(), entry, context));
        }
        frame.setArms(context.firstPersonGunContext().armsRenderNode().state(),
                IrisCompat.isShaderPackInUse());
        frame.finishVisibility();

        return frame;
    }

    /** Publishes receiver-owned cartridge markers (tube magazines and chamber displays). */
    private static void collectDirectRootCartridges(FirstPersonFrameData frame,
                                                    int modelIndex,
                                                    GunRenderContext renderContext,
                                                    VisibilityContext visibility,
                                                    VisualAmmoState visualAmmo) {
        RootAmmoRenderer.collectDirect(frame, modelIndex, renderContext, visualAmmo,
                slot -> GunBoneVisibilityPolicy.hiddenRootCartridgeSlot(slot, visibility, renderContext));
    }

    private static boolean strictBoneRuntimeModel(GltfModelCache.BakedGltfModel model) {
        return model != null && (model.boneMeshModel() != null || model.jmeRuntime() != null);
    }

    private static void renderModulesOpaque(GunRenderContext renderContext) {
        ModuleRenderCoordinator.renderOpaque(renderContext, MODULE_RENDER_SUPPORT);
    }

    private static void renderModulesTransparent(GunRenderContext renderContext) {
        ModuleRenderCoordinator.renderTransparent(renderContext, MODULE_RENDER_SUPPORT);
    }

    private static void renderModuleOpaqueGraphNode(ModuleRenderNode node,
                                                    ModuleRenderPlan plan,
                                                    GunRenderContext renderContext,
                                                    Function<String, Matrix4f> rootResolver) {
        if (node == null || node.instance() == null) return;
        ModuleRenderInstance instance = node.instance();
        ModuleTree.Unit unit = instance.unit();
        GltfModelCache.BakedGltfModel moduleModel = instance.model();
        if (moduleModel.isEmpty()) return;
        ModuleRenderPlan.ResolvedNodePose graphPose = plan.resolveNodePose(unit.nodeId(), rootResolver);
        if (graphPose != null) {

            ModuleBonePose moduleBonePose = ModulePoseResolver.moduleAnimationPose(instance.unit(), instance.module(), moduleModel,
                    graphPose.matrix(), renderContext, modifyScreenRender);
            GunModuleRenderer.renderModuleOpaqueAtGraphPose(instance, moduleModel, instance.texture(),
                    instance.modularModel().material(IrisCompat.isShaderPackInUse()),
                    instance.visualState(), renderContext,
                    graphPose.matrix(), moduleBonePose, modifyScreenRender);
            GunModuleRenderer.renderModuleCartridges(instance, moduleModel, renderContext, graphPose.matrix(), moduleBonePose);
            return;
        }

    }

    private static void renderModuleTransparentGraphNode(ModuleRenderNode node,
                                                         ModuleRenderPlan plan,
                                                         GunRenderContext renderContext,
                                                         Function<String, Matrix4f> rootResolver) {
        if (node == null || node.instance() == null) return;
        ModuleRenderInstance instance = node.instance();
        ModuleTree.Unit unit = instance.unit();
        GltfModelCache.BakedGltfModel moduleModel = instance.model();
        if (moduleModel.isEmpty()) return;
        ModuleRenderPlan.ResolvedNodePose graphPose = plan.resolveNodePose(unit.nodeId(), rootResolver);
        if (graphPose == null) {

            return;
        }

        GunModuleRenderer.renderModuleTransparentAtGraphPose(instance, moduleModel, instance.visualState(), renderContext,
                graphPose.matrix(), modifyScreenRender);
    }

    private static void renderMagnifiedScopeGraphNode(ModuleRenderNode node,
                                                       ModuleRenderPlan plan,
                                                       GunRenderContext renderContext,
                                                       Function<String, Matrix4f> rootResolver) {
        if (node == null || node.instance() == null || !isFirstPerson(renderContext.displayContext())) return;
        ModuleRenderInstance instance = node.instance();
        ModuleTree.Unit unit = instance.unit();
        GunDefinition.ModuleDefinition module = instance.module();
        GltfModelCache.BakedGltfModel moduleModel = instance.model();
        if (moduleModel == null || moduleModel.isEmpty()
                || !ModuleVisibilityPolicy.activeSightModule(unit, module)) return;
        ModuleRenderPlan.ResolvedNodePose graphPose = plan.resolveNodePose(unit.nodeId(), rootResolver);
        if (graphPose == null) return;
        PoseStack poseStack = renderContext.poseStack();
        poseStack.pushPose();
        try {
            poseStack.mulPose(graphPose.matrix());
            GunOpticalRenderer.renderMagnifiedScope(unit, module, moduleModel, instance.visualState(), renderContext);
            com.sgr792.gwo.client.render.scope.RangefinderScreenRenderer.render(module, moduleModel, renderContext);
        } finally {
            poseStack.popPose();
        }
    }

    /** Draws content-defined complete cartridges at the magazine's final animated markers. */

    /** Publishes cartridge instances into the same DIRECT frame palette as the weapon and arms. */

    /**
     * Scope prepass shared by vanilla and Iris. The ocular is resolved before the
     * main gun command, then the exact authored mesh clips the complete gun/module/arm batch
     * rather than only the scope module that installed the stencil.
     */
    private static ScopeStencilRenderer.Target resolveScopeStencilTarget(GunRenderContext renderContext,
                                                                          FirstPersonFrameData directFrame) {
        if (renderContext == null || !isFirstPerson(renderContext.displayContext())
                || IrisCompat.isRenderingShadowPass()) return null;
        float progress = directFrame == null
                ? GunCameraSystem.renderedAimProgress(renderContext.partialTick())
                : directFrame.aimProgress();
        if (progress <= 0.0F) return null;
        ModuleRenderPlan plan = ModuleRenderPlanResolver.current(renderContext);
        Function<String, Matrix4f> rootResolver = ModulePoseResolver.moduleRootRenderResolver(renderContext, modifyScreenRender);
        for (ModuleRenderInstance instance : plan.instances()) {
            if (instance == null) continue;
            ModuleTree.Unit unit = instance.unit();
            GunDefinition.ModuleDefinition module = instance.module();
            GltfModelCache.BakedGltfModel model = instance.model();
            if (module == null || model == null || !ModuleVisibilityPolicy.activeSightModule(unit, module)
                    || ModuleOpticalPolicy.projectedReticle(module, renderContext)) continue;
            if (ModuleOpticalPolicy.scopeBlend(module, renderContext, progress) <= 0.001F) continue;
            String stencilNode = ModuleOpticalPolicy.opticalState(module, "scope_stencil_node", renderContext, "scope_stencil");
            ModuleRenderPlan.ResolvedNodePose graphPose = plan.resolveNodePose(unit.nodeId(), rootResolver);
            if (graphPose == null) continue;
            Matrix4f modelView = new Matrix4f(renderContext.poseStack().last().pose()).mul(graphPose.matrix());
            Matrix4f projection = com.sgr792.gwo.client.render.HandProjection.matrix();
            if (model.hasNativePose()) {
                ScopeStencilRenderer.Target target = ScopeStencilRenderer.nativeTarget(
                        model, stencilNode, modelView, projection, HybridSightState.isHybrid(module));
                if (target != null) return target;
                continue;
            }
            float[] projectedVertices = ScopeStencilRenderer.projectVertices(
                    model, stencilNode, modelView, projection);
            if (projectedVertices.length < 9
                    || !ScopeStencilRenderer.intersectsViewport(projectedVertices)) continue;
            return new ScopeStencilRenderer.Target(projectedVertices, HybridSightState.isHybrid(module));
        }
        return null;
    }

    /**
     * Compatibility renderer for a module whose buffered GPU route is unavailable.
     *
     * <p>jME's {@link GltfModelCache.NodeMesh} fallback is a single merged {@code jme_model}; using
     * it here loses the original mesh names and renders optical helper meshes as ordinary opaque
     * geometry. Bone segments retain both the owning bone and source mesh path, so transparency,
     * reticle and scope-helper filtering remains identical to the GPU route.</p>
     */

    /** Draws the queued optical decorations over the already-magnified single world view. */
    public static void renderScopePost() {
        MagnifiedScopePostRenderer.render();
    }

    private static GltfModelCache.Skin skin(GltfModelCache.BakedGltfModel model, GltfModelCache.NodeMesh nodeMesh) {
        int skinIndex = nodeMesh.skinIndex();
        return skinIndex < 0 ? null : model.skin(skinIndex);
    }

    private static boolean hasAnimatedPath(GltfModelCache.BakedGltfModel model, AnimationPose pose,
                                           GltfModelCache.NodeMesh nodeMesh) {
        if (pose == null || pose.clip() == null) return false;
        for (String nodeName : nodeMesh.animationPath()) {
            Vector3f pivot = model.anchor(nodeName);
            if (pivot != null && !pose.clip().bone(nodeName, pose.timeSeconds()).isIdentity()) return true;
        }
        return false;
    }

    static void applyAnimationPath(PoseStack poseStack, GltfModelCache.BakedGltfModel model,
                                   AnimationPose pose, GltfModelCache.NodeMesh nodeMesh) {
        if (pose == null || pose.clip() == null) return;
        for (String nodeName : nodeMesh.animationPath()) {
            Vector3f pivot = model.anchor(nodeName);
            if (pivot == null) continue;
            GunAnimationCache.BoneTransform transform = pose.clip().bone(nodeName, pose.timeSeconds());
            if (!transform.isIdentity()) {
                applyBoneTransform(poseStack, pivot, transform);
            }
        }
    }

    private static void applyBoneTransform(PoseStack poseStack, Vector3f pivot,
                                           GunAnimationCache.BoneTransform transform) {
        float[] position = transform.position();
        float[] rotation = transform.rotation();
        float[] scale = transform.scale();
        poseStack.translate(position[0], position[1], position[2]);
        poseStack.translate(pivot.x, pivot.y, pivot.z);
        poseStack.rotate(AnimationPose.rotationQuaternion(rotation));
        poseStack.scale(scale[0], scale[1], scale[2]);
        poseStack.translate(-pivot.x, -pivot.y, -pivot.z);
    }

    private static void renderFlatIcon(Identifier texture, PoseStack poseStack, GwoGeometryBatch buffers,
                                       int packedLight, int packedOverlay) {
        poseStack.pushPose();
        poseStack.translate(0.5F, 0.5F, 0.0F);
        poseStack.scale(0.9F, 0.9F, 0.9F);
        VertexConsumer consumer = buffers.getBuffer(RenderTypes.entityCutout(texture));
        PoseStack.Pose pose = poseStack.last();
        consumer.addVertex(pose, -0.5F, -0.5F, 0.0F).setColor(255, 255, 255, 255)
                .setUv(0.0F, 1.0F).setOverlay(packedOverlay).setLight(packedLight)
                .setNormal(pose, 0.0F, 0.0F, 1.0F);
        consumer.addVertex(pose, 0.5F, -0.5F, 0.0F).setColor(255, 255, 255, 255)
                .setUv(1.0F, 1.0F).setOverlay(packedOverlay).setLight(packedLight)
                .setNormal(pose, 0.0F, 0.0F, 1.0F);
        consumer.addVertex(pose, 0.5F, 0.5F, 0.0F).setColor(255, 255, 255, 255)
                .setUv(1.0F, 0.0F).setOverlay(packedOverlay).setLight(packedLight)
                .setNormal(pose, 0.0F, 0.0F, 1.0F);
        consumer.addVertex(pose, -0.5F, 0.5F, 0.0F).setColor(255, 255, 255, 255)
                .setUv(0.0F, 0.0F).setOverlay(packedOverlay).setLight(packedLight)
                .setNormal(pose, 0.0F, 0.0F, 1.0F);
        poseStack.popPose();
    }

    private static void applyAnchorTransform(PoseStack poseStack, GunRenderContext renderContext,
                                             JmeBonePoseSampler sampler) {
        GunDefinition definition = renderContext.definition();
        ItemDisplayContext context = renderContext.displayContext();
        if (context == ItemDisplayContext.THIRD_PERSON_RIGHT_HAND
                || context == ItemDisplayContext.THIRD_PERSON_LEFT_HAND) {
            applyNodeAnchorTransform(poseStack, renderContext, sampler, definition.skeleton().rootBone());
            return;
        }
        GunDefinition.DisplayTransform transform = switch (context) {
            case FIRST_PERSON_RIGHT_HAND, FIRST_PERSON_LEFT_HAND -> definition.firstPersonTransform();
            case GROUND -> definition.groundTransform();
            case FIXED -> modifyScreenRender ? definition.modifyScreenTransform() : definition.fixedTransform();
            default -> null;
        };
        if (transform == null) return;
        if (transform.useCameraTransform()) {
            boolean aimAnchor = FirstPersonSightAlignment.applyReticleAnchor(poseStack, renderContext, transform, sampler);
            if (!aimAnchor) {
                GunCameraRig.applyCameraAnchor(poseStack, renderContext.firstPersonGunContext(), sampler, transform);
            }
            return;
        }
        String anchorNode = transform.anchorNode();
        applyNodeAnchorTransform(poseStack, renderContext, sampler, anchorNode);
    }

    private static void applyNodeAnchorTransform(PoseStack poseStack, GunRenderContext renderContext,
                                                 JmeBonePoseSampler sampler, String anchorNode) {
        if (anchorNode == null || anchorNode.isBlank()) return;
        if (sampler.nativeBacked() && "root".equals(anchorNode)) {
            applyDisplayAnchor(poseStack, com.sgr792.gwo.client.render.context.NativeMarkerResolver.displayRoot(sampler.nativePose()));
            return;
        }
        var resolvedAnchor = com.sgr792.gwo.client.render.context.RenderGraphMarkerResolver.resolve(
                renderContext.firstPersonGunContext(), sampler, anchorNode, null, true);
        if (resolvedAnchor != null) {
            applyDisplayAnchor(poseStack, resolvedAnchor.matrix());
        }
    }

    private static void applyDisplayAnchor(PoseStack poseStack, Matrix4f anchorTransform) {
        if (anchorTransform != null) {
            Vector3f anchor = anchorTransform.getTranslation(new Vector3f());
            Quaternionf rotation = anchorTransform.getUnnormalizedRotation(new Quaternionf()).normalize().conjugate();
            poseStack.rotate(rotation);
            poseStack.translate(-anchor.x, -anchor.y, -anchor.z);
        }
    }

    /**
     * Removes the authored root offset from the passive back-mounted pose without
     * inheriting the hand-held third-person display transform or procedural pose.
     */
    private static void applyStowedAnchorTransform(PoseStack poseStack, GunRenderContext renderContext,
                                                   JmeBonePoseSampler sampler) {
        applyNodeAnchorTransform(poseStack, renderContext, sampler,
                renderContext.definition().skeleton().rootBone());
    }

}
