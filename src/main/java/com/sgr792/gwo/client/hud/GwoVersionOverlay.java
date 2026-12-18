package com.sgr792.gwo.client.hud;

import com.sgr792.gwo.GwoMod;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;

final class GwoVersionOverlay {
    private static final String LABEL = "GWO " + GwoMod.version();
    private static final int MARGIN = 4;

    private GwoVersionOverlay() {}

    static float left(GuiGraphicsExtractor graphics, Minecraft minecraft, float hudScale) {
        return graphics.guiWidth() - (MARGIN + minecraft.font.width(LABEL)) * scale(minecraft, hudScale);
    }

    private static float scale(Minecraft minecraft, float hudScale) {
        double guiScale = minecraft.getWindow().getGuiScale();
        // Use whole framebuffer pixels for legible glyphs at small window sizes.
        long pixelScale = Math.max(1, Math.round(hudScale * guiScale));
        return (float) Math.min(1.0, pixelScale / guiScale);
    }

    static void draw(GuiGraphicsExtractor graphics, Minecraft minecraft, float hudScale) {
        float scale = scale(minecraft, hudScale);
        var pose = graphics.pose();
        pose.pushMatrix();
        pose.translate(graphics.guiWidth(), graphics.guiHeight());
        pose.scale(scale, scale);
        graphics.text(minecraft.font, LABEL, -MARGIN - minecraft.font.width(LABEL),
                -MARGIN - minecraft.font.lineHeight, 0xFFBFBFBF, true);
        pose.popMatrix();
    }
}
