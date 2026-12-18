package com.sgr792.gwo.client.runtime;

import com.sgr792.gwo.client.animation.GunAnimationCommandDispatcher;
import com.sgr792.gwo.content.WeaponContentRegistry;
import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.item.ContentWeaponItem;
import com.sgr792.gwo.item.GunData;
import com.sgr792.gwo.modular.IModular;
import com.sgr792.gwo.modular.ModuleRegister;
import com.sgr792.gwo.modular.ModuleTree;
import java.util.List;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

public final class RuntimeModuleAnimationEventHandler {
    public static final RuntimeModuleAnimationEventHandler INSTANCE = new RuntimeModuleAnimationEventHandler();

    private RuntimeModuleAnimationEventHandler() {
    }

    public void register(RuntimeAnimationEventBus eventBus) {
        for (WeaponEvent eventType : WeaponEvent.values()) {
            eventBus.register(eventType, -100, context -> dispatch(eventType, context));
        }
    }

    private void dispatch(WeaponEvent eventType, RuntimeAnimationEventBus.EventContext context) {
        ItemStack stack = context.stack();
        if (!(stack.getItem() instanceof ContentWeaponItem) || GunData.contentId(stack) == null) {
            return;
        }
        GunDefinition definition = definition(stack, context);
        if (definition == null || !definition.moduleTree().enabled()) {
            return;
        }
        List<ModuleTree.Unit> units = ClientModuleTreeCache.get(stack).units();
        if (units.isEmpty()) {
            return;
        }
        String eventName = eventType.name().toLowerCase(java.util.Locale.ROOT);
        RuntimeGunClient.INSTANCE.properties().set("module_event_count",
                RuntimeGunClient.INSTANCE.properties().intValue("module_event_count", 0) + 1);
        RuntimeGunClient.INSTANCE.properties().set("module_event_type", eventType.ordinal());
        for (ModuleTree.Unit unit : units) {
            GunDefinition.ModuleDefinition moduleDefinition = definition.moduleTree().modules().get(unit.moduleId());
            if (moduleDefinition != null) {
                publishModuleVariables(unit, moduleDefinition, eventName);
                runEventActions(stack, moduleDefinition, eventName, context.stateName());
            }
            IModular module = ModuleRegister.get(Identifier.tryParse(unit.moduleId()));
            if (module == null) {
                continue;
            }
            module.onClientAnimationEvent(stack, unit, eventName, context.stateName(), context.params());
        }
    }

    private static void publishModuleVariables(ModuleTree.Unit unit, GunDefinition.ModuleDefinition module,
                                               String eventName) {
        RuntimeTaskVariables variables = RuntimeGunClient.INSTANCE.tasks().variables();
        RuntimeModuleAnimationContext.states(List.of(new RuntimeModuleAnimationContext.InstalledModule(
                unit.nodeId(), module.id(),
                unit.slotName().isBlank() ? module.slot() : unit.slotName(),
                unit.type().isBlank() ? module.type() : unit.type(),
                unit.anchorNode().isBlank() ? module.anchorNode() : unit.anchorNode(),
                unit.parentId(), module.states()))).forEach(variables::setString);
        String nodePrefix = "module.node." + unit.nodeId() + ".";
        variables.setString(nodePrefix + "event", eventName);
        variables.setString(nodePrefix + "definition_slot", module.slot());
    }

    private static void runEventActions(ItemStack stack, GunDefinition.ModuleDefinition module,
                                        String eventName, String stateName) {
        runCommands(stack, module.eventActions().get(eventName));
        if (stateName != null && !stateName.equals(eventName)) {
            runCommands(stack, module.eventActions().get(stateName));
        }
    }

    private static void runCommands(ItemStack stack, List<GunDefinition.AnimationCommand> commands) {
        if (commands == null || commands.isEmpty()) {
            return;
        }
        for (GunDefinition.AnimationCommand command : commands) {
            GunAnimationCommandDispatcher.execute(stack, command);
        }
    }

    private static GunDefinition definition(ItemStack stack, RuntimeAnimationEventBus.EventContext context) {
        String content = context.param("content");
        Identifier id = content == null ? GunData.contentId(stack) : Identifier.tryParse(content);
        return id == null ? null : WeaponContentRegistry.get(id);
    }
}
