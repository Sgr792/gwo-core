package com.sgr792.gwo.client.runtime;

import com.sgr792.gwo.modular.HybridSightState;
import com.sgr792.gwo.modular.SightIdMatcher;
import com.sgr792.gwo.item.GunData;
import com.sgr792.gwo.content.AmmoContentRegistry;
import com.sgr792.gwo.content.AmmoDefinition;
import com.sgr792.gwo.content.WeaponContentRegistry;
import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.modular.IGunModule;
import com.sgr792.gwo.modular.ModuleTree;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

public final class ClientModuleTreeCache {
    private static final int MAX_ENTRIES = 128;
    static final int LEGACY_FINGERPRINT_INTERVAL = 32;
    private static final Map<CacheKey, Entry> CACHE = new LinkedHashMap<>(16, 0.75F, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<CacheKey, Entry> eldest) {
            return size() > MAX_ENTRIES;
        }
    };

    private ClientModuleTreeCache() {
    }

    public static HybridSightState.ActiveSight activeHybrid(ItemStack stack, GunDefinition definition) {
        if (stack == null || stack.isEmpty() || definition == null) return null;
        String id = GunData.usingSightId(stack);
        if (id.isBlank() || IGunModule.NONE.equalsIgnoreCase(id)) return null;
        return get(stack).hybrid(id, definition);
    }

    public static Snapshot get(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return Snapshot.EMPTY;
        }
        // Borrow only for scalar key reads; never retain or mutate the CustomData-owned tag.
        return get(stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag(),
                RenderPreparationOptions.moduleCache());
    }

    static Snapshot get(CompoundTag data, boolean copyOnMiss) {
        if (!copyOnMiss) data = data.copy();
        CacheKey key = cacheKey(data);
        synchronized (CACHE) {
            Entry cached = CACHE.get(key);
            if (cached != null && cached.isValid(data)) {
                return cached.snapshot;
            }
            if (cached != null) CACHE.remove(key);
        }
        if (copyOnMiss) data = data.copy();
        List<ModuleTree.Unit> units = ModuleTree.read(data.getListOrEmpty(IGunModule.MODULES_KEY));
        GunDefinition definition = WeaponContentRegistry.get(resourceId(data.getStringOr("ContentId", "")));
        Identifier ammoId = resourceId(data.getStringOr("LoadedAmmoId", ""));
        if (ammoId == null) ammoId = resourceId(data.getStringOr("SelectedAmmoId", ""));
        units = withAmmoInspectionModule(units, key.rootNodeId(), definition, AmmoContentRegistry.get(ammoId));
        Snapshot snapshot = Snapshot.of(key.rootNodeId(), units);
        synchronized (CACHE) {
            CACHE.put(key, new Entry(snapshot, structuralFingerprint(data),
                    data.getIntOr(IGunModule.MODIFY_ID_KEY, 0)));
        }
        return snapshot;
    }

    public static void clear() {
        synchronized (CACHE) {
            CACHE.clear();
        }
    }

    public static void invalidateIdentity(String identityId) {
        if (identityId == null || identityId.isBlank()) return;
        synchronized (CACHE) {
            CACHE.keySet().removeIf(key -> identityId.equals(key.identityId()));
        }
    }

    private static Identifier resourceId(String value) {
        return value.isBlank() ? null : Identifier.tryParse(value);
    }

    static CacheKey cacheKey(CompoundTag data) {
        if (data == null) {
            return new CacheKey("", "", 0, "");
        }
        int moduleTreeRevision = Math.max(0, data.getIntOr(IGunModule.MODULE_TREE_REVISION_KEY, 0));
        String rootNodeId = data.getStringOr(IGunModule.ROOT_NODE_ID_KEY, "");
        if (rootNodeId.isBlank()) {
            rootNodeId = data.getStringOr("ContentId", "");
        }
        String identityId = data.getStringOr(IGunModule.IDENTITY_ID_KEY, "");
        if (identityId.isBlank()) {
            identityId = rootNodeId;
        }
        String visualAmmoId = data.getStringOr("LoadedAmmoId", "");
        if (visualAmmoId.isBlank()) visualAmmoId = data.getStringOr("SelectedAmmoId", "");
        return new CacheKey(identityId, rootNodeId, moduleTreeRevision, visualAmmoId);
    }

    private static int structuralFingerprint(CompoundTag data) {
        return data.getListOrEmpty(IGunModule.MODULES_KEY).hashCode();
    }

    static List<ModuleTree.Unit> withAmmoInspectionModule(List<ModuleTree.Unit> source,
                                                          String rootNodeId,
                                                          GunDefinition definition,
                                                          AmmoDefinition ammunition) {
        List<ModuleTree.Unit> units = source == null ? List.of() : source;
        if (definition == null || definition.moduleTree() == null) return List.copyOf(units);
        Map<String, GunDefinition.ModuleDefinition> modules = definition.moduleTree().modules();
        List<ModuleTree.Unit> filtered = units.stream()
                .filter(unit -> {
                    GunDefinition.ModuleDefinition module = modules.get(unit.moduleId());
                    return module == null || !Boolean.parseBoolean(
                            module.states().getOrDefault("ammo_visual", "false"));
                })
                .toList();
        String moduleId = ammunition == null ? "" : ammunition.inspectionModule();
        if (moduleId == null || moduleId.isBlank() || rootNodeId == null || rootNodeId.isBlank()) {
            return filtered;
        }
        GunDefinition.ModuleDefinition module = modules.get(moduleId);
        if (module == null || module.model() == null) return filtered;
        ArrayList<ModuleTree.Unit> result = new ArrayList<>(filtered);
        int order = result.stream().mapToInt(ModuleTree.Unit::order).max().orElse(0) + 1;
        result.add(new ModuleTree.Unit(order, rootNodeId + "/@ammo_inspection", module.id(),
                rootNodeId, module.slot(), module.type(), module.anchorNode(), 0.0F,
                false, new CompoundTag()));
        return List.copyOf(result);
    }

    record CacheKey(String identityId, String rootNodeId, int moduleTreeRevision, String visualAmmoId) {
        CacheKey {
            identityId = identityId == null ? "" : identityId;
            rootNodeId = rootNodeId == null ? "" : rootNodeId;
            visualAmmoId = visualAmmoId == null ? "" : visualAmmoId;
        }
    }

    private static final class Entry {
        private final Snapshot snapshot;
        private final int structuralFingerprint;
        private int observedModifyId;
        private int legacyFingerprintCountdown = LEGACY_FINGERPRINT_INTERVAL;

        private Entry(Snapshot snapshot, int structuralFingerprint, int observedModifyId) {
            this.snapshot = snapshot;
            this.structuralFingerprint = structuralFingerprint;
            this.observedModifyId = observedModifyId;
        }

        private boolean isValid(CompoundTag data) {
            int currentModifyId = data.getIntOr(IGunModule.MODIFY_ID_KEY, 0);
            if (currentModifyId == observedModifyId) {
                return true;
            }
            observedModifyId = currentModifyId;
            if (--legacyFingerprintCountdown > 0) {
                return true;
            }
            legacyFingerprintCountdown = LEGACY_FINGERPRINT_INTERVAL;
            return structuralFingerprint(data) == structuralFingerprint;
        }
    }

    public static final class Snapshot {
        private static final Snapshot EMPTY = Snapshot.of("", List.of());

        private final String rootNodeId;
        private final List<ModuleTree.Unit> units;
        private final Map<String, ModuleTree.Unit> unitsByNode;
        private final Map<String, List<ModuleTree.Unit>> childrenByParent;
        private final java.util.Set<String> occupiedSlots;
        private final java.util.Set<String> visibilitySelectors;
        private final String signature;
        private volatile String warmupSignature;
        private volatile SightSelection selection;

        private record SightSelection(String id, GunDefinition definition, HybridSightState.ActiveSight hybrid) {}

        private Snapshot(String rootNodeId, List<ModuleTree.Unit> units) {
            this.rootNodeId = rootNodeId == null ? "" : rootNodeId;
            this.units = List.copyOf(units);
            LinkedHashMap<String, ModuleTree.Unit> byNode = new LinkedHashMap<>();
            LinkedHashMap<String, List<ModuleTree.Unit>> byParent = new LinkedHashMap<>();
            java.util.LinkedHashSet<String> slots = new java.util.LinkedHashSet<>();
            for (ModuleTree.Unit unit : this.units) {
                if (unit == null) continue;
                if (unit.nodeId() != null && !unit.nodeId().isBlank()) {
                    byNode.put(unit.nodeId(), unit);
                }
                if (unit.parentId() != null && !unit.parentId().isBlank()) {
                    byParent.computeIfAbsent(unit.parentId(), ignored -> new ArrayList<>()).add(unit);
                }
                if (unit.slotName() != null && !unit.slotName().isBlank()) {
                    slots.add(unit.slotName());
                }
            }
            LinkedHashMap<String, List<ModuleTree.Unit>> immutableChildren = new LinkedHashMap<>();
            for (Map.Entry<String, List<ModuleTree.Unit>> entry : byParent.entrySet()) {
                immutableChildren.put(entry.getKey(), List.copyOf(entry.getValue()));
            }
            this.unitsByNode = Map.copyOf(byNode);
            this.childrenByParent = Map.copyOf(immutableChildren);
            this.occupiedSlots = java.util.Set.copyOf(slots);
            // Visibility may select an exact module without treating default hardware as an upgrade.
            for (ModuleTree.Unit unit : this.units) {
                if (unit != null && unit.moduleId() != null && !unit.moduleId().isBlank()) {
                    slots.add("module:" + unit.moduleId());
                }
            }
            this.visibilitySelectors = java.util.Set.copyOf(slots);
            this.signature = buildSignature(this.rootNodeId, this.units, false);
        }

        public static Snapshot of(String rootNodeId, List<ModuleTree.Unit> units) {
            return new Snapshot(rootNodeId, units == null ? List.of() : units);
        }

        public String rootNodeId() {
            return rootNodeId;
        }

        public List<ModuleTree.Unit> units() {
            return units;
        }

        public ModuleTree.Unit sight(String id) {
            if (id == null || id.isBlank() || IGunModule.NONE.equalsIgnoreCase(id)) return null;
            ModuleTree.Unit exact = unit(id);
            return exact != null ? exact : SightIdMatcher.find(id, units);
        }

        public HybridSightState.ActiveSight hybrid(String id, GunDefinition definition) {
            if (id == null || id.isBlank() || IGunModule.NONE.equalsIgnoreCase(id)) return null;
            SightSelection cached = selection;
            if (cached != null && cached.definition() == definition && cached.id().equals(id)) {
                return cached.hybrid();
            }
            var active = HybridSightState.resolve(sight(id), definition);
            selection = new SightSelection(id, definition, active);
            return active;
        }

        public ModuleTree.Unit unit(String nodeId) {
            if (nodeId == null || nodeId.isBlank()) return null;
            return unitsByNode.get(nodeId);
        }

        public List<ModuleTree.Unit> children(String parentId) {
            if (parentId == null || parentId.isBlank()) return List.of();
            return childrenByParent.getOrDefault(parentId, Collections.emptyList());
        }

        public java.util.Set<String> occupiedSlots() {
            return occupiedSlots;
        }

        public java.util.Set<String> visibilitySelectors() {
            return visibilitySelectors;
        }

        public String signature() {
            return signature;
        }

        /** Warmup depends on attachment anchors, while the normal render signature includes types. */
        public String warmupSignature() {
            if (units.isEmpty()) return "";
            String value = warmupSignature;
            if (value == null) warmupSignature = value = buildSignature(rootNodeId, units, true);
            return value;
        }

        private static String buildSignature(String rootNodeId, List<ModuleTree.Unit> units, boolean warmup) {
            StringBuilder builder = new StringBuilder(nullToEmpty(rootNodeId));
            for (ModuleTree.Unit unit : units) {
                if (unit == null) continue;
                builder.append('|')
                        .append(nullToEmpty(unit.nodeId())).append(':')
                        .append(nullToEmpty(unit.moduleId())).append(':')
                        .append(nullToEmpty(unit.parentId())).append(':')
                        .append(nullToEmpty(unit.slotName())).append(':')
                        .append(nullToEmpty(warmup ? unit.anchorNode() : unit.type()));
            }
            return builder.toString();
        }

        private static String nullToEmpty(String value) {
            return value == null ? "" : value;
        }
    }
}
