package com.sgr792.gwo.client.hud;

import java.util.Arrays;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;

/** Collects disjoint selector icons in two ordered GUI groups. */
final class HudTintedIcon {
    private Identifier[] spriteIds = new Identifier[8];
    private int[] placements = new int[spriteIds.length * 3];
    private boolean[] selected = new boolean[spriteIds.length];
    private int count;

    void begin() {
        count = 0;
    }

    void add(Identifier id, int x, int y, int size, boolean active) {
        if (count == spriteIds.length) {
            spriteIds = Arrays.copyOf(spriteIds, count * 2);
            placements = Arrays.copyOf(placements, spriteIds.length * 3);
            selected = Arrays.copyOf(selected, spriteIds.length);
        }
        spriteIds[count] = id;
        selected[count] = active;
        int slot = count++ * 3;
        placements[slot] = x;
        placements[slot + 1] = y;
        placements[slot + 2] = size;
    }

    void draw(GuiGraphicsExtractor graphics, float brightness) {
        drawGroup(graphics, brightness, false);
        drawGroup(graphics, brightness, true);
    }

    private void drawGroup(GuiGraphicsExtractor graphics, float brightness, boolean active) {
        int color = active ? -1 : net.minecraft.util.ARGB.colorFromFloat(1.0F, brightness, brightness, brightness);
        for (int i = 0; i < count; i++) {
            if (selected[i] != active) continue;
            int size = placements[i * 3 + 2];
            graphics.blitSprite(net.minecraft.client.gui.GuiPipeline.TEXTURED, spriteIds[i],
                    placements[i * 3], placements[i * 3 + 1], size, size, color);
        }
    }
}
