package com.sgr792.gwo.workbench;

import com.google.gson.JsonObject;
import com.sgr792.gwo.content.ExternalContentPacks;

import net.minecraft.resources.Identifier;

import java.util.*;

public final class WorkbenchRecipes {
    private static volatile List<WorkbenchRecipe> recipes = List.of();
    private static final org.slf4j.Logger LOG = com.mojang.logging.LogUtils.getLogger();

    public static List<WorkbenchRecipe> usable() {
        return WorkbenchCatalog.validate(recipes).recipes();
    }

    static WorkbenchCatalog catalog(net.minecraft.core.RegistryAccess registries) {
        return WorkbenchCatalog.of(registries, recipes);
    }

    public static boolean current(WorkbenchRecipe r) {
        return recipes.stream().anyMatch(x -> x.id().equals(r.id()) && x.json().equals(r.json()));
    }

    public static List<WorkbenchRecipe> parse(Map<String, JsonObject> files) {
        Map<Identifier, WorkbenchRecipe> out = new TreeMap<>();
        Set<Identifier> duplicates = new HashSet<>();
        for (var entry : files.entrySet())
            try {
                String path = entry.getKey();
                int separator = path.indexOf('/');
                var recipe =
                        WorkbenchRecipe.parse(
                                entry.getValue(),
                                separator < 0 ? "" : path.substring(0, separator));
                if (out.putIfAbsent(recipe.id(), recipe) != null) duplicates.add(recipe.id());
            } catch (Exception ex) {
                LOG.error("Invalid workbench recipe {}: {}", entry.getKey(), ex.getMessage());
            }
        for (var id : duplicates) {
            out.remove(id);
            LOG.error("Duplicate workbench recipe ID {}; disabled all duplicates", id);
        }
        if (out.size() > 512)
            throw new IllegalArgumentException(
                    "Loaded " + out.size() + " workbench recipes; maximum is 512");
        return List.copyOf(out.values());
    }

    public static void install(List<WorkbenchRecipe> loaded) {
        recipes = List.copyOf(loaded);
    }

    public static int reload() throws java.io.IOException {
        List<WorkbenchRecipe> loaded = parse(ExternalContentPacks.scanWorkbenchRecipes());
        install(loaded);
        return loaded.size();
    }
}
