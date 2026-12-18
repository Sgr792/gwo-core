package com.sgr792.gwo.modular;

import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.item.GunData;
import java.util.Locale;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.ItemStack;

/** Persistent, content-driven state for flip-to-side and stacked hybrid sights. */
public final class HybridSightState {
    public static final String ACTIVE_CHANNEL_STATE = "hybrid_active_channel";

    private HybridSightState() {
    }

    public static ActiveSight active(ItemStack stack, GunDefinition definition) {
        if (stack == null || stack.isEmpty() || definition == null
                || definition.moduleTree() == null || !definition.moduleTree().enabled()) return null;
        String activeSight = GunData.usingSightId(stack);
        if (activeSight.isBlank() || IGunModule.NONE.equalsIgnoreCase(activeSight)) return null;
        return resolve(SightIdMatcher.find(activeSight, ModuleTree.read(GunData.modulesTag(stack))), definition);
    }

    public static ActiveSight resolve(ModuleTree.Unit unit, GunDefinition definition) {
        if (unit == null || definition == null || definition.moduleTree() == null
                || !definition.moduleTree().enabled()) return null;
        GunDefinition.ModuleDefinition module = definition.moduleTree().modules().get(unit.moduleId());
        return isHybrid(module) ? new ActiveSight(unit, module) : null;
    }

    public static boolean isHybrid(GunDefinition.ModuleDefinition module) {
        return module != null && module.opticModes() != null;
    }

    public static boolean magnifierEnabled(ItemStack stack, ActiveSight active) {
        return activeChannel(stack, active) == Channel.SCOPE;
    }

    public static boolean magnifierEnabled(ItemStack stack, ModuleTree.Unit unit) {
        return activeChannel(stack, unit, Channel.HOLO) == Channel.SCOPE;
    }

    public static Channel activeChannel(ItemStack stack, ActiveSight active) {
        return active == null ? Channel.HOLO
                : activeChannel(stack, active.unit(), defaultChannel(active.module()));
    }

    private static Channel activeChannel(ItemStack stack, ModuleTree.Unit unit,
                                         Channel defaultValue) {
        if (stack == null || stack.isEmpty() || unit == null) return defaultValue;
        String channel = GunData.nodeStateString(stack, unit.nodeId(), ACTIVE_CHANNEL_STATE);
        return channel.isEmpty() ? defaultValue : Channel.parse(channel, defaultValue);
    }

    public static boolean setMagnifierEnabled(ItemStack stack, ActiveSight active, boolean enabled) {
        return setActiveChannel(stack, active, enabled ? Channel.SCOPE : Channel.HOLO);
    }

    public static boolean setActiveChannel(ItemStack stack, ActiveSight active, Channel channel) {
        if (stack == null || stack.isEmpty() || active == null) return false;
        Channel next = channel == null ? Channel.HOLO : channel;
        CompoundTag states = GunData.statesTag(stack);
        String nodeId = active.unit().nodeId();
        CompoundTag node = (states.get(nodeId) instanceof net.minecraft.nbt.CompoundTag)
                ? states.getCompoundOrEmpty(nodeId) : new CompoundTag();
        Channel previous = activeChannel(stack, active);
        if (previous == next) return false;
        node.putString(ACTIVE_CHANNEL_STATE, next.id());
        states.put(nodeId, node);
        GunData.setStatesTag(stack, states);
        return true;
    }

    public static float scopeRate(GunDefinition.ModuleDefinition module) {
        return modeDefinition(module, Channel.SCOPE).zoom();
    }

    public static float zoom(GunDefinition.ModuleDefinition module, Channel channel) {
        return modeDefinition(module, channel).zoom();
    }

    public static GunDefinition.OpticModeType opticType(GunDefinition.ModuleDefinition module,
                                                         Channel channel) {
        return modeDefinition(module, channel).type();
    }

    public static Channel defaultChannel(GunDefinition.ModuleDefinition module) {
        if (module == null || module.opticModes() == null) return Channel.HOLO;
        return Channel.parse(module.opticModes().defaultMode(), Channel.HOLO);
    }

    public static Mode mode(GunDefinition.ModuleDefinition module) {
        if (module == null || module.opticModes() == null) return Mode.FLIP;
        return switch (module.opticModes().switching().layout()) {
            case FLIP -> Mode.FLIP;
            case STACKED -> Mode.STACKED;
            case ELECTRONIC -> Mode.ELECTRONIC;
        };
    }

    public static boolean isStacked(GunDefinition.ModuleDefinition module) {
        return mode(module) == Mode.STACKED;
    }

    public static float flipDegrees(GunDefinition.ModuleDefinition module) {
        return switching(module).flipDegrees();
    }

    public static float transitionSeconds(GunDefinition.ModuleDefinition module) {
        return switching(module).transitionSeconds();
    }

    public static float fovTransitionSeconds(GunDefinition.ModuleDefinition module) {
        return switching(module).fovTransitionSeconds();
    }

    public static float viewTransitionSeconds(GunDefinition.ModuleDefinition module) {
        return switching(module).viewTransitionSeconds();
    }

    public static float opticalCommitWeight(GunDefinition.ModuleDefinition module) {
        return switching(module).opticalCommitWeight();
    }

    public static String transitionCurve(GunDefinition.ModuleDefinition module) {
        return switching(module).curve();
    }

    public static String flipBone(GunDefinition.ModuleDefinition module) {
        return switching(module).flipBone();
    }

    public static String flipAxis(GunDefinition.ModuleDefinition module) {
        return switching(module).flipAxis().toLowerCase(Locale.ROOT);
    }

    /** Returns a value from one complete, independently authored optical mode. */
    public static String opticalState(GunDefinition.ModuleDefinition module, String key,
                                      boolean magnified, String fallback) {
        if (key == null || key.isBlank()) return fallback;
        if (module == null) return fallback;
        if (module.opticModes() == null) {
            String value = module.states().get(key);
            return value == null || value.isBlank() ? fallback : value;
        }
        String common = module.states().get(key);
        String inherited = common == null || common.isBlank() ? fallback : common;
        return modeDefinition(module, magnified ? Channel.SCOPE : Channel.HOLO).state(key, inherited);
    }

    /** Returns only the selected mode's authored value, without common-state inheritance. */
    public static String opticalModeState(GunDefinition.ModuleDefinition module, String key,
                                          boolean magnified, String fallback) {
        if (key == null || key.isBlank() || module == null) return fallback;
        if (module.opticModes() == null) {
            String value = module.states().get(key);
            return value == null || value.isBlank() ? fallback : value;
        }
        return modeDefinition(module, magnified ? Channel.SCOPE : Channel.HOLO).state(key, fallback);
    }

    private static GunDefinition.OpticModeDefinition modeDefinition(
            GunDefinition.ModuleDefinition module, Channel channel) {
        if (module == null || module.opticModes() == null) {
            return new GunDefinition.OpticModeDefinition(
                    channel.id(), channel == Channel.SCOPE
                    ? GunDefinition.OpticModeType.MAGNIFIED : GunDefinition.OpticModeType.REFLEX,
                    1.0F, java.util.Map.of());
        }
        return channel == Channel.SCOPE ? module.opticModes().scope() : module.opticModes().holo();
    }

    private static GunDefinition.OpticSwitchDefinition switching(GunDefinition.ModuleDefinition module) {
        if (module != null && module.opticModes() != null) return module.opticModes().switching();
        return new GunDefinition.OpticSwitchDefinition(GunDefinition.OpticLayout.FLIP,
                "j_hybrid_scope", "+x", 90.0F, 0.20F, 0.24F, 0.20F,
                0.95F, "ease_out_cubic");
    }

    public record ActiveSight(ModuleTree.Unit unit, GunDefinition.ModuleDefinition module) {
    }

    public enum Channel {
        HOLO("holo"),
        SCOPE("scope");

        private final String id;

        Channel(String id) {
            this.id = id;
        }

        public String id() {
            return id;
        }

        public static Channel parse(String value, Channel fallback) {
            if (value != null) {
                for (Channel channel : values()) {
                    if (channel.id.equalsIgnoreCase(value.trim())) return channel;
                }
            }
            return fallback;
        }
    }

    public enum Mode {
        FLIP("flip"),
        STACKED("stacked"),
        ELECTRONIC("electronic");

        private final String id;

        Mode(String id) {
            this.id = id;
        }

        public String id() {
            return id;
        }

        public static Mode parse(String value, Mode fallback) {
            if (value != null) {
                for (Mode mode : values()) {
                    if (mode.id.equalsIgnoreCase(value.trim())) return mode;
                }
            }
            return fallback;
        }
    }
}
