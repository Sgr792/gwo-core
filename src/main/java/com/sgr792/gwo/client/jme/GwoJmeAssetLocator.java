package com.sgr792.gwo.client.jme;

import com.jme3.asset.AssetInfo;
import com.jme3.asset.AssetKey;
import com.jme3.asset.AssetLocator;
import com.jme3.asset.AssetManager;
import com.sgr792.gwo.content.ExternalContentPacks;
import net.minecraft.client.Minecraft;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;

public final class GwoJmeAssetLocator implements AssetLocator {
    @Override
    public void setRootPath(String rootPath) {
    }

    @Override
    public AssetInfo locate(AssetManager manager, AssetKey key) {
        String name = key.getName();
        AssetInfo minecraftResource = locateMinecraftResource(manager, key, name);
        if (minecraftResource != null) {
            return minecraftResource;
        }
        String assetPath = assetPath(name);
        if (assetPath == null) return null;
        try {
            byte[] bytes = ExternalContentPacks.readPackFile(assetPath);
            if (bytes != null) {
                return new AssetInfo(manager, key) {
                    @Override
                    public InputStream openStream() {
                        return new ByteArrayInputStream(bytes);
                    }
                };
            }
        } catch (IOException failure) {
            // Once a pack owns this resource, authentication/read failures must remain
            // failures. Returning null would let another locator supply unrelated old bytes.
            throw new com.jme3.asset.AssetLoadException("Failed to read GWO content resource " + assetPath, failure);
        }
        return null;
    }

    private static AssetInfo locateMinecraftResource(AssetManager manager, AssetKey key, String name) {
        Identifier location = Identifier.tryParse(name);
        if (location == null || !name.contains(":")) {
            return null;
        }
        ResourceManager resourceManager = Minecraft.getInstance().getResourceManager();
        Resource resource = resourceManager.getResource(location).orElse(null);
        if (resource == null) {
            return null;
        }
        return new AssetInfo(manager, key) {
            @Override
            public InputStream openStream() {
                try {
                    return resource.open();
                } catch (IOException exception) {
                    throw new IllegalStateException("Failed to open jME resource " + location, exception);
                }
            }
        };
    }

    private static String assetPath(String name) {
        Identifier location = Identifier.tryParse(name);
        if (location != null && name.contains(":")) {
            return "assets/" + location.getNamespace() + "/" + location.getPath();
        }
        if (name == null || name.isBlank() || name.contains("..")) {
            return null;
        }
        return name.replace('\\', '/');
    }
}
