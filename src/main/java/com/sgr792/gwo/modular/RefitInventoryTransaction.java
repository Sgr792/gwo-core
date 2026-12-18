package com.sgr792.gwo.modular;

import com.sgr792.gwo.GwoMod;
import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.item.GunData;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

/** Performs an all-or-nothing inventory exchange for a submitted module tree. */
public final class RefitInventoryTransaction {
    private RefitInventoryTransaction() {
    }

    public static Result apply(ServerPlayer player, Identifier contentId,
                               Map<String, GunDefinition.ModuleDefinition> definitions,
                               List<ModuleTree.Unit> before, List<ModuleTree.Unit> after) {
        if (player == null || contentId == null) {
            return Result.rejected("missing player or gun content id");
        }
        if (!GunPlayerModePolicy.requiresAttachmentInventory(player.isCreative())) {
            return Result.allowed();
        }
        Delta delta = diff(definitions, before, after);
        if (delta.empty()) {
            return Result.allowed();
        }
        Plan plan = prepare(player.getInventory(), contentId, definitions, delta);
        if (!plan.allowed()) {
            return Result.rejected(plan.message());
        }
        Inventory inventory = player.getInventory();
        plan.consumedBySlot().forEach((slot, count) -> inventory.getNonEquipmentItems().get(slot).shrink(count));
        plan.returnedBySlot().forEach((slot, stack) -> inventory.getNonEquipmentItems().set(slot, stack));
        inventory.setChanged();
        player.inventoryMenu.broadcastChanges();
        return Result.allowed();
    }

    public static Delta diff(Map<String, GunDefinition.ModuleDefinition> definitions,
                             List<ModuleTree.Unit> before, List<ModuleTree.Unit> after) {
        Map<String, Integer> oldCounts = itemModuleCounts(definitions, before);
        Map<String, Integer> newCounts = itemModuleCounts(definitions, after);
        Map<String, Integer> added = new TreeMap<>();
        Map<String, Integer> removed = new TreeMap<>();
        java.util.Set<String> moduleIds = new java.util.TreeSet<>();
        moduleIds.addAll(oldCounts.keySet());
        moduleIds.addAll(newCounts.keySet());
        for (String moduleId : moduleIds) {
            int change = newCounts.getOrDefault(moduleId, 0) - oldCounts.getOrDefault(moduleId, 0);
            if (change > 0) added.put(moduleId, change);
            if (change < 0) removed.put(moduleId, -change);
        }
        return new Delta(Map.copyOf(added), Map.copyOf(removed));
    }

    public static boolean requiresInventoryItem(GunDefinition.ModuleDefinition module) {
        return module != null && !module.defaultInstalled() && !module.embedded();
    }

    private static Map<String, Integer> itemModuleCounts(
            Map<String, GunDefinition.ModuleDefinition> definitions, List<ModuleTree.Unit> units) {
        Map<String, Integer> counts = new TreeMap<>();
        if (definitions == null || units == null) return counts;
        for (ModuleTree.Unit unit : units) {
            if (unit == null || unit.parentId() == null || unit.parentId().isBlank()) continue;
            GunDefinition.ModuleDefinition module = definitions.get(unit.moduleId());
            if (!requiresInventoryItem(module)) continue;
            counts.merge(module.id(), 1, Integer::sum);
        }
        return counts;
    }

    private static Plan prepare(Inventory inventory, Identifier contentId,
                                Map<String, GunDefinition.ModuleDefinition> definitions, Delta delta) {
        Map<Integer, Integer> consumed = new LinkedHashMap<>();
        for (Map.Entry<String, Integer> entry : delta.added().entrySet()) {
            int remaining = entry.getValue();
            GunDefinition.ModuleDefinition targetModule = definitions.get(entry.getKey());
            for (int slot = 0; slot < inventory.getNonEquipmentItems().size() && remaining > 0; slot++) {
                ItemStack stack = inventory.getNonEquipmentItems().get(slot);
                if (!matchesAttachment(stack, contentId, targetModule)) continue;
                int reserved = consumed.getOrDefault(slot, 0);
                int available = Math.max(0, stack.getCount() - reserved);
                int take = Math.min(available, remaining);
                if (take > 0) {
                    consumed.put(slot, reserved + take);
                    remaining -= take;
                }
            }
            if (remaining > 0) {
                GunDefinition.ModuleDefinition module = definitions.get(entry.getKey());
                String label = module == null ? entry.getKey() : module.displayName();
                return Plan.rejected("missing required attachment: " + label);
            }
        }

        boolean[] occupied = new boolean[inventory.getNonEquipmentItems().size()];
        for (int slot = 0; slot < inventory.getNonEquipmentItems().size(); slot++) {
            ItemStack stack = inventory.getNonEquipmentItems().get(slot);
            int remaining = stack.getCount() - consumed.getOrDefault(slot, 0);
            occupied[slot] = !stack.isEmpty() && remaining > 0;
        }
        Map<Integer, ItemStack> returned = new LinkedHashMap<>();
        List<String> returnedModuleIds = new ArrayList<>();
        delta.removed().forEach((moduleId, count) -> {
            for (int i = 0; i < count; i++) returnedModuleIds.add(moduleId);
        });
        for (String moduleId : returnedModuleIds) {
            int freeSlot = -1;
            for (int slot = 0; slot < occupied.length; slot++) {
                if (!occupied[slot]) {
                    freeSlot = slot;
                    break;
                }
            }
            if (freeSlot < 0) {
                return Plan.rejected("inventory has no space for removed attachments");
            }
            GunDefinition.ModuleDefinition module = definitions.get(moduleId);
            if (module == null) continue;
            ItemStack returnedStack = new ItemStack(GwoMod.ATTACHMENT.get());
            GunData.initializeAttachmentItem(returnedStack, contentId, module);
            returned.put(freeSlot, returnedStack);
            occupied[freeSlot] = true;
        }
        return new Plan(true, "", Map.copyOf(consumed), Map.copyOf(returned));
    }

    private static boolean matchesAttachment(ItemStack stack, Identifier contentId,
                                             GunDefinition.ModuleDefinition module) {
        return stack != null && !stack.isEmpty() && stack.is(GwoMod.ATTACHMENT.get())
                && GunData.matchesAttachment(stack, contentId, module);
    }

    public record Delta(Map<String, Integer> added, Map<String, Integer> removed) {
        public boolean empty() {
            return added.isEmpty() && removed.isEmpty();
        }
    }

    public record Result(boolean accepted, String message) {
        private static Result allowed() {
            return new Result(true, "");
        }

        private static Result rejected(String message) {
            return new Result(false, message == null ? "" : message);
        }
    }

    private record Plan(boolean allowed, String message, Map<Integer, Integer> consumedBySlot,
                        Map<Integer, ItemStack> returnedBySlot) {
        private static Plan rejected(String message) {
            return new Plan(false, message, Map.of(), Map.of());
        }
    }
}
