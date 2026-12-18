package com.sgr792.gwo.mixin;

import com.sgr792.gwo.client.animation.DeferredHotbarHandoff;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Inventory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(Minecraft.class)
public abstract class MinecraftHotbarMixin {
    @Redirect(method = "handleKeybinds", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/player/Inventory;setSelectedSlot(I)V"))
    private void gwo$deferNumberKeySelection(Inventory inventory, int selectedSlot) {
        if (!DeferredHotbarHandoff.requestSlot(inventory, selectedSlot)) {
            inventory.setSelectedSlot(selectedSlot);
        }
    }
}
