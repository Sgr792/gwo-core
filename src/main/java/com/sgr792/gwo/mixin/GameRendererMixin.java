package com.sgr792.gwo.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.sgr792.gwo.client.camera.GunCameraSystem;
import com.sgr792.gwo.content.WeaponContentRegistry;
import com.sgr792.gwo.item.ContentWeaponItem;
import com.sgr792.gwo.item.GunData;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
public abstract class GameRendererMixin {
    @org.spongepowered.asm.mixin.Shadow @org.spongepowered.asm.mixin.Final
    private net.minecraft.client.renderer.SubmitNodeStorage handAndScreenSubmitNodeStorage;

    @Inject(method = "renderItemInHand", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/feature/FeatureRenderDispatcher;prepareFrame(Lnet/minecraft/client/renderer/SubmitNodeStorage;)Lnet/minecraft/client/renderer/feature/FeatureRenderDispatcher$PreparedFrame;"))
    private void gwo$submitDeferredHand(CallbackInfo ci) {
        com.sgr792.gwo.client.ClientRenderEvents.submitDeferredHand(handAndScreenSubmitNodeStorage);
    }

    @Inject(method = "render", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/GameRenderer;applyPostEffects()V", shift = At.Shift.AFTER))
    private void gwo$beforeGui(CallbackInfo callback) {
        com.sgr792.gwo.client.ClientRenderEvents.compositeBeforeGui();
    }

    @Inject(method = "renderLevel", at = @At("HEAD"))
    private void gwo$beginLevel(CallbackInfo callback) {
        com.sgr792.gwo.client.render.scope.ThermalSightRenderer.beginLevel();
    }

    // Post effects can give the hand pass a private depth attachment.
    @com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod(method = "renderItemInHand")
    private void gwo$handTarget(net.minecraft.client.renderer.state.level.CameraRenderState camera,
            net.minecraft.client.renderer.state.level.PlayerRenderState player,
            com.mojang.renderpearl.api.textures.GpuTextureView depth,
            com.llamalad7.mixinextras.injector.wrapoperation.Operation<Void> original) {
        var previous = com.sgr792.gwo.client.render.HandProjection.setDepth(depth);
        try {
            original.call(camera, player, depth);
            com.sgr792.gwo.client.render.fx.FlashlightModuleRenderer.captureHandDepth();
            com.sgr792.gwo.client.render.fx.muzzleFlash.FirstPersonMuzzleFlashRenderer.renderDeferred();
        } finally {
            com.sgr792.gwo.client.render.HandProjection.setDepth(previous);
        }
    }

    // Both world and hand rendering call bobHurt unconditionally, including its early returns.
    // Apply once after hurt motion and before optional walking bob, independent of that option.
    @Inject(method = "bobHurt", at = @At("RETURN"))
    private void gwo$recoilCamera(net.minecraft.client.renderer.state.level.CameraRenderState camera, PoseStack poseStack, CallbackInfo callback) {
        Minecraft minecraft = Minecraft.getInstance();
        if (!minecraft.options.getCameraType().isFirstPerson()) return;
        Player player = minecraft.player;
        if (player == null) return;
        ItemStack stack = player.getMainHandItem();
        if (!(stack.getItem() instanceof ContentWeaponItem) || GunData.contentId(stack) == null) return;
        GunCameraSystem.applyBobbingView(poseStack, WeaponContentRegistry.get(GunData.contentId(stack)));
    }
}
