package com.sgr792.gwo.client.render.scope;

import com.mojang.blaze3d.platform.NativeImage;
import com.sgr792.gwo.client.render.GwoImageTexture;
import com.mojang.renderpearl.api.textures.FilterMode;
import net.minecraft.resources.Identifier;

/** One cached instrument texture; upload only when the shared reading changes. */
final class RangefinderReticleTexture {
    private static final Identifier ID = Identifier.fromNamespaceAndPath("gwo", "dynamic/rangefinder_reading");
    private static final String CHARACTERS = "0123456789-LmOCKHIDVE";
    private static final String[] GLYPHS = {
        "01110/10001/10011/10101/11001/10001/01110",
        "00100/01100/00100/00100/00100/00100/01110",
        "01110/10001/00001/00010/00100/01000/11111",
        "11110/00001/00001/01110/00001/00001/11110",
        "00010/00110/01010/10010/11111/00010/00010",
        "11111/10000/10000/11110/00001/00001/11110",
        "01110/10000/10000/11110/10001/10001/01110",
        "11111/00001/00010/00100/01000/01000/01000",
        "01110/10001/10001/01110/10001/10001/01110",
        "01110/10001/10001/01111/00001/00001/01110",
        "00000/00000/00000/11111/00000/00000/00000",
        "10000/10000/10000/10000/10000/10000/11111",
        "00000/00000/11010/10101/10101/10101/10101",
        "01110/10001/10001/10001/10001/10001/01110",
        "01111/10000/10000/10000/10000/10000/01111",
        "10001/10010/10100/11000/10100/10010/10001",
        "10001/10001/10001/11111/10001/10001/10001",
        "11111/00100/00100/00100/00100/00100/11111",
        "11110/10001/10001/10001/10001/10001/11110",
        "10001/10001/10001/10001/10001/01010/00100",
        "11111/10000/10000/11110/10000/10000/11111"
    };
    private static final GwoImageTexture TEXTURE = new GwoImageTexture(ID, FilterMode.NEAREST);
    private static String previous;
    private RangefinderReticleTexture() {}

    static Identifier update(String text) {
        if (text.equals(previous)) return ID;
        try (NativeImage pixels = new NativeImage(256, 256, true)) {
            int argb = RangefinderDisplay.color(text);
            draw(pixels, RangefinderDisplay.status(text), 68, 94, 2, argb);
            String digits = RangefinderDisplay.digits(text);
            draw(pixels, digits, 68 + (4 - digits.length()) * 24, 118, 4, argb);
            draw(pixels, "m", 172, 132, 2, argb);
            // The sampler clamps to the transparent border outside the overlay.
            TEXTURE.upload(pixels);
            previous = text;
        }
        return ID;
    }

    static void clear() {
        TEXTURE.close();
        previous = null;
    }

    private static void draw(NativeImage pixels, String text, int left, int top, int size, int color) {
        for (int i = 0; i < text.length(); i++) {
            int glyph = CHARACTERS.indexOf(text.charAt(i));
            if (glyph < 0) continue;
            String[] rows = GLYPHS[glyph].split("/");
            for (int y = 0; y < 7; y++) for (int x = 0; x < 5; x++) {
                if (rows[y].charAt(x) == '1')
                    pixels.fillRect(left + i * 6 * size + x * size, top + y * size, size, size, color);
            }
        }
    }
}
