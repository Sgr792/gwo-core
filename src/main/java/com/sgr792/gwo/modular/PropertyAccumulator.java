package com.sgr792.gwo.modular;

import net.minecraft.nbt.CompoundTag;

public final class PropertyAccumulator {
    private final CompoundTag tag;

    private PropertyAccumulator(CompoundTag tag) {
        this.tag = tag;
    }

    public static PropertyAccumulator of(CompoundTag base) {
        return new PropertyAccumulator(base.copy());
    }

    public float get(String key, float fallback) {
        return tag.contains(key) ? tag.getFloatOr(key, 0F) : fallback;
    }

    public void set(String key, float value) {
        tag.putFloat(key, value);
    }

    public void add(String key, float value) {
        if (value != 0.0F) {
            tag.putFloat(key, get(key, 0.0F) + value);
        }
    }

    public void multiply(String key, float value) {
        tag.putFloat(key, get(key, 1.0F) * value);
    }

    public CompoundTag toTag() {
        return tag.copy();
    }
}
