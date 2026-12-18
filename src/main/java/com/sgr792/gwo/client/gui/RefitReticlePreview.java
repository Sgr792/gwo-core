package com.sgr792.gwo.client.gui;

import com.mojang.blaze3d.platform.NativeImage;
import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.modular.HybridSightState;
import com.sgr792.gwo.modular.ModuleTree;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import net.minecraft.util.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import com.sgr792.gwo.client.render.GwoImageTexture;
import com.mojang.renderpearl.api.textures.FilterMode;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;

/** Screen-local thumbnails, sampled at the size actually drawn on the framebuffer. */
final class RefitReticlePreview implements AutoCloseable {
    private final LinkedHashMap<Key, CompletableFuture<int[]>> samples = new LinkedHashMap<>(16, .75F, true);
    private GunDefinition.ModuleDefinition selected;
    private List<ModuleTree.Unit> lastPreviewUnits;
    private Source source;
    private Key uploaded;
    private static final java.util.concurrent.atomic.AtomicLong IDS = new java.util.concurrent.atomic.AtomicLong();
    private final GwoImageTexture texture = new GwoImageTexture(
            Identifier.fromNamespaceAndPath("gwo", "dynamic/refit_reticle_" + IDS.incrementAndGet()), FilterMode.LINEAR);

    void draw(GuiGraphicsExtractor graphics, RefitAttachmentDetailLayout.Rect panel, GunDefinition.ModuleDefinition module,
              ItemStack stack, List<ModuleTree.Unit> installed, List<ModuleTree.Unit> previewUnits, double pixelsPerUnit) {
        if (module == null) return;
        if (module != selected || previewUnits != lastPreviewUnits) {
            var channel = HybridSightState.defaultChannel(module);
            if (HybridSightState.isHybrid(module)) {
                for (var unit : installed) {
                    if (module.id().equals(unit.moduleId())) {
                        channel = HybridSightState.activeChannel(stack, new HybridSightState.ActiveSight(unit, module));
                        break;
                    }
                }
            }
            selected = module;
            lastPreviewUnits = previewUnits;
            source = Source.resolve(module, channel);
        }
        if (source == null) return;
        var bounds = RefitAttachmentDetailLayout.reticlePreviewImage(panel);
        // Projected dots use the existing 38-unit preview reference. Etched scales use the full field.
        int reference = source.magnified() ? bounds.width() : Math.min(38, bounds.width());
        int side = Math.max(1, Math.round(reference * source.displayScale()));
        var image = new RefitAttachmentDetailLayout.Rect(bounds.centerX() - side / 2, bounds.centerY() - side / 2, side, side);
        int size = Math.clamp((int) Math.round(image.width() * pixelsPerUnit), 1, 512);
        if (uploaded == null || uploaded.source() != source || uploaded.size() != size) {
            if (!prepare(new Key(source, size))) return;
        }
        if (source.magnified()) {
            graphics.fill(image.x(), image.y(), image.right(), image.bottom(), 0xff879093);
        }
        graphics.blit(net.minecraft.client.gui.GuiPipeline.TEXTURED, texture.id(), image.x(), image.y(), 0, 0, image.width(), image.height(), size, size, size, size);
    }

    private boolean prepare(Key key) {
        var future = samples.get(key);
        if (future == null) {
            var resources = Minecraft.getInstance().getResourceManager();
            future = CompletableFuture.supplyAsync(() -> read(resources, key), Util.backgroundExecutor());
            samples.put(key, future);
            if (samples.size() > 16) samples.pollFirstEntry().getValue().cancel(false);
        }
        if (!future.isDone() || future.isCompletedExceptionally()) return false;
        int[] pixels = future.getNow(null);
        if (pixels == null) return false;
        try (var image = new NativeImage(key.size(), key.size(), false)) {
            for (int y = 0; y < key.size(); y++) {
                for (int x = 0; x < key.size(); x++) image.setPixelABGR(x, y, pixels[y * key.size() + x]);
            }
            texture.upload(image);
        }
        uploaded = key;
        return true;
    }

    private static int[] read(ResourceManager resources, Key key) {
        try (var stream = resources.open(key.source().texture()); var image = NativeImage.read(stream)) {
            return sample(image, key.source(), key.size());
        } catch (IOException ignored) {
            return null;
        }
    }

    // Integrate covered source texels before scaling. A point sample can miss an entire etched line.
    static int[] sample(NativeImage image, Source s, int size) {
        double sx = (double) image.getWidth() / s.canvasWidth();
        double sy = (double) image.getHeight() / s.canvasHeight();
        double dx = s.width() * sx / size, dy = s.height() * sy / size;
        int[] out = new int[size * size];
        for (int y = 0; y < size; y++) {
            double top = s.v() * sy + y * dy, bottom = top + dy;
            for (int x = 0; x < size; x++) {
                double left = s.u() * sx + x * dx, right = left + dx;
                double alpha = 0, red = 0, green = 0, blue = 0;
                int peak = 0;
                for (int iy = (int) top; iy < Math.min(image.getHeight(), Math.ceil(bottom)); iy++) {
                    double overlapY = Math.min(bottom, iy + 1) - Math.max(top, iy);
                    for (int ix = (int) left; ix < Math.min(image.getWidth(), Math.ceil(right)); ix++) {
                        int abgr = net.minecraft.util.ARGB.toABGR(image.getPixel(ix, iy));
                        int a = abgr >>> 24;
                        if (a == 0) continue;
                        double weight = a * overlapY * (Math.min(right, ix + 1) - Math.max(left, ix));
                        alpha += weight;
                        red += weight * (abgr & 255);
                        green += weight * ((abgr >>> 8) & 255);
                        blue += weight * ((abgr >>> 16) & 255);
                        peak = Math.max(peak, a);
                    }
                }
                if (alpha == 0) continue;
                double opacity = alpha / (dx * dy);
                if (s.magnified() && (dx > 1 || dy > 1)) opacity = Math.sqrt(opacity * peak);
                out[y * size + x] = (int) Math.round(opacity) << 24 | (int) Math.round(blue / alpha) << 16
                        | (int) Math.round(green / alpha) << 8 | (int) Math.round(red / alpha);
            }
        }
        return out;
    }

    record Source(Identifier texture, boolean magnified, float displayScale,
                  int u, int v, int width, int height, int canvasWidth, int canvasHeight) {
        static Source resolve(GunDefinition.ModuleDefinition module, HybridSightState.Channel channel) {
            boolean scope = channel == HybridSightState.Channel.SCOPE;
            boolean magnified = HybridSightState.isHybrid(module)
                    ? HybridSightState.opticType(module, channel) == GunDefinition.OpticModeType.MAGNIFIED
                    : !module.states().getOrDefault("scope_stencil_node", "").isBlank();
            var texture = module.reticleTexture();
            if (texture == null) {
                String path = HybridSightState.opticalState(module, "reticle_texture", scope, "");
                if (path.isBlank() || (texture = Identifier.tryParse(path)) == null) return null;
            }
            Map<String, String> states = module.states();
            boolean fixed = Boolean.parseBoolean(HybridSightState.opticalState(module, "reticle_fixed_screen_size", scope, "false"));
            // The shared reflex preview crop is also used by fixed-size reticles in ADS.
            boolean sharedReflexCrop = magnified && HybridSightState.isHybrid(module) && !fixed && module.reticleTexture() == null;
            if (sharedReflexCrop) return new Source(texture, true, 1, 0, 0, 1, 1, 1, 1);
            float scale = 1;
            try {
                float value = Float.parseFloat(states.getOrDefault("reticle_preview_scale", "1"));
                if (Float.isFinite(value)) scale = Math.clamp(value, .1F, 1);
            } catch (NumberFormatException ignored) {}
            int cw = number(states, "reticle_preview_texture_width", 256, 1);
            int ch = number(states, "reticle_preview_texture_height", 256, 1);
            return new Source(texture, magnified, scale, number(states, "reticle_preview_u", 0, 0),
                    number(states, "reticle_preview_v", 0, 0), number(states, "reticle_preview_width", cw, 1),
                    number(states, "reticle_preview_height", ch, 1), cw, ch);
        }

        private static int number(Map<String, String> states, String key, int fallback, int min) {
            try {
                return Math.clamp(Integer.parseInt(states.getOrDefault(key, Integer.toString(fallback))), min, 16384);
            } catch (NumberFormatException ignored) {
                return fallback;
            }
        }
    }

    private record Key(Source source, int size) {}

    @Override public void close() {
        for (var future : samples.values()) future.cancel(false);
        samples.clear();
        texture.close();
        uploaded = null;
    }
}
