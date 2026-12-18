package com.sgr792.gwo.mixin;

import com.sgr792.gwo.client.render.fx.FlashlightModuleRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Iris 1.12 closes the hand render pass before releasing its prepared feature frame. */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.pathways.HandRenderer", remap = false)
public abstract class GwoIrisFlashlightHandMixin {
    @Inject(method = {"renderSolid", "renderTranslucent"}, at = @At("HEAD"), require = 0)
    private void gwo$beforeFlashlightHands(CallbackInfo ci) {
        FlashlightModuleRenderer.beforeIrisHands();
    }
    @Inject(method = {"renderSolid", "renderTranslucent"}, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/feature/FeatureRenderDispatcher$PreparedFrame;close()V",
            shift = At.Shift.AFTER, remap = false), require = 0)
    private void gwo$afterFlashlightHands(CallbackInfo ci) {
        FlashlightModuleRenderer.captureHandDepth();
    }
}
