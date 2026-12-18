package com.sgr792.gwo.client.render.context;

import com.sgr792.gwo.client.GltfModelCache;
import com.sgr792.gwo.client.animation.AnimationPose;
import com.sgr792.gwo.client.animation.GunAnimationCache;
import com.sgr792.gwo.client.jme.JmeBonePoseSampler;
import com.sgr792.gwo.client.runtime.ClientModuleTreeCache;
import com.sgr792.gwo.client.runtime.RuntimeAnimationSnapshot;
import com.sgr792.gwo.client.runtime.RuntimeBaseSample;
import com.sgr792.gwo.client.runtime.PoseStructuralKey;
import net.minecraft.resources.Identifier;
import java.util.Map;

public record FirstPersonPoseFrame(
        Identifier contentId,
        int ammo,
        GltfModelCache.BakedGltfModel model,
        GunAnimationCache.AnimationSet animationSet,
        RuntimeBaseSample baseSample,
        RuntimeAnimationSnapshot animationSnapshot,
        PoseStructuralKey structuralKey,
        Identifier fallbackTexture,
        AnimationPose poseTemplate,
        GunRenderObject renderObject,
        GunVisualState visualState,
        GunSlotVisibilityState slotVisibilityState,
        FirstPersonGunRenderContext firstPersonGunContext,
        ModuleRenderPlan moduleRenderPlan,
        ClientModuleTreeCache.Snapshot moduleSnapshot,
        String armProfileKey,
        String itemIdentity,
        String shaderPackState,
        Map<String, Boolean> visibilityCache) {
    public FirstPersonPoseFrame(Identifier contentId,
                                int ammo,
                                GltfModelCache.BakedGltfModel model,
                                GunAnimationCache.AnimationSet animationSet,
                                RuntimeBaseSample baseSample,
                                RuntimeAnimationSnapshot animationSnapshot,
                                PoseStructuralKey structuralKey,
                                Identifier fallbackTexture,
                                AnimationPose pose,
                                JmeBonePoseSampler poseSampler,
                                GunRenderStatusCache statusCache,
                                GunRenderObject renderObject,
                                GunVisualState visualState,
                                GunSlotVisibilityState slotVisibilityState,
                                FirstPersonGunRenderContext firstPersonGunContext,
                                ModuleRenderPlan moduleRenderPlan,
                                ClientModuleTreeCache.Snapshot moduleSnapshot,
                                String armProfileKey,
                                Map<String, Boolean> visibilityCache) {
        this(contentId, ammo, model, animationSet, baseSample, animationSnapshot, structuralKey, fallbackTexture,
                pose, renderObject, visualState, slotVisibilityState,
                firstPersonGunContext, moduleRenderPlan, moduleSnapshot, armProfileKey, "", "",
                visibilityCache);
    }

    public FirstPersonPoseFrame(Identifier contentId, int ammo, GltfModelCache.BakedGltfModel model,
            GunAnimationCache.AnimationSet animationSet, RuntimeBaseSample baseSample,
            RuntimeAnimationSnapshot animationSnapshot, PoseStructuralKey structuralKey,
            Identifier fallbackTexture, AnimationPose pose, JmeBonePoseSampler poseSampler,
            GunRenderStatusCache statusCache, GunRenderObject renderObject, GunVisualState visualState,
            GunSlotVisibilityState slotVisibilityState, FirstPersonGunRenderContext firstPersonGunContext,
            ModuleRenderPlan moduleRenderPlan, ClientModuleTreeCache.Snapshot moduleSnapshot,
            String armProfileKey, String itemIdentity, String shaderPackState,
            Map<String, Boolean> visibilityCache) {
        this(contentId, ammo, model, animationSet, baseSample, animationSnapshot, structuralKey,
                fallbackTexture, pose, renderObject, visualState, slotVisibilityState,
                firstPersonGunContext, moduleRenderPlan, moduleSnapshot, armProfileKey, itemIdentity,
                shaderPackState, visibilityCache);
    }

    public boolean matches(Identifier nextContentId, int nextAmmo,
                           GltfModelCache.BakedGltfModel nextModel,
                           GunAnimationCache.AnimationSet nextAnimationSet,
                           RuntimeBaseSample nextBaseSample,
                           PoseStructuralKey nextStructuralKey,
                           Identifier nextTexture,
                           ClientModuleTreeCache.Snapshot nextModuleSnapshot,
                           String nextArmProfileKey,
                           String nextItemIdentity,
                           String nextShaderPackState) {
        return java.util.Objects.equals(contentId, nextContentId)
                && model == nextModel
                && animationSet == nextAnimationSet
                && java.util.Objects.equals(snapshotSignature(moduleSnapshot), snapshotSignature(nextModuleSnapshot))
                && java.util.Objects.equals(baseSample.clipName(), nextBaseSample.clipName())
                && java.util.Objects.equals(structuralKey, nextStructuralKey)
                && java.util.Objects.equals(fallbackTexture, nextTexture)
                && java.util.Objects.equals(armProfileKey, nextArmProfileKey)
                && java.util.Objects.equals(itemIdentity, nextItemIdentity)
                && java.util.Objects.equals(shaderPackState, nextShaderPackState);
    }

    public boolean matches(Identifier nextContentId, int nextAmmo,
                           GltfModelCache.BakedGltfModel nextModel,
                           GunAnimationCache.AnimationSet nextAnimationSet,
                           RuntimeBaseSample nextBaseSample,
                           PoseStructuralKey nextStructuralKey,
                           Identifier nextTexture,
                           ClientModuleTreeCache.Snapshot nextModuleSnapshot,
                           String nextArmProfileKey) {
        return matches(nextContentId, nextAmmo, nextModel, nextAnimationSet, nextBaseSample, nextStructuralKey,
                nextTexture, nextModuleSnapshot, nextArmProfileKey, "", "");
    }

    private static String snapshotSignature(ClientModuleTreeCache.Snapshot snapshot) {
        return snapshot == null ? "" : snapshot.signature();
    }

}
