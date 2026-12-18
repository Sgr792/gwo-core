package com.sgr792.gwo.client.arm;

import com.sgr792.gwo.client.GltfModelCache;
import com.sgr792.gwo.client.animation.AnimationPose;
import com.sgr792.gwo.client.animation.GunAnimationCache;
import com.sgr792.gwo.client.animation.GunAnimationStateMachine;
import com.sgr792.gwo.client.animation.RuntimeArmPoseOverride;
import com.sgr792.gwo.client.jme.JmeBonePoseSampler;
import com.sgr792.gwo.client.runtime.ClientModuleTreeCache;
import com.sgr792.gwo.client.runtime.RuntimeAnimationSnapshot;
import com.sgr792.gwo.client.runtime.RuntimePoseGraph;
import com.sgr792.gwo.client.render.context.PoseUpdate;
import com.sgr792.gwo.compat.IrisCompat;
import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.modular.ModuleTree;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.world.entity.player.PlayerSkin;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
public final class FirstPersonPlayerArmRenderer {
    private static final Identifier DEFAULT_MODEL =
            Identifier.fromNamespaceAndPath("gwo", "gltf/arms/arms.glb");
    private static final Matrix4f HOLDER_IDENTITY = new Matrix4f();
    private static final Matrix4f LEFT_ARM_MATRIX = new Matrix4f();
    private static final Matrix4f RIGHT_ARM_MATRIX = new Matrix4f();
    private static final Matrix4f LEFT_ARM_LAYER_MATRIX = new Matrix4f();
    private static final Matrix4f RIGHT_ARM_LAYER_MATRIX = new Matrix4f();
    private static final ArmPoseTransition LEFT_TRANSITION = new ArmPoseTransition();
    private static final ArmPoseTransition RIGHT_TRANSITION = new ArmPoseTransition();
    private FirstPersonPlayerArmRenderer() {
    }

    public static boolean record(FirstPersonArmRenderState state, ItemStack stack, GunDefinition definition,
                                 GltfModelCache.BakedGltfModel gunModel,
                                 GunAnimationCache.AnimationSet animationSet,
                                 RuntimeAnimationSnapshot animationSnapshot,
                                 PoseUpdate poseUpdate,
                                 JmeBonePoseSampler gunPose, ItemDisplayContext context,
                                 ClientModuleTreeCache.Snapshot moduleSnapshot) {
        return record(state, stack, definition, gunModel, animationSet, animationSnapshot, poseUpdate,
                gunPose, context, moduleSnapshot,
                resolveModuleHolderOverride(definition, moduleSnapshot));
    }

    public static boolean record(FirstPersonArmRenderState state, ItemStack stack, GunDefinition definition,
                                 GltfModelCache.BakedGltfModel gunModel,
                                 GunAnimationCache.AnimationSet animationSet,
                                 RuntimeAnimationSnapshot animationSnapshot,
                                 PoseUpdate poseUpdate,
                                 JmeBonePoseSampler gunPose, ItemDisplayContext context,
                                 ClientModuleTreeCache.Snapshot moduleSnapshot,
                                 HolderOverride moduleHolderOverride) {
        return record(state, stack, definition, gunModel, animationSet, animationSnapshot, poseUpdate,
                gunPose, context, moduleSnapshot,
                moduleHolderOverride,
                null);
    }

    public static boolean record(FirstPersonArmRenderState state, ItemStack stack, GunDefinition definition,
                                 GltfModelCache.BakedGltfModel gunModel,
                                 GunAnimationCache.AnimationSet animationSet,
                                 RuntimeAnimationSnapshot animationSnapshot,
                                 PoseUpdate poseUpdate,
                                 JmeBonePoseSampler gunPose, ItemDisplayContext context,
                                 ClientModuleTreeCache.Snapshot moduleSnapshot,
                                 HolderOverride moduleHolderOverride,
                                 HolderResolver graphHolderResolver) {

            return recordInternal(state, stack, definition, gunModel, animationSet, animationSnapshot, poseUpdate,
                    gunPose, context, moduleSnapshot,
                    moduleHolderOverride, graphHolderResolver);

    }

    private static boolean recordInternal(FirstPersonArmRenderState state,
                                          ItemStack stack, GunDefinition definition, GltfModelCache.BakedGltfModel gunModel,
                                          GunAnimationCache.AnimationSet animationSet,
                                          RuntimeAnimationSnapshot animationSnapshot,
                                          PoseUpdate poseUpdate,
                                          JmeBonePoseSampler gunPose, ItemDisplayContext context,
                                          ClientModuleTreeCache.Snapshot moduleSnapshot,
                                          HolderOverride moduleHolderOverride,
                                          HolderResolver graphHolderResolver) {
        FirstPersonArmRenderState target = state == null ? new FirstPersonArmRenderState() : state;
        GunDefinition.ArmSettings settings = definition.armSettings();
        if (IrisCompat.isRenderingShadowPass()
                || !definition.firstPersonArms()
                || settings == null
                || !settings.enabled()
                || !isFirstPerson(context)) {
            target.clear();
            return false;
        }
        Identifier modelLocation = settings.model() == null ? DEFAULT_MODEL : settings.model();
        GltfModelCache.BakedGltfModel armModel = GltfModelCache.get(modelLocation);
        if (armModel.isEmpty()) {
            target.clear();
            return false;
        }
        if (SkinnedPlayerArmRenderer.supports(definition, armModel)) {
            // The dedicated weighted pass uses the already evaluated gun pose;
            // do not submit these meshes again as rigid whole-arm parts.
            target.clear();
            return true;
        }
        Identifier skin = skinTexture();
        if (skin == null) {
            target.clear();
            return false;
        }
        boolean slim = isSlimPlayer();
        GunAnimationStateMachine.Sample sample = GunAnimationStateMachine.sample(stack, context);
        GunDefinition.ArmPose armPose = settings.poses().get(sample.clipName());
        RuntimeArmPoseOverride.OverridePose leftOverride = RuntimeArmPoseOverride.left();
        RuntimeArmPoseOverride.OverridePose rightOverride = RuntimeArmPoseOverride.right();
        String leftHolder = armPose != null && armPose.leftHolderBone() != null
                ? armPose.leftHolderBone() : settings.leftHolderBone();
        String rightHolder = armPose != null && armPose.rightHolderBone() != null
                ? armPose.rightHolderBone() : settings.rightHolderBone();
        float blendTicks = armPose == null ? 4.0F : armPose.blendTicks();
        HolderOverride moduleOverride = moduleHolderOverride == null ? HolderOverride.EMPTY : moduleHolderOverride;
        String leftOwnerNodeId = null;
        String rightOwnerNodeId = null;
        if (moduleOverride.leftHolder() != null) {
            leftHolder = moduleOverride.leftHolder();
            leftOwnerNodeId = moduleOverride.leftOwnerNodeId();
        }
        if (moduleOverride.rightHolder() != null) {
            rightHolder = moduleOverride.rightHolder();
            rightOwnerNodeId = moduleOverride.rightOwnerNodeId();
        }
        float leftBlendTicks = leftOverride == null ? blendTicks : leftOverride.blendTicks();
        float rightBlendTicks = rightOverride == null ? blendTicks : rightOverride.blendTicks();
        if (leftOverride != null) {
            leftHolder = leftOverride.holderBone();
            leftOwnerNodeId = null;
        }
        if (rightOverride != null) {
            rightHolder = rightOverride.holderBone();
            rightOwnerNodeId = null;
        }
        AuthoredAction authoredAction = resolveAuthoredAction(gunModel, definition, animationSet,
                animationSnapshot, poseUpdate, sample);
        String leftActionFollowBone = actionFollowBone(armPose, authoredAction.primaryArmPose(),
                authoredAction.pairedArmPose(), false);
        String rightActionFollowBone = actionFollowBone(armPose, authoredAction.primaryArmPose(),
                authoredAction.pairedArmPose(), true);
        if (gunModel.hasNativePose()) {
            if (!armModel.hasNativePose() || gunPose == null || !gunPose.nativeBacked())
                throw new IllegalStateException("Protected arms require a native rig and source pose");
            var client = com.sgr792.gwo.client.runtime.RuntimeGunClient.INSTANCE;
            if (!client.tryPrepareAnimation(definition)) return false;
            var owner = client.nativeClockPose();
            try {
                owner.prepareArms(
                        nativeInput(gunPose, graphHolderResolver, leftOwnerNodeId,
                                nativeArm(leftHolder, leftOverride == null && leftOwnerNodeId == null ? leftActionFollowBone : null,
                                        leftBlendTicks, authoredAction, animationSet)),
                        nativeInput(gunPose, graphHolderResolver, rightOwnerNodeId,
                                nativeArm(rightHolder, rightOverride == null && rightOwnerNodeId == null ? rightActionFollowBone : null,
                                        rightBlendTicks, authoredAction, animationSet)));
            } catch (java.io.IOException failure) { throw new java.io.UncheckedIOException(failure); }
            target.beginNative(skin, armModel, slim, owner);
            return true;
        }
        BufferedPlayerArmModel bufferedArmModel = BufferedPlayerArmModel.get(armModel);
        Matrix4f leftRawPose = holderPose(gunModel, gunPose,
                leftHolder, leftOwnerNodeId, graphHolderResolver);
        Matrix4f rightRawPose = holderPose(gunModel, gunPose,
                rightHolder, rightOwnerNodeId, graphHolderResolver);
        if (leftOverride == null && moduleOverride.leftHolder() == null
                && leftActionFollowBone != null) {
            leftRawPose = actionDeltaFollowPose(gunModel, gunPose, authoredAction,
                    leftHolder, leftActionFollowBone,
                    leftRawPose, graphHolderResolver);
        }
        if (rightOverride == null && moduleOverride.rightHolder() == null
                && rightActionFollowBone != null) {
            rightRawPose = actionDeltaFollowPose(gunModel, gunPose, authoredAction,
                    rightHolder, rightActionFollowBone,
                    rightRawPose, graphHolderResolver);
        }
        long handoffNowNanos = System.nanoTime();
        Matrix4f leftPose = LEFT_TRANSITION.updateAt(
                leftHolder, leftRawPose, leftBlendTicks, handoffNowNanos);
        Matrix4f rightPose = RIGHT_TRANSITION.updateAt(
                rightHolder, rightRawPose, rightBlendTicks, handoffNowNanos);
        Matrix4f leftSourceBind = holderBindPose(gunModel, leftHolder, leftOwnerNodeId);
        Matrix4f rightSourceBind = holderBindPose(gunModel, rightHolder, rightOwnerNodeId);
        Matrix4f leftArmMesh = null;
        Matrix4f leftArmLayerMesh = null;
        Matrix4f rightArmMesh = null;
        target.begin(skin, bufferedArmModel, slim);
        if (bufferedArmModel.has(false)) {
            leftArmMesh = bufferedArmModel.pose(
                    false, slim, leftPose, leftSourceBind, LEFT_ARM_MATRIX);
            leftArmLayerMesh = bufferedArmModel.layerPose(
                    false, slim, leftPose, leftSourceBind, LEFT_ARM_LAYER_MATRIX);
            target.record(false,
                    leftArmMesh, leftArmLayerMesh);
        }
        if (bufferedArmModel.has(true)) {
            rightArmMesh = bufferedArmModel.pose(
                    true, slim, rightPose, rightSourceBind, RIGHT_ARM_MATRIX);
            Matrix4f rightArmLayerMesh = bufferedArmModel.layerPose(
                    true, slim, rightPose, rightSourceBind, RIGHT_ARM_LAYER_MATRIX);
            target.record(true, rightArmMesh, rightArmLayerMesh);
        }
        com.sgr792.gwo.client.runtime.RuntimeBonePose.diagnoseArmDisplay(definition,
                sample.clipName(), sample.timeSeconds(), leftHolder, rightHolder,
                leftActionFollowBone, rightActionFollowBone, leftRawPose, rightRawPose,
                leftPose, rightPose, leftArmMesh, rightArmMesh);
        return true;
    }

    private static com.sgr792.gwo.media.RuntimePose.Arm nativeArm(String holder, String follow,
            float blendTicks, AuthoredAction action, GunAnimationCache.AnimationSet animations) {
        AnimationPose primary = action.primaryPose(), paired = action.pairedPose();
        return new com.sgr792.gwo.media.RuntimePose.Arm(holder, follow,
                nativeClipName(animations, primary), nativeClipName(animations, paired),
                primary == null ? 0 : primary.timeSeconds(), paired == null ? 0 : paired.timeSeconds(),
                action.pairedWeight(), Math.max(0, blendTicks), primary != null && primary.baseLoop());
    }
    private static com.sgr792.gwo.media.RuntimePose.ArmInput nativeInput(JmeBonePoseSampler gunPose,
            HolderResolver resolver, String ownerNode, com.sgr792.gwo.media.RuntimePose.Arm arm) {
        if (ownerNode != null && resolver != null) {
            NativeHolder module = resolver.nativeHolder(arm.holder(), ownerNode);
            if (module != null) {
                var moduleArm = new com.sgr792.gwo.media.RuntimePose.Arm(module.holder(), "", "", "",
                        0, 0, 0, arm.blendTicks(), false);
                return new com.sgr792.gwo.media.RuntimePose.ArmInput(module.source(), moduleArm,
                        module.root().get(new float[16]), false);
            }
        }
        return new com.sgr792.gwo.media.RuntimePose.ArmInput(gunPose.nativePose(), arm,
                new Matrix4f().get(new float[16]), ownerNode == null,
                ownerNode==null?nativeAnchor(resolver,arm.holder()):null,
                ownerNode==null?nativeAnchor(resolver,arm.follow()):null);
    }
    private static com.sgr792.gwo.media.RuntimePose.ArmAnchor nativeAnchor(HolderResolver resolver,String bone) {
        if(resolver==null||bone==null||bone.isBlank())return null;
        NativeHolder holder=resolver.nativeHolder(bone,null);
        return holder==null?null:new com.sgr792.gwo.media.RuntimePose.ArmAnchor(holder.source(),holder.holder(),holder.root().get(new float[16]));
    }
    private static String nativeClipName(GunAnimationCache.AnimationSet animations, AnimationPose pose) {
        if (pose == null || pose.clip() == null) return "";
        for (var entry : animations.clips().entrySet()) if (entry.getValue() == pose.clip()) return entry.getKey();
        throw new IllegalStateException("Native arm action is absent from the published animation bank");
    }

    private static Matrix4f holderBindPose(GltfModelCache.BakedGltfModel gunModel,
                                           String holderBone,
                                           String ownerNodeId) {
        // Module-owned holder matrices come from a different model. Until the module render plan
        // exposes that model's bind matrix, preserve the established direct-holder behavior.
        if (gunModel == null || holderBone == null || holderBone.isBlank()
                || ownerNodeId != null) return null;
        GltfModelCache.NodeInfo info = gunModel.nodeInfo(holderBone);
        return info == null ? null : new Matrix4f(info.globalTransform());
    }

    private static Matrix4f holderPose(GltfModelCache.BakedGltfModel gunModel,
                                       JmeBonePoseSampler gunPose, String holderBone, String ownerNodeId,
                                       HolderResolver graphHolderResolver) {
        if (holderBone == null || holderBone.isBlank()) {
            return new Matrix4f(HOLDER_IDENTITY);
        }
        Matrix4f resolved;
        Matrix4f graphPose = resolveGraphHolderPose(holderBone, ownerNodeId, graphHolderResolver);
        if (graphPose != null) {
            resolved = graphPose;
        } else if (gunPose != null && gunPose.hasBone(holderBone)) {
            resolved = new Matrix4f(gunPose.global(holderBone));
        } else {
            GltfModelCache.NodeInfo info = gunModel.nodeInfo(holderBone);
            resolved = info == null ? new Matrix4f() : new Matrix4f(info.globalTransform());
        }
        return resolved;
    }

    /**
     * Aligns an authored hand pose with the final runtime weapon pose without freezing the hand.
     * The action clip still supplies every hand keyframe; only the runtime delta that was applied
     * outside that clip (ADS correction, pose-graph overlays, and similar layers) is transferred.
     */
    static Matrix4f actionDeltaFollowPose(GltfModelCache.BakedGltfModel gunModel,
                                          JmeBonePoseSampler runtimePose,
                                          AuthoredAction authoredAction,
                                          String holderBone,
                                          String followBone,
                                          Matrix4f fallbackHolderPose,
                                          HolderResolver graphHolderResolver) {
        if (authoredAction == null || holderBone == null || holderBone.isBlank()
                || followBone == null || followBone.isBlank()) {
            return new Matrix4f(fallbackHolderPose);
        }
        Matrix4f runtimeFollow = holderPose(gunModel, runtimePose, followBone, null,
                graphHolderResolver);
        Matrix4f primaryRelative = relativeActionPose(
                authoredAction.primaryPose(), holderBone, followBone);
        Matrix4f pairedRelative = authoredAction.pairedWeight() > 0.0F
                ? relativeActionPose(authoredAction.pairedPose(), holderBone, followBone)
                : null;
        return composeRelativeActionPose(runtimeFollow, primaryRelative, pairedRelative,
                authoredAction.pairedWeight(), fallbackHolderPose);
    }

    private static Matrix4f relativeActionPose(AnimationPose authoredPose,
                                               String holderBone,
                                               String followBone) {
        if (authoredPose == null || !authoredPose.animatesBone(holderBone)
                || !authoredPose.animatesBone(followBone)) {
            return null;
        }
        Matrix4f authoredFollow = new Matrix4f(authoredPose.global(followBone));
        Matrix4f authoredHolder = new Matrix4f(authoredPose.global(holderBone));
        if (!authoredFollow.isFinite() || !authoredHolder.isFinite()
                || Math.abs(authoredFollow.determinant()) < 1.0E-8F) {
            return null;
        }
        return authoredFollow.invert().mul(authoredHolder);
    }

    /** Blends authored hand-to-weapon relationships before composing the current weapon pose. */
    static Matrix4f composeRelativeActionPose(Matrix4f runtimeFollow,
                                              Matrix4f primaryRelative,
                                              Matrix4f pairedRelative,
                                              float pairedWeight,
                                              Matrix4f fallbackHolderPose) {
        if (runtimeFollow == null || !runtimeFollow.isFinite()) {
            return new Matrix4f(fallbackHolderPose);
        }
        Matrix4f relative;
        if (primaryRelative != null && primaryRelative.isFinite()
                && pairedRelative != null && pairedRelative.isFinite()) {
            relative = blendTransform(primaryRelative, pairedRelative,
                    Math.clamp(pairedWeight, 0.0F, 1.0F));
        } else if (primaryRelative != null && primaryRelative.isFinite()) {
            relative = new Matrix4f(primaryRelative);
        } else if (pairedRelative != null && pairedRelative.isFinite()) {
            relative = new Matrix4f(pairedRelative);
        } else {
            return new Matrix4f(fallbackHolderPose);
        }
        return new Matrix4f(runtimeFollow).mul(relative);
    }

    private static Matrix4f blendTransform(Matrix4f first, Matrix4f second, float amount) {
        float weight = Math.clamp(amount, 0.0F, 1.0F);
        Vector3f firstTranslation = first.getTranslation(new Vector3f());
        Vector3f secondTranslation = second.getTranslation(new Vector3f());
        Vector3f firstScale = first.getScale(new Vector3f());
        Vector3f secondScale = second.getScale(new Vector3f());
        Quaternionf firstRotation = first.getUnnormalizedRotation(new Quaternionf()).normalize();
        Quaternionf secondRotation = second.getUnnormalizedRotation(new Quaternionf()).normalize();
        return new Matrix4f()
                .translation(firstTranslation.lerp(secondTranslation, weight))
                .rotate(firstRotation.slerp(secondRotation, weight))
                .scale(firstScale.lerp(secondScale, weight));
    }

    private static AuthoredAction resolveAuthoredAction(GltfModelCache.BakedGltfModel model,
                                                        GunDefinition definition,
                                                        GunAnimationCache.AnimationSet animationSet,
                                                        RuntimeAnimationSnapshot snapshot,
                                                        PoseUpdate update,
                                                        GunAnimationStateMachine.Sample sample) {
        if (animationSet == null || sample == null) return AuthoredAction.EMPTY;
        RuntimePoseGraph.Graph graph = snapshot == null ? null : snapshot.poseGraph();
        if (graph != null && update != null) {
            for (int index = 0; index < graph.layers().size() && index < update.layerCount(); index++) {
                RuntimePoseGraph.LayerNode layer = graph.layers().get(index);
                if (!matchesActionSample(layer, sample.clipName())) continue;
                // A retained graph can outlive its numeric action by one render frame.
                // Inactive layers reset their sample to zero; sampling that value here
                // would resurrect the first frame after the runtime pose returned to idle.
                if (!(update.layerWeight(index) > 0.0F)) return AuthoredAction.EMPTY;
                GunAnimationCache.Clip primary = layer.resolvedClip() != null
                        ? layer.resolvedClip() : animationSet.clip(layer.clipName());
                GunAnimationCache.Clip paired = layer.resolvedPairedClip() != null
                        ? layer.resolvedPairedClip()
                        : layer.pairedClipName() == null || layer.pairedClipName().isBlank()
                        ? null : animationSet.clip(layer.pairedClipName());
                GunDefinition.ArmPose primaryArmPose = definition.armSettings().poses()
                        .get(layer.stateName());
                GunDefinition.ArmPose pairedArmPose = definition.armSettings().poses()
                        .get(layer.pairedStateName());
                AnimationPose primaryPose = primary == null ? null
                        : new AnimationPose(model, primary, update.layerTime(index),
                        layer.channel() != null && layer.channel().loop());
                AnimationPose pairedPose = paired == null ? null
                        : new AnimationPose(model, paired, update.pairedTime(index),
                        layer.channel() != null && layer.channel().loop());
                return new AuthoredAction(primaryPose, pairedPose,
                        update.pairedWeight(index), primaryArmPose, pairedArmPose);
            }
        }
        GunAnimationCache.Clip clip = animationSet.clip(definition.animationClip(sample.clipName()));
        GunDefinition.AnimationChannel channel = definition.animationController().channel(sample.clipName());
        AnimationPose pose = clip == null ? null : new AnimationPose(model, clip, sample.timeSeconds(),
                channel == null ? clip.loop() : channel.loop());
        GunDefinition.ArmPose primaryArmPose = definition.armSettings().poses().get(sample.clipName());
        return new AuthoredAction(pose, null, 0.0F, primaryArmPose, null);
    }

    private static boolean matchesActionSample(RuntimePoseGraph.LayerNode layer, String sampleState) {
        if (layer == null || sampleState == null) return false;
        if (!"action".equals(layer.graphLayer()) && !"recoil".equals(layer.graphLayer())) return false;
        return sampleState.equals(layer.stateName()) || sampleState.equals(layer.pairedStateName());
    }

    private static String actionFollowBone(GunDefinition.ArmPose current,
                                           GunDefinition.ArmPose primary,
                                           GunDefinition.ArmPose paired,
                                           boolean right) {
        for (GunDefinition.ArmPose pose : new GunDefinition.ArmPose[] {current, primary, paired}) {
            if (pose == null) continue;
            String bone = right ? pose.rightActionFollowBone() : pose.leftActionFollowBone();
            if (bone != null && !bone.isBlank()) return bone;
        }
        return null;
    }

    private record AuthoredAction(AnimationPose primaryPose, AnimationPose pairedPose,
                                  float pairedWeight,
                                  GunDefinition.ArmPose primaryArmPose,
                                  GunDefinition.ArmPose pairedArmPose) {
        private static final AuthoredAction EMPTY = new AuthoredAction(
                null, null, 0.0F, null, null);
    }

    static Matrix4f applyActionDelta(Matrix4f runtimeFollow, Matrix4f authoredFollow,
                                     Matrix4f authoredHolder, Matrix4f fallbackHolderPose) {
        if (runtimeFollow == null || authoredFollow == null || authoredHolder == null
                || !runtimeFollow.isFinite() || !authoredFollow.isFinite() || !authoredHolder.isFinite()
                || Math.abs(authoredFollow.determinant()) < 1.0E-8F) {
            return new Matrix4f(fallbackHolderPose);
        }
        return new Matrix4f(runtimeFollow)
                .mul(new Matrix4f(authoredFollow).invert())
                .mul(authoredHolder);
    }

    static Matrix4f resolveGraphHolderPose(String holderBone, String ownerNodeId, HolderResolver resolver) {
        if (holderBone == null || holderBone.isBlank() || resolver == null) {
            return null;
        }
        Matrix4f resolved = resolver.resolve(holderBone, ownerNodeId, false);
        return resolved == null ? null : new Matrix4f(resolved);
    }

    @FunctionalInterface
    public interface HolderResolver {
        Matrix4f resolve(String holderBone, String preferredNodeId, boolean markerSpace);
        default NativeHolder nativeHolder(String holderBone, String preferredNodeId) {
            throw new IllegalStateException("Native module holder resolver is unavailable");
        }
    }
    public record NativeHolder(com.sgr792.gwo.media.RuntimePose source, Matrix4f root, String holder) {}

    private static boolean isFirstPerson(ItemDisplayContext context) {
        return context == ItemDisplayContext.FIRST_PERSON_RIGHT_HAND
                || context == ItemDisplayContext.FIRST_PERSON_LEFT_HAND;
    }

    static Identifier skinTexture() {
        if (Minecraft.getInstance().player instanceof AbstractClientPlayer player) {
            return player.getSkin().body().texturePath();
        }
        return null;
    }

    static boolean isSlimPlayer() {
        if (Minecraft.getInstance().player instanceof AbstractClientPlayer player) {
            return player.getSkin().model() == net.minecraft.world.entity.player.PlayerModelType.SLIM;
        }
        return false;
    }

    public static HolderOverride resolveModuleHolderOverride(GunDefinition definition,
                                                             ClientModuleTreeCache.Snapshot moduleSnapshot) {
        String left = null;
        String right = null;
        String leftOwnerNodeId = null;
        String rightOwnerNodeId = null;
        if (definition == null || !definition.moduleTree().enabled() || moduleSnapshot == null) {
            return HolderOverride.EMPTY;
        }
        for (ModuleTree.Unit unit : moduleSnapshot.units()) {
            GunDefinition.ModuleDefinition module = definition.moduleTree().modules().get(unit.moduleId());
            if (module == null) continue;
            String moduleLeft = module.states().get("left_holder_bone");
            String moduleRight = module.states().get("right_holder_bone");
            if (moduleLeft != null && !moduleLeft.isBlank()) {
                left = moduleLeft;
                leftOwnerNodeId = unit.nodeId();
            }
            if (moduleRight != null && !moduleRight.isBlank()) {
                right = moduleRight;
                rightOwnerNodeId = unit.nodeId();
            }
        }
        return new HolderOverride(left, right, leftOwnerNodeId, rightOwnerNodeId);
    }

    public record HolderOverride(String leftHolder, String rightHolder,
                                 String leftOwnerNodeId, String rightOwnerNodeId) {
        public static final HolderOverride EMPTY = new HolderOverride(null, null, null, null);

        public HolderOverride(String leftHolder, String rightHolder) {
            this(leftHolder, rightHolder, null, null);
        }
    }

    static final class ArmPoseTransition {
        private String holder = "";
        private final Matrix4f current = new Matrix4f();
        private final Matrix4f from = new Matrix4f();
        private final Matrix4f target = new Matrix4f();
        private boolean initialized;
        private boolean transitioning;
        private float progress = 1.0F;
        private long startedNanos;
        private long durationNanos = 50_000_000L;

        Matrix4f update(String nextHolder, Matrix4f nextTarget, float blendTicks) {
            return updateAt(nextHolder, nextTarget, blendTicks, System.nanoTime());
        }

        Matrix4f updateAt(String nextHolder, Matrix4f nextTarget, float blendTicks,
                          long nowNanos) {
            if (nextHolder == null) nextHolder = "";
            if (!initialized) {
                initialized = true;
                holder = nextHolder;
                current.set(nextTarget);
                target.set(nextTarget);
                progress = 1.0F;
                transitioning = false;
                return new Matrix4f(current);
            }
            boolean holderChanged = !holder.equals(nextHolder);
            holder = nextHolder;
            if (holderChanged) {
                if (blendTicks <= 0.0F) {
                    current.set(nextTarget);
                    target.set(nextTarget);
                    progress = 1.0F;
                    transitioning = false;
                    return new Matrix4f(current);
                }
                from.set(current);
                target.set(nextTarget);
                progress = 0.0F;
                startedNanos = nowNanos;
                durationNanos = Math.max(1L, Math.round(blendTicks * 50_000_000.0));
                transitioning = true;
            } else {
                target.set(nextTarget);
            }
            if (transitioning) {
                long elapsedNanos = Math.max(0L, nowNanos - startedNanos);
                progress = Math.min(1.0F, (float) ((double) elapsedNanos / durationNanos));
                current.set(blend(from, target, smooth(progress)));
                if (progress >= 1.0F) {
                    current.set(target);
                    transitioning = false;
                }
            } else {
                // The authored holder is already the final Runtime Pose Graph matrix. Keep it exact,
                // including rotated non-uniform scale, whenever the physical holder did not change.
                current.set(nextTarget);
            }
            return new Matrix4f(current);
        }

        private static float smooth(float value) {
            return value * value * (3.0F - 2.0F * value);
        }

        private static Matrix4f blend(Matrix4f a, Matrix4f b, float amount) {
            Vector3f at = a.getTranslation(new Vector3f());
            Vector3f bt = b.getTranslation(new Vector3f());
            Vector3f as = a.getScale(new Vector3f());
            Vector3f bs = b.getScale(new Vector3f());
            Quaternionf ar = a.getUnnormalizedRotation(new Quaternionf()).normalize();
            Quaternionf br = b.getUnnormalizedRotation(new Quaternionf()).normalize();
            return new Matrix4f()
                    .translation(at.lerp(bt, amount))
                    .rotate(ar.slerp(br, amount))
                    .scale(as.lerp(bs, amount));
        }

    }

}
