package com.sgr792.gwo.modular;

import com.sgr792.gwo.content.GunDefinition;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;

public final class ModuleTreeEditor {
    private ModuleTreeEditor() {
    }

    public static boolean slotModuleChanged(List<ModuleTree.Unit> before,
                                            List<ModuleTree.Unit> after,
                                            String slot) {
        if (slot == null || slot.isBlank()) return false;
        return !moduleIdsInSlot(before, slot).equals(moduleIdsInSlot(after, slot));
    }

    private static List<String> moduleIdsInSlot(List<ModuleTree.Unit> units, String slot) {
        if (units == null || units.isEmpty()) return List.of();
        return units.stream()
                .filter(unit -> slot.equalsIgnoreCase(unit.slotName()))
                .map(ModuleTree.Unit::moduleId)
                .sorted()
                .toList();
    }

    public static List<ModuleTree.Unit> installReplacingSlot(List<ModuleTree.Unit> units,
                                                             GunDefinition definition,
                                                             GunDefinition.ModuleDefinition module,
                                                             String rootNodeId) {
        return installReplacingSlot(units,
                definition == null ? Map.of() : definition.moduleTree().modules(),
                module, rootNodeId);
    }

    public static List<ModuleTree.Unit> installReplacingSlot(List<ModuleTree.Unit> units,
                                                             Map<String, GunDefinition.ModuleDefinition> definitions,
                                                             GunDefinition.ModuleDefinition module,
                                                             String rootNodeId) {
        if (units == null || module == null || rootNodeId == null || rootNodeId.isBlank()) {
            return units == null ? List.of() : List.copyOf(units);
        }
        if (definitions == null) definitions = Map.of();
        String slot = safe(module.slot());
        if (slot.isBlank()) return List.copyOf(units);

        ModuleTree.Unit parent = parentFor(units, module, rootNodeId, definitions);
        if (parent == null) return List.copyOf(units);

        List<ModuleTree.Unit> oldSlotUnits = units.stream()
                .filter(unit -> parent.nodeId().equals(unit.parentId()))
                .filter(unit -> slot.equalsIgnoreCase(safe(unit.slotName())))
                .toList();
        ModuleTree.Unit oldPrimary = oldSlotUnits.stream().findFirst().orElse(null);
        String newNodeId = parent.nodeId() + "/" + module.id();
        int replacementOrder = oldPrimary == null
                ? units.stream().mapToInt(ModuleTree.Unit::order).max().orElse(0) + 1
                : oldPrimary.order();
        ModuleTree.Unit replacement = new ModuleTree.Unit(replacementOrder, newNodeId, module.id(),
                parent.nodeId(), slot, safe(module.type()).isBlank() ? "attachment" : module.type(),
                safe(module.anchorNode()), 0.0F, false, new CompoundTag());

        Set<String> removed = new HashSet<>();
        oldSlotUnits.stream().map(ModuleTree.Unit::nodeId).forEach(removed::add);
        collectDescendants(units, removed);

        List<ModuleTree.Unit> result = new ArrayList<>();
        units.stream()
                .filter(unit -> !removed.contains(unit.nodeId()))
                .forEach(result::add);
        result.add(replacement);

        for (ModuleTree.Unit old : oldSlotUnits) {
            preserveCompatibleChildren(units, definitions, old.nodeId(), replacement, result);
        }
        for (var fixed : module.states().entrySet().stream().sorted(Map.Entry.comparingByKey()).toList()) {
            if (!fixed.getKey().startsWith("fixed_child.")) continue;
            GunDefinition.ModuleDefinition child = definitions.get(fixed.getValue());
            if (child == null || !fixed.getKey().equals("fixed_child." + child.slot())
                    || !canAttach(child, replacement, definitions)) continue;
            if (result.stream().anyMatch(unit -> replacement.nodeId().equals(unit.parentId())
                    && child.id().equals(unit.moduleId()))) continue;
            result.add(new ModuleTree.Unit(result.stream().mapToInt(ModuleTree.Unit::order).max().orElse(0) + 1,
                    newNodeId + "/" + child.id(), child.id(), newNodeId, child.slot(), child.type(),
                    safe(child.anchorNode()), 0.0F, false, new CompoundTag()));
        }
        return result.stream()
                .sorted(Comparator.comparingInt(ModuleTree.Unit::order))
                .toList();
    }

    public static ListTag normalizeSubmittedTree(String rootNodeId, String rootModuleId,
                                                 Map<String, GunDefinition.ModuleDefinition> definitions,
                                                 ListTag submitted) {
        if (rootNodeId == null || rootNodeId.isBlank() || rootModuleId == null || rootModuleId.isBlank()) {
            return submitted == null ? new ListTag() : submitted.copy();
        }
        if (definitions == null) definitions = Map.of();
        List<ModuleTree.Unit> source = submitted == null ? List.of() : ModuleTree.read(submitted);
        ModuleTree.Unit submittedRoot = source.stream()
                .filter(unit -> safe(unit.parentId()).isBlank())
                .findFirst()
                .orElse(null);
        List<ModuleTree.Unit> normalized = new ArrayList<>();
        normalized.add(new ModuleTree.Unit(0, rootNodeId, rootModuleId, "", "ROOT", "gun",
                submittedRoot == null ? "" : safe(submittedRoot.anchorNode()),
                submittedRoot == null ? 0.0F : submittedRoot.offsetZ(),
                submittedRoot != null && submittedRoot.reverseModel(),
                submittedRoot == null ? new CompoundTag() : submittedRoot.renderParams().copy()));

        List<ModuleTree.Unit> pending = source.stream()
                .filter(unit -> !safe(unit.parentId()).isBlank())
                .sorted(Comparator.comparingInt(ModuleTree.Unit::order))
                .toList();
        Set<String> installedSourceNodes = new HashSet<>();
        boolean changed;
        do {
            changed = false;
            for (ModuleTree.Unit unit : pending) {
                if (installedSourceNodes.contains(unit.nodeId())) continue;
                GunDefinition.ModuleDefinition module = definitions.get(unit.moduleId());
                if (module == null) continue;
                List<ModuleTree.Unit> before = normalized;
                List<ModuleTree.Unit> after = installReplacingSlot(normalized, definitions, module, rootNodeId);
                if (sameUnits(before, after)) continue;
                normalized = copySubmittedRenderParams(after, unit);
                installedSourceNodes.add(unit.nodeId());
                changed = true;
            }
        } while (changed);
        return ModuleTree.write(normalized);
    }

    public static List<ModuleTree.Unit> repairDefaultModules(List<ModuleTree.Unit> units,
                                                             Map<String, GunDefinition.ModuleDefinition> definitions,
                                                             String rootNodeId) {
        if (units == null || units.isEmpty()) return List.of();
        if (definitions == null || definitions.isEmpty() || rootNodeId == null || rootNodeId.isBlank()) {
            return List.copyOf(units);
        }
        List<ModuleTree.Unit> repaired = removeRuntimeVisualModules(units, definitions);
        repaired = removeUnknownModules(repaired, definitions);
        List<ModuleTree.Unit> originalKnownUnits = List.copyOf(repaired);
        ModuleTree.Unit root = repaired.stream()
                .filter(unit -> rootNodeId.equals(unit.nodeId()))
                .findFirst()
                .orElse(null);
        if (root != null) {
            // Older/default initialization placed every module directly below the gun. Rebuild the
            // submitted tree through the same parent rules used by the refit screen so a child such
            // as a pump is migrated below its barrel instead of leaving a detached duplicate at root.
            repaired = ModuleTree.read(normalizeSubmittedTree(rootNodeId, root.moduleId(), definitions,
                    ModuleTree.write(repaired)));
        }
        for (GunDefinition.ModuleDefinition module : definitions.values().stream()
                .filter(GunDefinition.ModuleDefinition::defaultInstalled)
                .sorted(Comparator.comparing(GunDefinition.ModuleDefinition::id))
                .toList()) {
            if (hasCompatibleSlotModule(repaired, definitions, module, rootNodeId)) continue;
            repaired = installReplacingSlot(repaired, definitions, module, rootNodeId);
        }
        // A content update may move an attachment below a newly introduced default part.
        // Retry orphaned known attachments after that parent exists, without replacing occupied slots.
        boolean recovered;
        do {
            recovered = false;
            for (ModuleTree.Unit old : originalKnownUnits) {
                if (repaired.stream().anyMatch(unit -> unit.moduleId().equals(old.moduleId()))) continue;
                GunDefinition.ModuleDefinition module = definitions.get(old.moduleId());
                if (module == null) continue;
                ModuleTree.Unit parent = parentFor(repaired, module, rootNodeId, definitions);
                if (parent == null || repaired.stream().anyMatch(unit -> parent.nodeId().equals(unit.parentId())
                        && safe(module.slot()).equalsIgnoreCase(safe(unit.slotName())))) continue;
                List<ModuleTree.Unit> next = installReplacingSlot(repaired, definitions, module, rootNodeId);
                if (!sameUnits(repaired, next)) {
                    repaired = copySubmittedRenderParams(next, old);
                    recovered = true;
                }
            }
        } while (recovered);
        return repaired.stream()
                .sorted(Comparator.comparingInt(ModuleTree.Unit::order))
                .toList();
    }

    private static List<ModuleTree.Unit> removeRuntimeVisualModules(
            List<ModuleTree.Unit> units,
            Map<String, GunDefinition.ModuleDefinition> definitions) {
        Set<String> removed = new HashSet<>();
        for (ModuleTree.Unit unit : units) {
            if (unit == null || safe(unit.parentId()).isBlank()) continue;
            GunDefinition.ModuleDefinition module = definitions.get(unit.moduleId());
            if (module != null && Boolean.parseBoolean(
                    module.states().getOrDefault("ammo_visual", "false"))) {
                removed.add(unit.nodeId());
            }
        }
        collectDescendants(units, removed);
        return units.stream()
                .filter(unit -> unit != null && !removed.contains(unit.nodeId()))
                .toList();
    }

    private static List<ModuleTree.Unit> removeUnknownModules(List<ModuleTree.Unit> units,
                                                              Map<String, GunDefinition.ModuleDefinition> definitions) {
        Set<String> removed = new HashSet<>();
        for (ModuleTree.Unit unit : units) {
            if (unit == null || safe(unit.parentId()).isBlank()) continue;
            if (!definitions.containsKey(unit.moduleId())) {
                removed.add(unit.nodeId());
            }
        }
        collectDescendants(units, removed);
        return units.stream()
                .filter(unit -> unit != null && !removed.contains(unit.nodeId()))
                .toList();
    }

    private static boolean hasCompatibleSlotModule(List<ModuleTree.Unit> units,
                                                   Map<String, GunDefinition.ModuleDefinition> definitions,
                                                   GunDefinition.ModuleDefinition defaultModule,
                                                   String rootNodeId) {
        String slot = safe(defaultModule.slot());
        if (slot.isBlank()) return true;
        ModuleTree.Unit parent = parentFor(units, defaultModule, rootNodeId, definitions);
        if (parent == null) return true;
        for (ModuleTree.Unit unit : units) {
            if (!parent.nodeId().equals(unit.parentId())) continue;
            GunDefinition.ModuleDefinition installed = definitions.get(unit.moduleId());
            if (installed == null) continue;
            if (slot.equalsIgnoreCase(safe(installed.slot()))
                    || slot.equalsIgnoreCase(safe(unit.slotName()))) {
                return true;
            }
        }
        return false;
    }

    public static CompoundTag migrateStates(CompoundTag states, List<ModuleTree.Unit> before,
                                            List<ModuleTree.Unit> after) {
        if (states == null || states.isEmpty()) return new CompoundTag();
        Map<String, String> rewrites = nodeIdRewrites(before, after);
        Set<String> beforeNodes = nodeIds(before);
        Set<String> afterNodes = nodeIds(after);
        CompoundTag migrated = new CompoundTag();
        for (String key : states.keySet()) {
            Tag value = states.get(key);
            if (value == null) continue;
            String migratedKey = migratedStateKey(key, rewrites, beforeNodes, afterNodes);
            if (migratedKey == null) continue;
            Tag migratedValue = rewriteTag(value.copy(), rewrites, beforeNodes, afterNodes);
            if (migratedValue != null) {
                migrated.put(migratedKey, migratedValue);
            }
        }
        return migrated;
    }

    public static List<ModuleTree.Unit> removeSlot(List<ModuleTree.Unit> units, String slot) {
        if (units == null || units.isEmpty() || slot == null || slot.isBlank()) {
            return units == null ? List.of() : List.copyOf(units);
        }
        Set<String> remove = new HashSet<>();
        units.stream()
                .filter(unit -> slot.equalsIgnoreCase(safe(unit.slotName())))
                .map(ModuleTree.Unit::nodeId)
                .forEach(remove::add);
        collectDescendants(units, remove);
        return units.stream()
                .filter(unit -> !remove.contains(unit.nodeId()))
                .sorted(Comparator.comparingInt(ModuleTree.Unit::order))
                .toList();
    }

    public static List<ModuleTree.Unit> removeModules(List<ModuleTree.Unit> units, Set<String> moduleIds) {
        if (units == null || units.isEmpty() || moduleIds == null || moduleIds.isEmpty()) {
            return units == null ? List.of() : List.copyOf(units);
        }
        Set<String> remove = new HashSet<>();
        units.stream()
                .filter(unit -> moduleIds.contains(unit.moduleId()))
                .map(ModuleTree.Unit::nodeId)
                .forEach(remove::add);
        collectDescendants(units, remove);
        return units.stream()
                .filter(unit -> !remove.contains(unit.nodeId()))
                .sorted(Comparator.comparingInt(ModuleTree.Unit::order))
                .toList();
    }

    public static List<ModuleTree.Unit> restoreDefaultSlot(List<ModuleTree.Unit> units,
                                                           GunDefinition definition,
                                                           String slot,
                                                           String rootNodeId) {
        return restoreDefaultSlot(units,
                definition == null ? Map.of() : definition.moduleTree().modules(),
                slot, rootNodeId);
    }

    public static List<ModuleTree.Unit> restoreDefaultSlot(List<ModuleTree.Unit> units,
                                                           Map<String, GunDefinition.ModuleDefinition> definitions,
                                                           String slot,
                                                           String rootNodeId) {
        if (units == null || units.isEmpty() || slot == null || slot.isBlank()) {
            return units == null ? List.of() : List.copyOf(units);
        }
        if (definitions == null) definitions = Map.of();
        Map<String, GunDefinition.ModuleDefinition> available = definitions;
        GunDefinition.ModuleDefinition defaultModule = definitions.values().stream()
                .filter(GunDefinition.ModuleDefinition::defaultInstalled)
                .filter(module -> slot.equalsIgnoreCase(safe(module.slot())))
                .filter(module -> parentFor(units, module, rootNodeId, available) != null)
                .findFirst()
                .orElse(null);
        if (defaultModule == null) {
            return removeSlot(units, slot);
        }
        return installReplacingSlot(units, definitions, defaultModule, rootNodeId);
    }

    public static boolean canUnload(String moduleId, Map<String, GunDefinition.ModuleDefinition> definitions) {
        if (moduleId == null || moduleId.isBlank() || definitions == null) return false;
        GunDefinition.ModuleDefinition module = definitions.get(moduleId);
        return module != null && !module.defaultInstalled();
    }

    private static Map<String, String> nodeIdRewrites(List<ModuleTree.Unit> before, List<ModuleTree.Unit> after) {
        List<ModuleTree.Unit> beforeUnits = before == null ? List.of() : before;
        List<ModuleTree.Unit> afterUnits = after == null ? List.of() : after;
        Set<String> afterNodeIds = nodeIds(afterUnits);
        Map<String, List<ModuleTree.Unit>> beforeByModule = byModule(beforeUnits);
        Map<String, List<ModuleTree.Unit>> afterByModule = byModule(afterUnits);
        Map<String, String> rewrites = new HashMap<>();
        Set<String> claimedAfterNodes = new HashSet<>();
        for (Map.Entry<String, List<ModuleTree.Unit>> entry : beforeByModule.entrySet()) {
            List<ModuleTree.Unit> oldUnits = entry.getValue();
            List<ModuleTree.Unit> newUnits = afterByModule.get(entry.getKey());
            if (oldUnits == null || newUnits == null || oldUnits.size() != 1 || newUnits.size() != 1) {
                continue;
            }
            String oldNode = oldUnits.getFirst().nodeId();
            String newNode = newUnits.getFirst().nodeId();
            if (!oldNode.equals(newNode)) {
                rewrites.put(oldNode, newNode);
                claimedAfterNodes.add(newNode);
            }
        }
        for (ModuleTree.Unit oldUnit : beforeUnits) {
            if (afterNodeIds.contains(oldUnit.nodeId()) || rewrites.containsKey(oldUnit.nodeId())) {
                continue;
            }
            ModuleTree.Unit match = movedNodeMatch(oldUnit, afterUnits, claimedAfterNodes);
            if (match != null) {
                rewrites.put(oldUnit.nodeId(), match.nodeId());
                claimedAfterNodes.add(match.nodeId());
            }
        }
        return rewrites;
    }

    private static ModuleTree.Unit movedNodeMatch(ModuleTree.Unit oldUnit, List<ModuleTree.Unit> after,
                                                  Set<String> claimedAfterNodes) {
        List<ModuleTree.Unit> candidates = after.stream()
                .filter(unit -> !claimedAfterNodes.contains(unit.nodeId()))
                .filter(unit -> oldUnit.moduleId().equals(unit.moduleId()))
                .filter(unit -> safe(oldUnit.slotName()).equalsIgnoreCase(safe(unit.slotName())))
                .filter(unit -> safe(oldUnit.type()).equalsIgnoreCase(safe(unit.type())))
                .toList();
        if (candidates.isEmpty()) return null;
        List<ModuleTree.Unit> sameOrder = candidates.stream()
                .filter(unit -> unit.order() == oldUnit.order())
                .toList();
        if (sameOrder.size() == 1) return sameOrder.getFirst();
        return candidates.size() == 1 ? candidates.getFirst() : null;
    }

    private static Set<String> nodeIds(List<ModuleTree.Unit> units) {
        Set<String> ids = new HashSet<>();
        if (units == null) return ids;
        for (ModuleTree.Unit unit : units) {
            ids.add(unit.nodeId());
        }
        return ids;
    }

    private static String migratedStateKey(String key, Map<String, String> rewrites,
                                           Set<String> beforeNodes, Set<String> afterNodes) {
        String migrated = rewrites.get(key);
        if (migrated != null) return migrated;
        if (afterNodes.contains(key)) return key;
        return beforeNodes.contains(key) ? null : key;
    }

    private static Map<String, List<ModuleTree.Unit>> byModule(List<ModuleTree.Unit> units) {
        Map<String, List<ModuleTree.Unit>> byModule = new HashMap<>();
        if (units == null) return byModule;
        for (ModuleTree.Unit unit : units) {
            byModule.computeIfAbsent(unit.moduleId(), ignored -> new ArrayList<>()).add(unit);
        }
        return byModule;
    }

    private static Tag rewriteTag(Tag tag, Map<String, String> rewrites,
                                  Set<String> beforeNodes, Set<String> afterNodes) {
        if (tag instanceof StringTag stringTag) {
            String value = stringTag.value();
            String rewritten = rewrites.get(value);
            if (rewritten != null) return StringTag.valueOf(rewritten);
            if (afterNodes.contains(value)) return tag;
            return beforeNodes.contains(value) ? null : tag;
        }
        if (tag instanceof CompoundTag compound) {
            CompoundTag copy = new CompoundTag();
            for (String key : compound.keySet()) {
                Tag value = compound.get(key);
                if (value != null) {
                    Tag rewritten = rewriteTag(value.copy(), rewrites, beforeNodes, afterNodes);
                    if (rewritten != null) {
                        copy.put(key, rewritten);
                    }
                }
            }
            return copy;
        }
        if (tag instanceof ListTag list) {
            ListTag copy = new ListTag();
            for (Tag value : list) {
                Tag rewritten = rewriteTag(value.copy(), rewrites, beforeNodes, afterNodes);
                if (rewritten != null) {
                    copy.add(rewritten);
                }
            }
            return copy;
        }
        return tag;
    }

    private static List<ModuleTree.Unit> copySubmittedRenderParams(List<ModuleTree.Unit> units,
                                                                   ModuleTree.Unit submitted) {
        List<ModuleTree.Unit> copy = new ArrayList<>(units.size());
        boolean copied = false;
        for (ModuleTree.Unit unit : units) {
            if (!copied && unit.moduleId().equals(submitted.moduleId())) {
                copy.add(new ModuleTree.Unit(unit.order(), unit.nodeId(), unit.moduleId(), unit.parentId(),
                        unit.slotName(), unit.type(), unit.anchorNode(), unit.offsetZ(), unit.reverseModel(),
                        submitted.renderParams().copy()));
                copied = true;
            } else {
                copy.add(unit);
            }
        }
        return copy;
    }

    private static boolean sameUnits(List<ModuleTree.Unit> left, List<ModuleTree.Unit> right) {
        if (left.size() != right.size()) return false;
        for (int i = 0; i < left.size(); i++) {
            ModuleTree.Unit a = left.get(i);
            ModuleTree.Unit b = right.get(i);
            if (!a.nodeId().equals(b.nodeId()) || !a.parentId().equals(b.parentId())
                    || !a.moduleId().equals(b.moduleId())) {
                return false;
            }
        }
        return true;
    }

    private static void preserveCompatibleChildren(List<ModuleTree.Unit> source,
                                                   Map<String, GunDefinition.ModuleDefinition> definitions,
                                                   String oldParentId,
                                                   ModuleTree.Unit newParent,
                                                   List<ModuleTree.Unit> result) {
        Map<String, String> rewrittenIds = new HashMap<>();
        rewrittenIds.put(oldParentId, newParent.nodeId());
        boolean changed;
        do {
            changed = false;
            for (ModuleTree.Unit unit : source) {
                if (rewrittenIds.containsKey(unit.nodeId()) || !rewrittenIds.containsKey(unit.parentId())) {
                    continue;
                }
                GunDefinition.ModuleDefinition childDefinition = definitions.get(unit.moduleId());
                if (childDefinition == null) continue;
                ModuleTree.Unit rewrittenParent = findByNode(result, rewrittenIds.get(unit.parentId()));
                if (rewrittenParent == null || !canAttach(childDefinition, rewrittenParent, definitions)) {
                    continue;
                }
                String newNodeId = rewrittenParent.nodeId() + "/" + unit.moduleId();
                rewrittenIds.put(unit.nodeId(), newNodeId);
                result.add(new ModuleTree.Unit(unit.order(), newNodeId, unit.moduleId(),
                        rewrittenParent.nodeId(), unit.slotName(), unit.type(), unit.anchorNode(),
                        unit.offsetZ(), unit.reverseModel(), unit.renderParams().copy()));
                changed = true;
            }
        } while (changed);
    }

    private static ModuleTree.Unit findByNode(List<ModuleTree.Unit> units, String nodeId) {
        for (ModuleTree.Unit unit : units) {
            if (unit.nodeId().equals(nodeId)) return unit;
        }
        return null;
    }

    private static ModuleTree.Unit parentFor(List<ModuleTree.Unit> units,
                                             GunDefinition.ModuleDefinition module,
                                             String rootNodeId,
                                             Map<String, GunDefinition.ModuleDefinition> definitions) {
        if (!module.parentTypes().isEmpty() || !module.parentSlots().isEmpty()
                || !module.states().getOrDefault("parent_module", "").isBlank()) {
            for (ModuleTree.Unit unit : units) {
                if (canAttach(module, unit, definitions)) return unit;
            }
            return null;
        }
        return units.stream()
                .filter(unit -> rootNodeId.equals(unit.nodeId()))
                .findFirst()
                .orElse(null);
    }

    private static boolean canAttach(GunDefinition.ModuleDefinition module, ModuleTree.Unit parent,
                                     Map<String, GunDefinition.ModuleDefinition> definitions) {
        boolean typeMatches = module.parentTypes().isEmpty() || matches(module.parentTypes(), parent.type());
        boolean slotMatches = module.parentSlots().isEmpty() || matches(module.parentSlots(), parent.slotName());
        return typeMatches && slotMatches
                && ModuleAttachmentRules.permitsParent(module, parent.moduleId(), definitions.get(parent.moduleId()));
    }

    private static void collectDescendants(List<ModuleTree.Unit> units, Set<String> remove) {
        boolean changed;
        do {
            changed = false;
            for (ModuleTree.Unit unit : units) {
                if (!remove.contains(unit.nodeId()) && remove.contains(unit.parentId())) {
                    remove.add(unit.nodeId());
                    changed = true;
                }
            }
        } while (changed);
    }

    private static boolean matches(List<String> expected, String actual) {
        String safeActual = safe(actual).toLowerCase(Locale.ROOT);
        for (String value : expected) {
            if ("*".equals(value) || safe(value).toLowerCase(Locale.ROOT).equals(safeActual)) {
                return true;
            }
        }
        return false;
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }
}
