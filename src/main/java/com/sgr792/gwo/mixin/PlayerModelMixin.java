package com.sgr792.gwo.mixin;

import com.sgr792.gwo.client.thirdperson.ThirdPersonPlayerArmPoseApplier;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(PlayerModel.class)
public abstract class PlayerModelMixin {
    @Inject(method = "setupAnim(Lnet/minecraft/client/renderer/entity/state/AvatarRenderState;)V", at = @At("TAIL"))
    private void gwo$applyThirdPersonGunArmPose(AvatarRenderState state, CallbackInfo callback) {
        ThirdPersonPlayerArmPoseApplier.applyAfterSetup(state, (PlayerModel) (Object) this);
    }
}
