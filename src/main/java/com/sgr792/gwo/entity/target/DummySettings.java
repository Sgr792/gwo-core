package com.sgr792.gwo.entity.target;

import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

public record DummySettings(float maxHealth) {
    public static final DummySettings DEFAULT = new DummySettings(20);
    private static final String KEY = "gwo_target_settings";

    public boolean valid() {
        return maxHealth >= 1 && maxHealth <= 1024;
    }

    public void write(ItemStack item) {
        CustomData.update(DataComponents.CUSTOM_DATA, item, data -> {
            if (equals(DEFAULT)) {
                data.remove(KEY);
                return;
            }
            var settings = new net.minecraft.nbt.CompoundTag();
            settings.putFloat("max_health", maxHealth);
            data.put(KEY, settings);
        });
    }

    public static DummySettings read(ItemStack item) {
        var data = item.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        if ((data.get(KEY) instanceof net.minecraft.nbt.CompoundTag)) {
            var tag = data.getCompoundOrEmpty(KEY);
            var settings = new DummySettings(tag.getFloatOr("max_health", 0F));
            return settings.valid() ? settings : DEFAULT;
        }
        // The fourth field of older anvil labels stored maximum health.
        var label = item.get(DataComponents.CUSTOM_NAME);
        if (label == null) return DEFAULT;
        String[] parts = label.getString().split("\\|", -1);
        if (parts.length < 4) return DEFAULT;
        try {
            float health = Float.parseFloat(parts[3].strip());
            return Float.isFinite(health) ? new DummySettings(Math.clamp(health, 1, 1024)) : DEFAULT;
        } catch (NumberFormatException ignored) {
            return DEFAULT;
        }
    }
}
