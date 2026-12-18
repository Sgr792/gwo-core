package com.sgr792.gwo.client.render.context;

import com.sgr792.gwo.client.GltfModelCache;
import com.sgr792.gwo.client.runtime.ClientModuleTreeCache;
import com.sgr792.gwo.content.GunDefinition;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import net.minecraft.resources.Identifier;

public final class ModuleRenderPlanCache {
    private static final int MAX_ENTRIES = 64;
    private static final Map<Key, Entry> CACHE = new LinkedHashMap<>(16, 0.75F, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Key, Entry> eldest) {
            if (size() <= MAX_ENTRIES) {
                return false;
            }
            eldest.getValue().plan().close();
            return true;
        }
    };

    private ModuleRenderPlanCache() {
    }

    public static ModuleRenderPlan get(GunDefinition definition,
                                       ClientModuleTreeCache.Snapshot snapshot,
                                       Identifier fallbackTexture) {
        return get(definition, snapshot, fallbackTexture, GltfModelCache::get);
    }

    static ModuleRenderPlan get(GunDefinition definition,
                                ClientModuleTreeCache.Snapshot snapshot,
                                Identifier fallbackTexture,
                                Function<Identifier, GltfModelCache.BakedGltfModel> modelResolver) {
        if (snapshot == null || snapshot.units().isEmpty()) {
            return ModuleRenderPlan.EMPTY;
        }
        Key key = new Key(definition, snapshot.signature(), fallbackTexture);
        synchronized (CACHE) {
            Entry cached = CACHE.get(key);
            if (cached != null) {
                return cached.plan();
            }
            ModuleRenderPlan built = ModuleRenderPlan.build(definition, snapshot, fallbackTexture, modelResolver);
            CACHE.put(key, new Entry(built));
            return built;
        }
    }

    public static void clear() {
        synchronized (CACHE) {
            CACHE.values().forEach(entry -> entry.plan().close());
            CACHE.clear();
        }
    }

    private record Entry(ModuleRenderPlan plan) {
    }

    private record Key(GunDefinition definition, String snapshotSignature, Identifier fallbackTexture) {
        private Key {
            Objects.requireNonNull(definition, "definition");
            snapshotSignature = snapshotSignature == null ? "" : snapshotSignature;
        }
    }
}
