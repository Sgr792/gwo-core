package com.sgr792.gwo.client.runtime;

import com.sgr792.gwo.content.WeaponContentRegistry;
import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.item.GunData;
import com.sgr792.gwo.modular.ModuleActionStateResolver;
import java.util.Map;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

/** Resolves logical gun actions to animation states supplied by installed modules. */
public final class ModuleAnimationOverrides {
    public static final String STATE_PREFIX = ModuleActionStateResolver.STATE_PREFIX;

    private ModuleAnimationOverrides() {
    }

    static boolean isOverrideKey(String key) {
        return key.startsWith("module.node.") && key.contains(".state." + STATE_PREFIX);
    }

    public static String resolve(ItemStack stack, String logicalState) {
        if (logicalState == null || logicalState.isBlank() || stack == null || stack.isEmpty()) {
            return logicalState;
        }
        Identifier contentId = GunData.contentId(stack);
        GunDefinition definition = contentId == null ? null : WeaponContentRegistry.get(contentId);
        if (definition == null || definition.moduleTree() == null || !definition.moduleTree().enabled()) {
            return logicalState;
        }
        return ModuleActionStateResolver.resolve(ClientModuleTreeCache.get(stack).units(),
                logicalState, definition);
    }

    /** Resolves from the flattened module-state view used by the pose graph. */
    static String resolve(Map<String, String> states, String logicalState, GunDefinition definition) {
        if (logicalState == null || logicalState.isBlank() || states == null || states.isEmpty()) {
            return logicalState;
        }
        String suffix = ".state." + STATE_PREFIX + logicalState;
        var keys = states instanceof PoseStateMap poseStates ? poseStates.animationOverrideKeys() : states.keySet();
        String lastKey = null;
        String resolved = logicalState;
        for (String key : keys) {
            if (!key.startsWith("module.node.") || !key.endsWith(suffix)
                    || lastKey != null && key.compareTo(lastKey) <= 0) continue;
            String candidate = states.get(key);
            if (ModuleActionStateResolver.valid(candidate, definition)) {
                lastKey = key;
                resolved = candidate;
            }
        }
        return resolved;
    }

}
