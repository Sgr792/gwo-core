package com.sgr792.gwo.item;

import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

public class NoRepairNoEnchantmentItem extends Item {
    public NoRepairNoEnchantmentItem(Properties properties) {
        super(properties.setNoCombineRepair());
    }

    public boolean isEnchantable(ItemStack stack) {
        return false;
    }

    public boolean isValidRepairItem(ItemStack stack, ItemStack repairCandidate) {
        return false;
    }
}
