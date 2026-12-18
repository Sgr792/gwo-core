package com.sgr792.gwo.client.gui;

import net.minecraft.client.gui.GuiGraphicsExtractor;

/** Original black/gray and orange/gold palette; existing layouts own geometry and interaction. */
final class RefitUiStyle {
    static final int BACKGROUND = 0xEE030506;
    static final int BACKGROUND_TOP = 0x660E151C;
    static final int BACKGROUND_BOTTOM = 0xDD010203;
    static final int MODEL_BACKDROP = 0x22000000;
    static final int CATEGORY_BADGE = 0x55FFFFFF;
    static final int TEXT = 0xFFE8E8E8;
    static final int MUTED = 0xFFC8C8C8;
    static final int TITLE = 0xFFFFFFFF;
    static final int MOD_LABEL = 0xFFFFAC55;
    static final int MOD_BAR = 0xFFFFAD4B;
    static final int MOD_TRACK = 0xFFECECEC;
    static final int ACCENT_BRIGHT = 0xFFFFB35C;
    static final int BUTTON = 0x55303030;
    static final int SURFACE_SELECTED = 0xAA7C460C;
    static final int INSTALLED_SURFACE = 0x885C360E;
    static final int ACCENT = 0xFFFFAA41;
    static final int INSTALLED_BORDER = 0xCCD2913A;
    static final int INSTALLED_TEXT = 0xFFD59A45;
    static final int INSTALLED_MUTED = 0xFF808080;
    static final int SOFT_TEXT = 0xCCFFFFFF;
    static final int EMPTY_ICON = 0x99D0D6DC;
    static final int CONTENT_TEXT = 0xFFEFEFEF;
    static final int EMPTY_LABEL_SURFACE = 0x553A3D40;
    static final int EMPTY_LABEL_TEXT = 0xBBD2D6DA;
    static final int ERROR = 0xFFFF6B6B;
    static final int SURFACE_DISABLED = 0x88402C2C;
    static final int SURFACE_HOVER = 0x99606060;
    static final int SURFACE = 0x88404040;
    static final int BORDER_HOVER = 0x99FFFFFF;
    static final int BORDER = 0x44FFFFFF;
    static final int CARD_TEXT = 0xFFE0E0E0;
    static final int DISABLED_TEXT = 0xFF8C8C8C;
    static final int BUTTON_HOVER = 0x77505050;
    static final int BUTTON_BORDER = 0x66FFFFFF;
    static final int BUTTON_TEXT = 0xFFD8D8D8;
    static final int RETICLE_SURFACE = 0x44202020;
    static final int RETICLE_LABEL = 0xAAFFFFFF;
    static final int TOOLTIP_SURFACE = 0xF0181C20;
    static final int TOOLTIP_MUTED = 0xFFAAAAAA;
    static final int BAR_TRACK = 0x33000000;
    static final int NEUTRAL_BORDER = 0x88FFFFFF;
    static final int CARD_DISABLED = 0x88302C2C;
    static final int BORDER_DISABLED = 0x887D4141;
    static final int MISSING_ERROR = 0xFFFF6060;
    static final int ERROR_SURFACE = 0xAA4A2424;
    static final int ERROR_TEXT = 0xFFFFA0A0;
    static final int EQUIPPED_SURFACE = 0xCCCB7A2A;
    static final int PREVIEWING_SURFACE = 0x883A3D40;
    static final int WARNING = 0xFFFFC06A;
    static final int SUCCESS = 0xFF9BD68A;

    private RefitUiStyle() {}

    static void outline(GuiGraphicsExtractor graphics, int x, int y, int right, int bottom, int color) {
        graphics.fill(x, y, right, y + 1, color);
        graphics.fill(x, bottom - 1, right, bottom, color);
        graphics.fill(x, y, x + 1, bottom, color);
        graphics.fill(right - 1, y, right, bottom, color);
    }

    static void surface(GuiGraphicsExtractor graphics, int x, int y, int right, int bottom,
                        boolean enabled, boolean selected, boolean hover) {
        graphics.fill(x, y, right, bottom,
                !enabled ? SURFACE_DISABLED : selected ? SURFACE_SELECTED : hover ? BUTTON_HOVER : BUTTON);
        outline(graphics, x, y, right, bottom,
                !enabled ? BORDER_DISABLED : selected ? ACCENT : hover ? NEUTRAL_BORDER : BUTTON_BORDER);
    }

    static void installedSurface(GuiGraphicsExtractor graphics, int x, int y, int right, int bottom,
                                 boolean enabled, boolean selected, boolean hover) {
        graphics.fill(x, y, right, bottom,
                !enabled ? SURFACE_DISABLED : selected || hover ? SURFACE_SELECTED : INSTALLED_SURFACE);
        outline(graphics, x, y, right, bottom,
                !enabled ? BORDER_DISABLED : selected || hover ? ACCENT : INSTALLED_BORDER);
    }
}
