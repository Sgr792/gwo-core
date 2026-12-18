package com.sgr792.gwo.mixin;

import com.sgr792.gwo.client.accessor.DualHandItemAccessor;
import net.minecraft.client.player.FirstPersonHandsAndItems;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(FirstPersonHandsAndItems.class)
public class ItemInHandRendererMixin implements DualHandItemAccessor {
    @org.spongepowered.asm.mixin.Shadow private ItemStack mainHandItem;

    @Override
    public ItemStack gwo$getMainHandItem() {
        return mainHandItem;
    }

    @Override
    public void gwo$setMainHandItem(ItemStack stack) {
        this.mainHandItem = stack;
    }
}
