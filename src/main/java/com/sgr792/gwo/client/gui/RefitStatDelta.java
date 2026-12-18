package com.sgr792.gwo.client.gui;

import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.modular.GunProperties;
import com.sgr792.gwo.modular.ModuleTree;
import java.util.List;
import net.minecraft.nbt.CompoundTag;

final class RefitStatDelta {
    private RefitStatDelta() {
    }

    static Values compare(GunDefinition definition, List<ModuleTree.Unit> baseline, List<ModuleTree.Unit> preview) {
        if (definition == null) return Values.ZERO;
        CompoundTag base = GunProperties.recalculate(definition, ModuleTree.write(baseline == null ? List.of() : baseline));
        CompoundTag next = GunProperties.recalculate(definition, ModuleTree.write(preview == null ? List.of() : preview));
        return new Values(
                next.getFloatOr("damage", 0.0F) - base.getFloatOr("damage", 0.0F),
                0.0F,
                next.getFloatOr("range", 0.0F) - base.getFloatOr("range", 0.0F),
                next.getFloatOr("inaccuracy_aim", 0.0F) - base.getFloatOr("inaccuracy_aim", 0.0F),
                next.getFloatOr("inaccuracy_stand", 0.0F) - base.getFloatOr("inaccuracy_stand", 0.0F),
                next.getFloatOr("recoil_control", 0.0F) - base.getFloatOr("recoil_control", 0.0F),
                mobility(next) - mobility(base),
                next.getFloatOr("aiming_speed", 0.0F) - base.getFloatOr("aiming_speed", 0.0F));
    }

    static float mobility(CompoundTag properties) {
        if (properties == null) return 0.0F;
        return properties.getFloatOr("agility", 0.0F) / Math.max(0.1F, properties.getFloatOr("weight", 0.0F));
    }

    record Values(float power, float rpm, float range,
                  float aimAccuracy, float hipAccuracy,
                  float recoil, float mobility, float handling) {
        static final Values ZERO = new Values(0, 0, 0, 0, 0, 0, 0, 0);

        float byId(String id) {
            return switch (id) {
                case "power" -> this.power;
                case "rpm" -> this.rpm;
                case "range" -> this.range;
                case "aim_accuracy" -> this.aimAccuracy;
                case "hip_accuracy" -> this.hipAccuracy;
                case "recoil" -> this.recoil;
                case "mobility" -> this.mobility;
                case "handling" -> this.handling;
                default -> 0.0F;
            };
        }
    }
}
