package com.sgr792.gwo.client.gui;

import static com.sgr792.gwo.client.gui.RefitModuleLabels.shortId;

import com.sgr792.gwo.GwoMod;
import com.sgr792.gwo.client.GltfModelCache;
import com.sgr792.gwo.client.render.context.GunRenderObject;
import com.sgr792.gwo.client.render.preview.RefitPreviewCamera;
import com.sgr792.gwo.client.render.context.GunRenderObjectCache;
import com.sgr792.gwo.client.runtime.ClientModuleTreeCache;
import com.sgr792.gwo.client.runtime.ClientGunActionSequences;
import com.sgr792.gwo.content.AmmoContentRegistry;
import com.sgr792.gwo.content.AmmoDefinition;
import com.sgr792.gwo.content.AttachmentSlot;
import com.sgr792.gwo.content.WeaponContentRegistry;
import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.item.ContentWeaponItem;
import com.sgr792.gwo.item.GunData;
import com.sgr792.gwo.modular.GunAmmoResolver;
import com.sgr792.gwo.modular.GunPlayerModePolicy;
import com.sgr792.gwo.modular.IGunModule;
import com.sgr792.gwo.modular.ModuleTree;
import com.sgr792.gwo.modular.ModuleTreeEditor;
import com.sgr792.gwo.modular.RefitInventoryTransaction;
import com.sgr792.gwo.network.ModPayloads;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.util.Util;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class GunRefitScreen extends Screen {
    private static final String AMMO_SLOT = "ammo";
    private static final Identifier ACTION_ICONS = Identifier.fromNamespaceAndPath("gwo", "textures/gui/refit/action_icons.png");
    private static final int ICON_CELL = 48;
    private static final int PREVIOUS_ICON = 0;
    private static final int NEXT_ICON = 1;
    private static final int REMOVE_ICON = 2;

    private final ItemStack sourceStack;
    private final ItemStack previewStack;
    private final String sourceIdentity;
    private final GunDefinition definition;
    private final Identifier gunId;
    private final List<ModuleTree.Unit> workingUnits;
    private long pendingCommitRequestId;
    private long pendingAmmoRequestId;
    private final RefitSoundFeedback soundFeedback = new RefitSoundFeedback();
    private final List<ModuleTree.Unit> baselineUnits;
    private List<ModuleTree.Unit> previewUnits = List.of();
    private String previewToken = "";
    private GunRenderObject previewRenderObject;
    private final Map<String, List<GunDefinition.ModuleDefinition>> modulesBySlot;
    private final Map<String, String> installedModulesBySlot = new HashMap<>();
    private ScreenMode mode = ScreenMode.OVERVIEW;
    private String selectedSlot = "";
    private int detailPage;
    private final Map<String, Integer> detailPagesBySlot = new HashMap<>();
    private final RefitHoverPreviewDelay hoverPreviewDelay = new RefitHoverPreviewDelay(200L);
    private final RefitReticlePreview reticlePreview = new RefitReticlePreview();
    private final RefitPreviewResourceManager previewResources = new RefitPreviewResourceManager();
    private String pendingConflictModuleId = "";
    private String message = "";
    private final RefitPreviewCamera previewCamera = new RefitPreviewCamera();
    private final List<SlotHitArea> slotHitAreas = new ArrayList<>();
    private final List<DetailModuleHitArea> detailModuleHitAreas = new ArrayList<>();
    private final List<AmmoHitArea> ammoHitAreas = new ArrayList<>();
    private RefitUiTransform uiTransform;
    private RefitAttachmentDetailLayout detailWithRemove;
    private RefitAttachmentDetailLayout detailLayout;
    private RefitArmoryLayout.Rect resetHitArea = new RefitArmoryLayout.Rect(0, 0, 0, 0);
    private RefitArmoryLayout.Rect exitHitArea = new RefitArmoryLayout.Rect(0, 0, 0, 0);
    private RefitAttachmentDetailLayout.Rect detailRemoveHitArea;
    private RefitAttachmentDetailLayout.Rect detailPrevHitArea = new RefitAttachmentDetailLayout.Rect(0, 0, 0, 0);
    private RefitAttachmentDetailLayout.Rect detailNextHitArea = new RefitAttachmentDetailLayout.Rect(0, 0, 0, 0);

    public GunRefitScreen(ItemStack stack) {
        super(Minecraft.getInstance(), RefitPixelFont.wrap(Minecraft.getInstance().font), Component.translatable("gui.gwo.refit.title"));
        this.sourceStack = stack.copy();
        this.previewStack = stack.copy();
        this.sourceIdentity = GunData.identityId(stack);
        GunData.isolatePreviewIdentity(this.previewStack);
        this.gunId = GunData.contentId(stack);
        this.definition = WeaponContentRegistry.get(this.gunId);
        this.workingUnits = new ArrayList<>(ModuleTree.read(GunData.modulesTag(stack)));
        this.baselineUnits = List.copyOf(this.workingUnits);
        this.modulesBySlot = RefitModuleVisibility.groupBySlot(this.definition);
        updatePreviewModules();
    }

    public static void openForMainHand() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null) return;
        ItemStack stack = minecraft.player.getMainHandItem();
        Identifier id = GunData.contentId(stack);
        if (id == null || WeaponContentRegistry.get(id) == null) {
            return;
        }
        minecraft.gui.setScreen(new GunRefitScreen(stack));
    }

    @Override
    protected void init() {
        this.clearWidgets();
        this.slotHitAreas.clear();
        this.ammoHitAreas.clear();
        this.detailModuleHitAreas.clear();
        this.uiTransform = RefitUiTransform.create(this.width, this.height);
        this.detailWithRemove = RefitAttachmentDetailLayout.create(this.uiTransform, true);
        this.detailLayout = RefitAttachmentDetailLayout.create(this.uiTransform, false);
        this.detailRemoveHitArea = this.detailLayout.removeCard();
        this.detailPrevHitArea = this.detailNextHitArea = new RefitAttachmentDetailLayout.Rect(0, 0, 0, 0);
        if (this.definition == null) return;
        RefitArmoryLayout layout = designArmoryLayout();
        for (RefitArmoryLayout.SlotLayout slot : layout.slots()) {
            this.slotHitAreas.add(new SlotHitArea(slot.slot(), slot.hitBox()));
        }
        int bottomY = RefitUiTransform.DESIGN_HEIGHT - 30;
        this.resetHitArea = new RefitArmoryLayout.Rect(24, bottomY, 54, 18);
        this.exitHitArea = new RefitArmoryLayout.Rect(86, bottomY, 54, 18);
        RefitSoundPlayer.play(this.soundFeedback.open());
    }

    private RefitUiTransform uiTransform() {
        if (this.uiTransform == null) {
            this.uiTransform = RefitUiTransform.create(this.width, this.height);
        }
        return this.uiTransform;
    }

    @Override
    public void mouseMoved(double mouseX, double mouseY) {
        super.mouseMoved(mouseX, mouseY);
        RefitUiTransform transform = uiTransform();
        double x = transform.toDesignX(mouseX);
        double y = transform.toDesignY(mouseY);
        String token = "";
        if (this.mode == ScreenMode.OVERVIEW) {
            for (SlotHitArea area : this.slotHitAreas) {
                if (area.rect().contains(x, y)) {
                    token = "slot:" + area.slot();
                    break;
                }
            }
        } else if (AMMO_SLOT.equals(this.selectedSlot)) {
            for (AmmoHitArea area : this.ammoHitAreas) {
                if (area.enabled() && area.rect().contains(x, y)) {
                    token = "ammo:" + area.ammoId();
                    break;
                }
            }
        } else {
            if (canUnloadSlot(this.selectedSlot) && this.detailRemoveHitArea.contains(x, y)) {
                token = "remove:" + this.selectedSlot;
            } else {
                for (DetailModuleHitArea area : this.detailModuleHitAreas) {
                    if (area.state().enabled() && area.rect().contains(x, y)) {
                        token = "module:" + area.module().id();
                        break;
                    }
                }
            }
        }
        RefitSoundPlayer.play(this.soundFeedback.hover(token));
    }

    @Override
    public boolean mouseClicked(net.minecraft.client.input.MouseButtonEvent event, boolean doubleClick) {
        double mouseX = event.x(), mouseY = event.y();
        int button = event.button();
        RefitUiTransform transform = uiTransform();
        mouseX = transform.toDesignX(mouseX);
        mouseY = transform.toDesignY(mouseY);
        if (event.isLeftMouse() && this.definition != null) {
            if (this.mode == ScreenMode.DETAIL) {
                if (this.detailLayout.backButton().contains(mouseX, mouseY)) return returnToOverview();
                return AMMO_SLOT.equals(this.selectedSlot)
                        ? mouseClickedAmmoDetail(mouseX, mouseY)
                        : mouseClickedAttachmentDetail(mouseX, mouseY);
            }
            if (this.resetHitArea.contains(mouseX, mouseY)) {
                reset();
                this.message = Component.translatable("gui.gwo.refit.reset_done").getString();
                this.refreshWidgets();
                return true;
            }
            if (this.exitHitArea.contains(mouseX, mouseY)) {
                this.onClose();
                return true;
            }
            for (SlotHitArea area : this.slotHitAreas) {
                if (area.rect().contains(mouseX, mouseY)) {
                    this.selectedSlot = area.slot();
                    this.detailPage = this.detailPagesBySlot.getOrDefault(this.selectedSlot, 0);
                    resetHoverPreview();
                    this.mode = ScreenMode.DETAIL;
                    RefitSoundPlayer.play(RefitSoundEvent.ENTER_SLOT);
                    this.refreshWidgets();
                    return true;
                }
            }
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean keyPressed(net.minecraft.client.input.KeyEvent event) {
        int keyCode = event.key();
        if (this.mode == ScreenMode.DETAIL && keyCode == com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE) {
            return returnToOverview();
        }
        if (this.mode == ScreenMode.OVERVIEW && keyCode == com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE) {
            this.onClose();
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public void onClose() {
        RefitSoundPlayer.play(this.soundFeedback.close());
        discardPreviewRenderObject();
        super.onClose();
    }

    @Override
    public void removed() {
        this.soundFeedback.close();
        discardPreviewRenderObject();
        super.removed();
    }

    private void discardPreviewRenderObject() {
        this.previewRenderObject = null;
        this.previewResources.close();
        this.reticlePreview.close();
    }

    private boolean mouseClickedAttachmentDetail(double mouseX, double mouseY) {
        if (this.detailRemoveHitArea.contains(mouseX, mouseY)) {
            if (!canUnloadSlot(this.selectedSlot)) return true;
            List<ModuleTree.Unit> before = List.copyOf(this.workingUnits);
            uninstall(this.selectedSlot, true);
            if (!before.equals(this.workingUnits)) commitLive(RefitSoundEvent.REMOVE);
            this.refreshWidgets();
            return true;
        }
        for (DetailModuleHitArea area : this.detailModuleHitAreas) {
            if (area.rect().contains(mouseX, mouseY)) {
                installFromCard(area);
                return true;
            }
        }
        return clickDetailPage(mouseX, mouseY, detailModules(this.selectedSlot).size());
    }

    private boolean mouseClickedAmmoDetail(double mouseX, double mouseY) {
        for (AmmoHitArea area : this.ammoHitAreas) {
            if (!area.rect().contains(mouseX, mouseY)) continue;
            if (!area.enabled()) {
                this.message = Component.translatable("gui.gwo.refit.ammo.unavailable").getString();
                return true;
            }
            commitAmmo(area.ammoId());
            return true;
        }
        return clickDetailPage(mouseX, mouseY, compatibleAmmo().size());
    }

    private boolean returnToOverview() {
        RefitSoundPlayer.play(RefitSoundEvent.BACK);
        rememberDetailPage();
        this.mode = ScreenMode.OVERVIEW;
        resetHoverPreview();
        this.refreshWidgets();
        return true;
    }

    private boolean clickDetailPage(double mouseX, double mouseY, int count) {
        int direction;
        if (this.detailPrevHitArea.contains(mouseX, mouseY)) direction = -1;
        else if (this.detailNextHitArea.contains(mouseX, mouseY)) direction = 1;
        else return true;

        int capacity = Math.max(1, this.detailLayout.pageCapacity());
        int page = Math.clamp(this.detailPage + direction, 0, Math.max(0, (count - 1) / capacity));
        if (page != this.detailPage) {
            this.detailPage = page;
            rememberDetailPage();
            resetHoverPreview();
            this.refreshWidgets();
        }
        return true;
    }

    private void refreshWidgets() {
        this.init();
    }

    private RefitArmoryLayout designArmoryLayout() {
        return RefitArmoryLayout.create(uiTransform(), overviewSlots());
    }

    private List<String> overviewSlots() {
        List<String> visible = new ArrayList<>(this.modulesBySlot.keySet());
        if (!compatibleAmmo().isEmpty()) visible.add(AMMO_SLOT);
        return List.copyOf(visible);
    }

    private void rememberDetailPage() {
        if (!this.selectedSlot.isBlank()) {
            this.detailPagesBySlot.put(this.selectedSlot, Math.max(0, this.detailPage));
        }
    }

    private void resetHoverPreview() {
        this.hoverPreviewDelay.reset();
        applyPreviewModules(this.workingUnits, "working");
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics) {
        int mouseX = graphics.mouseX(), mouseY = graphics.mouseY();
        float partialTick = graphics.partialTicks();
        super.extractRenderState(graphics);
        renderWindowBackground(graphics);
        RefitUiTransform transform = uiTransform();
        int designMouseX = (int) Math.floor(transform.toDesignX(mouseX));
        int designMouseY = (int) Math.floor(transform.toDesignY(mouseY));
        graphics.pose().pushMatrix();
        graphics.pose().translate(transform.offsetX(), transform.offsetY());
        graphics.pose().scale(transform.scale(), transform.scale());
        RefitPixelFont.beginCanvas(this.font, transform.scale(), this.minecraft.getWindow().getGuiScale());
        try {
            renderArmoryBackground(graphics);
            graphics.nextStratum();
            this.statsMouseX = designMouseX;
            this.statsMouseY = designMouseY;
            this.hoveredStat = null;
            updateHoverPreview(designMouseX, designMouseY);
            renderPreviewGun(graphics, partialTick);
            graphics.nextStratum();
            RefitArmoryLayout layout = designArmoryLayout();
            if (this.mode == ScreenMode.DETAIL) {
                if (AMMO_SLOT.equals(this.selectedSlot)) {
                    renderAmmoDetail(graphics, designMouseX, designMouseY);
                } else {
                    renderAttachmentDetail(graphics, designMouseX, designMouseY);
                }
            } else {
                renderArmoryOverview(graphics, layout, designMouseX, designMouseY);
            }
            if (!this.message.isBlank()) {
                RefitPixelFont.text(graphics, this.font, this.message, 24,
                        RefitUiTransform.DESIGN_HEIGHT - 52, RefitUiStyle.SUCCESS, true);
            }
            renderStatTooltip(graphics);
        } finally {
            RefitPixelFont.endCanvas(this.font);
            graphics.pose().popMatrix();
        }
    }

    private void renderArmoryOverview(GuiGraphicsExtractor graphics, RefitArmoryLayout layout,
                                      int mouseX, int mouseY) {
        graphics.pose().pushMatrix();
        graphics.nextStratum();
        renderArmoryHeader(graphics);
        renderArmoryStats(graphics, layout);
        renderArmoryActionHints(graphics);
        renderSlotCards(graphics, layout, mouseX, mouseY);
        graphics.pose().popMatrix();
    }

    private void updateHoverPreview(int mouseX, int mouseY) {
        List<ModuleTree.Unit> requestedUnits = this.workingUnits;
        String requestedToken = "working";
        if (this.mode != ScreenMode.DETAIL || this.definition == null || this.selectedSlot.isBlank()) {
            requestHoverPreview(requestedUnits, requestedToken);
            return;
        }
        String root = rootNodeId();
        if (root.isBlank()) {
            requestHoverPreview(requestedUnits, requestedToken);
            return;
        }
        List<GunDefinition.ModuleDefinition> modules = detailModules(this.selectedSlot);
        boolean canUnload = canUnloadSlot(this.selectedSlot);
        RefitAttachmentDetailLayout detail = canUnload ? this.detailWithRemove : this.detailLayout;
        if (canUnload && detail.removeCard().contains(mouseX, mouseY)) {
            requestedUnits = ModuleTreeEditor.restoreDefaultSlot(
                    this.workingUnits, this.definition, this.selectedSlot, root);
            requestedToken = "remove:" + canonicalSlot(this.selectedSlot);
        } else {
            int pageCapacity = Math.max(1, detail.pageCapacity());
            int start = Math.min(modules.size(), this.detailPage * pageCapacity);
            int end = Math.min(modules.size(), start + pageCapacity);
            for (int i = start; i < end; i++) {
                RefitAttachmentDetailLayout.Rect rect = detail.card(i - start);
                if (rect.contains(mouseX, mouseY)) {
                    GunDefinition.ModuleDefinition module = modules.get(i);
                    DetailModuleState state = detailModuleState(module);
                    if (state.enabled()) {
                        requestedUnits = state.preflight().proposedUnits();
                        requestedToken = "module:" + module.id();
                    }
                    break;
                }
            }
        }
        requestHoverPreview(requestedUnits, requestedToken);
    }

    private void requestHoverPreview(List<ModuleTree.Unit> units, String token) {
        RefitHoverPreviewDelay.Decision decision = this.hoverPreviewDelay.request(token, Util.getMillis());
        if (decision == RefitHoverPreviewDelay.Decision.APPLY) {
            applyPreviewModules(units, token);
        }
    }

    private void applyPreviewModules(List<ModuleTree.Unit> units, String token) {
        List<ModuleTree.Unit> next = units == null ? List.of() : List.copyOf(units);
        if (token.equals(this.previewToken) && RefitPreviewModules.same(this.previewUnits, next)) {
            return;
        }
        this.previewToken = token;
        this.previewUnits = next;
        GunData.setModulesTag(this.previewStack, ModuleTree.write(next));
        this.previewRenderObject = null;
    }

    private GunRenderObject buildPreviewRenderObject() {
        if (this.definition == null || this.definition.gltfModel() == null) {
            return null;
        }
        GltfModelCache.BakedGltfModel model = GltfModelCache.getGunIfReady(this.definition.gltfModel());
        if (model == null || model.isEmpty()) {
            return null;
        }
        Identifier texture = this.definition.gltfTexture() == null
                ? Identifier.withDefaultNamespace("textures/misc/white.png")
                : this.definition.gltfTexture();
        ClientModuleTreeCache.Snapshot snapshot = ClientModuleTreeCache.get(this.previewStack);
        if (!com.sgr792.gwo.client.StaticGunDisplay.previewReady(model, this.definition, snapshot)) return null;
        return GunRenderObjectCache.get(this.definition, snapshot, model, texture,
                "modify_screen_preview", GunData.identityId(this.previewStack), "", () -> {});
    }

    private void renderWindowBackground(GuiGraphicsExtractor graphics) {
        graphics.fill(0, 0, this.width, this.height, RefitUiStyle.BACKGROUND);
        graphics.fillGradient(0, 0, this.width, this.height, RefitUiStyle.BACKGROUND_TOP, RefitUiStyle.BACKGROUND_BOTTOM);
    }

    private void renderArmoryBackground(GuiGraphicsExtractor graphics) {
        graphics.fill(0, 0, RefitUiTransform.DESIGN_WIDTH, RefitUiTransform.DESIGN_HEIGHT, RefitUiStyle.BACKGROUND);
        graphics.fillGradient(0, 0, RefitUiTransform.DESIGN_WIDTH, RefitUiTransform.DESIGN_HEIGHT,
                RefitUiStyle.BACKGROUND_TOP, RefitUiStyle.BACKGROUND_BOTTOM);
        int centerX = RefitUiTransform.DESIGN_WIDTH / 2;
        graphics.fill(centerX - 410, RefitUiTransform.DESIGN_HEIGHT / 2 - 70,
                centerX + 410, RefitUiTransform.DESIGN_HEIGHT / 2 + 92, RefitUiStyle.MODEL_BACKDROP);
    }

    private void renderArmoryHeader(GuiGraphicsExtractor graphics) {
        int x = 28;
        int y = 24;
        graphics.fill(x, y, x + 72, y + 18, RefitUiStyle.CATEGORY_BADGE);
        RefitPixelFont.text(graphics, this.font, Component.translatable(RefitWeaponTypeLabels.translationKey(this.definition)),
                x + 6, y + 5, RefitUiStyle.TEXT, false);
        String name = this.definition == null ? "M4" : Component.translatableWithFallback(
                "item." + this.gunId.getNamespace() + "." + this.gunId.getPath(),
                this.definition.displayName().getString()).getString();
        if (name == null || name.isBlank()) name = "M4";
        RefitPixelFont.text(graphics, this.font, Component.literal("/  " + name), x + 82, y + 5, RefitUiStyle.MUTED, false);
        graphics.pose().pushMatrix();
        graphics.pose().translate(x, y + 28);
        graphics.pose().scale(3.2F, 3.2F);
        RefitPixelFont.text(graphics, this.font, Component.literal(name), 0, 0, RefitUiStyle.TITLE, true);
        graphics.pose().popMatrix();
    }

    private void renderArmoryStats(GuiGraphicsExtractor graphics, RefitArmoryLayout layout) {
        if (this.definition == null) return;
        RefitArmoryLayout.Rect panel = layout.statsPanel();
        int x = panel.x();
        int y = panel.y();
        RefitModProgress.Progress progress = RefitModProgress.calculate(
                this.definition.moduleTree().modules(), this.workingUnits, layout.slotOrder());
        RefitPixelFont.text(graphics, this.font, Component.translatable("gui.gwo.refit.armory.mods"), x, y, RefitUiStyle.MOD_LABEL, false);
        for (int i = 0; i < progress.capacity(); i++) {
            int bx = x + 40 + i * 22;
            graphics.fill(bx, y + 1, bx + 18, y + 13, i < progress.installed() ? RefitUiStyle.MOD_BAR : RefitUiStyle.MOD_TRACK);
        }
        int countX = x + 44 + progress.capacity() * 22;
        RefitPixelFont.text(graphics, this.font, Component.literal(progress.installed() + "/" + progress.capacity()), countX, y + 3,
                RefitUiStyle.ACCENT_BRIGHT, false);
        int rowY = y + 26;
        renderStatBars(graphics, x, rowY, this.overviewStats.get(this.definition, this.baselineUnits, this.workingUnits));
    }

    private void renderArmoryActionHints(GuiGraphicsExtractor graphics) {
        drawTextButton(graphics, this.resetHitArea, Component.translatable("gui.gwo.refit.armory.reset"));
        drawTextButton(graphics, this.exitHitArea, Component.translatable("gui.gwo.refit.armory.exit"));
    }

    private void drawTextButton(GuiGraphicsExtractor graphics, RefitArmoryLayout.Rect rect, Component label) {
        boolean hover = rect.contains(this.statsMouseX, this.statsMouseY);
        RefitUiStyle.surface(graphics, rect.x(), rect.y(), rect.right(), rect.bottom(),
                true, false, hover);
        String text = label.getString();
        int shortcut = text.lastIndexOf(" (");
        if (shortcut < 0) shortcut = text.lastIndexOf('（');
        if (shortcut > 0 && this.font.width(text) > rect.width() - 8) text = text.substring(0, shortcut);
        RefitPixelFont.centeredText(graphics, this.font, trimToWidth(text, rect.width() - 8),
                rect.centerX(), rect.y() + 5, RefitUiStyle.TEXT);
    }

    private void renderSlotCards(GuiGraphicsExtractor graphics, RefitArmoryLayout layout, int mouseX, int mouseY) {
        for (RefitArmoryLayout.SlotLayout slot : layout.slots()) {
            if (AMMO_SLOT.equals(slot.slot())) {
                renderAmmoSlotCard(graphics, slot.hitBox(), this.selectedSlot.equals(slot.slot()));
                continue;
            }
            String installed = installedModuleId(slot.slot());
            if (!RefitAttachmentOverviewModules.showInstalledCard(installed, this.definition.moduleTree().modules())) {
                renderEmptySlot(graphics, layout, slot.slot(), this.selectedSlot.equals(slot.slot()));
            } else {
                GunDefinition.ModuleDefinition module = this.definition.moduleTree().modules().get(installed);
                renderInstalledSlotCard(graphics, slot.hitBox(), slot.slot(), module,
                        this.selectedSlot.equals(slot.slot()));
            }
        }
    }

    private void renderInstalledSlotCard(GuiGraphicsExtractor graphics, RefitArmoryLayout.Rect rect, String slot,
                                         GunDefinition.ModuleDefinition module, boolean selected) {
        RefitUiStyle.installedSurface(graphics, rect.x(), rect.y(), rect.right(), rect.bottom(),
                true, selected, rect.contains(this.statsMouseX, this.statsMouseY));
        boolean compact = rect.width() < 140;
        int iconSize = compact ? 16 : 20;
        int iconX = rect.x() + (compact ? 6 : 10);
        int iconY = rect.y() + (compact ? 13 : 10);
        if (module != null && this.previewResources.imageReady(module.iconTexture())) {
            graphics.blit(net.minecraft.client.gui.GuiPipeline.TEXTURED, module.iconTexture(), iconX, iconY, 0, 0, iconSize, iconSize, 16, 16, 16, 16);
        }
        int textX = rect.x() + (compact ? 28 : 38);
        int textWidth = Math.max(24, rect.right() - textX - 5);
        String name = module == null ? shortId(installedModuleId(slot)) : moduleLabel(module);
        RefitPixelFont.text(graphics, this.font, trimToWidth(name, textWidth), textX, rect.y() + 8,
                RefitUiStyle.INSTALLED_TEXT, false);
        RefitPixelFont.text(graphics, this.font, trimToWidth(slotLabel(slot).getString(), textWidth),
                textX, rect.y() + 24, RefitUiStyle.INSTALLED_MUTED, false);
    }

    private void renderAmmoSlotCard(GuiGraphicsExtractor graphics, RefitArmoryLayout.Rect rect, boolean selected) {
        Identifier ammoId = GunData.loadedAmmoType(this.previewStack);
        AmmoDefinition ammunition = AmmoContentRegistry.get(ammoId);
        RefitUiStyle.installedSurface(graphics, rect.x(), rect.y(), rect.right(), rect.bottom(),
                true, selected, rect.contains(this.statsMouseX, this.statsMouseY));
        boolean compact = rect.width() < 140;
        int iconSize = compact ? 16 : 20;
        if (ammunition != null) {
            renderAmmoIcon(graphics, ammoId, ammunition, rect.x() + (compact ? 6 : 10),
                    rect.y() + (compact ? 13 : 10), iconSize);
        }
        int textX = rect.x() + (compact ? 28 : 38);
        int textWidth = Math.max(24, rect.right() - textX - 5);
        String name = ammunition == null ? shortId(ammoId == null ? "" : ammoId.toString())
                : ammunition.displayName().getString();
        RefitPixelFont.text(graphics, this.font, trimToWidth(name, textWidth), textX, rect.y() + 8,
                RefitUiStyle.INSTALLED_TEXT, false);
        String loaded = Component.translatable("gui.gwo.refit.ammo.loaded",
                GunData.ammo(this.previewStack), ammoCapacity()).getString();
        RefitPixelFont.text(graphics, this.font, trimToWidth(loaded, textWidth),
                textX, rect.y() + 24, RefitUiStyle.INSTALLED_MUTED, false);
    }

    private void renderEmptySlot(GuiGraphicsExtractor graphics, RefitArmoryLayout layout, String slot, boolean selected) {
        RefitArmoryLayout.EmptySlotVisual visual = layout.emptySlotVisual(slot);
        if (visual == null) return;
        boolean hover = layout.slot(slot).hitBox().contains(this.statsMouseX, this.statsMouseY);
        int iconColor = selected || hover ? RefitUiStyle.SOFT_TEXT : RefitUiStyle.EMPTY_ICON;
        graphics.fill(Math.max(visual.label().x(), visual.circle().right()), visual.label().y(),
                visual.label().right(), visual.label().bottom(),
                hover ? RefitUiStyle.BUTTON_HOVER : RefitUiStyle.EMPTY_LABEL_SURFACE);
        RefitAddIcon.draw(graphics, visual.circle(), this.minecraft.getWindow().getGuiScale(), iconColor);
        RefitPixelFont.text(graphics, this.font, trimToWidth(slotLabel(slot).getString(), visual.label().width() - 20),
                visual.label().x() + 16, visual.label().y() + 7,
                selected || hover ? RefitUiStyle.CONTENT_TEXT : RefitUiStyle.EMPTY_LABEL_TEXT, false);
    }

    private void renderAttachmentDetail(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        List<GunDefinition.ModuleDefinition> modules = detailModules(this.selectedSlot);
        boolean canUnload = canUnloadSlot(this.selectedSlot);
        RefitAttachmentDetailLayout detail = canUnload ? this.detailWithRemove : this.detailLayout;
        graphics.pose().pushMatrix();
        graphics.nextStratum();
        drawDetailBackButton(graphics, detail.backButton(), detail.backButton().contains(mouseX, mouseY));
        GunDefinition.ModuleDefinition selected = selectedDetailModule();
        String title = selected == null ? slotLabel(this.selectedSlot).getString() : moduleLabel(selected);
        RefitPixelFont.text(graphics, this.font, Component.literal(title), detail.title().x(), detail.title().y(),
                RefitUiStyle.TITLE, true);
        if (selectedSlotShowsReticle()) {
            renderReticlePreview(graphics, detail.reticlePreview(), selected);
        }
        renderDetailStats(graphics, detail.statsPanel());
        renderDetailCards(graphics, detail, modules, canUnload, mouseX, mouseY);
        graphics.pose().popMatrix();
    }

    private void renderAmmoDetail(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        List<Identifier> ammunition = compatibleAmmo();
        RefitAttachmentDetailLayout detail = this.detailLayout;
        graphics.pose().pushMatrix();
        graphics.nextStratum();
        drawDetailBackButton(graphics, detail.backButton(), detail.backButton().contains(mouseX, mouseY));

        Identifier featured = featuredAmmo(detail, ammunition, mouseX, mouseY);
        AmmoDefinition featuredDefinition = AmmoContentRegistry.get(featured);
        String title = featuredDefinition == null
                ? Component.translatable("gui.gwo.refit.slot.ammo").getString()
                : featuredDefinition.displayName().getString();
        RefitPixelFont.text(graphics, this.font, Component.literal(title), detail.title().x(), detail.title().y(),
                RefitUiStyle.TITLE, true);
        renderAmmoExchangeSummary(graphics, detail, featured);
        renderAmmoStats(graphics, detail.statsPanel(), featuredDefinition);
        renderAmmoCards(graphics, detail, ammunition, mouseX, mouseY);
        graphics.pose().popMatrix();
    }

    private void renderAmmoExchangeSummary(GuiGraphicsExtractor graphics, RefitAttachmentDetailLayout detail,
                                           Identifier targetAmmoId) {
        Identifier currentAmmoId = GunData.loadedAmmoType(this.previewStack);
        AmmoDefinition current = AmmoContentRegistry.get(currentAmmoId);
        AmmoDefinition target = AmmoContentRegistry.get(targetAmmoId);
        int loaded = GunData.ammo(this.previewStack);
        int capacity = ammoCapacity();
        int available = targetAmmoId == null ? 0 : ammoInventoryCount(targetAmmoId);
        LocalPlayer player = Minecraft.getInstance().player;
        boolean creative = player != null && player.isCreative();
        boolean changingType = loaded > 0 && targetAmmoId != null && !targetAmmoId.equals(currentAmmoId);
        int willLoad = creative ? capacity : changingType
                ? Math.min(capacity, available) : Math.min(capacity, loaded + available);
        int returned = changingType && !creative ? loaded : 0;
        String currentName = current == null ? shortId(currentAmmoId == null ? "" : currentAmmoId.toString())
                : current.displayName().getString();
        String targetName = target == null ? shortId(targetAmmoId == null ? "" : targetAmmoId.toString())
                : target.displayName().getString();
        int x = detail.englishName().x();
        int y = detail.englishName().y();
        RefitPixelFont.text(graphics, this.font, Component.translatable("gui.gwo.refit.ammo.current",
                currentName, loaded, capacity), x, y, RefitUiStyle.SOFT_TEXT, false);
        RefitPixelFont.text(graphics, this.font, Component.translatable("gui.gwo.refit.ammo.target",
                targetName), x, y + 14, RefitUiStyle.SOFT_TEXT, false);
        RefitPixelFont.text(graphics, this.font, Component.translatable("gui.gwo.refit.ammo.exchange",
                willLoad, capacity, currentName, returned), x, y + 28,
                willLoad > loaded || changingType ? RefitUiStyle.ACCENT_BRIGHT : RefitUiStyle.ERROR, false);
    }

    private void renderAmmoStats(GuiGraphicsExtractor graphics, RefitAttachmentDetailLayout.Rect panel,
                                 AmmoDefinition ammunition) {
        if (ammunition == null) return;
        int x = panel.x();
        int y = panel.y();
        RefitPixelFont.text(graphics, this.font, Component.translatable("gui.gwo.refit.ammo.stat.damage",
                multiplier(ammunition.damageMultiplier())), x, y, RefitUiStyle.CONTENT_TEXT, false);
        RefitPixelFont.text(graphics, this.font, Component.translatable("gui.gwo.refit.ammo.stat.velocity",
                multiplier(ammunition.velocityMultiplier())), x, y + 18, RefitUiStyle.CONTENT_TEXT, false);
        RefitPixelFont.text(graphics, this.font, Component.translatable("gui.gwo.refit.ammo.stat.range",
                multiplier(ammunition.rangeMultiplier())), x, y + 36, RefitUiStyle.CONTENT_TEXT, false);
        RefitPixelFont.text(graphics, this.font, Component.translatable("gui.gwo.refit.ammo.stat.inaccuracy",
                multiplier(ammunition.inaccuracyMultiplier())), x, y + 54, RefitUiStyle.CONTENT_TEXT, false);
        RefitPixelFont.text(graphics, this.font, Component.translatable("gui.gwo.refit.ammo.stat.penetration",
                String.format(Locale.ROOT, "%.0f%%", ammunition.armorPenetration() * 100.0F)),
                x, y + 72, RefitUiStyle.CONTENT_TEXT, false);
    }

    private void renderAmmoCards(GuiGraphicsExtractor graphics, RefitAttachmentDetailLayout detail,
                                 List<Identifier> ammunition, int mouseX, int mouseY) {
        this.ammoHitAreas.clear();
        int pageCapacity = Math.max(1, detail.pageCapacity());
        int start = Math.min(ammunition.size(), this.detailPage * pageCapacity);
        int end = Math.min(ammunition.size(), start + pageCapacity);
        Identifier loadedAmmoId = GunData.loadedAmmoType(this.previewStack);
        Identifier selectedAmmoId = GunAmmoResolver.selectedAmmo(this.previewStack, this.definition);
        LocalPlayer player = Minecraft.getInstance().player;
        boolean creative = player != null && player.isCreative();
        for (int i = start; i < end; i++) {
            Identifier ammoId = ammunition.get(i);
            AmmoDefinition definition = AmmoContentRegistry.get(ammoId);
            RefitAttachmentDetailLayout.Rect rect = detail.card(i - start);
            int available = ammoInventoryCount(ammoId);
            boolean enabled = creative || available > 0
                    || ammoId.equals(loadedAmmoId) && GunData.ammo(this.previewStack) > 0;
            boolean selected = ammoId.equals(selectedAmmoId);
            renderAmmoCard(graphics, rect, ammoId, definition, available, creative,
                    enabled, selected, rect.contains(mouseX, mouseY));
            this.ammoHitAreas.add(new AmmoHitArea(ammoId, rect, enabled));
        }
        boolean showArrows = detail.showArrows(ammunition.size());
        this.detailPrevHitArea = showArrows ? detail.leftArrow() : new RefitAttachmentDetailLayout.Rect(0, 0, 0, 0);
        this.detailNextHitArea = showArrows ? detail.rightArrow() : new RefitAttachmentDetailLayout.Rect(0, 0, 0, 0);
        if (showArrows) {
            drawDetailArrow(graphics, detail.leftArrow(), PREVIOUS_ICON);
            drawDetailArrow(graphics, detail.rightArrow(), NEXT_ICON);
        }
    }

    private void renderAmmoCard(GuiGraphicsExtractor graphics, RefitAttachmentDetailLayout.Rect rect,
                                Identifier ammoId, AmmoDefinition ammunition, int available,
                                boolean creative, boolean enabled, boolean selected, boolean hover) {
        int bg = selected ? RefitUiStyle.SURFACE_SELECTED : !enabled ? RefitUiStyle.SURFACE_DISABLED : hover ? RefitUiStyle.SURFACE_HOVER : RefitUiStyle.SURFACE;
        int border = selected ? RefitUiStyle.ACCENT : hover && enabled ? RefitUiStyle.BORDER_HOVER : RefitUiStyle.BORDER;
        graphics.fill(rect.x(), rect.y(), rect.right(), rect.bottom(), bg);
        drawDetailCardBorder(graphics, rect, border);
        if (ammunition != null) {
            renderAmmoIcon(graphics, ammoId, ammunition, rect.centerX() - 28, rect.y() + 20, 56);
        }
        String name = ammunition == null ? shortId(ammoId.toString()) : ammunition.displayName().getString();
        RefitPixelFont.text(graphics, this.font, trimToWidth(name, rect.width() - 12),
                rect.x() + 6, rect.bottom() - 30, enabled ? RefitUiStyle.CARD_TEXT : RefitUiStyle.DISABLED_TEXT, false);
        String count = creative ? "∞" : Integer.toString(available);
        RefitPixelFont.text(graphics, this.font, Component.translatable("gui.gwo.refit.ammo.available", count),
                rect.x() + 6, rect.bottom() - 16, enabled ? RefitUiStyle.ACCENT_BRIGHT : RefitUiStyle.ERROR, false);
        if (selected) {
            RefitPixelFont.text(graphics, this.font, Component.literal("✓"), rect.x() + 6, rect.y() + 6,
                    RefitUiStyle.ACCENT, false);
        }
    }

    private void drawDetailBackButton(GuiGraphicsExtractor graphics, RefitAttachmentDetailLayout.Rect rect, boolean hover) {
        RefitUiStyle.surface(graphics, rect.x(), rect.y(), rect.right(), rect.bottom(),
                true, false, hover);
        RefitPixelFont.text(graphics, this.font, Component.translatable("gui.gwo.refit.back"),
                rect.x() + 7, rect.y() + 6, hover ? RefitUiStyle.TITLE : RefitUiStyle.BUTTON_TEXT, false);
    }

    private void renderReticlePreview(GuiGraphicsExtractor graphics, RefitAttachmentDetailLayout.Rect rect,
                                      GunDefinition.ModuleDefinition module) {
        graphics.fill(rect.x(), rect.y(), rect.right(), rect.bottom(), RefitUiStyle.RETICLE_SURFACE);
        graphics.fill(rect.x(), rect.y(), rect.right(), rect.y() + 1, RefitUiStyle.CATEGORY_BADGE);
        graphics.fill(rect.x(), rect.bottom() - 1, rect.right(), rect.bottom(), RefitUiStyle.CATEGORY_BADGE);
        RefitPixelFont.text(graphics, this.font, Component.translatable("gui.gwo.refit.reticle_preview"),
                rect.x() + 6, rect.y() + 5, RefitUiStyle.RETICLE_LABEL, false);
        this.reticlePreview.draw(graphics, rect, module, this.previewStack, this.workingUnits, this.previewUnits,
                uiTransform().scale() * Minecraft.getInstance().getWindow().getGuiScale());
    }

    private final RefitStatsCache overviewStats = new RefitStatsCache();
    private final RefitStatsCache detailStats = new RefitStatsCache();
    private int statsMouseX, statsMouseY;
    private RefitStatComparison.Row hoveredStat;

    private void renderDetailStats(GuiGraphicsExtractor graphics, RefitAttachmentDetailLayout.Rect panel) {
        if (this.definition == null) return;
        List<ModuleTree.Unit> units = this.previewUnits.isEmpty() ? this.workingUnits : this.previewUnits;
        renderStatBars(graphics, panel.x(), panel.y(), this.detailStats.get(this.definition, this.workingUnits, units));
    }

    private void renderStatBars(GuiGraphicsExtractor graphics, int x, int y, List<RefitStatComparison.Row> rows) {
        for (int i = 0; i < rows.size(); i++) {
            var row = rows.get(i);
            int rowY = y + i * 15;
            drawComparisonBar(graphics, x, rowY, Component.translatable("gui.gwo.refit.compare." + row.key()), row, row.maximum());
            if (this.statsMouseX >= x && this.statsMouseX < x + 430
                    && this.statsMouseY >= rowY && this.statsMouseY < rowY + 14) this.hoveredStat = row;
        }
    }

    private void renderStatTooltip(GuiGraphicsExtractor graphics) {
        if (this.hoveredStat == null) return;
        var row = this.hoveredStat;
        String values = Component.translatable("gui.gwo.refit.compare.values", row.beforeText(), row.afterText()).getString();
        String hint = Component.translatable(row.lowerBetter() ? "gui.gwo.refit.compare.lower" : "gui.gwo.refit.compare.higher").getString();
        int width = Math.max(this.font.width(values), this.font.width(hint)) + 12;
        int x = Math.max(4, Math.min(this.statsMouseX + 12, RefitUiTransform.DESIGN_WIDTH - width - 4));
        int y = Math.max(4, Math.min(this.statsMouseY + 16, RefitUiTransform.DESIGN_HEIGHT - 36));
        graphics.pose().pushMatrix();
        graphics.nextStratum();
        graphics.fill(x, y, x + width, y + 30, RefitUiStyle.TOOLTIP_SURFACE);
        RefitPixelFont.text(graphics, this.font, values, x + 6, y + 5, row.color(), false);
        RefitPixelFont.text(graphics, this.font, hint, x + 6, y + 17, RefitUiStyle.TOOLTIP_MUTED, false);
        graphics.pose().popMatrix();
    }

    private void drawComparisonBar(GuiGraphicsExtractor graphics, int x, int y, Component label,
                                   RefitStatComparison.Row row, float nominalMax) {
        RefitPixelFont.text(graphics, this.font, trimToWidth(label.getString(), 68), x, y, RefitUiStyle.CONTENT_TEXT, false);
        int barX = x + 72;
        int barY = y + 4;
        int width = 292;
        // Share a scale between both builds, leaving room when content exceeds the usual range.
        float max = Math.max(nominalMax, Math.max(row.before(), row.after()) * 1.1F);
        float before = Math.clamp(row.before() / max, 0, 1);
        float after = Math.clamp(row.after() / max, 0, 1);
        if (row.lowerBetter()) {
            before = 1 - before;
            after = 1 - after;
        }
        int currentEnd = Math.round(before * width);
        int previewEnd = Math.round(after * width);
        graphics.fill(barX, barY, barX + width, barY + 5, RefitUiStyle.BAR_TRACK);
        graphics.fill(barX, barY, barX + Math.min(currentEnd, previewEnd), barY + 5, RefitUiStyle.TEXT);
        if (row.changed()) {
            graphics.fill(barX + Math.min(currentEnd, previewEnd), barY,
                    barX + Math.max(currentEnd, previewEnd), barY + 5, row.color());
            // Thin marker identifies the current build's endpoint inside the comparison bar.
            int marker = barX + Math.min(width - 1, currentEnd);
            graphics.fill(marker, barY - 1, marker + 1, barY + 6, RefitUiStyle.TEXT);
            String text = row.deltaText();
            RefitPixelFont.text(graphics, this.font, trimToWidth(text, 58), barX + width + 8, y, row.color(), false);
        }
    }

    private void renderDetailCards(GuiGraphicsExtractor graphics, RefitAttachmentDetailLayout detail,
                                   List<GunDefinition.ModuleDefinition> modules, boolean canUnload, int mouseX, int mouseY) {
        this.detailModuleHitAreas.clear();
        this.detailRemoveHitArea = detail.removeCard();
        if (canUnload) {
            renderDetailRemoveCard(graphics, detail.removeCard(), detail.removeCard().contains(mouseX, mouseY));
        }
        int pageCapacity = Math.max(1, detail.pageCapacity());
        int start = Math.min(modules.size(), this.detailPage * pageCapacity);
        int end = Math.min(modules.size(), start + pageCapacity);
        String installed = installedModuleId(this.selectedSlot);
        for (int i = start; i < end; i++) {
            RefitAttachmentDetailLayout.Rect rect = detail.card(i - start);
            GunDefinition.ModuleDefinition module = modules.get(i);
            DetailModuleState state = detailModuleState(module);
            renderDetailModuleCard(graphics, rect, module, installed.equals(module.id()),
                    rect.contains(mouseX, mouseY), state);
            this.detailModuleHitAreas.add(new DetailModuleHitArea(module, rect, state));
        }
        boolean showArrows = detail.showArrows(modules.size());
        this.detailPrevHitArea = showArrows ? detail.leftArrow() : new RefitAttachmentDetailLayout.Rect(0, 0, 0, 0);
        this.detailNextHitArea = showArrows ? detail.rightArrow() : new RefitAttachmentDetailLayout.Rect(0, 0, 0, 0);
        if (showArrows) {
            drawDetailArrow(graphics, detail.leftArrow(), PREVIOUS_ICON);
            drawDetailArrow(graphics, detail.rightArrow(), NEXT_ICON);
        }
    }

    private void renderDetailRemoveCard(GuiGraphicsExtractor graphics, RefitAttachmentDetailLayout.Rect rect, boolean hover) {
        graphics.fill(rect.x(), rect.y(), rect.right(), rect.bottom(), hover ? RefitUiStyle.SURFACE_HOVER : RefitUiStyle.SURFACE);
        drawDetailCardBorder(graphics, rect, hover ? RefitUiStyle.NEUTRAL_BORDER : RefitUiStyle.BORDER);
        drawActionIcon(graphics, REMOVE_ICON, rect.centerX(), rect.y() + 40, 36);
        RefitPixelFont.centeredText(graphics, this.font, Component.translatable("gui.gwo.refit.unload"),
                rect.centerX(), rect.bottom() - 30, RefitUiStyle.CARD_TEXT);
    }

    private void renderDetailModuleCard(GuiGraphicsExtractor graphics, RefitAttachmentDetailLayout.Rect rect,
                                        GunDefinition.ModuleDefinition module, boolean selected, boolean hover,
                                        DetailModuleState state) {
        boolean enabled = state.enabled();
        int bg = !enabled ? RefitUiStyle.CARD_DISABLED : selected ? RefitUiStyle.SURFACE_SELECTED : hover ? RefitUiStyle.SURFACE_HOVER : RefitUiStyle.SURFACE;
        int border = !enabled ? RefitUiStyle.BORDER_DISABLED : selected ? RefitUiStyle.ACCENT : hover ? RefitUiStyle.BORDER_HOVER : RefitUiStyle.BORDER;
        graphics.fill(rect.x(), rect.y(), rect.right(), rect.bottom(), bg);
        drawDetailCardBorder(graphics, rect, border);
        int iconSize = 56;
        int iconX = rect.centerX() - iconSize / 2;
        int iconY = rect.y() + 24;
        if (this.previewResources.imageReady(module.iconTexture())) {
            graphics.blit(net.minecraft.client.gui.GuiPipeline.TEXTURED, module.iconTexture(), iconX, iconY, 0, 0, iconSize, iconSize, 16, 16, 16, 16);
        } else {
            drawMissingResourceMarker(graphics, iconX, iconY, iconSize, RefitUiStyle.NEUTRAL_BORDER);
        }
        if (!GltfModelCache.failureReason(module.model(), false).isEmpty()) {
            drawMissingResourceMarker(graphics, rect.right() - 16, rect.y() + 5, 10, RefitUiStyle.MISSING_ERROR);
        }
        RefitPixelFont.text(graphics, this.font, trimToWidth(moduleLabel(module), rect.width() - 12),
                rect.x() + 6, rect.bottom() - 38, RefitUiStyle.CARD_TEXT, false);
        if (!enabled) {
            graphics.fill(rect.x(), rect.bottom() - 22, rect.right(), rect.bottom(), RefitUiStyle.ERROR_SURFACE);
            RefitPixelFont.text(graphics, this.font, trimToWidth(state.reason(), rect.width() - 12),
                    rect.x() + 6, rect.bottom() - 16, RefitUiStyle.ERROR_TEXT, false);
        } else if (selected) {
            RefitPixelFont.text(graphics, this.font, Component.literal("\u2713"), rect.x() + 6, rect.y() + 6,
                    RefitUiStyle.ACCENT, false);
            graphics.fill(rect.x(), rect.bottom() - 22, rect.right(), rect.bottom(), RefitUiStyle.EQUIPPED_SURFACE);
            RefitPixelFont.text(graphics, this.font, Component.translatable("gui.gwo.refit.equipped"),
                    rect.x() + 6, rect.bottom() - 16, RefitUiStyle.TITLE, false);
        } else if (hover) {
            graphics.fill(rect.x(), rect.bottom() - 22, rect.right(), rect.bottom(), RefitUiStyle.PREVIEWING_SURFACE);
            RefitPixelFont.text(graphics, this.font, Component.translatable("gui.gwo.refit.previewing"),
                    rect.x() + 6, rect.bottom() - 16, RefitUiStyle.TEXT, false);
        } else if (state.preflight().requiresConfirmation()) {
            RefitPixelFont.text(graphics, this.font, Component.translatable("gui.gwo.refit.conflict_badge"),
                    rect.x() + 6, rect.bottom() - 16, RefitUiStyle.WARNING, false);
        }
    }

    private void drawDetailCardBorder(GuiGraphicsExtractor graphics, RefitAttachmentDetailLayout.Rect rect, int color) {
        RefitUiStyle.outline(graphics, rect.x(), rect.y(), rect.right(), rect.bottom(), color);
    }

    private static void drawMissingResourceMarker(GuiGraphicsExtractor graphics, int x, int y, int size, int color) {
        int thickness = Math.max(1, size / 8);
        for (int offset = 0; offset < size; offset++) {
            graphics.fill(x + offset, y + offset, x + offset + thickness, y + offset + thickness, color);
            graphics.fill(x + size - offset - thickness, y + offset,
                    x + size - offset, y + offset + thickness, color);
        }
    }

    private void drawDetailArrow(GuiGraphicsExtractor graphics, RefitAttachmentDetailLayout.Rect rect, int icon) {
        RefitUiStyle.surface(graphics, rect.x(), rect.y(), rect.right(), rect.bottom(),
                true, false, rect.contains(this.statsMouseX, this.statsMouseY));
        drawActionIcon(graphics, icon, rect.centerX(), rect.centerY(), 30);
    }

    private static void drawActionIcon(GuiGraphicsExtractor graphics, int icon, int centerX, int centerY, int size) {
        graphics.blit(net.minecraft.client.gui.GuiPipeline.TEXTURED, ACTION_ICONS, centerX - size / 2, centerY - size / 2, icon * ICON_CELL, 0, size, size, ICON_CELL, ICON_CELL, 3 * ICON_CELL, ICON_CELL);
    }

    private void renderPreviewGun(GuiGraphicsExtractor graphics, float partialTick) {
        if (this.definition == null || this.gunId == null) return;
        var receiver = GltfModelCache.getGunIfReady(this.definition.gltfModel());
        if (this.previewRenderObject == null || this.previewRenderObject.model() != receiver) {
            this.previewRenderObject = buildPreviewRenderObject();
        }
        if (this.previewRenderObject == null) return;
        RefitPreviewRenderer.extract(graphics, previewStack, previewRenderObject, previewCamera,
                previewFocusSlot(), previewUnits, partialTick);
    }

    private String previewFocusSlot() {
        return this.mode == ScreenMode.DETAIL && !AMMO_SLOT.equals(this.selectedSlot) ? safe(this.selectedSlot) : "";
    }

    private Identifier featuredAmmo(RefitAttachmentDetailLayout detail, List<Identifier> ammunition,
                                         int mouseX, int mouseY) {
        int capacity = Math.max(1, detail.pageCapacity());
        int start = Math.min(ammunition.size(), this.detailPage * capacity);
        int end = Math.min(ammunition.size(), start + capacity);
        for (int i = start; i < end; i++) {
            if (detail.card(i - start).contains(mouseX, mouseY)) return ammunition.get(i);
        }
        return GunAmmoResolver.selectedAmmo(this.previewStack, this.definition);
    }

    private List<Identifier> compatibleAmmo() {
        if (this.definition == null) return List.of();
        return GunAmmoResolver.compatibleAmmo(this.previewStack, this.definition);
    }

    private int ammoInventoryCount(Identifier ammoId) {
        LocalPlayer player = Minecraft.getInstance().player;
        return GunPlayerModePolicy.matchingAmmoCount(player, ammoId);
    }

    private int ammoCapacity() {
        if (this.previewStack.getItem() instanceof ContentWeaponItem contentGun) {
            return Math.max(1, contentGun.getGun().getAmmoCapacity(this.previewStack));
        }
        return Math.max(1, GunData.capacity(this.previewStack));
    }

    private void renderAmmoIcon(GuiGraphicsExtractor graphics, Identifier ammoId,
                                AmmoDefinition ammunition, int x, int y, int size) {
        if (ammoId == null || ammunition == null || size <= 0) return;
        ItemStack stack = new ItemStack(GwoMod.AMMO.get());
        GunData.initializeContentItem(stack, ammoId, ammunition.displayName().getString(), ammunition.modelData());
        float scale = size / 16.0F;
        graphics.pose().pushMatrix();
        graphics.pose().translate(x, y);
        graphics.pose().scale(scale, scale);
        graphics.item(stack, 0, 0);
        graphics.pose().popMatrix();
    }

    private static String multiplier(float value) {
        return String.format(Locale.ROOT, "×%.2f", value);
    }

    private List<GunDefinition.ModuleDefinition> availableModules(String slot) {
        if (this.definition == null || slot == null) return List.of();
        return this.modulesBySlot.getOrDefault(slot, List.of());
    }

    private boolean availableToSurvivalPlayer(LocalPlayer player, GunDefinition.ModuleDefinition module) {
        if (!RefitInventoryTransaction.requiresInventoryItem(module)) return true;
        if (this.workingUnits.stream().anyMatch(unit -> module.id().equals(unit.moduleId()))) return true;
        for (ItemStack stack : player.getInventory().getNonEquipmentItems()) {
            if (stack.is(GwoMod.ATTACHMENT.get())
                    && GunData.matchesAttachment(stack, this.gunId, module)) {
                return true;
            }
        }
        return false;
    }

    private List<GunDefinition.ModuleDefinition> detailModules(String slot) {
        return RefitAttachmentDetailModules.cards(availableModules(slot));
    }

    private DetailModuleState detailModuleState(GunDefinition.ModuleDefinition module) {
        RefitAttachmentPreflight.Result preflight = RefitAttachmentPreflight.evaluate(
                this.workingUnits, this.definition, module, rootNodeId());
        LocalPlayer player = Minecraft.getInstance().player;
        boolean inventoryAvailable = player == null || player.isCreative()
                || availableToSurvivalPlayer(player, module);
        if (!inventoryAvailable) {
            return new DetailModuleState(false,
                    Component.translatable("gui.gwo.refit.unavailable_inventory").getString(), preflight);
        }
        if (!preflight.installable()) {
            return new DetailModuleState(false,
                    Component.translatable("gui.gwo.refit.incompatible", preflight.reason()).getString(), preflight);
        }
        return new DetailModuleState(true, "", preflight);
    }

    private void installFromCard(DetailModuleHitArea area) {
        if (area.module().id().equals(installedModuleId(area.module().slot()))) return;
        DetailModuleState state = area.state();
        if (!state.enabled()) {
            this.pendingConflictModuleId = "";
            this.message = state.reason();
            return;
        }
        RefitAttachmentPreflight.Result preflight = state.preflight();
        if (preflight.requiresConfirmation()
                && !area.module().id().equals(this.pendingConflictModuleId)) {
            this.pendingConflictModuleId = area.module().id();
            String removed = preflight.removedModuleIds().stream()
                    .map(this::moduleDisplayName)
                    .reduce((left, right) -> left + ", " + right)
                    .orElse("");
            this.message = Component.translatable("gui.gwo.refit.confirm_conflicts", removed).getString();
            return;
        }
        this.pendingConflictModuleId = "";
        if (this.workingUnits.equals(preflight.proposedUnits())) return;
        applyInstalledUnits(preflight.proposedUnits());
        commitLive(RefitSoundEvent.installed(area.module().slot()));
        this.refreshWidgets();
    }

    private String moduleDisplayName(String moduleId) {
        GunDefinition.ModuleDefinition module = this.definition.moduleTree().modules().get(moduleId);
        return module == null ? shortId(moduleId) : moduleLabel(module);
    }

    private void applyInstalledUnits(List<ModuleTree.Unit> updated) {
        this.workingUnits.clear();
        this.workingUnits.addAll(updated);
        updatePreviewModules();
    }

    private void uninstall(String slot, boolean restoreDefault) {
        if (slot == null || slot.isBlank()) return;
        String root = rootNodeId();
        if (root.isBlank()) return;
        List<ModuleTree.Unit> updated = restoreDefault
                ? ModuleTreeEditor.restoreDefaultSlot(this.workingUnits, this.definition, slot, root)
                : ModuleTreeEditor.removeSlot(this.workingUnits, slot);
        this.workingUnits.clear();
        this.workingUnits.addAll(updated);
        this.detailPage = Math.max(0, this.detailPage);
        updatePreviewModules();
    }

    private void reset() {
        this.workingUnits.clear();
        String root = this.gunId == null ? safe(GunData.rootNodeId(this.sourceStack)) : this.gunId.toString();
        this.workingUnits.add(new ModuleTree.Unit(0, root, this.gunId == null ? root : this.gunId.toString(),
                "", "ROOT", "gun", "", 0.0F, false, new CompoundTag()));
        if (this.definition == null) return;
        final int[] order = {1};
        this.definition.moduleTree().modules().values().stream()
                .filter(GunDefinition.ModuleDefinition::defaultInstalled)
                .forEach(module -> this.workingUnits.add(new ModuleTree.Unit(order[0]++,
                        root + "/" + module.id(), module.id(), root, safe(module.slot()),
                        safe(module.type()).isBlank() ? "attachment" : module.type(),
                        safe(module.anchorNode()), 0.0F, false, new CompoundTag())));
        updatePreviewModules();
    }

    private void updatePreviewModules() {
        if (this.gunId == null) return;
        this.hoverPreviewDelay.reset();
        applyPreviewModules(this.workingUnits, "working");
        rebuildInstalledModuleCache();
    }

    private void commitLive(RefitSoundEvent sound) {
        commitWorkingUnits(sound);
        this.message = "";
    }

    private void commitWorkingUnits(RefitSoundEvent sound) {
        this.pendingCommitRequestId = ClientGunActionSequences.next(this.sourceIdentity);
        this.soundFeedback.submitModules(this.pendingCommitRequestId, sound);
        net.neoforged.neoforge.client.network.ClientPacketDistributor.sendToServer(new ModPayloads.CommitModuleTreePayload(
                this.sourceIdentity, this.pendingCommitRequestId, ModuleTree.write(this.workingUnits)));
    }

    private void commitAmmo(Identifier ammoId) {
        if (ammoId == null) return;
        Identifier currentAmmoId = GunData.loadedAmmoType(this.previewStack);
        Identifier selectedAmmoId = GunAmmoResolver.selectedAmmo(this.previewStack, this.definition);
        int currentLoaded = GunData.ammo(this.previewStack);
        if (ammoId.equals(selectedAmmoId)) {
            this.message = Component.translatable("gui.gwo.refit.ammo.already_selected").getString();
            return;
        }
        LocalPlayer player = Minecraft.getInstance().player;
        boolean creative = player != null && player.isCreative();
        boolean alreadyLoaded = currentLoaded > 0 && ammoId.equals(currentAmmoId);
        if (!creative && !alreadyLoaded && ammoInventoryCount(ammoId) <= 0) {
            this.message = Component.translatable("gui.gwo.refit.ammo.unavailable").getString();
            return;
        }
        GunData.setSelectedAmmoType(this.previewStack, ammoId);
        this.previewToken = "";
        applyPreviewModules(this.workingUnits, "working");
        this.pendingAmmoRequestId = ClientGunActionSequences.next(this.sourceIdentity);
        this.soundFeedback.submitAmmo(this.pendingAmmoRequestId);
        net.neoforged.neoforge.client.network.ClientPacketDistributor.sendToServer(new ModPayloads.RefitAmmoPayload(
                this.sourceIdentity, this.pendingAmmoRequestId, ammoId.toString()));
        this.message = "";
        this.refreshWidgets();
    }

    public static void handleCommitModuleTreeResponse(String identityId, long requestId,
                                                      CompoundTag data, boolean success, String message) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.gui.screen() instanceof GunRefitScreen screen) {
            if (!screen.sourceIdentity.equals(identityId)
                    || requestId != screen.pendingCommitRequestId) return;
            screen.syncFromCommitResponse(data, success, message);
            RefitSoundPlayer.play(screen.soundFeedback.completeModules(requestId, success));
        }
    }

    public static void handleRefitAmmoResponse(String identityId, long requestId,
                                               CompoundTag data, boolean success, String message) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.gui.screen() instanceof GunRefitScreen screen) {
            if (!screen.sourceIdentity.equals(identityId)
                    || requestId != screen.pendingAmmoRequestId) return;
            screen.syncFromCommitResponse(data, success, message);
            if (success) {
                screen.message = Component.translatable("gui.gwo.refit.ammo.queued").getString();
            }
            RefitSoundPlayer.play(screen.soundFeedback.completeAmmo(requestId, success));
        }
    }

    private void syncFromCommitResponse(CompoundTag data, boolean success, String responseMessage) {
        if (data != null && !data.isEmpty()) {
            ListTag modules = data.getListOrEmpty(IGunModule.MODULES_KEY).copy();
            this.workingUnits.clear();
            this.workingUnits.addAll(ModuleTree.read(modules));
            GunData.fullSyncFromServer(this.previewStack, data);
            GunData.isolatePreviewIdentity(this.previewStack);
            this.previewUnits = List.copyOf(this.workingUnits);
            this.previewToken = "working";
            this.previewRenderObject = null;
            rebuildInstalledModuleCache();
        }
        this.message = success
                ? ""
                : Component.literal(responseMessage == null || responseMessage.isBlank()
                ? Component.translatable("gui.gwo.refit.apply_failed").getString()
                : responseMessage).getString();
        this.refreshWidgets();
    }

    private String installedModuleId(String slot) {
        return this.installedModulesBySlot.getOrDefault(canonicalSlot(slot), "");
    }

    private void rebuildInstalledModuleCache() {
        this.installedModulesBySlot.clear();
        for (ModuleTree.Unit unit : this.workingUnits) {
            String slot = canonicalSlot(unit.slotName());
            if (!slot.isBlank() && !"ROOT".equalsIgnoreCase(slot)) {
                this.installedModulesBySlot.putIfAbsent(slot, unit.moduleId());
            }
        }
    }

    private boolean canUnloadSlot(String slot) {
        String installed = installedModuleId(slot);
        if (installed.isBlank() || this.definition == null) return false;
        return ModuleTreeEditor.canUnload(installed, this.definition.moduleTree().modules());
    }

    private String rootNodeId() {
        return this.workingUnits.stream()
                .filter(unit -> safe(unit.parentId()).isBlank())
                .map(ModuleTree.Unit::nodeId)
                .findFirst()
                .orElse(GunData.rootNodeId(this.sourceStack));
    }

    private static Component slotLabel(String slot) {
        String key = RefitModuleLabels.slotTranslationKey(slot);
        return key == null ? Component.literal(slot) : Component.translatable(key);
    }

    private GunDefinition.ModuleDefinition selectedDetailModule() {
        GunDefinition.ModuleDefinition previewed = RefitPreviewModules.moduleForSlot(
                this.previewUnits, this.definition, this.selectedSlot);
        if (previewed != null || !"working".equals(this.previewToken)) {
            return previewed;
        }
        List<GunDefinition.ModuleDefinition> modules = detailModules(this.selectedSlot);
        if (modules.isEmpty()) return null;
        RefitAttachmentDetailLayout detail = this.detailLayout;
        int index = Math.min(modules.size() - 1, this.detailPage * Math.max(1, detail.pageCapacity()));
        return modules.get(index);
    }

    private boolean selectedSlotShowsReticle() {
        String slot = canonicalSlot(this.selectedSlot).toLowerCase(Locale.ROOT);
        return "sight".equals(slot);
    }

    private static String canonicalSlot(String slot) {
        return AttachmentSlot.canonical(slot);
    }

    private String trimToWidth(String text, int maxWidth) {
        if (this.font.width(text) <= maxWidth) return text;
        return this.font.plainSubstrByWidth(text, Math.max(0, maxWidth - this.font.width("..."))) + "...";
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }


    private record SlotHitArea(String slot, RefitArmoryLayout.Rect rect) {}

    private record DetailModuleState(boolean enabled, String reason,
                                     RefitAttachmentPreflight.Result preflight) {}

    private record DetailModuleHitArea(GunDefinition.ModuleDefinition module,
                                       RefitAttachmentDetailLayout.Rect rect,
                                       DetailModuleState state) {}

    private record AmmoHitArea(Identifier ammoId, RefitAttachmentDetailLayout.Rect rect, boolean enabled) {}

    private enum ScreenMode {
        OVERVIEW,
        DETAIL
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private static String moduleLabel(GunDefinition.ModuleDefinition module) {
        String language = Minecraft.getInstance().getLanguageManager().getSelected();
        return RefitModuleLabels.localized(module, language);
    }
}
