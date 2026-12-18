package com.sgr792.gwo.client.render.entity;

import java.io.IOException;
import java.util.WeakHashMap;
import net.minecraft.client.renderer.texture.TextureContents;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.renderer.texture.TextureProvider2d;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;

/** Black emission texels must be discarded even when a shader pack overrides blending. */
final class TrainingTargetEmissionTexture extends TextureProvider2d {
    private static final WeakHashMap<TextureManager, Identifier> registered = new WeakHashMap<>();

    static void register(TextureManager manager, Identifier location) {
        if (!location.equals(registered.get(manager))) {
            manager.registerProvider(location, new TrainingTargetEmissionTexture());
            registered.put(manager, location);
        }
    }

    @Override public TextureContents prepareState(ResourceManager resources, Identifier location) throws IOException {
        TextureContents contents = super.prepareState(resources, location);
        var pixels = contents.image();
        for (int y = 0; y < pixels.getHeight(); y++) {
            for (int x = 0; x < pixels.getWidth(); x++) {
                if ((pixels.getPixel(x, y) & 0x00FFFFFF) == 0) pixels.setPixel(x, y, 0);
            }
        }
        return contents;
    }
}
