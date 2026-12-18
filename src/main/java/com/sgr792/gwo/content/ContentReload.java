package com.sgr792.gwo.content;

import com.sgr792.gwo.workbench.WorkbenchRecipe;
import com.sgr792.gwo.workbench.WorkbenchRecipes;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Map;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;

/** Prepare all three registries before publishing any changes on the game thread. */
public final class ContentReload extends SimplePreparableReloadListener<ContentReload.Snapshot> {
    public record Snapshot(Map<Identifier, WeaponDefinition> weapons,
                           Map<Identifier, AmmoDefinition> ammo, List<WorkbenchRecipe> recipes,
                           Map<Identifier, String> weaponSources, Map<Identifier, String> ammoSources) {
        public int install() {
            WeaponContentRegistry.install(weapons);
            AmmoContentRegistry.installBootstrapDefinitions(ammo);
            WorkbenchRecipes.install(recipes);
            ExternalContentPacks.installSources(weaponSources, ammoSources);
            ContentManifest.invalidate();
            return weapons.size() + ammo.size() + recipes.size();
        }
    }

    public static Snapshot read() throws IOException {
        ExternalContentPacks.invalidateResourceCaches();
        var index = ExternalContentPacks.scanAll();
        return new Snapshot(index.weapons, index.ammo, WorkbenchRecipes.parse(index.recipes),
                index.weaponSources, index.ammoSources);
    }

    @Override
    protected Snapshot prepare(ResourceManager manager, ProfilerFiller profiler) {
        try {
            return read();
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    @Override
    protected void apply(Snapshot snapshot, ResourceManager manager, ProfilerFiller profiler) {
        snapshot.install();
    }
}
