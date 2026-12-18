package com.sgr792.gwo.client.hud;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.resources.Identifier;

/** Sprite lookup belongs to the current GUI atlas. Each piece keeps its own tint and transform. */
record CrosshairQuadBatch(GuiGraphicsExtractor graphics, float alpha) {
    void rotated(Identifier sprite, float cx, float cy, int turn,
                 float left, float top, int width, int height) {
        var pose = graphics.pose();
        pose.pushMatrix();
        try {
            pose.translate(cx, cy);
            pose.rotate(turn * (float) (Math.PI / 2.0));
            pose.translate(left, top);
            graphics.blitSprite(GuiPipeline.TEXTURED, sprite, 0, 0, width, height, alpha);
        } finally {
            pose.popMatrix();
        }
    }
}
