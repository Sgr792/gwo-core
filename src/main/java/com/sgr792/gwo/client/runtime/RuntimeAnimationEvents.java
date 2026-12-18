package com.sgr792.gwo.client.runtime;

import com.sgr792.gwo.content.WeaponContentRegistry;
import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.item.GunData;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

public final class RuntimeAnimationEvents {
    private RuntimeAnimationEvents() {
    }

    public static List<RuntimeGunTaskHandler.AnimationDispatch> event(String stateName, ItemStack stack) {
        if (stateName == null || stateName.isBlank()) return List.of();
        return List.of(dispatch(stateName, stack, false));
    }

    /**
     * Dispatches one logical action while allowing it to play a different authored clip.
     * This keeps variants such as {@code holster_empty} on the normal holster channel.
     */
    public static List<RuntimeGunTaskHandler.AnimationDispatch> event(String logicalState,
                                                                      String animationState,
                                                                      ItemStack stack) {
        return event(logicalState, animationState, stack, 0.0F);
    }

    public static List<RuntimeGunTaskHandler.AnimationDispatch> event(String logicalState,
                                                                      String animationState,
                                                                      ItemStack stack,
                                                                      float transitionSeconds) {
        if (logicalState == null || logicalState.isBlank()) return List.of();
        String playbackState = animationState == null || animationState.isBlank()
                ? logicalState
                : animationState;
        playbackState = ModuleAnimationOverrides.resolve(stack, playbackState);
        return List.of(new RuntimeGunTaskHandler.AnimationDispatch(
                eventType(logicalState, stack), logicalState, stack,
                params(stack, false, playbackState, transitionSeconds)));
    }

    public static RuntimeGunTaskHandler.AnimationDispatch dispatch(String stateName, ItemStack stack,
                                                                   boolean append) {
        return dispatch(stateName, stack, append, 0.0F);
    }

    public static RuntimeGunTaskHandler.AnimationDispatch dispatch(String stateName, ItemStack stack,
                                                                   boolean append, float transitionSeconds) {
        return dispatch(stateName, stack, append, transitionSeconds, 0L);
    }

    public static RuntimeGunTaskHandler.AnimationDispatch dispatch(String stateName, ItemStack stack,
                                                                   boolean append, float transitionSeconds,
                                                                   long timeMs) {
        String animationState = ModuleAnimationOverrides.resolve(stack, stateName);
        return new RuntimeGunTaskHandler.AnimationDispatch(eventType(stateName, stack), stateName, stack,
                params(stack, append, animationState, transitionSeconds), timeMs);
    }

    public static RuntimeAnimationEventBus.EventContext context(RuntimeGunTaskHandler.AnimationDispatch dispatch) {
        if (dispatch == null) {
            return new RuntimeAnimationEventBus.EventContext("", Map.of(), ItemStack.EMPTY);
        }
        return new RuntimeAnimationEventBus.EventContext(dispatch.stateName(), dispatch.params(), dispatch.stack());
    }

    public static WeaponEvent eventType(String state) {
        return builtInEventType(state);
    }

    public static WeaponEvent eventType(String state, ItemStack stack) {
        WeaponEvent configured = configuredEventType(state, stack);
        if (configured != null) {
            return configured;
        }
        return builtInEventType(state);
    }

    private static WeaponEvent builtInEventType(String state) {
        if (state != null && state.startsWith("melee_heavy_")) {
            return WeaponEvent.MELEE_HEAVY;
        }
        if (state != null && state.startsWith("melee_sprint_")) {
            return WeaponEvent.MELEE_SPRINT;
        }
        if (com.sgr792.gwo.animation.WeaponAnimationNames.isMelee(state)) {
            return WeaponEvent.MELEE;
        }
        return switch (state) {
            case "raise" -> WeaponEvent.DRAW;
            case "raise_first" -> WeaponEvent.DRAW_FIRST;
            case "raise_quick" -> WeaponEvent.DRAW_QUICK;
            case "drop", "drop_empty" -> WeaponEvent.HOLSTER;
            case "drop_quick" -> WeaponEvent.HOLSTER_QUICK;
            case "drop_cancel" -> WeaponEvent.HOLSTER_CANCEL;
            case "drop_ground" -> WeaponEvent.HOLSTER_GROUND;
            case "fire_pre" -> WeaponEvent.FIRE_PRE;
            case "input_fire", "fire", "fire_ads", "fire_last", "fire_last_ads", "charge_fire",
                    "charge_fire_last" -> WeaponEvent.FIRE;
            case "dry_fire", "aim_dry_fire" -> WeaponEvent.DRY_FIRE;
            case "fire_rechamber", "fire_rechamber_ads" ->
                    WeaponEvent.RECHAMBER;
            case "fire_post", "fire_settle", "fire_settle_ads", "fire_last_settle",
                    "fire_last_settle_ads" -> WeaponEvent.FIRE_POST;
            case "reload", "reload_ads" -> WeaponEvent.RELOAD;
            case "reload_empty", "reload_empty_ads" -> WeaponEvent.EMPTY_RELOAD;
            case "reload_fast", "reload_fast_ads", "reload_empty_fast", "reload_empty_fast_ads" ->
                    WeaponEvent.FAST_RELOAD;
            case "reload_start", "reload_empty_start", "reload_empty_chamber_start" ->
                    WeaponEvent.RELOAD_START;
            case "reload_loop" -> WeaponEvent.RELOAD_LOOP;
            case "reload_end", "reload_end_rechamber", "reload_empty_chamber_end" ->
                    WeaponEvent.RELOAD_END;
            case "inspect" -> WeaponEvent.INSPECT;
            case "inspect_empty" -> WeaponEvent.EMPTY_INSPECT;
            case "switch_fire_mode", "aim_switch_fire_mode", "selectsemi_on", "switch_to_burst",
                    "selectsemi_off", "switch_to_charge", "selectsemi_on_ads", "aim_switch_to_burst",
                    "selectsemi_off_ads", "aim_switch_to_charge", "select_fire_empty", "aim_select_fire_empty" ->
                    WeaponEvent.SWITCH_FIRE_MODE;
            case "weapon_alt_in", "weapon_alt_loop", "weapon_alt_out" -> WeaponEvent.WEAPON_ALT_MODE;
            case "ads_up", "ads_down", "ads_down_settle" ->
                    WeaponEvent.AIM;
            case "sprint_in", "sprint_loop", "sprint_out", "super_sprint_in",
                    "super_sprint_loop", "super_sprint_out" -> WeaponEvent.SPRINT;
            case "charge_in" -> WeaponEvent.CHARGE_IN;
            case "charge_hold" -> WeaponEvent.CHARGE_HOLD;
            case "charge_release" -> WeaponEvent.CHARGE_RELEASE;
            case "charge_cancel" -> WeaponEvent.CHARGE_CANCEL;
            default -> throw new IllegalArgumentException("Unknown animation state event '" + state + "'");
        };
    }

    private static WeaponEvent configuredEventType(String state, ItemStack stack) {
        if (state == null || state.isBlank() || stack == null || stack.isEmpty()) return null;
        Identifier id = GunData.contentId(stack);
        GunDefinition definition = id == null ? null : WeaponContentRegistry.get(id);
        String configured = definition == null ? null : definition.animationEvent(state);
        return parseEventType(configured);
    }

    static WeaponEvent parseEventType(String value) {
        if (value == null || value.isBlank()) return null;
        return WeaponEvent.require(value);
    }

    private static Map<String, String> params(ItemStack stack, boolean append, String animationState,
                                              float transitionSeconds) {
        HashMap<String, String> params = new HashMap<>();
        Identifier id = stack == null || stack.isEmpty() ? null : GunData.contentId(stack);
        if (id != null) {
            params.put("content", id.toString());
        }
        if (append) {
            params.put("append", "true");
        }
        if (animationState != null && !animationState.isBlank()) {
            params.put("animation_state", animationState);
        }
        if (transitionSeconds > 0.0F) {
            params.put("transition_seconds", Float.toString(transitionSeconds));
        }
        return params;
    }
}
