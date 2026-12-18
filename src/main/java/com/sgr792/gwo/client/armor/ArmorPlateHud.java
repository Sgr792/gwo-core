package com.sgr792.gwo.client.armor;

import com.sgr792.gwo.GwoMod;
import com.sgr792.gwo.armor.ArmorPlateSystem;
import com.sgr792.gwo.client.hud.HudViewport;
import com.sgr792.gwo.client.hud.CachedHudPanel;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;

/** Draws the armor bar by layering the background, mask and plate indicators. */
public final class ArmorPlateHud {
    private static final Identifier BACKGROUND = texture("bar_backplate.png");
    private static final Identifier MASK = texture("bar_mask.png");
    private static final Identifier OUTLINE = texture("bar_border.png");
    private static final Identifier PIP = texture("segment_fill.png");
    private static final Identifier PIP_OUTLINE = texture("segment_border.png");

    private static final int SOURCE_WIDTH = 256;
    private static final int SOURCE_HEIGHT = 32;
    private static final int PIP_SOURCE_WIDTH = 84;
    private static final int WIDTH = 96;
    private static final int HEIGHT = 12;
    private static final int PIP_WIDTH = 31;
    private static final int PIP_STEP = 32;
    private static final float COUNT_SCALE = 0.75F;
    private static final long PULSE_NANOS = 360_000_000L;

    private static boolean initialized;
    private static float targetPoints;
    private static float displayedPoints;
    private static long lastFrameNanos;
    private static long pulseStartedNanos;
    private static int pulseSegment = -1;
    private static Pulse pulse = Pulse.NONE;

    private record PanelState(float points, int reserve, boolean creative) {}

    private ArmorPlateHud() {
    }

    static void clear() {
        initialized = false;
        targetPoints = displayedPoints = 0.0F;
        lastFrameNanos = pulseStartedNanos = 0L;
        pulseSegment = -1;
        pulse = Pulse.NONE;
    }

    public static void acceptPoints(float points, boolean animate) {
        float next = Math.clamp(points, 0.0F, ArmorPlateSystem.MAX_POINTS);
        if (!initialized) {
            initialized = true;
            targetPoints = next;
            displayedPoints = next;
            return;
        }
        float previous = targetPoints;
        targetPoints = next;
        if (!animate || Math.abs(next - previous) < 0.001F) {
            if (!animate) displayedPoints = next;
            return;
        }
        pulse = next > previous ? Pulse.INSERT : Pulse.DAMAGE;
        float affected = next > previous ? next : previous;
        pulseSegment = Math.clamp((int) Math.ceil(Math.max(affected, 0.001F)
                / ArmorPlateSystem.POINTS_PER_PLATE) - 1, 0, ArmorPlateSystem.MAX_PLATES - 1);
        pulseStartedNanos = System.nanoTime();
    }

    public static void render(GuiGraphicsExtractor graphics, Minecraft minecraft, float authoritativePoints) {
        if (graphics == null || minecraft == null || minecraft.player == null
                || minecraft.player.isSpectator()) return;
        if (!initialized) acceptPoints(authoritativePoints, false);
        else if (Math.abs(authoritativePoints - targetPoints) > 0.001F) acceptPoints(authoritativePoints, false);

        LocalPlayer player = minecraft.player;
        int reserve = reserveCount(player);
        if (targetPoints <= 0.0F && reserve <= 0 && !ClientArmorPlateController.active()) return;

        long now = System.nanoTime();
        float dt = lastFrameNanos == 0L ? 1.0F / 60.0F
                : Math.clamp((now - lastFrameNanos) / 1_000_000_000.0F, 0.0F, 0.1F);
        lastFrameNanos = now;
        float response = targetPoints > displayedPoints ? 18.0F : 24.0F;
        displayedPoints += (targetPoints - displayedPoints)
                * (1.0F - (float) Math.exp(-response * dt));
        if (Math.abs(displayedPoints - targetPoints) < 0.005F) displayedPoints = targetPoints;

        var window = minecraft.getWindow();
        HudViewport viewport = HudViewport.forWindow(window.getWidth(), window.getHeight(),
                window.getGuiScale());
        float left = (graphics.guiWidth() - WIDTH * viewport.scale()) * 0.5F;
        float top = panelTop(graphics.guiHeight(), viewport.scale());
        java.util.function.Consumer<GuiGraphicsExtractor> draw = target -> drawAt(target, minecraft, player, reserve, now, viewport, left, top);
        // Fractional/animated fills use vanilla's screen-space scissor. Keep that path exact.
        if (pulse == Pulse.NONE && displayedPoints == targetPoints
                && displayedPoints % ArmorPlateSystem.POINTS_PER_PLATE == 0
                && window.getGuiScale() == Math.rint(window.getGuiScale())) {
            boolean creative = player.getAbilities().instabuild;
            if (CachedHudPanel.ARMOR.drawIfStable(graphics, new PanelState(displayedPoints, reserve, creative), () -> {
                String count = creative ? "∞" : Integer.toString(reserve);
                float right = left + (WIDTH + 4 + (minecraft.font.width(count) + 2) * COUNT_SCALE) * viewport.scale();
                return new CachedHudPanel.Bounds(left, top, right, top + HEIGHT * viewport.scale());
            }, draw)) return;
        } else {
            CachedHudPanel.ARMOR.invalidate();
        }
        draw.accept(graphics);
    }

    private static void drawAt(GuiGraphicsExtractor graphics, Minecraft minecraft, LocalPlayer player, int reserve,
                               long now, HudViewport viewport, float left, float top) {
        graphics.pose().pushMatrix();
        graphics.pose().translate(left, top);
        graphics.pose().scale(viewport.scale(), viewport.scale());
        try {
            renderPanel(graphics, minecraft, player, reserve, now);
        } finally {
            graphics.pose().popMatrix();
        }
    }

    static float panelTop(int guiHeight, float scale) {
        // Anchor the lower edge above the vanilla HUD in GUI units; only the artwork scales.
        return guiHeight - 48.0F - HEIGHT * scale;
    }

    private static void renderPanel(GuiGraphicsExtractor graphics, Minecraft minecraft, LocalPlayer player,
                                    int reserve, long now) {
        int x = 0;
        int y = 0;

        drawFull(graphics, BACKGROUND, x, y, tint(0.035F, 0.055F, 0.075F, 0.78F));
        drawFull(graphics, MASK, x, y, tint(0.12F, 0.19F, 0.24F, 0.72F));

        drawSegments(graphics, minecraft.getWindow().getGuiScale(), x, y);

        drawFull(graphics, OUTLINE, x, y, tint(0.93F, 0.97F, 1.0F, 0.92F));
        renderPulse(graphics, x, y, now);

        String count = player.getAbilities().instabuild ? "∞" : Integer.toString(reserve);
        int countX = x + WIDTH + 4;
        int scaledLineHeight = Math.round(minecraft.font.lineHeight * COUNT_SCALE);
        int countY = y + (HEIGHT - scaledLineHeight) / 2;
        graphics.pose().pushMatrix();
        graphics.pose().translate(countX, countY);
        graphics.pose().scale(COUNT_SCALE, COUNT_SCALE);
        graphics.text(minecraft.font, count, 0, 0, 0xFFEAF7FF, true);
        graphics.pose().popMatrix();

    }

    private static void drawSegments(GuiGraphicsExtractor graphics, double guiScale, int x, int y) {
        // The three rectangles do not overlap. Fills and borders can each share a draw.
        int fullPips = Math.clamp((int) (displayedPoints / ArmorPlateSystem.POINTS_PER_PLATE),
                0, ArmorPlateSystem.MAX_PLATES);
        boolean integerGuiScale = guiScale == Math.rint(guiScale);
        int fillColor = tint(0.72F, 0.91F, 1.0F, 1.0F);
        if (integerGuiScale && fullPips > 0) drawPipRow(graphics, PIP, x, y, fullPips, fillColor);
        // At integer GUI scales the old outward-rounded scissor contains every full pip.
        // Keep the original physical clip for partial fills and fractional GUI scales.
        for (int index = integerGuiScale ? fullPips : 0; index < ArmorPlateSystem.MAX_PLATES; index++) {
            float fill = segmentFill(displayedPoints, index);
            if (fill <= 0.0F) break;
            int pipX = x + index * PIP_STEP;
            int filledPixels = Math.max(1, Math.round(PIP_WIDTH * fill));
            enablePanelScissor(graphics, pipX, y, pipX + filledPixels, y + HEIGHT);
            drawPip(graphics, PIP, pipX, y, fillColor);
            graphics.disableScissor();
        }
        drawPipRow(graphics, PIP_OUTLINE, x, y, ArmorPlateSystem.MAX_PLATES, tint(0.72F, 0.84F, 0.90F, 0.72F));
    }

    private static void drawPipRow(GuiGraphicsExtractor graphics, Identifier texture, int x, int y, int count, int color) {
        for (int i = 0; i < count; i++) drawPip(graphics, texture, x + i * PIP_STEP, y, color);
    }

    static float segmentFill(float points, int segment) {
        if (segment < 0 || segment >= ArmorPlateSystem.MAX_PLATES) return 0.0F;
        return Math.clamp((points - segment * ArmorPlateSystem.POINTS_PER_PLATE)
                / ArmorPlateSystem.POINTS_PER_PLATE, 0.0F, 1.0F);
    }

    static int reserveCount(LocalPlayer player) {
        if (player == null) return 0;
        int count = 0;
        for (int slot = 0; slot < player.getInventory().getContainerSize(); slot++) {
            ItemStack stack = player.getInventory().getItem(slot);
            if (stack.is(GwoMod.ARMOR_PLATE.get())) count += stack.getCount();
        }
        return count;
    }

    private static void renderPulse(GuiGraphicsExtractor graphics, int x, int y, long now) {
        if (pulse == Pulse.NONE || pulseSegment < 0) return;
        float progress = (now - pulseStartedNanos) / (float) PULSE_NANOS;
        if (progress >= 1.0F) {
            pulse = Pulse.NONE;
            pulseSegment = -1;
            return;
        }
        float alpha = (1.0F - progress) * (0.55F + 0.45F
                * (float) Math.abs(Math.sin(progress * Math.PI * 4.0F)));
        int left = x + pulseSegment * PIP_STEP;
        int filledPixels = Math.round(PIP_WIDTH * segmentFill(displayedPoints, pulseSegment));
        if (filledPixels <= 0) return;
        enablePanelScissor(graphics, left, y,
                Math.min(x + WIDTH, left + filledPixels), y + HEIGHT);
        int tint = pulse == Pulse.INSERT ? tint(0.65F, 0.95F, 1.0F, alpha) : tint(1.0F, 1.0F, 1.0F, alpha);
        drawPip(graphics, PIP, left, y, tint);
        graphics.disableScissor();
    }

    private static void drawFull(GuiGraphicsExtractor graphics, Identifier texture, int x, int y, int color) {
        graphics.blit(net.minecraft.client.gui.GuiPipeline.TEXTURED, texture, x, y, 0, 0, WIDTH, HEIGHT, SOURCE_WIDTH, SOURCE_HEIGHT, SOURCE_WIDTH, SOURCE_HEIGHT, color);
    }

    private static void enablePanelScissor(GuiGraphicsExtractor graphics, int left, int top, int right, int bottom) {
        graphics.enableScissor(left, top, right, bottom);
    }

    private static void drawPip(GuiGraphicsExtractor graphics, Identifier texture, int x, int y, int color) {
        graphics.blit(net.minecraft.client.gui.GuiPipeline.TEXTURED, texture, x, y, 0, 0, PIP_WIDTH, HEIGHT, PIP_SOURCE_WIDTH, SOURCE_HEIGHT, PIP_SOURCE_WIDTH, SOURCE_HEIGHT, color);
    }

    private static int tint(float red, float green, float blue, float alpha) {
        return net.minecraft.util.ARGB.colorFromFloat(alpha, red, green, blue);
    }

    private static Identifier texture(String name) {
        return Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, "textures/gui/armor/" + name);
    }

    private enum Pulse { NONE, INSERT, DAMAGE }
}
