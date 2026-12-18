package com.sgr792.gwo.modular;

import com.sgr792.gwo.content.GunDefinition;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.Identifier;

public record GunProperties(float damage,
                            float standInaccuracy, float moveInaccuracy, float sneakInaccuracy,
                            float lieInaccuracy, float aimInaccuracy,
                            int capacity, float weight, float recoilControl,
                            float stability, float agility, float aimingSpeed, float impulse,
                            float faultRate) {
    public static final String PROPERTY_SCHEMA_KEY = "gwo_property_schema";
    public static final int PROPERTY_SCHEMA_VERSION = 5;
    private static final String INACCURACY_ALL = "inaccuracy_all";
    private static final String[] INACCURACY_KEYS = {
            "inaccuracy_stand", "inaccuracy_move", "inaccuracy_sneak",
            "inaccuracy_lie", "inaccuracy_aim"
    };

    public static GunProperties fromDefinition(GunDefinition definition) {
        GunDefinition.InaccuracySettings inaccuracy = definition.inaccuracy();
        return new GunProperties(
                definition.damage(),
                inaccuracy.stand(),
                inaccuracy.move(),
                inaccuracy.sneak(),
                inaccuracy.lie(),
                inaccuracy.aim(),
                definition.magazineSize(),
                1.0F,
                1.0F,
                1.0F,
                1.0F,
                1.0F,
                1.0F,
                0.0F
        );
    }

    public static CompoundTag recalculate(GunDefinition definition, ListTag modules) {
        CompoundTag base = fromDefinition(definition).toTag();
        GunDefinition.BallisticSettings ballistics = definition.ballistics();
        base.putInt(PROPERTY_SCHEMA_KEY, PROPERTY_SCHEMA_VERSION);
        base.putFloat("range", (float) definition.range());
        base.putFloat("muzzle_velocity", ballistics.muzzleVelocity());
        base.putFloat("bullet_gravity", ballistics.gravity());
        base.putFloat("bullet_drag", ballistics.drag());
        base.putFloat("bullet_water_drag", ballistics.waterDrag());
        base.putFloat("bullet_life_seconds", ballistics.lifeSeconds());
        base.putFloat("headshot_multiplier", ballistics.headshotMultiplier());
        base.putFloat("bullet_hitbox_inflation", ballistics.hitboxInflation());
        PropertyAccumulator accumulator = PropertyAccumulator.of(base);
        for (ModuleTree.Unit unit : ModuleTree.read(modules)) {
            applyContentModuleProperties(definition, accumulator, unit);
            Identifier id = Identifier.tryParse(unit.moduleId());
            IModular module = ModuleRegister.get(id);
            if (module != null) {
                module.modifyProperties(accumulator, unit);
            }
        }
        CompoundTag result = accumulator.toTag();
        result.putString(GunPropertyRevision.KEY, GunPropertyRevision.of(definition));
        return result;
    }

    private static void applyContentModuleProperties(GunDefinition definition, PropertyAccumulator accumulator,
                                                     ModuleTree.Unit unit) {
        if (definition == null || unit == null) return;
        GunDefinition.ModuleDefinition module = definition.moduleTree().modules().get(unit.moduleId());
        if (module == null || module.properties() == null || module.properties().empty()) return;
        applyInaccuracyAllFirst(module.properties().set(), accumulator, GunProperties::applySet);
        applyInaccuracyAllFirst(module.properties().add(), accumulator, GunProperties::applyAdd);
        applyInaccuracyAllFirst(module.properties().multiply(), accumulator, GunProperties::applyMultiply);
    }

    private static void applyInaccuracyAllFirst(java.util.Map<String, Float> modifiers,
                                                PropertyAccumulator accumulator,
                                                ModifierOperation operation) {
        Float all = modifiers.get(INACCURACY_ALL);
        if (all != null) {
            operation.apply(accumulator, INACCURACY_ALL, all);
        }
        modifiers.forEach((key, value) -> {
            if (!INACCURACY_ALL.equals(key)) {
                operation.apply(accumulator, key, value);
            }
        });
    }

    private static void applySet(PropertyAccumulator accumulator, String key, float value) {
        if (INACCURACY_ALL.equals(key)) {
            for (String stateKey : INACCURACY_KEYS) accumulator.set(stateKey, value);
        } else {
            accumulator.set(key, value);
        }
    }

    private static void applyAdd(PropertyAccumulator accumulator, String key, float value) {
        if (INACCURACY_ALL.equals(key)) {
            for (String stateKey : INACCURACY_KEYS) accumulator.add(stateKey, value);
        } else {
            accumulator.add(key, value);
        }
    }

    private static void applyMultiply(PropertyAccumulator accumulator, String key, float value) {
        if (INACCURACY_ALL.equals(key)) {
            for (String stateKey : INACCURACY_KEYS) accumulator.multiply(stateKey, value);
        } else {
            accumulator.multiply(key, value);
        }
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putFloat("damage", damage);
        tag.putFloat("inaccuracy_stand", standInaccuracy);
        tag.putFloat("inaccuracy_move", moveInaccuracy);
        tag.putFloat("inaccuracy_sneak", sneakInaccuracy);
        tag.putFloat("inaccuracy_lie", lieInaccuracy);
        tag.putFloat("inaccuracy_aim", aimInaccuracy);
        tag.putFloat("capacity", capacity);
        tag.putFloat("weight", weight);
        tag.putFloat("recoil_control", recoilControl);
        tag.putFloat("stability", stability);
        tag.putFloat("agility", agility);
        tag.putFloat("aiming_speed", aimingSpeed);
        tag.putFloat("impulse", impulse);
        tag.putFloat("fault_rate", faultRate);
        return tag;
    }

    @FunctionalInterface
    private interface ModifierOperation {
        void apply(PropertyAccumulator accumulator, String key, float value);
    }
}
