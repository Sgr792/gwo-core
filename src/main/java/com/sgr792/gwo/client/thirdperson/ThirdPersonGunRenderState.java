package com.sgr792.gwo.client.thirdperson;

import com.sgr792.gwo.client.camera.GunWeaponStatus;
import com.sgr792.gwo.client.GltfModelCache;
import com.sgr792.gwo.client.render.context.GunRenderObject;
import com.sgr792.gwo.client.render.context.GunRenderObjectCache;
import com.sgr792.gwo.client.render.fx.muzzleFlash.MuzzleEffectResolver;
import com.sgr792.gwo.client.render.fx.muzzleFlash.ThirdPersonMuzzleFlashRenderer;
import com.sgr792.gwo.client.runtime.ClientModuleTreeCache;
import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.item.GunData;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

/**
 * Single third-person state snapshot consumed by model pose, arm pose and FX.
 */
public record ThirdPersonGunRenderState(ItemStack stack,
                                        GunDefinition definition,
                                        Identifier contentId,
                                        String identityId,
                                        ClientModuleTreeCache.Snapshot moduleSnapshot,
                                        String moduleTreeIdentity,
                                        GunRenderObject renderObject,
                                        UUID ownerId,
                                        boolean localPlayerView,
                                        boolean aiming,
                                        boolean shooting,
                                        long fireEventId,
                                        boolean sprinting,
                                        GunDefinition.MuzzleEffectSettings muzzleModifierState,
                                        float poseProgress) {
    public static ThirdPersonGunRenderState of(ItemStack stack, GunDefinition definition, float partialTick) {
        return of(null, stack, definition, partialTick, null, null);
    }

    public static ThirdPersonGunRenderState of(ItemStack stack, GunDefinition definition, float partialTick,
                                               GltfModelCache.BakedGltfModel model,
                                               Identifier fallbackTexture) {
        return of(null, stack, definition, partialTick, model, fallbackTexture);
    }

    public static ThirdPersonGunRenderState of(UUID ownerId, ItemStack stack, GunDefinition definition,
                                               float partialTick, GltfModelCache.BakedGltfModel model,
                                               Identifier fallbackTexture) {
        ItemStack safeStack = stack == null ? ItemStack.EMPTY : stack;
        String identity = GunData.identityId(safeStack);
        ClientModuleTreeCache.Snapshot snapshot = ClientModuleTreeCache.get(safeStack);
        GunRenderObject renderObject = GunRenderObjectCache.get(definition, snapshot, model, fallbackTexture,
                "third_person", () -> {});
        Player localPlayer = Minecraft.getInstance().player;
        boolean localView = isLocalOwner(ownerId, localPlayer == null ? null : localPlayer.getUUID());
        float stackProgress = ThirdPersonGunPoseStates.progress(ownerId, identity, partialTick);
        float progress = selectPoseProgress(ownerId, localPlayer == null ? null : localPlayer.getUUID(),
                stackProgress, localView ? ThirdPersonGunPoseStates.progress(localPlayer, partialTick) : 0.0F,
                localView ? GunWeaponStatus.INSTANCE.aimingProgress(partialTick) : 0.0F);
        boolean sprinting = localView ? localPlayer != null && localPlayer.isSprinting() : false;
        ThirdPersonGunPoseStates.PoseSnapshot poseSnapshot = ThirdPersonGunPoseStates.snapshot(ownerId, identity);
        GunDefinition.MuzzleEffectSettings fallbackMuzzle = MuzzleEffectResolver.effectiveSettings(
                safeStack, definition);
        ThirdPersonMuzzleFlashRenderer.FireSnapshot fireSnapshot =
                ThirdPersonMuzzleFlashRenderer.snapshot(ownerId, identity, fallbackMuzzle);
        return new ThirdPersonGunRenderState(safeStack, definition, GunData.contentId(safeStack), identity,
                snapshot, snapshot.signature(), renderObject, ownerId, localView, poseSnapshot.aiming(),
                poseSnapshot.shooting() || fireSnapshot.shooting(), fireSnapshot.fireEventId(),
                localView ? sprinting : poseSnapshot.sprinting(), fireSnapshot.muzzleModifierState(), progress);
    }

    static boolean isLocalOwner(UUID ownerId, UUID localPlayerId) {
        return ownerId != null && ownerId.equals(localPlayerId);
    }

    static float selectPoseProgress(UUID ownerId, UUID localPlayerId, float stackProgress,
                                    float localPlayerProgress, float aimingProgress) {
        return isLocalOwner(ownerId, localPlayerId)
                ? ThirdPersonGunPoseStates.effectiveLocalRenderProgress(
                stackProgress, localPlayerProgress, aimingProgress)
                : stackProgress;
    }

    public boolean active() {
        return definition != null && stack != null && !stack.isEmpty() && !identityId.isBlank();
    }
}
