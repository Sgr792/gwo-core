package com.sgr792.gwo.client.render.context;

import com.sgr792.gwo.client.GltfModelCache;
import com.sgr792.gwo.client.render.gpu.GltfRenderMaterial;
import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.modular.ModuleTree;
import net.minecraft.resources.Identifier;

public record ModuleRenderInstance(ModuleTree.Unit unit,
                                   GunDefinition.ModuleDefinition module,
                                   GltfModelCache.BakedGltfModel model,
                                   CompiledGltfRenderModel compiledModel,
                                   ModularRenderModel modularModel,
                                   Identifier texture,
                                   GltfRenderMaterial material,
                                   ModuleVisualState visualState,
                                   AmmoSlotSettings ammoSlotSettings) {
    public ModuleRenderInstance(ModuleTree.Unit unit, GunDefinition.ModuleDefinition module,
                                GltfModelCache.BakedGltfModel model, CompiledGltfRenderModel compiledModel,
                                ModularRenderModel modularModel, Identifier texture,
                                GltfRenderMaterial material, ModuleVisualState visualState) {
        this(unit, module, model, compiledModel, modularModel, texture, material, visualState,
                module == null ? AmmoSlotSettings.DEFAULT : AmmoSlotSettings.fromStates(module.states()));
    }

    public boolean includesModelPart(String name) {
        return ModuleVisibilityPolicy.includesModelPart(module, name, model);
    }
    public String modelMarker(String mount) {
        return module.states().getOrDefault("socket_alias." + mount, mount);
    }
}
