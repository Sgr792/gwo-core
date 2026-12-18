package com.sgr792.gwo.client.gui;

import com.sgr792.gwo.GwoMod;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.OptionsList;
import net.minecraft.client.gui.screens.options.controls.ControlsScreen;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ScreenEvent;

@EventBusSubscriber(modid = GwoMod.MOD_ID, value = Dist.CLIENT)
public final class GwoControlsEntry {
    private GwoControlsEntry() {}
    @SubscribeEvent public static void addEntry(ScreenEvent.Init.Post event) {
        if (!(event.getScreen() instanceof ControlsScreen screen)) return;
        for (var child : screen.children()) {
            if (child instanceof OptionsList list) {
                list.addSmall(Button.builder(Component.translatable("controls.gwo.title"), b -> {
                    var minecraft = Minecraft.getInstance();
                    minecraft.gui.setScreen(new GwoControlsScreen(screen, minecraft.options));
                }).width(310).build(), null);
                list.addSmall(Button.builder(Component.translatable("resources.gwo.title"), b ->
                        Minecraft.getInstance().gui.setScreen(new GwoResourceStatusScreen(screen))).width(310).build(), null);
                return;
            }
        }
    }
}
