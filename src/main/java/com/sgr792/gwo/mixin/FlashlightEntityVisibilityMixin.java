package com.sgr792.gwo.mixin;

import com.sgr792.gwo.client.render.fx.FlashlightModuleRenderer;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(EntityRenderer.class)
public abstract class FlashlightEntityVisibilityMixin {
    @Inject(method="shouldRender", at=@At("RETURN"), cancellable=true)
    private void gwo$keepNearbyLightHolder(Entity entity, Frustum frustum, double x, double y, double z, float partialTicks,
                                         CallbackInfoReturnable<Boolean> cir) {
        if(!cir.getReturnValue() && FlashlightModuleRenderer.needsOffscreenPose(entity)) cir.setReturnValue(true);
    }
}
