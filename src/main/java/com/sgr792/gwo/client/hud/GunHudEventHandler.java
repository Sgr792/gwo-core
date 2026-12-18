package com.sgr792.gwo.client.hud;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.systems.RenderSystem;
import com.sgr792.gwo.GwoMod;
import com.sgr792.gwo.client.GltfGunRenderer;
import com.sgr792.gwo.client.ProjectedReticleFrame;
import com.sgr792.gwo.client.camera.GunWeaponStatus;
import com.sgr792.gwo.client.runtime.ClientAmmoPrediction;
import com.sgr792.gwo.client.runtime.ClientDualAmmoPrediction;
import com.sgr792.gwo.client.runtime.ClientModuleTreeCache;
import com.sgr792.gwo.item.WeaponHand;
import net.neoforged.neoforge.client.settings.KeyModifier;
import com.sgr792.gwo.client.runtime.ClientTacticalStancePrediction;
import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.content.WeaponContentRegistry;
import com.sgr792.gwo.item.ContentWeaponItem;
import com.sgr792.gwo.item.FireMode;
import com.sgr792.gwo.item.GunData;
import com.sgr792.gwo.modular.GunAmmoResolver;
import com.sgr792.gwo.modular.GunPlayerModePolicy;
import com.sgr792.gwo.modular.GunViews;
import com.sgr792.gwo.modular.IGunView;
import com.sgr792.gwo.modular.TacticalStanceEligibility;
import java.util.List;
import java.util.Locale;
import java.util.function.ToIntFunction;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.client.event.RegisterHudLayersEvent;

/** Owns registration and rendering of GWO HUD layers. */
public final class GunHudEventHandler {
    private static final Identifier HUD_SWITCH_SEMI = Identifier.fromNamespaceAndPath(
            GwoMod.MOD_ID, "gui/hud/fire_mode_semi");
    private static final Identifier HUD_SWITCH_BURST = Identifier.fromNamespaceAndPath(
            GwoMod.MOD_ID, "gui/hud/fire_mode_burst");
    private static final Identifier HUD_SWITCH_AUTO = Identifier.fromNamespaceAndPath(
            GwoMod.MOD_ID, "gui/hud/fire_mode_auto");
    private static final Identifier HUD_CANTED_AIM = Identifier.fromNamespaceAndPath(
            GwoMod.MOD_ID, "gui/hud/aim_canted");
    private static final Identifier HUD_NORMAL_AIM = Identifier.fromNamespaceAndPath(
            GwoMod.MOD_ID, "gui/hud/aim_standard");
    private static final float HUD_INACTIVE_BRIGHTNESS = 0.55F;

    private static final HudTintedIcon MODE_ICONS = new HudTintedIcon();
    private static final HudPanelBatch PANEL_BATCH = new HudPanelBatch();
    private static final HudEligibilityCache TACTICAL_CACHE = new HudEligibilityCache();

    private static boolean iconDrawn;
    private static Boolean staticModeSprites;

    static void clearPanelResources() {
        reservePlayer.clear();
        staticModeSprites = null;
        iconDrawn = false;
    }

    private static boolean modeSpritesAreStatic(Minecraft minecraft) {
        if (staticModeSprites == null) {
            staticModeSprites = true;
            for (var id : List.of(HUD_SWITCH_SEMI, HUD_SWITCH_BURST, HUD_SWITCH_AUTO, HUD_CANTED_AIM, HUD_NORMAL_AIM)) {
                if (minecraft.getAtlasManager().getAtlasOrThrow(net.minecraft.data.AtlasIds.GUI).getSprite(id).contents().getUniqueFrames().size() > 1) {
                    staticModeSprites = false;
                    break;
                }
            }
        }
        return staticModeSprites;
    }

    private record GunPanelState(ItemStack gun, GunDefinition definition, String modules,
                                 int ammo, int rightAmmo, int reserve, FireMode mode,
                                 boolean interactive, boolean selected, boolean supported,
                                 InputConstants.Key modeKey, KeyModifier modeModifier,
                                 InputConstants.Key stanceKey, KeyModifier stanceModifier) {}

    private GunHudEventHandler() {
    }

    public static void register(RegisterHudLayersEvent event, GltfGunRenderer renderer,
                                KeyMapping cycleMode, KeyMapping tacticalStance) {
        event.registerAboveAll(Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, "projected_reticle"),
                graphics -> ProjectedReticleFrame.render(
                        graphics, Minecraft.getInstance(), graphics.partialTicks()));
        event.registerAboveAll(Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, "gun_hud"),
                graphics -> {
                    Minecraft minecraft = Minecraft.getInstance();
                    if (minecraft.player == null || minecraft.gui.hud.isHidden()) return;
                    ItemStack gun = minecraft.player.getMainHandItem();
                    IGunView view = GunViews.view(gun);
                    if (view == null || view.contentId(gun) == null) return;
                    renderGunHud(graphics, minecraft, view, gun, renderer, cycleMode, tacticalStance);
                    var hint = BlockInteractionHint.message(minecraft);
                    if (hint != null) {
                        graphics.centeredText(minecraft.font, hint, graphics.guiWidth() / 2,
                                graphics.guiHeight() / 2 + 18, 0xFFFFFFFF);
                    }
                });
        event.registerAboveAll(Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, "gun_crosshair_dot"),
                graphics -> {
                    Minecraft minecraft = Minecraft.getInstance();
                    if (minecraft.player == null || minecraft.gui.hud.isHidden()) return;
                    ItemStack gun = minecraft.player.getMainHandItem();
                    if (!(gun.getItem() instanceof ContentWeaponItem) || GunData.contentId(gun) == null) return;
                    GunDefinition definition = WeaponContentRegistry.get(GunData.contentId(gun));
                    DynamicCrosshairHud.render(graphics, minecraft, gun, definition,
                            graphics.partialTicks());
                });
        event.registerAboveAll(Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, "hit_marker"),
                graphics -> {
                    Minecraft minecraft = Minecraft.getInstance();
                    if (!minecraft.gui.hud.isHidden()) HitMarkerHud.render(graphics);
                });
        event.registerAboveAll(Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, "armor_plates"),
                graphics -> {
                    Minecraft minecraft = Minecraft.getInstance();
                    if (minecraft.player == null || minecraft.gui.hud.isHidden()) return;
                    float points = com.sgr792.gwo.client.armor.ClientArmorPlateController.points();
                    com.sgr792.gwo.client.armor.ArmorPlateHud.render(graphics, minecraft, points);
                });
        event.registerAboveAll(Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, "target_reading"),
                graphics -> TargetReadingHud.render(graphics));

    }

    private static void renderGunHud(GuiGraphicsExtractor graphics, Minecraft minecraft, IGunView view,
                                     ItemStack gun, GltfGunRenderer renderer,
                                     KeyMapping cycleMode, KeyMapping tacticalStance) {
        GunDefinition definition = view.definition(gun);
        boolean dual = definition != null && definition.dualWield();
        boolean melee = definition != null && definition.isMeleeWeapon();
        int ammo = melee ? 0 : dual ? ClientDualAmmoPrediction.ammo(gun, WeaponHand.LEFT) : ClientAmmoPrediction.ammo(gun);
        int rightAmmo = dual ? ClientDualAmmoPrediction.ammo(gun, WeaponHand.RIGHT) : 0;
        int reserve = melee ? 0 : clientReserveAmmo(gun);
        java.util.function.Consumer<GuiGraphicsExtractor> draw = target -> drawWeaponPanel(target, minecraft, view, gun, renderer, cycleMode, tacticalStance,
                definition, ammo, rightAmmo, reserve);
        // Keep the dual magazine text's fractional scale in its original font batch.
        java.util.function.Consumer<GuiGraphicsExtractor> layer = dual ? draw
                : target -> HudPanelBatch.managed(target, () -> draw.accept(target));
        if (dual || melee || !iconDrawn || !modeSpritesAreStatic(minecraft)) {
            CachedHudPanel.WEAPON.invalidate();
        } else {
            var tactical = TACTICAL_CACHE.get(gun, definition);
            var state = new GunPanelState(gun, definition, ClientModuleTreeCache.get(gun).signature(),
                    ammo, rightAmmo, reserve, view.getFireMode(gun),
                    tactical.allowed() && GunWeaponStatus.INSTANCE.isAiming(),
                    tactical.supported() && ClientTacticalStancePrediction.enabled(gun),
                    tactical.supported(), cycleMode.getKey(), cycleMode.getKeyModifier(),
                    tacticalStance.getKey(), tacticalStance.getKeyModifier());
            if (CachedHudPanel.WEAPON.drawIfStable(graphics, state,
                    () -> panelBounds(graphics, minecraft, cycleMode, tacticalStance), layer)) return;
        }
        layer.accept(graphics);
    }

    private static CachedHudPanel.Bounds panelBounds(GuiGraphicsExtractor graphics, Minecraft minecraft,
                                                      KeyMapping cycleMode, KeyMapping stance) {
        var window = minecraft.getWindow();
        var layout = GunHudLayout.forWindow(window.getWidth(), window.getHeight(), window.getGuiScale());
        int labelWidth = Math.max(minecraft.font.width(cycleMode.getTranslatedKeyMessage().getString().toUpperCase(Locale.ROOT)),
                minecraft.font.width(stance.getTranslatedKeyMessage().getString().toUpperCase(Locale.ROOT)));
        float left = Math.min(layout.x() - (12 + labelWidth * 0.5f) * layout.scale(),
                GwoVersionOverlay.left(graphics, minecraft, layout.scale()));
        return new CachedHudPanel.Bounds(left, layout.y() - 2, graphics.guiWidth() + 1, graphics.guiHeight() + 1);
    }

    private static void drawWeaponPanel(GuiGraphicsExtractor graphics, Minecraft minecraft, IGunView view,
                                        ItemStack gun, GltfGunRenderer renderer,
                                        KeyMapping cycleMode, KeyMapping tacticalStance, GunDefinition definition,
                                        int ammo, int rightAmmo, int reserveAmmo) {
        var window = minecraft.getWindow();
        GunHudLayout layout = GunHudLayout.forWindow(window.getWidth(), window.getHeight(),
                window.getGuiScale());
        graphics.pose().pushMatrix();
        graphics.pose().translate(layout.x(), layout.y());
        graphics.pose().scale(layout.scale(), layout.scale());
        boolean panelVisible;
        try {
            panelVisible = renderGunHudPanel(graphics, minecraft, view, gun, renderer, cycleMode, tacticalStance,
                    definition, ammo, rightAmmo, reserveAmmo);
        } finally {
            graphics.pose().popMatrix();
        }
        if (panelVisible) GwoVersionOverlay.draw(graphics, minecraft, layout.scale());
    }

    private static boolean renderGunHudPanel(GuiGraphicsExtractor graphics, Minecraft minecraft, IGunView view,
                                          ItemStack gun, GltfGunRenderer renderer,
                                          KeyMapping cycleMode, KeyMapping tacticalStance, GunDefinition definition,
                                          int ammo, int rightAmmo, int reserveAmmo) {

        int x = 0;
        int y = 0;
        int dividerX = x + 158;
        int dividerTop = y + 17;
        int dividerBottom = y + 45;
        int weaponIconWidth = 76;
        int weaponIconHeight = 38;
        int weaponIconX = x + 14;
        int weaponIconY = dividerTop - 3;

        boolean iconVisible = HudWeaponIconRenderer.render(graphics, gun, definition, renderer,
                weaponIconX, weaponIconY, weaponIconWidth, weaponIconHeight);
        iconDrawn = iconVisible;
        // Melee weapons share the model icon, but have no ammunition or fire-mode panel.
        if (definition != null && definition.isMeleeWeapon()) return iconVisible;

        PANEL_BATCH.begin();
        boolean dual = definition != null && definition.dualWield();
        String ammoText = dual ? ammo + " | " + rightAmmo : Integer.toString(ammo);
        queueAmmoText(PANEL_BATCH, ammoText, reserveText(reserveAmmo), dual,
                minecraft.font::width, minecraft.font.lineHeight);
        PANEL_BATCH.fill(graphics, dividerX, dividerTop, dividerX + 1, dividerBottom, 0xAAFFFFFF);

        int weaponModeCenterX = weaponIconX + weaponIconWidth / 2;
        renderWeaponModeHud(graphics, minecraft, view, gun, weaponModeCenterX,
                weaponIconY + weaponIconHeight + 1, cycleMode, tacticalStance);
        if (dual) {
            HudPanelBatch.managed(graphics, () -> PANEL_BATCH.draw(graphics, minecraft.font));
        } else {
            PANEL_BATCH.draw(graphics, minecraft.font);
        }
        return true;
    }

    private static void renderWeaponModeHud(GuiGraphicsExtractor graphics, Minecraft minecraft, IGunView view,
                                            ItemStack gun, int centerX, int y,
                                            KeyMapping cycleMode, KeyMapping tacticalStance) {

        List<FireMode> modes = fireModesForHud(view, gun);
        if (modes.isEmpty()) return;
        GunDefinition definition = view.definition(gun);
        TacticalStanceEligibility.Result tactical = TACTICAL_CACHE.get(gun, definition);
        int fireWidth = fireModeHudWidth(modes);
        int tacticalWidth = tactical.supported() ? tacticalStanceHudWidth() : 0;
        int groupGap = tacticalWidth > 0 ? 5 : 0;
        int x = centerX - (fireWidth + groupGap + tacticalWidth) / 2;
        MODE_ICONS.begin();
        if (tacticalWidth > 0) {
            renderTacticalStanceHud(graphics, minecraft, gun, tactical, x, y, tacticalStance);
        }
        renderFireModeHud(graphics, minecraft, view, gun, modes,
                x + tacticalWidth + groupGap, y, cycleMode);
        MODE_ICONS.draw(graphics, HUD_INACTIVE_BRIGHTNESS);

    }

    private static int fireModeHudWidth(List<FireMode> modes) {
        return 9 + 6 + 9 + (modes.size() - 1) * 11;
    }

    private static int tacticalStanceHudWidth() {
        return 9 + 6 + 11 + 13;
    }

    private static void renderFireModeHud(GuiGraphicsExtractor graphics, Minecraft minecraft, IGunView view,
                                          ItemStack gun, List<FireMode> modes, int x, int y,
                                          KeyMapping cycleMode) {
        FireMode selected = view.getFireMode(gun);
        int keySize = 9;
        int iconSize = 9;
        int spacing = 11;
        int iconX = x + keySize + 6;
        int iconY = y + 1;
        fillRoundedRect(graphics, x, y + 1, keySize, keySize, 1, 0xFFFFFFFF);
        String keyText = cycleMode.getTranslatedKeyMessage().getString().toUpperCase(Locale.ROOT);
        int keyTextWidth = minecraft.font.width(keyText);
        PANEL_BATCH.text(keyText,
                x + (keySize - keyTextWidth + 1) / 2, y + 2, 1, 0xFF111111, false);

        int selectedIndex = modes.indexOf(selected);
        if (selectedIndex < 0) {
            selectedIndex = 0;
            selected = modes.getFirst();
        }
        for (int index = 0; index < modes.size(); index++) {
            FireMode mode = modes.get(index);
            if (mode != selected) {
                MODE_ICONS.add(fireModeIcon(mode), iconX + index * spacing, iconY, iconSize, false);
            }
        }
        int selectedIconX = iconX + selectedIndex * spacing;
        MODE_ICONS.add(fireModeIcon(selected), selectedIconX, iconY, iconSize, true);
        PANEL_BATCH.fill(graphics, selectedIconX + 1, iconY + iconSize + 1,
                selectedIconX + iconSize - 1, iconY + iconSize + 2, 0xFFFFFFFF);
    }

    private static void renderTacticalStanceHud(GuiGraphicsExtractor graphics, Minecraft minecraft,
                                                ItemStack gun,
                                                TacticalStanceEligibility.Result eligibility,
                                                int x, int y, KeyMapping tacticalStance) {
        int keySize = 9;
        int iconSize = 11;
        int spacing = 13;
        boolean interactive = eligibility.allowed() && GunWeaponStatus.INSTANCE.isAiming();
        boolean selected = ClientTacticalStancePrediction.enabled(gun);
        int inactiveKeyChannel = Math.round(255.0F * HUD_INACTIVE_BRIGHTNESS);
        int keyColor = interactive ? 0xFFFFFFFF
                : 0xFF000000 | inactiveKeyChannel << 16 | inactiveKeyChannel << 8 | inactiveKeyChannel;
        fillRoundedRect(graphics, x, y + 1, keySize, keySize, 1, keyColor);
        String keyText = tacticalStance.getTranslatedKeyMessage().getString().toUpperCase(Locale.ROOT);
        int keyTextWidth = minecraft.font.width(keyText);
        PANEL_BATCH.text(keyText,
                x + (keySize - keyTextWidth + 1) / 2,
                y + 2, 1,
                interactive ? 0xFF111111 : 0xFF666666,
                false);

        int iconX = x + keySize + 6;
        Identifier[] icons = {HUD_NORMAL_AIM, HUD_CANTED_AIM};
        int selectedIndex = selected ? 1 : 0;
        int inactiveIndex = 1 - selectedIndex;
        MODE_ICONS.add(icons[inactiveIndex], iconX + inactiveIndex * spacing, y, iconSize, false);
        int selectedIconX = iconX + selectedIndex * spacing;
        MODE_ICONS.add(icons[selectedIndex], selectedIconX, y, iconSize, true);
        PANEL_BATCH.fill(graphics, selectedIconX + 1, y + iconSize + 1,
                selectedIconX + iconSize - 1, y + iconSize + 2, 0xFFFFFFFF);
    }

    private static int cachedReserve = Integer.MIN_VALUE;
    private static String cachedReserveText = "";
    static String reserveText(int count) {
        if (count != cachedReserve) {
            cachedReserve = count;
            cachedReserveText = count >= 0 && count < 10 ? "00" + count
                    : count >= 0 && count < 100 ? "0" + count : Integer.toString(count);
        }
        return cachedReserveText;
    }

    private static final com.sgr792.gwo.client.runtime.IdentityPairSnapshot<GunAmmoResolver.Policy> AMMO_POLICY =
            new com.sgr792.gwo.client.runtime.IdentityPairSnapshot<>();

    private static java.lang.ref.WeakReference<LocalPlayer> reservePlayer = new java.lang.ref.WeakReference<>(null);
    private static int reserveTick, reserveInventoryRevision, reserveRounds;
    private static Identifier reserveAmmoId;

    private static int clientReserveAmmo(ItemStack gun) {

        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) return 0;
        if (GunPlayerModePolicy.hasInfiniteReserve(player)) return GunPlayerModePolicy.CREATIVE_RESERVE_AMMO;
        GunDefinition definition = WeaponContentRegistry.get(GunData.contentId(gun));
        var policy = AMMO_POLICY.get(
                gun.getOrDefault(net.minecraft.core.component.DataComponents.CUSTOM_DATA,
                        net.minecraft.world.item.component.CustomData.EMPTY),
                definition, () -> GunAmmoResolver.policy(gun, definition));
        Identifier ammoId = GunAmmoResolver.reloadAmmoWithPolicy(gun, policy);
        int revision = player.getInventory().getTimesChanged();
        if (reservePlayer.get() != player || reserveTick != player.tickCount || reserveInventoryRevision != revision
                || !java.util.Objects.equals(reserveAmmoId, ammoId)) {
            if (reservePlayer.get() != player) reservePlayer = new java.lang.ref.WeakReference<>(player);
            reserveTick = player.tickCount;
            reserveInventoryRevision = revision;
            reserveAmmoId = ammoId;
            reserveRounds = GunPlayerModePolicy.matchingAmmoCount(player, ammoId);
        }
        return reserveRounds;

    }

    private static void fillRoundedRect(GuiGraphicsExtractor graphics, int x, int y, int width, int height,
                                        int radius, int color) {
        PANEL_BATCH.fill(graphics, x + radius, y, x + width - radius, y + height, color);
        PANEL_BATCH.fill(graphics, x, y + radius, x + width, y + height - radius, color);
        PANEL_BATCH.fill(graphics, x + 1, y + 1, x + width - 1, y + height - 1, color);
    }

    private static List<FireMode> fireModesForHud(IGunView view, ItemStack gun) {
        GunDefinition definition = view.definition(gun);
        if (definition == null || definition.fireModes().isEmpty()) {
            return List.of(view.getFireMode(gun));
        }
        return definition.fireModes();
    }

    static void queueAmmoText(HudPanelBatch batch, String ammo, String reserve, boolean dual,
                              ToIntFunction<String> textWidth, int lineHeight) {
        if (!dual) {
            batch.text(ammo, 108, 27, 2.25F, 0xFFFFFFFF, true);
            batch.text(reserve, 137, (17 + 45 - lineHeight) / 2, 1, 0xFFD8D8D8, false);
            return;
        }

        // Both magazines need the full column. Keep the shared reserve on a separate row.
        int ammoWidth = textWidth.applyAsInt(ammo);
        int reserveWidth = textWidth.applyAsInt(reserve);
        float ammoScale = Math.min(1.5F, 56.0F / Math.max(1, ammoWidth));
        float reserveScale = Math.min(1.0F, 56.0F / Math.max(1, reserveWidth));
        batch.text(ammo, Math.round(126 - ammoWidth * ammoScale / 2), 20,
                ammoScale, 0xFFFFFFFF, true);
        batch.text(reserve, Math.round(126 - reserveWidth * reserveScale / 2), 36,
                reserveScale, 0xFFD8D8D8, false);
    }

    private static Identifier fireModeIcon(FireMode mode) {
        return switch (mode) {
            case AUTO -> HUD_SWITCH_AUTO;
            case BURST -> HUD_SWITCH_BURST;
            case SEMI, CHARGE -> HUD_SWITCH_SEMI;
        };
    }

}
