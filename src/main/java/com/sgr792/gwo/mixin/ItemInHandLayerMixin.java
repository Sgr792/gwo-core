package com.sgr792.gwo.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.sgr792.gwo.client.thirdperson.StowedGunLayer;
import com.sgr792.gwo.client.thirdperson.ThirdPersonDualGrip;
import net.minecraft.client.model.ArmedModel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.layers.ItemInHandLayer;
import net.minecraft.client.renderer.entity.state.ArmedEntityRenderState;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ItemInHandLayer.class)
public abstract class ItemInHandLayerMixin {
    @WrapOperation(method = "submit(Lcom/mojang/blaze3d/vertex/PoseStack;"
            + "Lnet/minecraft/client/renderer/SubmitNodeCollector;ILnet/minecraft/client/renderer/entity/state/ArmedEntityRenderState;FF)V",
            at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/entity/layers/ItemInHandLayer;submitArmWithItem("
                    + "Lnet/minecraft/client/renderer/entity/state/ArmedEntityRenderState;"
                    + "Lnet/minecraft/client/renderer/item/ItemStackRenderState;Lnet/minecraft/world/item/ItemStack;"
                    + "Lnet/minecraft/world/entity/HumanoidArm;Lcom/mojang/blaze3d/vertex/PoseStack;"
                    + "Lnet/minecraft/client/renderer/SubmitNodeCollector;I)V"), require = 2)
    private <S extends ArmedEntityRenderState> void gwo$positionPairedPistols(ItemInHandLayer<S, ?> layer,
            S state, ItemStackRenderState item, ItemStack stack, HumanoidArm arm, PoseStack poses,
            SubmitNodeCollector collector, int light, Operation<Void> original) {
        if (arm != state.mainArm && StowedGunLayer.hasStowedItem(state)) return;
        ArmedModel<S> model = layer.getParentModel();
        try (var grip = ThirdPersonDualGrip.capture(state, stack, arm, model, poses)) {
            original.call(layer, state, item, stack, arm, poses, collector, light);
        }
    }
}
