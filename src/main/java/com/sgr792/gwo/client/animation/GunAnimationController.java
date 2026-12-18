package com.sgr792.gwo.client.animation;

import com.sgr792.gwo.client.runtime.RuntimeAnimationEventBus;
import com.sgr792.gwo.client.runtime.WeaponEvent;
import com.sgr792.gwo.content.WeaponContentRegistry;
import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.item.ContentWeaponItem;
import com.sgr792.gwo.item.GunData;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

public final class GunAnimationController {
    public static final GunAnimationController INSTANCE = new GunAnimationController();

    private GunAnimationController() {
    }

    public void register(RuntimeAnimationEventBus eventBus) {
        for (WeaponEvent event : WeaponEvent.values()) {
            eventBus.register(event, 0, this::playState);
        }
    }

    private void playState(RuntimeAnimationEventBus.EventContext context) {
        String taskOwner = context.param("task_owner");
        if (taskOwner != null && !taskOwner.isBlank()
                && !com.sgr792.gwo.client.runtime.RuntimeGunClient.INSTANCE.tasks()
                .acceptsAnimationOwner(taskOwner)) {
            return;
        }
        ItemStack stack = stack(context);
        if (!(stack.getItem() instanceof ContentWeaponItem) || GunData.contentId(stack) == null) {
            return;
        }
        GunDefinition definition = definition(stack, context);
        if (definition == null) {
            return;
        }
        if (!com.sgr792.gwo.client.runtime.RuntimeGunClient.INSTANCE.tryPrepareAnimation(definition)) {
            context.cancel();
            return;
        }
        String animationState = context.param("animation_state");
        if (animationState == null || animationState.isBlank()) {
            animationState = context.stateName();
        }
        if ("true".equals(context.param("append"))) {
            GunAnimationHandler.INSTANCE.appendState(context.stateName(), animationState, definition, stack,
                    transitionSeconds(context.param("transition_seconds")), taskOwner);
        } else {
            GunAnimationHandler.INSTANCE.startState(context.stateName(), animationState, definition, stack,
                    transitionSeconds(context.param("transition_seconds")), taskOwner);
            // A frame-zero notetrack belongs to the action that just started. Dispatch it
            // immediately instead of delaying it until the next 20 Hz client tick.
            GunAnimationCommandDispatcher.tick();
        }
    }

    private static float transitionSeconds(String value) {
        if (value == null || value.isBlank()) return 0.0F;
        try {
            return Math.clamp(Float.parseFloat(value), 0.0F, 1.0F);
        } catch (NumberFormatException ignored) {
            return 0.0F;
        }
    }

    private static ItemStack stack(RuntimeAnimationEventBus.EventContext context) {
        ItemStack stack = context.stack();
        if (!stack.isEmpty()) {
            return stack;
        }
        Minecraft minecraft = Minecraft.getInstance();
        return minecraft.player == null ? ItemStack.EMPTY : minecraft.player.getMainHandItem();
    }

    private static GunDefinition definition(ItemStack stack, RuntimeAnimationEventBus.EventContext context) {
        String content = context.param("content");
        Identifier id = content == null ? GunData.contentId(stack) : Identifier.tryParse(content);
        return id == null ? null : WeaponContentRegistry.get(id);
    }

    public static RuntimeAnimationEventBus.EventContext context(String stateName, ItemStack stack) {
        Identifier id = GunData.contentId(stack);
        Map<String, String> params = id == null ? Map.of() : Map.of("content", id.toString());
        return new RuntimeAnimationEventBus.EventContext(stateName, params, stack.copy());
    }

    public static RuntimeAnimationEventBus.EventContext context(String stateName, ItemStack stack,
                                                               Map<String, String> extraParams) {
        Identifier id = GunData.contentId(stack);
        java.util.HashMap<String, String> params = new java.util.HashMap<>();
        if (id != null) {
            params.put("content", id.toString());
        }
        if (extraParams != null) {
            params.putAll(extraParams);
        }
        return new RuntimeAnimationEventBus.EventContext(stateName, params, stack.copy());
    }
}
