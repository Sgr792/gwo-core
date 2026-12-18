package com.sgr792.gwo.client;

import com.sgr792.gwo.client.runtime.ClientModuleTreeCache;
import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.item.GunData;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

/** Muzzle overrides and weapon sound banks share one event precedence. */
final class ClientFireSounds {
    private ClientFireSounds() {}

    static Identifier fireSound(ItemStack gun, GunDefinition definition,
                                              boolean lastRound, boolean aiming) {
        com.sgr792.gwo.item.FireMode mode = GunData.mode(gun);
        boolean automatic = mode == com.sgr792.gwo.item.FireMode.AUTO
                || mode == com.sgr792.gwo.item.FireMode.BURST;
        return selectFireSound(lastRound, aiming, automatic,
                key -> moduleSound(gun, definition, key, "muzzle"),
                () -> definition.soundEvents().fire(lastRound, aiming, automatic));
    }

    static Identifier selectFireSound(boolean lastRound, boolean aiming, boolean automatic,
                                            java.util.function.Function<String, Identifier> module,
                                            java.util.function.Supplier<Identifier> weapon) {
        Identifier moduleSound = null;
        if (lastRound && aiming) {
            moduleSound = module.apply("fire_last_ads_sound");
        }
        if (moduleSound == null && lastRound) {
            moduleSound = module.apply("fire_last_sound");
        }
        if (moduleSound == null && !lastRound && automatic && aiming) {
            moduleSound = module.apply("fire_auto_ads_sound");
        }
        if (moduleSound == null && !lastRound && automatic) {
            moduleSound = module.apply("fire_auto_sound");
        }
        if (moduleSound == null && !lastRound && aiming) {
            moduleSound = module.apply("fire_ads_sound");
        }
        // Preserve compatibility with muzzle modules that only define the ordinary fire sound.
        if (moduleSound == null) {
            moduleSound = module.apply("fire_sound");
        }
        if (moduleSound != null) return moduleSound;
        return weapon.get();
    }

    static Identifier fireInterruptSound(ItemStack gun, GunDefinition definition) {
        Identifier moduleSound = moduleSound(gun, definition, "fire_interrupt_sound", "muzzle");
        return moduleSound == null ? definition.soundEvents().fireInterrupt() : moduleSound;
    }

    private static Identifier moduleSound(ItemStack gun, GunDefinition definition, String stateKey, String slot) {
        if (gun == null || gun.isEmpty() || definition == null || stateKey == null || stateKey.isBlank()) {
            return null;
        }
        if (definition.moduleTree() == null || !definition.moduleTree().enabled()) return null;
        ClientModuleTreeCache.Snapshot snapshot = ClientModuleTreeCache.get(gun);
        for (var unit : snapshot.units()) {
            if (slot != null && !slot.isBlank()
                    && !slot.equalsIgnoreCase(unit.slotName())
                    && !slot.equalsIgnoreCase(unit.type())) {
                continue;
            }
            GunDefinition.ModuleDefinition module = definition.moduleTree().modules().get(unit.moduleId());
            if (module == null) continue;
            String configured = module.states().get(stateKey);
            if (configured == null || configured.isBlank()) continue;
            Identifier sound = Identifier.tryParse(configured);
            if (sound != null) return sound;
        }
        return null;
    }

    static Identifier dryFireSound(GunDefinition definition, boolean aiming) {
        return definition.soundEvents().dryFire(aiming);
    }
}
