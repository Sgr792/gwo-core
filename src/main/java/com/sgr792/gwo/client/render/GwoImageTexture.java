package com.sgr792.gwo.client.render;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.FilterMode;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.ExternalTextureProvider;
import net.minecraft.client.renderer.texture.TextureResources;
import net.minecraft.resources.Identifier;

/** ExternalTextureProvider borrows the GPU objects. Their owner must unregister and close them. */
public final class GwoImageTexture implements AutoCloseable {
    private final Identifier id;
    private final FilterMode filter;
    private TextureResources resources;

    public GwoImageTexture(Identifier id, FilterMode filter) {
        this.id = id;
        this.filter = filter;
    }

    public Identifier id() { return id; }

    public void upload(NativeImage image) {
        if (resources != null && resources.texture().getWidth(0) == image.getWidth()
                && resources.texture().getHeight(0) == image.getHeight()) {
            image.writeToGpuTexture(RenderSystem.getDevice().createCommandEncoder(), resources.texture());
            return;
        }
        var next = TextureResources.from2dImage(id::toString, image,
                RenderSystem.getSamplerCache().getClampToEdge(filter));
        try {
            Minecraft.getInstance().getTextureManager().registerProvider(id, new ExternalTextureProvider(next));
        } catch (RuntimeException | Error error) {
            next.close();
            throw error;
        }
        if (resources != null) resources.close();
        resources = next;
    }

    @Override public void close() {
        if (resources != null) {
            Minecraft.getInstance().getTextureManager().release(id);
            resources.close();
            resources = null;
        }
    }
}
