package com.sgr792.gwo.client.render.context;

import com.sgr792.gwo.client.GltfModelCache;
import com.sgr792.gwo.client.runtime.ClientModuleTreeCache;
import com.sgr792.gwo.content.GunDefinition;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import net.minecraft.resources.Identifier;

public final class GunRenderObjectCache {
    private static final int MAX_ENTRIES = 64;
    private static long resourceReloadVersion;
    private static final Map<Key, GunRenderObject> CACHE = new LinkedHashMap<>(16, 0.75F, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Key, GunRenderObject> eldest) {
            return size() > MAX_ENTRIES;
        }
    };

    private GunRenderObjectCache() {
    }

    public static GunRenderObject get(GunDefinition definition,
                                      ClientModuleTreeCache.Snapshot moduleSnapshot,
                                      GltfModelCache.BakedGltfModel model,
                                      Identifier fallbackTexture,
                                      Runnable onBuild) {
        return get(definition, moduleSnapshot, model, fallbackTexture, "", onBuild);
    }

    public static GunRenderObject get(GunDefinition definition,
                                      ClientModuleTreeCache.Snapshot moduleSnapshot,
                                      GltfModelCache.BakedGltfModel model,
                                      Identifier fallbackTexture,
                                      String armProfileKey,
                                      Runnable onBuild) {
        return get(definition, moduleSnapshot, model, fallbackTexture, armProfileKey, "", "", onBuild);
    }

    public static GunRenderObject get(GunDefinition definition,
                                      ClientModuleTreeCache.Snapshot moduleSnapshot,
                                      GltfModelCache.BakedGltfModel model,
                                      Identifier fallbackTexture,
                                      String armProfileKey,
                                      String itemIdentity,
                                      String shaderPackState,
                                      Runnable onBuild) {
        if (definition == null || model == null) {
            return GunRenderObject.empty();
        }
        ClientModuleTreeCache.Snapshot snapshot = moduleSnapshot == null
                ? ClientModuleTreeCache.Snapshot.of("", java.util.List.of())
                : moduleSnapshot;
        GunRenderObject.RenderObjectIdentity identity = new GunRenderObject.RenderObjectIdentity(
                GunRenderObject.gunId(definition, snapshot), snapshot.signature(), itemIdentity,
                resourceReloadVersion, armProfileKey, shaderPackState);
        Key key = new Key(identity.gunId(), identity.moduleSignature(), identity.itemIdentity(),
                model, fallbackTexture, identity.armProfileKey(), identity.shaderPackState(),
                identity.resourceReloadVersion());
        synchronized (CACHE) {
            GunRenderObject cached = CACHE.get(key);
            if (cached != null) {

                return cached;
            }
        }
        if (onBuild != null) {
            onBuild.run();
        }

        GunRenderObject built = GunRenderObject.build(definition, snapshot, model, fallbackTexture,
                armProfileKey, identity);
        synchronized (CACHE) {
            CACHE.put(key, built);
        }
        return built;
    }

    public static void clear() {
        synchronized (CACHE) {
            CACHE.clear();
            resourceReloadVersion++;
        }
    }

    private record Key(String gunId,
                       String moduleSignature,
                       String itemIdentity,
                       GltfModelCache.BakedGltfModel model,
                       Identifier fallbackTexture,
                       String armProfileKey,
                       String shaderPackState,
                       long resourceReloadVersion) {
        private Key {
            gunId = gunId == null ? "" : gunId;
            Objects.requireNonNull(moduleSignature, "moduleSignature");
            itemIdentity = itemIdentity == null ? "" : itemIdentity;
            Objects.requireNonNull(model, "model");
            armProfileKey = armProfileKey == null ? "" : armProfileKey;
            shaderPackState = shaderPackState == null ? "" : shaderPackState;
        }
    }
}
