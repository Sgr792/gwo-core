package com.sgr792.gwo.client.render.gpu;

import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import net.minecraft.client.renderer.texture.TextureHandle;

/** Performs the one supported Iris-tracked material texture binding sequence. */
public final class PbrTextureBinder {
    private PbrTextureBinder() {}

    public static TextureHandle bindTrackedMaterial(GltfRenderMaterial material, Identifier fallback) {
        if (material == null) return Minecraft.getInstance().getTextureManager().getTexture(fallback);
        // TextureProvider2d loads material resources. BoneDraw binds the authored maps to
        // the pass itself, so an Iris texture manager never receives a native GL id.
        var textureManager = Minecraft.getInstance().getTextureManager();
        if (material.normal() != null) textureManager.getTexture(material.normal());
        if (material.specular() != null) textureManager.getTexture(material.specular());
        return textureManager.getTexture(material.textureOrDefault(0, fallback));
    }
}
