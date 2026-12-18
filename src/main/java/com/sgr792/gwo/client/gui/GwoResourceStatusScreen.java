package com.sgr792.gwo.client.gui;

import com.sgr792.gwo.GwoMod;
import com.sgr792.gwo.client.render.warmup.GwoRenderWarmup;
import com.sgr792.gwo.client.resource.ResourceReloadRequest;
import com.sgr792.gwo.content.ContentManifest;
import com.sgr792.gwo.content.ContentPackDiagnostics;
import com.sgr792.gwo.content.ExternalContentPacks;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.ObjectSelectionList;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.LoadingOverlay;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

/** A player-visible view of real loader state; it does not start a second loading pipeline. */
public final class GwoResourceStatusScreen extends Screen {
    private final Screen parent;
    private StatusList list;
    private Button retry;
    private Button reload;
    private int refreshTicks;
    private final ResourceReloadRequest reloadRequest = new ResourceReloadRequest();
    private Component result = Component.empty();

    public GwoResourceStatusScreen(Screen parent) {
        super(Component.translatable("resources.gwo.title"));
        this.parent = parent;
    }

    @Override protected void init() {
        list = addRenderableWidget(new StatusList());
        int buttonWidth = Math.min(150, (width - 24) / 3);
        int start = width / 2 - (buttonWidth * 3 + 12) / 2;
        retry = addRenderableWidget(Button.builder(Component.translatable("resources.gwo.retry"), button -> {
            int count = GwoRenderWarmup.retryFailed();
            result = Component.translatable("resources.gwo.retried", count);
            refresh();
        }).bounds(start, height - 52, buttonWidth, 20).build());
        reload = addRenderableWidget(Button.builder(Component.translatable("resources.gwo.reload"), button -> reloadResources())
                .bounds(start + buttonWidth + 6, height - 52, buttonWidth, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("resources.gwo.copy"), button -> {
            var report = new StringBuilder("GWO resource diagnostics\n");
            for (Component line : lines()) report.append(line.getString()).append('\n');
            minecraft.keyboardHandler.setClipboard(report.toString());
            result = Component.translatable("resources.gwo.copied");
            refresh();
        }).bounds(start + (buttonWidth + 6) * 2, height - 52, buttonWidth, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.done"), button -> onClose())
                .bounds(width / 2 - 75, height - 26, 150, 20).build());
        refresh();
    }

    private void reloadResources() {
        if (reloadRequest.busy()) return;
        long request = reloadRequest.begin();
        result = Component.translatable("resources.gwo.reloading");
        refresh();
        try {
            ExternalContentPacks.beginResourceReload();
            ContentManifest.invalidate();
            minecraft.reloadResourcePacks().whenComplete((ignored, failure) ->
                    minecraft.execute(() -> finishReload(request, failure)));
        } catch (RuntimeException failure) {
            finishReload(request, failure);
        }
        // Observe immediately: the normal screen's tick may be suspended while this overlay
        // is present. A failed reload's returned future can remain incomplete after rollback.
        observeReloadOverlay();
    }

    private void finishReload(long request, Throwable failure) {
        if (!reloadRequest.complete(request, failure == null)) return;
        result = Component.translatable(failure == null ? "resources.gwo.reloaded" : "resources.gwo.reload_failed");
        if (failure != null) com.mojang.logging.LogUtils.getLogger().error("GWO requested resource reload failed", failure);
        if (list != null) refresh();
    }

    @Override public void tick() {
        super.tick();
        observeReloadOverlay();
        if (++refreshTicks >= 20) { refreshTicks = 0; refresh(); }
    }

    private void observeReloadOverlay() {
        if (reloadRequest.observeLoadingOverlay(minecraft.gui.overlay() instanceof LoadingOverlay)) {
            result = Component.translatable("resources.gwo.reload_unconfirmed");
            refresh();
        }
    }

    private void refresh() {
        if (list == null) return;
        double scroll = list.scrollAmount();
        list.replace(lines());
        list.setScrollAmount(scroll);
        retry.active = !reloadRequest.busy() && GwoRenderWarmup.statuses().stream()
                .anyMatch(s -> s.failures().stream().anyMatch(failure -> failure.terminal()));
        reload.active = !reloadRequest.busy();
    }

    private List<Component> lines() {
        var lines = new ArrayList<Component>();
        lines.add(Component.translatable("resources.gwo.build", GwoMod.version(), System.getProperty("java.version", "unknown")));
        lines.add(Component.translatable("resources.gwo.intro"));
        if (!result.getString().isBlank()) lines.add(result);
        var current = GwoRenderWarmup.currentStatus();
        lines.add(current == null || current.gun() == null
                ? Component.translatable("resources.gwo.no_current")
                : Component.translatable("resources.gwo.current", current.gun().toString()));
        var statuses = GwoRenderWarmup.statuses();
        for (var status : statuses) {
            lines.add(Component.translatable("resources.gwo.weapon", status.gun(), phase(status.state().name()),
                    status.completed(), status.total()));
            for (var failure : status.failures()) {
                lines.add(Component.translatable(failure.required() ? "resources.gwo.required_failure" : "resources.gwo.optional_failure",
                        failure.task(), failure.attempts()).withStyle(failure.terminal() ? ChatFormatting.RED : ChatFormatting.WHITE));
                lines.add(Component.literal(failure.reason()));
                if (failure.retryInMillis() > 0) lines.add(Component.translatable("resources.gwo.retry_in", (failure.retryInMillis() + 999) / 1000));
            }
        }
        var packs = ContentPackDiagnostics.snapshot();
        lines.add(Component.translatable("resources.gwo.pack_failures", packs.failures().size()));
        for (var failure : packs.failures()) {
            lines.add(Component.translatable("resources.gwo.pack_failure", failure.pack(),
                    Component.translatable("resources.gwo.kind." + failure.kind().name().toLowerCase(Locale.ROOT)),
                    Component.translatable("resources.gwo.stage." + failure.stage().name().toLowerCase(Locale.ROOT)))
                    .withStyle(ChatFormatting.RED));
            if (!failure.resource().isBlank()) lines.add(Component.literal(failure.resource()));
            lines.add(Component.literal(failure.message()));
        }
        var memory = GwoRenderWarmup.memoryBudget();
        lines.add(Component.translatable("resources.gwo.memory", mib(memory.estimatedRetainedBytes()), mib(memory.budgetBytes())));
        lines.add(Component.translatable("resources.gwo.memory_parts", mib(memory.geometryCpuNumericBytes()),
                mib(memory.geometryGpuEstimateBytes()), mib(memory.textureRgbaEstimateBytes())));
        lines.add(Component.translatable("resources.gwo.memory_unknown", memory.nativeUnknownModels(), memory.unknownTextures()));
        lines.add(Component.translatable("resources.gwo.memory_scope"));
        lines.add(Component.translatable("resources.gwo.pack_changes"));
        return lines;
    }

    private static Component phase(String name) {
        return Component.translatable("resources.gwo.state." + name.toLowerCase(Locale.ROOT));
    }

    private static String mib(long bytes) {
        return String.format(Locale.ROOT, "%.1f", bytes / 1048576.0);
    }

    @Override public void extractRenderState(GuiGraphicsExtractor graphics) {
        int mouseX = graphics.mouseX(), mouseY = graphics.mouseY();
        float partialTick = graphics.partialTicks();
        super.extractRenderState(graphics);
        graphics.centeredText(font, title, width / 2, 12, 0xFFFFFF);
    }

    @Override public void onClose() { minecraft.gui.setScreen(parent); }

    private final class StatusList extends ObjectSelectionList<StatusRow> {
        StatusList() {
            super(GwoResourceStatusScreen.this.minecraft, GwoResourceStatusScreen.this.width,
                    Math.max(20, GwoResourceStatusScreen.this.height - 94), 32, 16);
            centerListVertically = false;
        }
        @Override public int getRowWidth() { return Math.max(80, Math.min(700, width - 36)); }
        void replace(List<Component> lines) {
            clearEntries();
            for (Component component : lines) for (var line : font.split(component, getRowWidth() - 8)) {
                addEntry(new StatusRow(component, line));
            }
        }
    }

    private final class StatusRow extends ObjectSelectionList.Entry<StatusRow> {
        private final Component narration;
        private final FormattedCharSequence line;
        StatusRow(Component narration, FormattedCharSequence line) { this.narration = narration; this.line = line; }
        @Override public Component getNarration() { return narration; }
        @Override public void extractContent(GuiGraphicsExtractor graphics, boolean hovering) {
            graphics.text(font, line, getContentX() + 4, getContentY() + 3, 0xFFFFFFFF);
        }
    }
}
