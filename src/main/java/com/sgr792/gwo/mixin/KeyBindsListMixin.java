package com.sgr792.gwo.mixin;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.screens.options.controls.KeyBindsList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(KeyBindsList.class)
public abstract class KeyBindsListMixin {
    // Filter only the list constructor's cloned array. Keep Options.keyMappings intact
    // for input dispatch, persistence, conflict checks and the dedicated GWO screen.
    @ModifyVariable(method = "<init>", at = @At("STORE"), ordinal = 0)
    private KeyMapping[] gwo$hideDedicatedControls(KeyMapping[] mappings) {
        return java.util.Arrays.stream(mappings)
                .filter(key -> !key.getCategory().id().equals(net.minecraft.resources.Identifier.fromNamespaceAndPath("gwo", "controls")))
                .toArray(KeyMapping[]::new);
    }
}
