package com.sgr792.gwo.item;

import com.sgr792.gwo.modular.IModular;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;

import java.util.List;

public class ModuleItem<T extends IModular> extends NoRepairNoEnchantmentItem {
    private final T module;

    public ModuleItem(T module, Properties properties) {
        super(properties);
        this.module = module;
        this.module.bindItem(this);
    }

    public T getModule() {
        return module;
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, net.minecraft.world.item.component.TooltipDisplay display,
                                java.util.function.Consumer<Component> output, TooltipFlag flag) {
        super.appendHoverText(stack, context, display, output, flag);
        List<Component> tooltip = new java.util.ArrayList<>();
        module.appendHoverText(stack, context, tooltip, flag);
        tooltip.forEach(output);
    }
}
