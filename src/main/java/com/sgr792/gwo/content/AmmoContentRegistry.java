package com.sgr792.gwo.content;

import com.mojang.logging.LogUtils;
import java.util.Map;
import java.util.Set;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import org.slf4j.Logger;

/** Runtime registry for independent ammunition variants loaded from bullets/*.json. */
public final class AmmoContentRegistry
        extends SimplePreparableReloadListener<Map<Identifier, AmmoDefinition>> {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static volatile Map<Identifier, AmmoDefinition> definitions = Map.of();

    public static AmmoDefinition get(Identifier id) {
        return id == null ? null : definitions.get(id);
    }

    public static Set<Identifier> ids() {
        return definitions.keySet();
    }

    public static Map<Identifier, AmmoDefinition> definitions() {
        return definitions;
    }

    public static void installBootstrapDefinitions(Map<Identifier, AmmoDefinition> loaded) {
        definitions = Map.copyOf(loaded);
        LOGGER.info("Bootstrapped {} gwo ammunition definitions", loaded.size());
    }

    public static int reloadExternalDefinitions() throws java.io.IOException {
        Map<Identifier, AmmoDefinition> loaded = ExternalContentPacks.scanAmmoDefinitions();
        definitions = Map.copyOf(loaded);
        LOGGER.info("Reloaded {} gwo external ammunition definitions", loaded.size());
        return loaded.size();
    }

    @Override
    protected Map<Identifier, AmmoDefinition> prepare(ResourceManager manager, ProfilerFiller profiler) {
        try {
            return Map.copyOf(ExternalContentPacks.scanAmmoDefinitions());
        } catch (Exception exception) {
            LOGGER.error("Failed to reload external gwo ammunition definitions", exception);
            return Map.of();
        }
    }

    @Override
    protected void apply(Map<Identifier, AmmoDefinition> loaded,
                         ResourceManager manager, ProfilerFiller profiler) {
        ContentManifest.invalidate();
        definitions = loaded;
        LOGGER.info("Loaded {} gwo ammunition definitions", loaded.size());
    }
}
