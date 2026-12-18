package com.sgr792.gwo.modular;

import net.minecraft.resources.Identifier;

import java.util.LinkedHashMap;
import java.util.Map;

public final class ModuleRegister {
    private static final Map<Identifier, IModular> MODULES = new LinkedHashMap<>();

    private ModuleRegister() {
    }

    public static boolean register(IModular module) {
        if (MODULES.containsKey(module.id())) {
            return false;
        }
        MODULES.put(module.id(), module);
        return true;
    }

    public static IModular get(Identifier id) {
        return id == null ? null : MODULES.get(id);
    }
}
