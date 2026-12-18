package com.sgr792.gwo.client.render.context;

import com.sgr792.gwo.client.GltfModelCache;
import com.sgr792.gwo.client.animation.AnimationPose;
import com.sgr792.gwo.client.animation.GunAnimationCache;
import com.sgr792.gwo.client.animation.GunAnimationStateMachine;
import com.sgr792.gwo.client.runtime.RuntimeAnimationSnapshot;
import com.sgr792.gwo.client.runtime.RuntimeBaseSample;
import com.sgr792.gwo.client.render.fx.LaserModuleRenderer;
import com.sgr792.gwo.client.runtime.PoseStructuralKey;
import com.sgr792.gwo.client.runtime.RuntimePoseGraph;
import com.sgr792.gwo.client.runtime.ClientModuleTreeCache;
import com.sgr792.gwo.client.runtime.ClientFireModePrediction;
import com.sgr792.gwo.client.runtime.ClientAmmoPrediction;
import com.sgr792.gwo.client.runtime.RuntimeGunClient;
import com.sgr792.gwo.compat.IrisCompat;
import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.item.GunData;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import com.sgr792.gwo.client.render.GwoGeometryBatch;
import net.minecraft.world.entity.player.PlayerSkin;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import java.util.HashMap;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.joml.Matrix4f;

public final class FirstPersonRenderContext implements AutoCloseable {
    /** Animation topology is independent from the active render backend or shader pack. */
    private static final String POSE_COMPATIBILITY_STATE = "pose:shared";
    private static FirstPersonPoseFrame frame;
    private static RuntimeAnimationSnapshot validatedSnapshot;
    private static Identifier armTexture;
    private static net.minecraft.world.entity.player.PlayerModelType armModel;
    private static String armKey;
    private static com.sgr792.gwo.client.runtime.PoseStructureCoordinator poseCoordinator;
    private static final PoseFrameViewPool POSE_VIEWS = new PoseFrameViewPool();
    private final GunRenderContext base;
    private final FirstPersonPoseFrame poseFrame;
    private final PoseFrameView.Lease poseViewLease;
    private final GunRenderSession session;
    private final Matrix4f firstPersonGunPose = new Matrix4f();

    public FirstPersonRenderContext(GunRenderContext base, FirstPersonPoseFrame poseFrame,
                                    PoseFrameView.Lease poseViewLease) {
        this.base = base;
        this.poseFrame = poseFrame;
        this.poseViewLease = poseViewLease;
        this.session = GunRenderSession.of(base.stack(), base.definition(), base.texture(), base.model(),
                base.animationSet(), this, poseViewLease, base.pose(), base.poseSampler(), base.statusCache(),
                base.moduleSnapshot(), base.moduleRenderPlan(), base.firstPersonGunContext(), base);
    }

    public static FirstPersonRenderContext create(ItemStack stack, GunDefinition definition,
                                                  GltfModelCache.BakedGltfModel model,
                                                  GunAnimationCache.AnimationSet animationSet,
                                                  Identifier texture,
                                                  ItemDisplayContext displayContext,
                                                  PoseStack poseStack,
                                                  GwoGeometryBatch buffers,
                                                  int packedLight,
                                                  int packedOverlay) {

        return create(stack, definition, model, animationSet, texture, displayContext, poseStack, buffers,
                packedLight, packedOverlay, 1.0F);

    }

    public static FirstPersonRenderContext create(ItemStack stack, GunDefinition definition,
                                                  GltfModelCache.BakedGltfModel model,
                                                  GunAnimationCache.AnimationSet animationSet,
                                                  Identifier texture,
                                                  ItemDisplayContext displayContext,
                                                  PoseStack poseStack,
                                                  GwoGeometryBatch buffers,
                                                  int packedLight,
                                                  int packedOverlay,
                                                  float partialTick) {
        PoseFrameView.Lease poseView = poseFrame(stack, definition, model, animationSet, texture, partialTick);
        FirstPersonPoseFrame poseFrame = poseView.owner();
        GunRenderContext context = new GunRenderContext(stack, definition, model, displayContext, poseView.pose(),
                animationSet, poseView.poseSampler(), texture, poseView.statusCache(),
                poseFrame.renderObject(), poseFrame.visualState(), poseFrame.slotVisibilityState(), poseFrame.firstPersonGunContext(),
                poseFrame.visibilityCache(),
                poseFrame.moduleSnapshot(), poseFrame.moduleRenderPlan(),
                poseStack, buffers, packedLight, packedOverlay, partialTick);
        return new FirstPersonRenderContext(context, poseFrame, poseView);
    }

    public static void endFrame() {
        validatedSnapshot = null;
        POSE_VIEWS.endFrame();
    }

    public static void clearFrame() {
        if(com.mojang.blaze3d.systems.RenderSystem.isOnRenderThread())POSE_VIEWS.clear();
        else net.minecraft.client.Minecraft.getInstance().execute(POSE_VIEWS::clear);
        frame = null;
        validatedSnapshot = null;
        armTexture = null;
        armModel = null;
        armKey = null;
        if(poseCoordinator!=null) poseCoordinator.release();
        poseCoordinator = null;
    }

    public GunRenderContext base() {
        return base;
    }

    public FirstPersonPoseFrame frame() {
        return poseFrame;
    }

    public GunRenderSession session() {
        return session;
    }

    public PoseFrameView.Lease poseViewLease() { return poseViewLease; }

    @Override
    public void close() { poseViewLease.close(); }

    public void recordFirstPersonParts() {
        firstPersonGunPose.set(base.poseStack().last().pose());
        FirstPersonRenderGraph graph = base.firstPersonGunContext().renderGraph();
        graph.recordFirstPerson(session);
        graph.captureFirstPersonFx(session);
    }

    public void renderFirstPersonFx() {
        base.firstPersonGunContext().renderGraph().renderFirstPersonFx(session, firstPersonGunPose);
    }

    /** Replays only the local laser for the active magnified scope's authored ocular stencil. */
    public void renderFirstPersonScopeLaser() {
        LaserModuleRenderer.renderFirstPersonScopeOverlay(session, firstPersonGunPose);
    }

    public void renderFirstPersonLaser() {
        LaserModuleRenderer.renderFirstPerson(session);
    }

    /** Camera sampling needs the same live pose as drawing, without a draw session or buffer source. */
    public static PoseFrameView.Lease poseFrame(ItemStack stack, GunDefinition definition,
                                                  GltfModelCache.BakedGltfModel model,
                                                  GunAnimationCache.AnimationSet animationSet,
                                                  Identifier texture,
                                                  float partialTick) {
        Identifier contentId = GunData.contentId(stack);
        int ammo = ClientAmmoPrediction.ammo(stack);
        RuntimeBaseSample baseSample = runtimeBaseSample(stack, definition, partialTick, ammo);
        ClientModuleTreeCache.Snapshot moduleSnapshot = ClientModuleTreeCache.get(stack);
        String armProfileKey = armProfileKey();
        String itemIdentity = GunData.identityId(stack);
        String shaderPackState = IrisCompat.isShaderPackInUse() ? "shader:on" : "shader:off";
        String moduleSignature = moduleSnapshot == null ? "" : moduleSnapshot.signature();
        float aim = com.sgr792.gwo.client.camera.GunWeaponStatus.INSTANCE.aimingProgress(partialTick);
        float sprint = com.sgr792.gwo.client.animation.GunSprintingHandler.INSTANCE.progress(partialTick);
        var nextCoordinator = com.sgr792.gwo.client.runtime.PoseStructureCoordinator.acquire(definition, animationSet,
                model, texture, itemIdentity, moduleSignature, armProfileKey, POSE_COMPATIBILITY_STATE);
        if (poseCoordinator != nextCoordinator) {
            if (poseCoordinator != null) poseCoordinator.release();
            poseCoordinator = nextCoordinator;
            validatedSnapshot = null;
        }
        RuntimeAnimationSnapshot animationSnapshot = poseCoordinator.prepareProduction(baseSample, stack, aim, sprint,
                ClientFireModePrediction.mode(stack).ordinal());
        RuntimeGunClient.INSTANCE.setLastPoseSnapshot(animationSnapshot);
        boolean sameResource = sameResource(frame, contentId, model, texture, itemIdentity);
        // The coordinator owns definition, animation set, module signature and arm profile.
        // Only bypass the layer-by-layer comparison for its already verified snapshot this frame.
        if (sameResource && validatedSnapshot == animationSnapshot && frame.shaderPackState().equals(shaderPackState)) {
            return acquirePoseView(frame, definition, baseSample, animationSnapshot, aim);
        }
        validatedSnapshot = null;
        // Ammo changes can refresh the coordinator while the animation layers stay identical.
        PoseStructuralKey structuralKey = sameResource && frame.structuralKey().matchesStructure(
                animationSnapshot.poseGraph(), definition, animationSet, moduleSignature, armProfileKey,
                POSE_COMPATIBILITY_STATE)
                ? frame.structuralKey()
                : PoseStructuralKey.from(animationSnapshot.poseGraph(), definition, animationSet,
                new ResourceIdentity(contentId, model, texture, itemIdentity), moduleSignature, armProfileKey,
                POSE_COMPATIBILITY_STATE);
        boolean matches = frame != null && frame.matches(contentId, ammo, model, animationSet, baseSample,
                structuralKey, texture, moduleSnapshot, armProfileKey, itemIdentity, shaderPackState);
        if (matches) {
            frame = selectPoseFrameOwner(frame, true,
                    reused -> {},
                    () -> { throw new IllegalStateException("matching pose frame unexpectedly rebuilt"); });

            validatedSnapshot = animationSnapshot;
            return acquirePoseView(frame, definition, baseSample, animationSnapshot, aim);
        }

        AnimationPose pose = animationPose(model, animationSet, animationSnapshot, definition, partialTick);
        GunRenderObject renderObject = GunRenderObjectCache.get(
                definition, moduleSnapshot, model, texture, armProfileKey, itemIdentity, shaderPackState, () -> {});
        FirstPersonGunRenderContext firstPersonGunContext = renderObject.firstPersonGunContext();
        frame = new FirstPersonPoseFrame(contentId, ammo, model, animationSet, baseSample, animationSnapshot,
                structuralKey, texture, pose, null, null, renderObject, firstPersonGunContext.visualState(),
                firstPersonGunContext.slotVisibilityState(), firstPersonGunContext,
                firstPersonGunContext.moduleRenderPlan(), moduleSnapshot, armProfileKey,
                itemIdentity, shaderPackState, new HashMap<>());
        validatedSnapshot = animationSnapshot;
        return acquirePoseView(frame, definition, baseSample, animationSnapshot, aim);
    }

    static FirstPersonPoseFrame selectPoseFrameOwner(FirstPersonPoseFrame current, boolean matches,
            Consumer<FirstPersonPoseFrame> update, Supplier<FirstPersonPoseFrame> rebuild) {
        if (matches && current != null) {
            update.accept(current);
            return current;
        }
        return rebuild.get();
    }

    static boolean sameResource(FirstPersonPoseFrame current, Identifier contentId,
            GltfModelCache.BakedGltfModel model, Identifier texture, String itemIdentity) {
        return current != null && java.util.Objects.equals(current.contentId(), contentId)
                && current.model() == model && java.util.Objects.equals(current.fallbackTexture(), texture)
                && java.util.Objects.equals(current.itemIdentity(), itemIdentity);
    }

    private static RuntimeBaseSample runtimeBaseSample(ItemStack stack, GunDefinition definition, float partialTick, int ammo) {
        boolean empty = ammo <= 0;
        String baseState = definition.poseGraph().baseClip();
        var script = definition.animationMachine().script();
        if (script != null && script.hasHook("pose")) {
            baseState = com.sgr792.gwo.client.runtime.RuntimeAnimationMemory.pose(definition, "idle", baseState,
                    com.sgr792.gwo.client.animation.GunStateViewer.view(stack, definition).asMap());
        }
        return new RuntimeBaseSample(definition.animationClip(baseState),
                GunAnimationStateMachine.residentWorldSeconds(partialTick), empty, partialTick);
    }

    private static AnimationPose animationPose(GltfModelCache.BakedGltfModel model,
                                               GunAnimationCache.AnimationSet animationSet,
                                               RuntimeAnimationSnapshot snapshot,
                                               GunDefinition definition,
                                               float partialTick) {
        return AnimationPose.runtime(model, animationSet, snapshot.poseGraph(), definition, partialTick);
    }

    private record ResourceIdentity(Identifier contentId, PoseStructuralKey.IdentityRef model,
                                    Identifier texture, String itemIdentity) {
        private ResourceIdentity(Identifier contentId, GltfModelCache.BakedGltfModel model,
                Identifier texture, String itemIdentity) {
            this(contentId, PoseStructuralKey.IdentityRef.of(model), texture, itemIdentity);
        }
    }

    private static PoseFrameView.Lease acquirePoseView(FirstPersonPoseFrame owner, GunDefinition definition,
            RuntimeBaseSample base, RuntimeAnimationSnapshot snapshot, float aim) {
        float recoil = 0.0F;
        for (RuntimePoseGraph.LayerNode layer : snapshot.poseGraph().layers()) {
            if ("recoil".equals(layer.graphLayer())) { recoil = layer.weight(); break; }
        }
        float action = RuntimeGunClient.INSTANCE.tasks().actionProgressNow();
        return POSE_VIEWS.acquireDynamic(owner, definition, base, snapshot, poseCoordinator,
                aim, recoil, action,
                java.util.Map.of());
    }

    private static String armProfileKey() {
        if (Minecraft.getInstance().player instanceof AbstractClientPlayer player) {
            PlayerSkin skin = player.getSkin();
            if (armKey == null || armModel != skin.model() || !skin.body().texturePath().equals(armTexture)) {
                armTexture = skin.body().texturePath();
                armModel = skin.model();
                armKey = (armModel == net.minecraft.world.entity.player.PlayerModelType.SLIM ? "slim|" : "wide|") + armTexture;
            }
            return armKey;
        }
        return "wide";
    }

}
