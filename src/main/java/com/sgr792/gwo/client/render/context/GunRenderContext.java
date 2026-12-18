package com.sgr792.gwo.client.render.context;

import com.mojang.blaze3d.vertex.PoseStack;
import com.sgr792.gwo.client.GltfModelCache;
import com.sgr792.gwo.client.animation.AnimationPose;
import com.sgr792.gwo.client.animation.GunAnimationCache;
import com.sgr792.gwo.client.jme.JmeBonePoseSampler;
import com.sgr792.gwo.client.runtime.ClientModuleTreeCache;
import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.client.render.GwoGeometryBatch;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import java.util.Map;

public record GunRenderContext(
        ItemStack stack,
        GunDefinition definition,
        GltfModelCache.BakedGltfModel model,
        ItemDisplayContext displayContext,
        AnimationPose pose,
        GunAnimationCache.AnimationSet animationSet,
        JmeBonePoseSampler poseSampler,
        Identifier texture,
        GunRenderStatusCache statusCache,
        GunRenderObject renderObject,
        GunVisualState visualState,
        GunSlotVisibilityState slotVisibilityState,
        FirstPersonGunRenderContext firstPersonGunContext,
        Map<String, Boolean> visibilityCache,
        ClientModuleTreeCache.Snapshot moduleSnapshot,
        ModuleRenderPlan moduleRenderPlan,
        PoseStack poseStack,
        GwoGeometryBatch buffers,
        int packedLight,
        int packedOverlay,
        float partialTick,
        ModuleRenderPlanResolver.Frame moduleFrame) {
    public GunRenderContext(
            ItemStack stack,
            GunDefinition definition,
            GltfModelCache.BakedGltfModel model,
            ItemDisplayContext displayContext,
            AnimationPose pose,
            GunAnimationCache.AnimationSet animationSet,
            JmeBonePoseSampler poseSampler,
            Identifier texture,
            GunRenderStatusCache statusCache,
            GunRenderObject renderObject,
            GunVisualState visualState,
            GunSlotVisibilityState slotVisibilityState,
            FirstPersonGunRenderContext firstPersonGunContext,
            Map<String, Boolean> visibilityCache,
            ClientModuleTreeCache.Snapshot moduleSnapshot,
            ModuleRenderPlan moduleRenderPlan,
            PoseStack poseStack,
            GwoGeometryBatch buffers,
            int packedLight,
            int packedOverlay,
            float partialTick) {
        this(stack, definition, model, displayContext, pose, animationSet, poseSampler, texture, statusCache,
                renderObject, visualState, slotVisibilityState, firstPersonGunContext, visibilityCache,
                moduleSnapshot, moduleRenderPlan, poseStack, buffers, packedLight, packedOverlay, partialTick,
                new ModuleRenderPlanResolver.Frame());
    }

    public ClientModuleTreeCache.Snapshot modules() {
        return moduleSnapshot == null ? ClientModuleTreeCache.get(stack) : moduleSnapshot;
    }

    public boolean firstPerson() {
        return displayContext == ItemDisplayContext.FIRST_PERSON_RIGHT_HAND
                || displayContext == ItemDisplayContext.FIRST_PERSON_LEFT_HAND;
    }

    public GunRenderSession session() {
        return GunRenderSession.of(stack, definition, texture, model, animationSet, null, null, pose, poseSampler,
                statusCache, moduleSnapshot, moduleRenderPlan, firstPersonGunContext, this);
    }
}
