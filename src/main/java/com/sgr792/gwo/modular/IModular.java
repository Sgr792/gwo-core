package com.sgr792.gwo.modular;

import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;

import java.util.List;
import java.util.Map;

public interface IModular {
    Identifier id();

    default float weight() {
        return 0.0F;
    }

    default void modifyProperties(PropertyAccumulator properties, ModuleTree.Unit unit) {
        properties.add("weight", weight());
    }

    default void onClientAnimationEvent(ItemStack stack, ModuleTree.Unit unit, String eventName,
                                        String stateName, Map<String, String> params) {
    }

    default boolean bindItem(Object item) {
        return true;
    }

    default void appendHoverText(ItemStack stack, net.minecraft.world.item.Item.TooltipContext context,
                                 List<Component> tooltip, TooltipFlag flag) {
    }
}
