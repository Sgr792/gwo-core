package com.sgr792.gwo.client.hud;

import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.commands.GpuFence;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.sgr792.gwo.client.render.GwoEffectBatch;
import net.minecraft.client.renderer.Projection;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.sgr792.gwo.client.GltfGunRenderer;
import com.sgr792.gwo.client.GltfModelCache;
import com.sgr792.gwo.client.render.context.GunRenderObject;
import com.sgr792.gwo.client.render.context.GunRenderObjectCache;
import com.sgr792.gwo.modular.ModuleTree;
import java.util.HashSet;
import com.sgr792.gwo.client.render.warmup.GwoRenderWarmup;
import com.sgr792.gwo.client.runtime.ClientModuleTreeCache;
import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.item.GunData;
import java.nio.ByteBuffer;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix4f;
import org.joml.Quaternionf;

/**
 * Generates a side-profile HUD silhouette only when the installed module signature changes.
 * Normal HUD frames draw the cached GPU texture and never render the weapon model again.
 */
public final class HudWeaponIconRenderer {
    static final int TARGET_WIDTH = 512;
    static final int TARGET_HEIGHT = 256;
    private static final int SOLID_ALPHA = 160;
    private static final HudWeaponIconCache<Entry> CACHE =
            new HudWeaponIconCache<>(entry -> entry.target().destroyBuffers());
    private static final Map<ClientModuleTreeCache.Snapshot, ClientModuleTreeCache.Snapshot> HUD_SNAPSHOTS =
            new LinkedHashMap<>(16, 0.75F, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<ClientModuleTreeCache.Snapshot,
                        ClientModuleTreeCache.Snapshot> eldest) {
                    return size() > 128;
                }
            };

    private static Pending pending;
    private HudWeaponIconRenderer() {}

    public static boolean render(GuiGraphicsExtractor graphics, ItemStack stack, GunDefinition definition,
                                 GltfGunRenderer renderer, int x, int y, int width, int height) {

        if (graphics == null || stack == null || stack.isEmpty() || definition == null || renderer == null
                || !RenderSystem.isOnRenderThread()) {
            return false;
        }
        ClientModuleTreeCache.Snapshot snapshot = HUD_SNAPSHOTS.computeIfAbsent(
                ClientModuleTreeCache.get(stack), HudWeaponIconRenderer::withoutCharms);
        var key = new HudWeaponIconCache.Key(contentKey(stack, definition), snapshot.signature());
        if (pending != null && !key.equals(pending.key)) discardPending();
        Entry entry = CACHE.get(key);
        if (entry == null) {
            entry = CACHE.resolve(key, System.nanoTime(),
                    () -> GwoRenderWarmup.allowHudIconRender(stack)
                            && com.sgr792.gwo.client.StaticGunDisplay.previewReady(
                                GltfModelCache.getGunIfReady(definition.gltfModel()), definition, snapshot),
                    () -> generate(key, stack, definition, snapshot, renderer), () -> pending != null);
        }
        if (entry == null) return false;
        draw(graphics, entry, x, y, width, height);
        return true;

    }

    public static void clear() {
        if (!RenderSystem.isOnRenderThread()) {
            net.minecraft.client.Minecraft.getInstance().execute(HudWeaponIconRenderer::clearOnRenderThread);
            return;
        }
        clearOnRenderThread();
    }

    static String contentKey(ItemStack stack, GunDefinition definition) {
        Identifier contentId = GunData.contentId(stack);
        if (contentId != null) return contentId.toString();
        return definition.gltfModel() == null ? "" : definition.gltfModel().toString();
    }

    /** A HUD-only view: never changes the installed modules or their render parameters. */
    static ClientModuleTreeCache.Snapshot withoutCharms(ClientModuleTreeCache.Snapshot snapshot) {
        var excluded = new HashSet<String>();
        for (ModuleTree.Unit unit : snapshot.units()) {
            if (!unit.nodeId().equals(snapshot.rootNodeId())
                    && ("cosmetic".equalsIgnoreCase(unit.slotName())
                    || "cosmetic".equalsIgnoreCase(unit.type()))) {
                excluded.add(unit.nodeId());
            }
        }
        if (excluded.isEmpty()) return snapshot;
        boolean changed;
        do {
            changed = false;
            for (ModuleTree.Unit unit : snapshot.units()) {
                if (!unit.nodeId().equals(snapshot.rootNodeId()) && excluded.contains(unit.parentId())) {
                    changed |= excluded.add(unit.nodeId());
                }
            }
        } while (changed);
        return ClientModuleTreeCache.Snapshot.of(snapshot.rootNodeId(), snapshot.units().stream()
                .filter(unit -> !excluded.contains(unit.nodeId())).toList());
    }

    private static Entry generate(HudWeaponIconCache.Key key, ItemStack stack,
                                  GunDefinition definition, ClientModuleTreeCache.Snapshot snapshot, GltfGunRenderer renderer) {
        try {
            if (pending == null) {
                var model = GltfModelCache.getGunIfReady(definition.gltfModel());
                if (model == null || model.isEmpty()) return null;
                var texture = definition.gltfTexture() == null
                        ? Identifier.withDefaultNamespace("textures/misc/white.png") : definition.gltfTexture();
                var object = GunRenderObjectCache.get(definition, snapshot, model, texture, "hud_without_charms", null);
                pending = new Pending(key, object);
                pending.submit(stack, renderer);
                return null;
            }
            if (!pending.fence.awaitCompletion(0L)) return null;
            pending.fence.close();
            pending.fence = null;
            var bounds = pending.bounds();
            if (bounds != null && bounds.touchesEdge() && pending.attempts < 4) {
                pending.scale *= .68f;
                pending.submit(stack, renderer);
                return null;
            }
            TextureTarget composite = bounds == null ? null : bakeComposite(pending.source);
            discardPending();
            return composite == null ? null : new Entry(composite, bounds.withMargin(12));
        } catch (RuntimeException failure) {
            discardPending();
            com.mojang.logging.LogUtils.getLogger().warn("GWO HUD icon generation failed for {}", key, failure);
            return null;
        }
    }

    private static void discardPending() {
        if (pending == null) return;
        if (pending.fence != null) pending.fence.close();
        if (pending.readback != null) pending.readback.close();
        pending.source.destroyBuffers();
        pending = null;
    }

    private static final class Pending {
        final HudWeaponIconCache.Key key;
        final GunRenderObject object;
        final TextureTarget source = new TextureTarget("GWO icon", TARGET_WIDTH, TARGET_HEIGHT,
                GpuFormat.RGBA8_UNORM, GpuFormat.D32_FLOAT);
        GpuBuffer readback;
        GpuFence fence;
        float scale = 8f;
        int attempts;

        Pending(HudWeaponIconCache.Key key, GunRenderObject object) {
            this.key = key;
            this.object = object;
        }

        void submit(ItemStack stack, GltfGunRenderer renderer) {
            renderTarget(source, stack, object, renderer, scale);
            var device = RenderSystem.getDevice();
            if (readback == null) readback = device.createBuffer(() -> "GWO HUD alpha",
                    GpuBuffer.USAGE_MAP_READ | GpuBuffer.USAGE_COPY_DST, (long) TARGET_WIDTH * TARGET_HEIGHT * 4);
            var commands = device.createCommandEncoder();
            commands.copyTextureToBuffer(source.getColorTexture(), readback, 0L, 0);
            fence = commands.createFence();
            commands.submit();
            attempts++;
        }

        Bounds bounds() {
            try (var mapped = readback.map(true, false)) {
                return solidBounds(mapped.data());
            }
        }
    }

    /** Keep straight alpha here. The GUI applies the blend when the icon is drawn. */
    private static TextureTarget bakeComposite(TextureTarget source) {
        var composite = new TextureTarget("GWO silhouette", TARGET_WIDTH, TARGET_HEIGHT, GpuFormat.RGBA8_UNORM, null);
        var encoder = RenderSystem.getDevice().createCommandEncoder();
        encoder.clearColorTexture(composite.getColorTexture(), new org.joml.Vector4f(0.0F));
        try {
            com.sgr792.gwo.client.render.fx.PostPipeline.ICON.draw(composite.getColorTextureView(), null,
                    source.getColorTextureView());
            return composite;
        } catch (RuntimeException e) {
            composite.destroyBuffers();
            throw e;
        }
    }

    private static void renderTarget(TextureTarget target, ItemStack stack, GunRenderObject renderObject,
                                     GltfGunRenderer renderer, float scale) {
        var commands = RenderSystem.getDevice().createCommandEncoder();
        commands.clearColorTexture(target.getColorTexture(), new org.joml.Vector4f(0.0F));
        commands.clearDepthTexture(target.getDepthTexture(), 0.0);
        var projection = new Projection();
        projection.setupOrtho(-1000, 1000, TARGET_WIDTH, TARGET_HEIGHT, true);
        PoseStack poses = new PoseStack();
        poses.translate(TARGET_WIDTH * 0.5F, TARGET_HEIGHT * 0.53F, 0.0F);
        poses.scale(scale, -scale, scale);
        poses.rotate(new Quaternionf().rotationY((float) Math.PI));
        GwoEffectBatch.render("GWO HUD model", projection.getMatrix(new Matrix4f()),
                com.mojang.blaze3d.ProjectionType.ORTHOGRAPHIC, target.getColorTextureView(), target.getDepthTextureView(),
                buffers -> renderer.renderModifyScreen(stack, renderObject, poses, buffers,
                        0x00F000F0, OverlayTexture.NO_OVERLAY, 1.0F));
    }

    private static Bounds solidBounds(ByteBuffer pixels) {
        int minX = TARGET_WIDTH;
        int minY = TARGET_HEIGHT;
        int maxX = -1;
        int maxY = -1;
        for (int py = 0; py < TARGET_HEIGHT; py++) {
            int row = py * TARGET_WIDTH * 4;
            for (int px = 0; px < TARGET_WIDTH; px++) {
                int alpha = pixels.get(row + px * 4 + 3) & 0xFF;
                if (alpha < SOLID_ALPHA) continue;
                minX = Math.min(minX, px);
                minY = Math.min(minY, py);
                maxX = Math.max(maxX, px);
                maxY = Math.max(maxY, py);
            }
        }
        return maxX < minX || maxY < minY ? null : new Bounds(minX, minY, maxX, maxY);
    }

    private static void draw(GuiGraphicsExtractor graphics, Entry entry, int x, int y, int width, int height) {
        Bounds bounds = entry.bounds();
        float sourceAspect = bounds.width() / (float) Math.max(1, bounds.height());
        float drawWidth = width;
        float drawHeight = drawWidth / sourceAspect;
        if (drawHeight > height) {
            drawHeight = height;
            drawWidth = drawHeight * sourceAspect;
        }
        float left = x + (width - drawWidth) * 0.5F;
        float top = y + (height - drawHeight) * 0.5F;
        float right = left + drawWidth;
        float bottom = top + drawHeight;
        float u0 = bounds.minX() / (float) TARGET_WIDTH;
        float u1 = (bounds.maxX() + 1.0F) / TARGET_WIDTH;
        float vBottom = bounds.minY() / (float) TARGET_HEIGHT;
        float vTop = (bounds.maxY() + 1.0F) / TARGET_HEIGHT;

        graphics.pose().pushMatrix();
        try {
            graphics.pose().translate(left, top);
            graphics.pose().scale(right - left, bottom - top);
            graphics.blit(entry.target().getColorTextureView(), RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR),
                    0, 0, 1, 1, u0, u1, vTop, vBottom);
        } finally {
            graphics.pose().popMatrix();
        }
    }

    private static void clearOnRenderThread() {
        try {
            CachedHudPanel.clearAll();
            GunHudEventHandler.clearPanelResources();
            discardPending();
            CACHE.clear();
        } finally {
            HUD_SNAPSHOTS.clear();
        }
    }

    private record Entry(TextureTarget target, Bounds bounds) {}

    private record Bounds(int minX, int minY, int maxX, int maxY) {
        int width() {
            return maxX - minX + 1;
        }

        int height() {
            return maxY - minY + 1;
        }

        boolean touchesEdge() {
            return minX <= 2 || minY <= 2 || maxX >= TARGET_WIDTH - 3 || maxY >= TARGET_HEIGHT - 3;
        }

        Bounds withMargin(int margin) {
            return new Bounds(Math.max(0, minX - margin), Math.max(0, minY - margin),
                    Math.min(TARGET_WIDTH - 1, maxX + margin),
                    Math.min(TARGET_HEIGHT - 1, maxY + margin));
        }
    }
}
