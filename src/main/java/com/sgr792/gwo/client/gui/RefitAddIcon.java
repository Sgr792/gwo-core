package com.sgr792.gwo.client.gui;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.renderer.state.gui.GuiElementRenderState;
import org.joml.Matrix3x2f;

/** A rounded add control drawn in the normal GUI batch, with a one-pixel alpha fringe. */
final class RefitAddIcon {
    private static final int ARC_STEPS = 8;
    private static final int POINTS = 4 * (ARC_STEPS + 1);
    private static final float[] COS = new float[POINTS];
    private static final float[] SIN = new float[POINTS];

    static {
        for (int point = 0; point < POINTS; point++) {
            int corner = point / (ARC_STEPS + 1);
            int step = point % (ARC_STEPS + 1);
            double angle = Math.toRadians(-90.0 + 90.0 * corner + 90.0 * step / ARC_STEPS);
            COS[point] = (float) Math.cos(angle);
            SIN[point] = (float) Math.sin(angle);
        }
    }

    private RefitAddIcon() {}

    static void draw(GuiGraphicsExtractor graphics, RefitArmoryLayout.Rect bounds, double guiScale, int color) {
        var matrix = new Matrix3x2f(graphics.pose());
        var scissor = graphics.peekScissorStack();
        var area = new ScreenRectangle(bounds.x() - 1, bounds.y() - 1, bounds.width() + 2, bounds.height() + 2)
                .transformMaxBounds(matrix);
        if (scissor != null) area = area.intersection(scissor);
        if (area != null) graphics.submitGuiElementRenderState(new AddState(matrix, bounds, guiScale, color, scissor, area));
    }

    private record AddState(Matrix3x2f matrix, RefitArmoryLayout.Rect rect, double scale, int color,
                            ScreenRectangle scissorArea, ScreenRectangle bounds) implements GuiElementRenderState {
        public GuiPipeline pipeline() { return GuiPipeline.DEFAULT; }
        public TextureSetup textureSetup() { return TextureSetup.noTexture(); }
        public void buildVertices(VertexConsumer vertices) { emit(vertices, matrix, rect, scale, color); }
    }

    private static void emit(VertexConsumer vertices, Matrix3x2f matrix, RefitArmoryLayout.Rect bounds,
                             double guiScale, int color) {
        float physicalScale = (float) (Math.sqrt(matrix.m00() * matrix.m00()
                + matrix.m01() * matrix.m01()) * guiScale);
        float fringe = 1.0F / Math.max(0.01F, physicalScale);
        float size = Math.min(bounds.width(), bounds.height());
        float stroke = Math.max(size * 0.0375F, fringe * 1.25F);
        outline(vertices, matrix, bounds.x(), bounds.y(), bounds.width(), bounds.height(),
                size * 0.175F, stroke, fringe, color);
        float length = size * 0.55F + fringe;
        float thickness = stroke + fringe;
        float cx = bounds.x() + bounds.width() * 0.5F;
        float cy = bounds.y() + bounds.height() * 0.5F;
        fill(vertices, matrix, cx - length * 0.5F, cy - thickness * 0.5F,
                length, thickness, thickness * 0.5F, fringe, color);
        fill(vertices, matrix, cx - thickness * 0.5F, cy - length * 0.5F,
                thickness, length, thickness * 0.5F, fringe, color);
    }

    private static void outline(VertexConsumer vertices, Matrix3x2f matrix,
                                float x, float y, float width, float height, float radius,
                                float stroke, float fringe, int color) {
        int transparent = color & 0x00FFFFFF;
        band(vertices, matrix, x, y, width, height, radius, 0, fringe, transparent, color);
        band(vertices, matrix, x, y, width, height, radius, fringe, stroke, color, color);
        band(vertices, matrix, x, y, width, height, radius, stroke, stroke + fringe, color, transparent);
    }

    private static void fill(VertexConsumer vertices, Matrix3x2f matrix,
                             float x, float y, float width, float height, float radius,
                             float fringe, int color) {
        band(vertices, matrix, x, y, width, height, radius, 0, fringe, color & 0x00FFFFFF, color);
        float centerX = x + width * 0.5F;
        float centerY = y + height * 0.5F;
        for (int point = 0; point < POINTS; point++) {
            int next = (point + 1) % POINTS;
            vertices.addVertexWith2DPose(matrix, centerX, centerY).setColor(color);
            point(vertices, matrix, x, y, width, height, radius, fringe, next, color);
            point(vertices, matrix, x, y, width, height, radius, fringe, point, color);
            vertices.addVertexWith2DPose(matrix, centerX, centerY).setColor(color);
        }
    }

    private static void band(VertexConsumer vertices, Matrix3x2f matrix,
                             float x, float y, float width, float height, float radius,
                             float outerInset, float innerInset, int outerColor, int innerColor) {
        for (int point = 0; point < POINTS; point++) {
            int next = (point + 1) % POINTS;
            point(vertices, matrix, x, y, width, height, radius, outerInset, point, outerColor);
            point(vertices, matrix, x, y, width, height, radius, innerInset, point, innerColor);
            point(vertices, matrix, x, y, width, height, radius, innerInset, next, innerColor);
            point(vertices, matrix, x, y, width, height, radius, outerInset, next, outerColor);
        }
    }

    private static void point(VertexConsumer vertices, Matrix3x2f matrix,
                              float x, float y, float width, float height, float radius,
                              float inset, int point, int color) {
        int corner = point / (ARC_STEPS + 1);
        float cx = x + (corner < 2 ? width - radius : radius);
        float cy = y + (corner == 0 || corner == 3 ? radius : height - radius);
        float r = Math.max(0, radius - inset);
        vertices.addVertexWith2DPose(matrix, cx + COS[point] * r, cy + SIN[point] * r).setColor(color);
    }
}
