package com.sgr792.gwo.client.render.scope;

import com.mojang.blaze3d.platform.NativeImage;
import com.sgr792.gwo.client.render.GwoImageTexture;
import com.mojang.renderpearl.api.textures.FilterMode;
import net.minecraft.resources.Identifier;

/** Small hollow amber cue with a dark edge, never a filled target marker. */
final class RangefinderImpactTexture {
    private static final Identifier ID = Identifier.parse("gwo:dynamic/rangefinder_impact");
    private static boolean ready;
    private static final GwoImageTexture TEXTURE = new GwoImageTexture(ID, FilterMode.NEAREST);
    private RangefinderImpactTexture() {}
    static Identifier get() {
        if (ready) return ID;
        try (NativeImage pixels = new NativeImage(32, 32, true)) {
            for (int y = 0; y < 32; y++) for (int x = 0; x < 32; x++) {
                double radius = Math.hypot(x - 15.5, y - 15.5);
                if (radius >= 8 && radius <= 13) pixels.setPixelABGR(x, y,
                        radius >= 9.5 && radius <= 11.5 ? 0xFF68D9FF : 0xDD101010);
            }
            TEXTURE.upload(pixels);
            ready = true;
        }
        return ID;
    }
    static void clear() {
        TEXTURE.close();
        ready = false;
    }
}
