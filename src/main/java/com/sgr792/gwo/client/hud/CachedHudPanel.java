package com.sgr792.gwo.client.hud;

import java.util.ArrayList;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.state.gui.GuiElementRenderState;
import net.minecraft.client.renderer.state.gui.GuiItemRenderState;
import net.minecraft.client.renderer.state.gui.GuiRenderState;
import net.minecraft.client.renderer.state.gui.GuiTextRenderState;
import net.minecraft.client.renderer.state.gui.pip.PictureInPictureRenderState;
import net.minecraft.locale.Language;

/** Cache GUI submissions in their original order, including text, tint, clips and blend modes. */
public final class CachedHudPanel {
    public static final CachedHudPanel WEAPON = new CachedHudPanel(true);
    public static final CachedHudPanel ARMOR = new CachedHudPanel(false);
    private Object state;
    private Language language;
    private boolean forceUnicode, japaneseGlyphs;
    private int width, height;
    private double guiScale;
    private final CaptureDelay captureDelay;
    private Recording ready;

    private CachedHudPanel(boolean fastCapture) {
        captureDelay = new CaptureDelay(fastCapture);
    }

    static final class CaptureDelay {
        private static final long STABLE_NANOS = 160_000_000L;
        private static final long FAST_WINDOW_NANOS = 32_000_000L;
        private static final int FAST_DIRECT_DRAWS = 10;
        private final boolean fastCapture;
        private long stableSince;
        private long failedAt;
        private boolean waitingToRetry;
        private int directDraws;

        CaptureDelay(boolean fastCapture) {
            this.fastCapture = fastCapture;
        }

        void stateChanged(long now) {
            stableSince = now;
            directDraws = 0;
        }

        boolean dueAfterDirectDraw(long now) {
            if (waitingToRetry) {
                if (now - failedAt < STABLE_NANOS) return false;
                waitingToRetry = false;
            }
            long stableNanos = now - stableSince;
            if (stableNanos >= STABLE_NANOS) return true;
            // At high frame rates a single ammo value already spans many identical HUD draws.
            return fastCapture && stableNanos <= FAST_WINDOW_NANOS && ++directDraws >= FAST_DIRECT_DRAWS;
        }

        void captureFailed(long now) {
            failedAt = now;
            waitingToRetry = true;
        }
    }

    public record Bounds(float left, float top, float right, float bottom) {}

    record Pixels(int left, int bottom, int width, int height) {
        static Pixels from(Bounds b, int width, int height, float scaleX, float scaleY) {
            int x0 = Math.clamp((int) Math.floor(b.left * scaleX) - 2, 0, width);
            int x1 = Math.clamp((int) Math.ceil(b.right * scaleX) + 2, x0, width);
            int y0 = Math.clamp((int) Math.floor(b.top * scaleY) - 2, 0, height);
            int y1 = Math.clamp((int) Math.ceil(b.bottom * scaleY) + 2, y0, height);
            return new Pixels(x0, height - y1, x1 - x0, y1 - y0);
        }
    }

    private static final class Recording extends GuiRenderState {
        private final ArrayList<Consumer<GuiRenderState>> commands = new ArrayList<>();

        @Override public void addText(GuiTextRenderState value) { commands.add(g -> g.addText(value)); }
        @Override public void addItem(GuiItemRenderState value) { commands.add(g -> g.addItem(value)); }
        @Override public void addGuiElement(GuiElementRenderState value) { commands.add(g -> g.addGuiElement(value)); }
        @Override public void addPicturesInPictureState(PictureInPictureRenderState value) {
            commands.add(g -> g.addPicturesInPictureState(value));
        }
        void replay(GuiRenderState target) { for (var command : commands) command.accept(target); }
    }

    /** A miss leaves the ordinary direct draw to the caller. */
    public boolean drawIfStable(GuiGraphicsExtractor graphics, Object current, Supplier<Bounds> bounds,
                                Consumer<GuiGraphicsExtractor> draw) {
        var mc = Minecraft.getInstance();
        var pose = graphics.pose();
        if (mc.gui.screen() != null || graphics.peekScissorStack() != null || pose.m00() != 1 || pose.m11() != 1
                || pose.m10() != 0 || pose.m01() != 0 || pose.m20() != 0 || pose.m21() != 0) return false;
        var window = mc.getWindow();
        boolean unicode = mc.options.forceUnicodeFont().get();
        boolean japanese = mc.options.japaneseGlyphVariants().get();
        if (!current.equals(state) || language != Language.getInstance() || forceUnicode != unicode
                || japaneseGlyphs != japanese || width != window.getWidth()
                || height != window.getHeight() || guiScale != window.getGuiScale()) {
            state = current;
            language = Language.getInstance();
            forceUnicode = unicode;
            japaneseGlyphs = japanese;
            width = window.getWidth();
            height = window.getHeight();
            guiScale = window.getGuiScale();
            captureDelay.stateChanged(System.nanoTime());
            ready = null;
            return false;
        }
        if (ready == null) {
            if (!captureDelay.dueAfterDirectDraw(System.nanoTime())) return false;
            var pixels = Pixels.from(bounds.get(), width, height, (float) guiScale, (float) guiScale);
            if (pixels.width <= 0 || pixels.height <= 0) return false;
            var recording = new Recording();
            draw.accept(new GuiGraphicsExtractor(mc, recording, graphics.mouseX(), graphics.mouseY()));
            if (recording.commands.isEmpty()) {
                captureDelay.captureFailed(System.nanoTime());
                return false;
            }
            ready = recording;
        }
        ready.replay(mc.gameRenderer.gameRenderState().guiRenderState);
        return true;
    }

    public void invalidate() {
        state = null;
        ready = null;
    }

    static void clearAll() {
        WEAPON.invalidate();
        ARMOR.invalidate();
    }
}
