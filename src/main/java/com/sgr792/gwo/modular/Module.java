package com.sgr792.gwo.modular;

import net.minecraft.resources.Identifier;

public abstract class Module implements IModular {
    private final Identifier id;
    private Object boundItem;

    protected Module(Identifier id) {
        this.id = id;
        ModuleRegister.register(this);
    }

    @Override
    public Identifier id() {
        return id;
    }

    @Override
    public boolean bindItem(Object item) {
        if (boundItem != null && boundItem != item) {
            return false;
        }
        boundItem = item;
        return true;
    }

}
