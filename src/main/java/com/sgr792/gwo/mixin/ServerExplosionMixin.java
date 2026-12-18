package com.sgr792.gwo.mixin;

import com.sgr792.gwo.entity.projectile.GrenadeImpactExplosion;
import net.minecraft.world.level.ServerExplosion;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ServerExplosion.class)
abstract class ServerExplosionMixin {
    @Inject(method = "explode()I", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/ServerExplosion;hurtEntities(Ljava/util/List;)V",
            shift = At.Shift.AFTER), require = 1)
    private void gwo$beforeBlockRemoval(CallbackInfoReturnable<Integer> result) {
        GrenadeImpactExplosion.afterKnockback((ServerExplosion) (Object) this);
    }
}
