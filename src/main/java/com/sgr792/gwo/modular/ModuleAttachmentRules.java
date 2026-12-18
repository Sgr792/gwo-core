package com.sgr792.gwo.modular;

import com.sgr792.gwo.content.GunDefinition;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.Identifier;

public final class ModuleAttachmentRules {
    private ModuleAttachmentRules() {
    }

    public static boolean permitsParent(GunDefinition.ModuleDefinition child, String parentId,
                                        GunDefinition.ModuleDefinition parent) {
        String required = child.states().getOrDefault("parent_module", "");
        if (!required.isBlank() && !required.equals(parentId)) return false;
        String fixed = parent == null ? "" : parent.states().getOrDefault("fixed_child." + child.slot(), "");
        return fixed.isBlank() || fixed.equals(child.id());
    }

    public static Result validate(Identifier contentId, GunDefinition definition, ListTag modules) {
        if (contentId == null) return Result.fail("missing content id");
        if (definition == null) return Result.fail("missing gun definition");
        List<ModuleTree.Unit> units = ModuleTree.read(modules);
        if (units.isEmpty()) return Result.fail("empty module tree");

        Map<String, ModuleTree.Unit> byNode = new HashMap<>();
        Map<String, Integer> installedByModule = new HashMap<>();
        Set<String> slotKeys = new HashSet<>();
        ModuleTree.Unit root = null;
        for (ModuleTree.Unit unit : units) {
            if (unit.nodeId() == null || unit.nodeId().isBlank()) {
                return Result.fail("module node id cannot be blank");
            }
            if (byNode.put(unit.nodeId(), unit) != null) {
                return Result.fail("duplicate module node: " + unit.nodeId());
            }
            installedByModule.merge(unit.moduleId(), 1, Integer::sum);
            if (unit.parentId().isBlank()) {
                if (root != null) return Result.fail("multiple root modules");
                root = unit;
            }
        }
        if (root == null) return Result.fail("missing root module");
        if (!contentId.toString().equals(root.moduleId())) {
            return Result.fail("root module must be " + contentId);
        }

        for (ModuleTree.Unit unit : units) {
            if (unit == root) continue;
            GunDefinition.ModuleDefinition module = definition.moduleTree().modules().get(unit.moduleId());
            if (module == null) {
                return Result.fail("unknown attachment: " + unit.moduleId());
            }
            ModuleTree.Unit parent = byNode.get(unit.parentId());
            if (parent == null) {
                return Result.fail("missing parent " + unit.parentId() + " for " + unit.nodeId());
            }
            String expectedSlot = safe(module.slot());
            if (!permitsParent(module, parent.moduleId(), definition.moduleTree().modules().get(parent.moduleId()))) {
                return Result.fail("attachment " + unit.moduleId() + " is not permitted by this parent");
            }
            for (var fixed : module.states().entrySet()) {
                if (!fixed.getKey().startsWith("fixed_child.") || fixed.getValue().isBlank()) continue;
                String childSlot = fixed.getKey().substring("fixed_child.".length());
                if (units.stream().noneMatch(child -> unit.nodeId().equals(child.parentId())
                        && childSlot.equals(child.slotName()) && fixed.getValue().equals(child.moduleId()))) {
                    return Result.fail("missing fixed child " + fixed.getValue());
                }
            }
            String actualSlot = safe(unit.slotName());
            if (!expectedSlot.isBlank() && !actualSlot.isBlank() && !expectedSlot.equals(actualSlot)) {
                return Result.fail("attachment " + unit.moduleId() + " requires slot " + expectedSlot);
            }
            if (!module.parentSlots().isEmpty() && !matches(module.parentSlots(), parent.slotName())) {
                return Result.fail("attachment " + unit.moduleId() + " cannot attach to parent slot "
                        + parent.slotName());
            }
            if (!module.parentTypes().isEmpty() && !matches(module.parentTypes(), parent.type())) {
                return Result.fail("attachment " + unit.moduleId() + " cannot attach to parent type "
                        + parent.type());
            }
            for (String dependency : module.dependsOn()) {
                if (!installedByModule.containsKey(dependency)) {
                    return Result.fail("attachment " + unit.moduleId() + " missing dependency " + dependency);
                }
            }
            for (String conflict : module.conflictsWith()) {
                if (installedByModule.containsKey(conflict)) {
                    return Result.fail("attachment " + unit.moduleId() + " conflicts with " + conflict);
                }
            }
            if (module.exclusiveSlot()) {
                String slot = actualSlot.isBlank() ? expectedSlot : actualSlot;
                if (!slot.isBlank()) {
                    String slotKey = unit.parentId() + "|" + slot.toLowerCase(Locale.ROOT);
                    if (!slotKeys.add(slotKey)) {
                        return Result.fail("slot " + slot + " already occupied on " + unit.parentId());
                    }
                }
            }
        }
        return Result.ok();
    }

    public static boolean matches(List<String> values, String actual) {
        String safeActual = safe(actual).toLowerCase(Locale.ROOT);
        for (String value : values) {
            if ("*".equals(value) || safe(value).toLowerCase(Locale.ROOT).equals(safeActual)) {
                return true;
            }
        }
        return false;
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }

    public record Result(boolean valid, String message) {
        public static Result ok() {
            return new Result(true, "");
        }

        public static Result fail(String message) {
            return new Result(false, message == null ? "invalid module tree" : message);
        }
    }
}
