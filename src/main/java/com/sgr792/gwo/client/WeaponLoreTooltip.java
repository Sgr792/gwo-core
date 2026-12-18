package com.sgr792.gwo.client;

import com.sgr792.gwo.GwoMod;
import com.sgr792.gwo.item.GunData;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.ItemTooltipEvent;
import java.util.ArrayList;
import java.util.Optional;

/** Wrap only the weapon introduction, using the active language and font metrics. */
@EventBusSubscriber(modid = GwoMod.MOD_ID, value = Dist.CLIENT)
public final class WeaponLoreTooltip {
    private WeaponLoreTooltip() {}

    @SubscribeEvent
    public static void wrapDescription(ItemTooltipEvent event) {
        var id = GunData.contentId(event.getItemStack());
        if (id == null) return;
        String key = "tooltip." + id.getNamespace() + ".weapon."
                + id.getPath().replace('/', '.') + ".description";
        var minecraft = Minecraft.getInstance();
        int width = Math.max(1, Math.min(240, minecraft.getWindow().getGuiScaledWidth() - 32));
        var tooltip = event.getToolTip();
        for (int index = 0; index < tooltip.size(); index++) {
            Component original = tooltip.get(index);
            if (!(original.getContents() instanceof TranslatableContents translation)
                    || !key.equals(translation.getKey())) continue;
            var wrapped = new ArrayList<Component>();
            for (var line : minecraft.font.getSplitter().splitLines(original, width, Style.EMPTY)) {
                var component = Component.empty();
                line.visitWithoutResult((style, text) -> {
                    component.append(Component.literal(text).setStyle(style));
                    return Optional.empty();
                }, Style.EMPTY);
                wrapped.add(component);
            }
            tooltip.remove(index);
            tooltip.addAll(index, wrapped);
            return;
        }
    }
}
