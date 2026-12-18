package com.sgr792.gwo.mixin;

import com.sgr792.gwo.client.animation.GunDrawHolsterHandler;
import com.sgr792.gwo.item.ContentWeaponItem;
import com.sgr792.gwo.item.GunData;
import net.minecraft.resources.Identifier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Inventory.class)
public abstract class InventoryMixin {
    @Unique
    private ItemStack gwo$previousStack = ItemStack.EMPTY;

    @Shadow
    public abstract ItemStack getItem(int slot);

    @Inject(method = "setItem", at = @At("HEAD"))
    private void gwo$capturePreviousGunStack(int slot, ItemStack stack, CallbackInfo callback) {
        gwo$previousStack = slot >= 0 ? getItem(slot).copy() : ItemStack.EMPTY;
    }

    @Inject(method = "setItem", at = @At("TAIL"))
    private void gwo$suppressGunStatusPop(int slot, ItemStack stack, CallbackInfo callback) {
        Inventory inventory = (Inventory) (Object) this;
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player != null
                && inventory == minecraft.player.getInventory()
                && minecraft.gui.screen() instanceof CreativeModeInventoryScreen
                && slot == inventory.getSelectedSlot()
                && isGwo(gwo$previousStack)
                && isGwo(getItem(slot))) {
            GunDrawHolsterHandler.INSTANCE.markSelectedCreativeReplacement(
                    gwo$previousStack, getItem(slot), slot);
        }
        if (sameGwo(gwo$previousStack, stack)) {
            stack.setPopTime(0);
        }
        gwo$previousStack = ItemStack.EMPTY;
    }

    @Unique
    private static boolean sameGwo(ItemStack oldStack, ItemStack newStack) {
        if (!(oldStack.getItem() instanceof ContentWeaponItem) || !(newStack.getItem() instanceof ContentWeaponItem)) {
            return false;
        }
        Identifier oldId = GunData.contentId(oldStack);
        Identifier newId = GunData.contentId(newStack);
        return oldId != null && oldId.equals(newId);
    }

    @Unique
    private static boolean isGwo(ItemStack stack) {
        return stack != null && !stack.isEmpty()
                && stack.getItem() instanceof ContentWeaponItem
                && GunData.contentId(stack) != null;
    }
}
