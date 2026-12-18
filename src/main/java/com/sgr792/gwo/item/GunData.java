package com.sgr792.gwo.item;

import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.content.CreativeContentIndex;
import com.sgr792.gwo.content.AmmoContentRegistry;
import com.sgr792.gwo.content.AmmoDefinition;
import com.sgr792.gwo.content.WeaponContentRegistry;
import com.sgr792.gwo.modular.GunProperties;
import com.sgr792.gwo.modular.IGunModule;
import com.sgr792.gwo.modular.ModuleTree;
import com.sgr792.gwo.modular.ModuleTreeEditor;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

import java.util.List;
import java.util.UUID;
import java.util.HashSet;
import java.util.Set;

public final class GunData {
    private static final ThreadLocal<ModuleRepairCache> MODULE_REPAIRS = ThreadLocal.withInitial(ModuleRepairCache::new);
    private static final String CONTENT_ID = "ContentId";
    private static final String MODULE_ID = "ModuleId";
    private static final String ATTACHMENT_ID = "AttachmentId";
    private static final String AMMO = "Ammo";
    private static final String CAPACITY = "Capacity";
    private static final String MODE = "FireMode";
    private static final String AUTO_INTERVAL = "AutoInterval";
    private static final String AUTO_INTERVAL_MS = "AutoIntervalMs";
    private static final String LASER_ENABLED = "LaserEnabled";
    private static final String TACTICAL_STANCE_ENABLED = "TacticalStanceEnabled";
    private static final String LOADED_AMMO_ID = "LoadedAmmoId";
    private static final String SELECTED_AMMO_ID = "SelectedAmmoId";
    private static final String CHAMBER_LOADED = "ChamberLoaded";
    private static final String CYCLE_REQUIRED = "CycleRequired";
    private static final String CYCLE_READY_AT_MS = "CycleReadyAtMs";

    private static final ThreadLocal<ParsedResourceId> CONTENT_IDS = ThreadLocal.withInitial(ParsedResourceId::new);
    private static final ThreadLocal<ParsedResourceId> AMMO_IDS = ThreadLocal.withInitial(ParsedResourceId::new);

    private static final class ParsedResourceId {
        private String text;
        private Identifier id;

        private Identifier parse(String value) {
            if (value.isBlank()) return null;
            if (!value.equals(text)) {
                id = Identifier.tryParse(value);
                text = value;
            }
            return id;
        }
    }

    private GunData() {}

    public static void initialize(ItemStack stack, Identifier id, GunDefinition definition) {
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> {
            tag.putString(CONTENT_ID, id.toString());
            tag.putInt(AMMO, 0);
            tag.putInt(CAPACITY, definition.magazineSize());
            tag.putInt(MODE, definition.fireModes().getFirst().ordinal());
            tag.putInt(AUTO_INTERVAL, definition.automaticIntervalTicks());
            tag.putInt(AUTO_INTERVAL_MS, definition.automaticIntervalMs());
            tag.putBoolean(CHAMBER_LOADED, false);
            tag.putBoolean(CYCLE_REQUIRED, false);
            tag.putLong(CYCLE_READY_AT_MS, 0L);
            Identifier defaultAmmo = definition.ammoSettings().defaultAmmo();
            if (defaultAmmo != null) {
                tag.putString(LOADED_AMMO_ID, defaultAmmo.toString());
                tag.putString(SELECTED_AMMO_ID, defaultAmmo.toString());
            }
            ensureModuleData(tag, id, definition);
        });
        stack.set(DataComponents.CUSTOM_NAME, localizedName(id, definition.displayName().getString()));
        stack.set(DataComponents.CUSTOM_MODEL_DATA,
                new net.minecraft.world.item.component.CustomModelData(java.util.List.of((float) definition.modelData()), java.util.List.of(), java.util.List.of(), java.util.List.of()));
    }

    public static void initializeContentItem(ItemStack stack, Identifier id, String displayName, int modelData) {
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.putString(CONTENT_ID, id.toString()));
        stack.set(DataComponents.CUSTOM_NAME, localizedName(id, displayName));
        stack.set(DataComponents.CUSTOM_MODEL_DATA, new net.minecraft.world.item.component.CustomModelData(java.util.List.of((float) modelData), java.util.List.of(), java.util.List.of(), java.util.List.of()));
    }

    public static void initializeAttachmentItem(ItemStack stack, Identifier id,
                                                GunDefinition.ModuleDefinition module) {
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> {
            tag.putString(CONTENT_ID, id.toString());
            tag.putString(MODULE_ID, module.id());
            tag.putString(ATTACHMENT_ID, CreativeContentIndex.globalAttachmentId(id, module));
        });
        Identifier attachmentId = Identifier.tryParse(CreativeContentIndex.globalAttachmentId(id, module));
        stack.set(DataComponents.CUSTOM_NAME, localizedName(attachmentId, module.displayName()));
    }

    /** Convert names written by older versions; player-renamed items are left untouched. */
    public static void migrateLocalizedName(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return;
        Component current = stack.get(DataComponents.CUSTOM_NAME);
        if (current == null) return;
        Identifier id = contentId(stack);
        if (id == null) return;
        String moduleId = moduleId(stack);
        if (!moduleId.isBlank()) {
            GunDefinition gun = WeaponContentRegistry.get(id);
            GunDefinition.ModuleDefinition module = gun == null || gun.moduleTree() == null
                    ? null : gun.moduleTree().modules().get(moduleId);
            if (module != null && current.equals(Component.literal(module.displayName()))) {
                Identifier attachmentId = Identifier.tryParse(CreativeContentIndex.globalAttachmentId(id, module));
                stack.set(DataComponents.CUSTOM_NAME, localizedName(attachmentId, module.displayName()));
            }
            return;
        }
        GunDefinition gun = WeaponContentRegistry.get(id);
        if (gun != null) {
            if (current.equals(gun.displayName())) {
                stack.set(DataComponents.CUSTOM_NAME, localizedName(id, gun.displayName().getString()));
            }
            return;
        }
        AmmoDefinition ammo = AmmoContentRegistry.get(id);
        if (ammo != null && current.equals(Component.literal(ammo.displayName().getString()))) {
            stack.set(DataComponents.CUSTOM_NAME, localizedName(id, ammo.displayName().getString()));
        }
    }

    public static Identifier contentId(ItemStack stack) {
        return CONTENT_IDS.get().parse(data(stack).getStringOr(CONTENT_ID, ""));
    }

    public static String moduleId(ItemStack stack) {
        return data(stack).getStringOr(MODULE_ID, "");
    }

    public static String attachmentId(ItemStack stack) {
        CompoundTag tag = data(stack);
        String configured = tag.getStringOr(ATTACHMENT_ID, "");
        if (!configured.isBlank()) return configured;
        Identifier contentId = contentId(stack);
        String moduleId = tag.getStringOr(MODULE_ID, "");
        GunDefinition definition = contentId == null ? null : WeaponContentRegistry.get(contentId);
        GunDefinition.ModuleDefinition module = definition == null || definition.moduleTree() == null
                ? null : definition.moduleTree().modules().get(moduleId);
        return module == null ? "" : CreativeContentIndex.globalAttachmentId(contentId, module);
    }

    public static boolean matchesAttachment(ItemStack stack, Identifier targetContentId,
                                            GunDefinition.ModuleDefinition targetModule) {
        if (stack == null || stack.isEmpty() || targetModule == null) return false;
        String targetAttachmentId = CreativeContentIndex.globalAttachmentId(targetContentId, targetModule);
        String stackAttachmentId = attachmentId(stack);
        if (!stackAttachmentId.isBlank()) return targetAttachmentId.equalsIgnoreCase(stackAttachmentId);
        return targetContentId != null && targetContentId.equals(contentId(stack))
                && targetModule.id().equals(moduleId(stack));
    }

    public static boolean matchesContent(ItemStack stack, Identifier id) {
        return id != null && id.equals(contentId(stack));
    }

    public static Identifier loadedAmmoType(ItemStack stack) {
        return AMMO_IDS.get().parse(data(stack).getStringOr(LOADED_AMMO_ID, ""));
    }

    public static Identifier selectedAmmoType(ItemStack stack) {
        return AMMO_IDS.get().parse(data(stack).getStringOr(SELECTED_AMMO_ID, ""));
    }

    public static void setLoadedAmmoType(ItemStack stack, Identifier ammoId) {
        if (stack == null || stack.isEmpty() || ammoId == null) return;
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> {
            tag.putString(LOADED_AMMO_ID, ammoId.toString());
            tag.putString(SELECTED_AMMO_ID, ammoId.toString());
        });
    }

    public static void setSelectedAmmoType(ItemStack stack, Identifier ammoId) {
        if (stack == null || stack.isEmpty() || ammoId == null) return;
        CustomData.update(DataComponents.CUSTOM_DATA, stack,
                tag -> tag.putString(SELECTED_AMMO_ID, ammoId.toString()));
    }

    public static int capacity(ItemStack stack) {
        CompoundTag tag = data(stack);
        CompoundTag properties = tag.getCompoundOrEmpty(IGunModule.PROPERTIES_KEY);
        if (propertiesStale(stack, properties)) {
            recalculateProperties(stack, WeaponContentRegistry.get(contentId(stack)));
            tag = data(stack);
        }
        return Math.max(1, tag.getIntOr(CAPACITY, 0));
    }

    public static int ammo(ItemStack stack) {
        return Math.clamp(data(stack).getIntOr(AMMO, 0), 0, capacity(stack));
    }

    public static boolean dualWield(ItemStack stack) {
        GunDefinition definition = WeaponContentRegistry.get(contentId(stack));
        return definition != null && definition.dualWield();
    }

    public static int handAmmo(ItemStack stack, WeaponHand hand) {
        int total = ammo(stack);
        if (hand == WeaponHand.SINGLE || !dualWield(stack)) return total;
        int half = capacity(stack) / 2;
        CompoundTag tag = data(stack);
        int left = (tag.get("AmmoLeft") instanceof net.minecraft.nbt.IntTag) ? tag.getIntOr("AmmoLeft", 0) : (total + 1) / 2;
        left = Math.clamp(left, Math.max(0, total - half), Math.min(half, total));
        return hand == WeaponHand.LEFT ? left : total - left;
    }

    /** Both magazines and the aggregate are changed atomically. */
    public static void setDualAmmo(ItemStack stack, int left, int right) {
        int half = capacity(stack) / 2;
        int safeLeft = Math.clamp(left, 0, half), safeRight = Math.clamp(right, 0, half);
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> {
            tag.putInt("AmmoLeft", safeLeft);
            tag.putInt(AMMO, safeLeft + safeRight);
            tag.putBoolean(CHAMBER_LOADED, safeLeft + safeRight > 0);
            tag.putBoolean(CYCLE_REQUIRED, false);
            tag.putLong(CYCLE_READY_AT_MS, 0L);
            writeAmmoState(tag);
        });
    }

    public static void setHandAmmo(ItemStack stack, WeaponHand hand, int ammo) {
        if (hand == WeaponHand.SINGLE) { setAmmo(stack, ammo); return; }
        setDualAmmo(stack, hand == WeaponHand.LEFT ? ammo : handAmmo(stack, WeaponHand.LEFT),
                hand == WeaponHand.RIGHT ? ammo : handAmmo(stack, WeaponHand.RIGHT));
    }

    public static String reloadState(ItemStack stack) {
        return reloadState(stack, false);
    }

    /** Changing ammunition replaces both magazines even when one is already full. */
    public static String reloadState(ItemStack stack, boolean changingAmmo) {
        if (!dualWield(stack)) return ammo(stack) <= 0 ? "reload_empty" : "reload";
        int leftAmmo = handAmmo(stack, WeaponHand.LEFT), rightAmmo = handAmmo(stack, WeaponHand.RIGHT);
        int perHandCapacity = capacity(stack) / 2;
        if (!changingAmmo) {
            if (leftAmmo < perHandCapacity && rightAmmo == perHandCapacity)
                return leftAmmo == 0 ? "reload_empty_left" : "reload_left";
            if (rightAmmo < perHandCapacity && leftAmmo == perHandCapacity)
                return rightAmmo == 0 ? "reload_empty_right" : "reload_right";
        }
        boolean left = leftAmmo == 0;
        boolean right = rightAmmo == 0;
        return left && right ? "reload_empty" : left ? "reload_left_empty"
                : right ? "reload_right_empty" : "reload";
    }

    public static void setAmmo(ItemStack stack, int ammo) {
        int safeCapacity = capacity(stack);
        if (dualWield(stack)) {
            int total = Math.clamp(ammo, 0, safeCapacity);
            int left = handAmmo(stack, WeaponHand.LEFT), right = handAmmo(stack, WeaponHand.RIGHT);
            int change = total - left - right;
            // Reload tops up existing magazines; it never moves a remaining round to the other gun.
            int newLeft = Math.clamp(left + change, 0, safeCapacity / 2);
            setDualAmmo(stack, newLeft, total - newLeft);
            return;
        }
        CustomData.update(DataComponents.CUSTOM_DATA, stack,
                tag -> {
                    boolean chamberWasLoaded = (tag.get(CHAMBER_LOADED) instanceof net.minecraft.nbt.ByteTag)
                            ? tag.getBooleanOr(CHAMBER_LOADED, false)
                            : tag.getIntOr(AMMO, 0) > 0;
                    int safeAmmo = Math.clamp(ammo, 0, safeCapacity);
                    tag.putInt(AMMO, safeAmmo);
                    tag.putBoolean(CHAMBER_LOADED, chamberWasLoaded && safeAmmo > 0);
                    if (safeAmmo <= 0) {
                        tag.putBoolean(CYCLE_REQUIRED, false);
                        tag.putLong(CYCLE_READY_AT_MS, 0L);
                    }
                    writeAmmoState(tag);
                });
    }

    /** Missing chamber data on an existing loaded gun is treated as chambered for migration. */
    public static boolean chamberLoaded(ItemStack stack) {
        CompoundTag tag = data(stack);
        return (tag.get(CHAMBER_LOADED) instanceof net.minecraft.nbt.ByteTag)
                ? tag.getBooleanOr(CHAMBER_LOADED, false)
                : ammo(stack) > 0;
    }

    public static boolean cycleRequired(ItemStack stack) {
        return data(stack).getBooleanOr(CYCLE_REQUIRED, false);
    }

    public static void setChamberState(ItemStack stack, boolean chamberLoaded, boolean cycleRequired) {
        if (stack == null || stack.isEmpty()) return;
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> {
            tag.putBoolean(CHAMBER_LOADED, chamberLoaded && tag.getIntOr(AMMO, 0) > 0);
            tag.putBoolean(CYCLE_REQUIRED, cycleRequired);
            if (!cycleRequired) tag.putLong(CYCLE_READY_AT_MS, 0L);
            writeAmmoState(tag);
        });
    }

    public static long cycleReadyAtMs(ItemStack stack) {
        return Math.max(0L, data(stack).getLongOr(CYCLE_READY_AT_MS, 0L));
    }

    public static void setCycleReadyAtMs(ItemStack stack, long readyAtMs) {
        if (stack == null || stack.isEmpty()) return;
        CustomData.update(DataComponents.CUSTOM_DATA, stack,
                tag -> tag.putLong(CYCLE_READY_AT_MS, Math.max(0L, readyAtMs)));
    }

    public static int tubeAmmo(ItemStack stack) {
        return Math.max(0, ammo(stack) - (chamberLoaded(stack) ? 1 : 0));
    }

    public static FireMode mode(ItemStack stack) {
        int id = Math.clamp(data(stack).getIntOr(MODE, 0), 0, FireMode.values().length - 1);
        return FireMode.values()[id];
    }

    public static long transformationReadyAtMs(ItemStack stack) {
        return data(stack).getLongOr("gwo_transform_ready_at", 0L);
    }

    /** Change only the configured form; ammunition, identity and module instances survive. */
    public static void applyTransformation(ItemStack stack, Identifier targetId,
                                           GunDefinition target, long readyAtMs) {
        GunDefinition old = WeaponContentRegistry.get(contentId(stack));
        Identifier oldId = contentId(stack);
        CustomData.update(DataComponents.CUSTOM_DATA, stack,
                tag -> applyTransformationData(tag, targetId, target, readyAtMs));
        Component currentName = stack.get(DataComponents.CUSTOM_NAME);
        if (old != null && (old.displayName().equals(currentName)
                || localizedName(oldId, old.displayName().getString()).equals(currentName))) {
            stack.set(DataComponents.CUSTOM_NAME, localizedName(targetId, target.displayName().getString()));
        }
        stack.set(DataComponents.CUSTOM_MODEL_DATA,
                new net.minecraft.world.item.component.CustomModelData(java.util.List.of((float) target.modelData()), java.util.List.of(), java.util.List.of(), java.util.List.of()));
    }

    private static Component localizedName(Identifier id, String fallback) {
        if (id == null) return Component.literal(fallback);
        return Component.translatableWithFallback("item." + id.getNamespace() + "." + id.getPath(), fallback);
    }

    static void applyTransformationData(CompoundTag tag, Identifier targetId,
                                    GunDefinition target, long readyAtMs) {
        tag.putString(CONTENT_ID, targetId.toString());
        tag.putLong("gwo_transform_ready_at", readyAtMs);
        tag.putInt(MODE, target.fireModes().getFirst().ordinal());
        CompoundTag properties = GunProperties.recalculate(target,
                tag.getListOrEmpty(IGunModule.MODULES_KEY));
        tag.put(IGunModule.PROPERTIES_KEY, properties);
        applyDerivedProperties(tag, properties);
        refreshModuleStates(tag, target);
        notifyChanged(tag);
    }

    public static FireMode cycleMode(ItemStack stack, GunDefinition definition) {
        var modes = definition.fireModes();
        int current = modes.indexOf(mode(stack));
        FireMode next = modes.get((current + 1) % modes.size());
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> {
            tag.putInt(MODE, next.ordinal());
            states(tag).putString("fire_mode", next.name().toLowerCase(java.util.Locale.ROOT));
            notifyChanged(tag);
        });
        return next;
    }

    /** Missing state is deliberately treated as enabled for existing guns and content packs. */
    public static boolean laserEnabled(ItemStack stack) {
        CompoundTag tag = data(stack);
        return !(tag.get(LASER_ENABLED) instanceof net.minecraft.nbt.ByteTag) || tag.getBooleanOr(LASER_ENABLED, false);
    }

    public static void setLaserEnabled(ItemStack stack, boolean enabled) {
        if (stack == null || stack.isEmpty()) return;
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.putBoolean(LASER_ENABLED, enabled));
    }

    /** Persistent per-weapon selector used by the ADS tactical-stance toggle. */
    public static boolean tacticalStanceEnabled(ItemStack stack) {
        return stack != null && !stack.isEmpty() && data(stack).getBooleanOr(TACTICAL_STANCE_ENABLED, false);
    }

    public static void setTacticalStanceEnabled(ItemStack stack, boolean enabled) {
        writeTacticalStance(stack, enabled, true);
    }

    /** Applies the server response without manufacturing another local modification revision. */
    public static void applyAuthoritativeTacticalStance(ItemStack stack, boolean enabled) {
        writeTacticalStance(stack, enabled, false);
    }

    private static void writeTacticalStance(ItemStack stack, boolean enabled, boolean changed) {
        if (stack == null || stack.isEmpty()) return;
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> {
            tag.putBoolean(TACTICAL_STANCE_ENABLED, enabled);
            CompoundTag stateData = states(tag);
            stateData.putBoolean("tactical_stance", enabled);
            String rootNodeId = tag.getStringOr(IGunModule.ROOT_NODE_ID_KEY, "");
            if (!rootNodeId.isBlank()) {
                CompoundTag root = (stateData.get(rootNodeId) instanceof net.minecraft.nbt.CompoundTag)
                        ? stateData.getCompoundOrEmpty(rootNodeId) : new CompoundTag();
                root.putBoolean("tactical_stance", enabled);
                stateData.put(rootNodeId, root);
            }
            if (changed) notifyChanged(tag);
        });
    }

    public static int automaticInterval(ItemStack stack) {
        return Math.max(1, data(stack).getIntOr(AUTO_INTERVAL, 0));
    }

    public static int automaticIntervalMs(ItemStack stack, GunDefinition definition) {
        int value = data(stack).getIntOr(AUTO_INTERVAL_MS, 0);
        if (value > 0) return value;
        if (definition != null) return definition.automaticIntervalMs();
        return Math.max(1, automaticInterval(stack)) * 50;
    }

    private static CompoundTag data(ItemStack stack) {
        return stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
    }

    public static CompoundTag copyData(ItemStack stack) {
        return data(stack).copy();
    }

    public static void fullSyncFromServer(ItemStack stack, CompoundTag data) {
        CustomData.set(DataComponents.CUSTOM_DATA, stack, data.copy());
    }

    /** Applies a compact server acknowledgement without marking client-owned data as newly changed. */
    public static void applyAuthoritativeState(ItemStack stack, int ammo, int capacity,
                                               int modeOrdinal, int modifyId) {
        if (stack == null || stack.isEmpty()) return;
        applyAuthoritativeState(stack, ammo, capacity, modeOrdinal, modifyId,
                loadedAmmoType(stack), selectedAmmoType(stack));
    }

    /**
     * Applies one indivisible server snapshot. Ammo count and ammo type must be written in the
     * same CustomData update so render code can never observe a new count with the old type.
     */
    public static void applyAuthoritativeState(ItemStack stack, int ammo, int capacity,
                                               int modeOrdinal, int modifyId,
                                               Identifier loadedAmmoId,
                                               Identifier selectedAmmoId) {
        applyAuthoritativeState(stack, ammo, capacity, modeOrdinal, modifyId,
                loadedAmmoId, selectedAmmoId, chamberLoaded(stack), cycleRequired(stack));
    }

    public static void applyAuthoritativeState(ItemStack stack, int ammo, int capacity,
                                               int modeOrdinal, int modifyId,
                                               Identifier loadedAmmoId,
                                               Identifier selectedAmmoId,
                                               boolean chamberLoaded,
                                               boolean cycleRequired) {
        if (stack == null || stack.isEmpty() || ammo < 0 || capacity < 1) return;
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> {
            int safeCapacity = Math.max(1, capacity);
            int safeAmmo = Math.clamp(ammo, 0, safeCapacity);
            int safeMode = Math.clamp(modeOrdinal, 0, FireMode.values().length - 1);
            tag.putInt(CAPACITY, safeCapacity);
            tag.putInt(AMMO, safeAmmo);
            tag.putInt(MODE, safeMode);
            tag.putInt(IGunModule.MODIFY_ID_KEY, Math.max(0, modifyId));
            putOptionalResourceLocation(tag, LOADED_AMMO_ID, loadedAmmoId);
            putOptionalResourceLocation(tag, SELECTED_AMMO_ID, selectedAmmoId);
            tag.putBoolean(CHAMBER_LOADED, chamberLoaded && safeAmmo > 0);
            tag.putBoolean(CYCLE_REQUIRED, cycleRequired);
            if (!cycleRequired) tag.putLong(CYCLE_READY_AT_MS, 0L);
            CompoundTag states = states(tag);
            String rootNodeId = tag.getStringOr(IGunModule.ROOT_NODE_ID_KEY, "");
            CompoundTag root = !rootNodeId.isBlank() && (states.get(rootNodeId) instanceof net.minecraft.nbt.CompoundTag)
                    ? states.getCompoundOrEmpty(rootNodeId) : new CompoundTag();
            root.putInt("ammo", safeAmmo);
            root.putInt("capacity", safeCapacity);
            root.putString("fire_mode", FireMode.values()[safeMode].name().toLowerCase(java.util.Locale.ROOT));
            if (!rootNodeId.isBlank()) states.put(rootNodeId, root);
            states.putInt("ammo", safeAmmo);
            states.putInt("capacity", safeCapacity);
            states.putString("fire_mode", FireMode.values()[safeMode].name().toLowerCase(java.util.Locale.ROOT));
        });
    }

    private static void putOptionalResourceLocation(CompoundTag tag, String key, Identifier value) {
        if (value == null) tag.remove(key);
        else tag.putString(key, value.toString());
    }

    public static long dataDate(ItemStack stack) {
        return data(stack).getLongOr(IGunModule.MODULE_DATE_KEY, 0L);
    }

    public static void setDataDate(ItemStack stack, long date) {
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.putLong(IGunModule.MODULE_DATE_KEY, date));
    }

    public static String rootNodeId(ItemStack stack) {
        CompoundTag tag = data(stack);
        String value = tag.getStringOr(IGunModule.ROOT_NODE_ID_KEY, "");
        if (!value.isBlank()) return value;
        Identifier id = contentId(stack);
        return id == null ? "" : id.toString();
    }

    public static CompoundTag rootNodeTag(ItemStack stack) {
        return nodeStatesTag(stack, rootNodeId(stack));
    }

    public static CompoundTag nodeStatesTag(ItemStack stack, String nodeId) {
        return nodeStates(stack, nodeId).copy();
    }

    private static CompoundTag nodeStates(ItemStack stack, String nodeId) {
        CompoundTag states = data(stack).getCompoundOrEmpty(IGunModule.STATES_KEY);
        return !nodeId.isBlank() && (states.get(nodeId) instanceof net.minecraft.nbt.CompoundTag)
                ? states.getCompoundOrEmpty(nodeId) : states;
    }

    public static String usingSightId(ItemStack stack) {
        return nodeStates(stack, rootNodeId(stack)).getStringOr("using_sight", "");
    }

    public static String reticleNode(ItemStack stack) {
        return nodeStates(stack, rootNodeId(stack)).getStringOr("reticle_node", "");
    }

    public static float scopeRate(ItemStack stack) {
        CompoundTag root = nodeStates(stack, rootNodeId(stack));
        return root.contains("scope_rate") ? root.getFloatOr("scope_rate", 0F) : 1.0F;
    }

    public static float sightZoom(ItemStack stack) {
        return Math.max(1.0F, nodeStates(stack, rootNodeId(stack)).getFloatOr("sight_zoom", 0F));
    }

    public static String nodeStateString(ItemStack stack, String nodeId, String key) {
        return nodeStates(stack, nodeId).getStringOr(key, "");
    }

    public static ListTag modulesTag(ItemStack stack) {
        repairModuleData(stack);
        CompoundTag tag = data(stack);
        return tag.getListOrEmpty(IGunModule.MODULES_KEY).copy();
    }

    private static boolean propertiesStale(ItemStack stack, CompoundTag properties) {
        GunDefinition definition = WeaponContentRegistry.get(contentId(stack));
        return definition != null && (properties.getIntOr(GunProperties.PROPERTY_SCHEMA_KEY, 0)
                < GunProperties.PROPERTY_SCHEMA_VERSION || !properties.getString(
                com.sgr792.gwo.modular.GunPropertyRevision.KEY).equals(
                com.sgr792.gwo.modular.GunPropertyRevision.of(definition)));
    }

    /** Read one live property without copying the whole component or exposing its mutable tag. */
    public static float floatProperty(ItemStack stack, String key, float fallback) {
        CompoundTag properties = data(stack).getCompoundOrEmpty(IGunModule.PROPERTIES_KEY);
        if (propertiesStale(stack, properties)) {
            properties = recalculateProperties(stack, WeaponContentRegistry.get(contentId(stack)));
        }
        return properties.contains(key) ? properties.getFloatOr(key, 0F) : fallback;
    }

    public static CompoundTag propertiesTag(ItemStack stack) {
        CompoundTag properties = data(stack).getCompoundOrEmpty(IGunModule.PROPERTIES_KEY);
        if (propertiesStale(stack, properties)) {
            return recalculateProperties(stack, WeaponContentRegistry.get(contentId(stack)));
        }
        return properties.copy();
    }

    public static CompoundTag statesTag(ItemStack stack) {
        return data(stack).getCompoundOrEmpty(IGunModule.STATES_KEY).copy();
    }

    public static void setModulesTag(ItemStack stack, ListTag modules) {
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> {
            boolean modulesChanged = !tag.getListOrEmpty(IGunModule.MODULES_KEY).equals(modules);
            tag.put(IGunModule.MODULES_KEY, modules.copy());
            Identifier id = contentId(stack);
            GunDefinition definition = id == null ? null : com.sgr792.gwo.content.WeaponContentRegistry.get(id);
            if (definition != null) {
                CompoundTag properties = GunProperties.recalculate(definition, modules);
                tag.put(IGunModule.PROPERTIES_KEY, properties);
                applyDerivedProperties(tag, properties);
                refreshModuleStates(tag, definition);
            }
            if (modulesChanged) notifyModuleTreeChanged(tag);
            else notifyChanged(tag);
        });
    }

    public static void setModulesAndStatesTag(ItemStack stack, ListTag modules, CompoundTag states) {
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> {
            boolean modulesChanged = !tag.getListOrEmpty(IGunModule.MODULES_KEY).equals(modules);
            tag.put(IGunModule.MODULES_KEY, modules.copy());
            if (states != null) {
                tag.put(IGunModule.STATES_KEY, states.copy());
            }
            Identifier id = contentId(stack);
            GunDefinition definition = id == null ? null : com.sgr792.gwo.content.WeaponContentRegistry.get(id);
            if (definition != null) {
                CompoundTag properties = GunProperties.recalculate(definition, modules);
                tag.put(IGunModule.PROPERTIES_KEY, properties);
                applyDerivedProperties(tag, properties);
                refreshModuleStates(tag, definition);
            }
            if (modulesChanged) notifyModuleTreeChanged(tag);
            else notifyChanged(tag);
        });
    }

    public static void setPropertiesTag(ItemStack stack, CompoundTag properties) {
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> {
            tag.put(IGunModule.PROPERTIES_KEY, properties.copy());
            notifyChanged(tag);
        });
    }

    public static void setStatesTag(ItemStack stack, CompoundTag states) {
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> {
            tag.put(IGunModule.STATES_KEY, states.copy());
            notifyChanged(tag);
        });
    }

    public static String identityId(ItemStack stack) {
        CompoundTag tag = data(stack);
        String value = tag.getStringOr(IGunModule.IDENTITY_ID_KEY, "");
        return value.isBlank() ? rootNodeId(stack) : value;
    }

    public static void isolatePreviewIdentity(ItemStack stack) {
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> {
            String rootNodeId = tag.getStringOr(IGunModule.ROOT_NODE_ID_KEY, "");
            if (rootNodeId.isBlank()) {
                Identifier id = contentId(stack);
                rootNodeId = id == null ? "" : id.toString();
                if (!rootNodeId.isBlank()) {
                    tag.putString(IGunModule.ROOT_NODE_ID_KEY, rootNodeId);
                }
            }
            String baseIdentity = tag.getStringOr(IGunModule.IDENTITY_ID_KEY, "");
            if (baseIdentity.isBlank()) {
                baseIdentity = rootNodeId.isBlank() ? "preview" : rootNodeId;
            }
            tag.putString(IGunModule.IDENTITY_ID_KEY, baseIdentity + "#preview#" + UUID.randomUUID());
            tag.putInt(IGunModule.MODIFY_ID_KEY, 0);
        });
    }

    public static int modifyId(ItemStack stack) {
        return data(stack).getIntOr(IGunModule.MODIFY_ID_KEY, 0);
    }

    public static int moduleTreeRevision(ItemStack stack) {
        return Math.max(0, data(stack).getIntOr(IGunModule.MODULE_TREE_REVISION_KEY, 0));
    }

    public static void setModifyId(ItemStack stack, int modifyId) {
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> {
            tag.putInt(IGunModule.MODIFY_ID_KEY, modifyId);
            notifyChanged(tag);
        });
    }

    public static void notifyDataChanged(ItemStack stack) {
        CustomData.update(DataComponents.CUSTOM_DATA, stack, GunData::notifyChanged);
    }

    /**
     * Official invalidation entry for integrations that mutate the persisted module tree directly.
     * Ordinary ammo, animation, recoil, laser and aiming state must use {@link #notifyDataChanged(ItemStack)}.
     */
    public static void notifyModuleTreeChanged(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return;
        CustomData.update(DataComponents.CUSTOM_DATA, stack, GunData::notifyModuleTreeChanged);
    }

    public static boolean dataChanged(ItemStack stack) {
        return data(stack).getBooleanOr(IGunModule.DATA_CHANGED_KEY, false);
    }

    private static void ensureModuleData(CompoundTag tag, Identifier id, GunDefinition definition) {
        String rootNodeId = id.toString();
        tag.putString(IGunModule.ROOT_NODE_ID_KEY, rootNodeId);
        tag.putLong(IGunModule.MODULE_DATE_KEY, System.currentTimeMillis());
        if (!tag.contains(IGunModule.IDENTITY_ID_KEY)) {
            tag.putString(IGunModule.IDENTITY_ID_KEY, rootNodeId + "#" + UUID.randomUUID());
        }
        if (!tag.contains(IGunModule.MODIFY_ID_KEY)) {
            tag.putInt(IGunModule.MODIFY_ID_KEY, 0);
        }
        if (!(tag.get(IGunModule.MODULE_TREE_REVISION_KEY) instanceof net.minecraft.nbt.IntTag)) {
            tag.putInt(IGunModule.MODULE_TREE_REVISION_KEY, 0);
        }
        if (!(tag.get(IGunModule.MODULES_KEY) instanceof net.minecraft.nbt.ListTag)) {
            ListTag modules = new ListTag();
            modules.add(new ModuleTree.Unit(0, rootNodeId, id.toString(), "", "ROOT",
                    "gun", "", 0.0F, false, new CompoundTag()).toTag());
            final int[] order = {1};
            definition.moduleTree().modules().values().stream()
                    .filter(GunDefinition.ModuleDefinition::defaultInstalled)
                    .forEach(module -> {
                modules.add(new ModuleTree.Unit(order[0]++, rootNodeId + "/" + module.id(), module.id(),
                        rootNodeId, module.slot() == null ? "" : module.slot(),
                        module.type() == null || module.type().isBlank() ? "attachment" : module.type(),
                        module.anchorNode() == null ? "" : module.anchorNode(),
                        0.0F, false, new CompoundTag()).toTag());
            });
            tag.put(IGunModule.MODULES_KEY, modules);
            tag.putInt(IGunModule.MODULE_TREE_REVISION_KEY, 1);
        }
        repairModuleData(tag, definition, rootNodeId);
        CompoundTag properties = GunProperties.recalculate(definition,
                tag.getListOrEmpty(IGunModule.MODULES_KEY));
        tag.put(IGunModule.PROPERTIES_KEY, properties);
        applyDerivedProperties(tag, properties);
        CompoundTag states = states(tag);
        CompoundTag root = (states.get(rootNodeId) instanceof net.minecraft.nbt.CompoundTag) ? states.getCompoundOrEmpty(rootNodeId) : new CompoundTag();
        root.putString("node_id", rootNodeId);
        root.putString("module_id", id.toString());
        root.putString("using_sight", root.getStringOr("using_sight", "").isBlank() ? IGunModule.NONE : root.getStringOr("using_sight", ""));
        root.putString("using_ammo_source", root.getStringOr("using_ammo_source", "").isBlank() ? rootNodeId : root.getStringOr("using_ammo_source", ""));
        root.putString("left_arm_hold", root.getStringOr("left_arm_hold", "").isBlank() ? rootNodeId : root.getStringOr("left_arm_hold", ""));
        root.putString("right_arm_hold", root.getStringOr("right_arm_hold", "").isBlank() ? rootNodeId : root.getStringOr("right_arm_hold", ""));
        root.putString("fire_mode", definition.fireModes().getFirst().name().toLowerCase(java.util.Locale.ROOT));
        root.putBoolean("stuck", false);
        root.remove("sight_zoom");
        root.remove("scope_rate");
        root.remove("ads_z_compensation");
        root.remove("reticle_node");
        states.put(rootNodeId, root);
        for (Tag moduleTag : tag.getListOrEmpty(IGunModule.MODULES_KEY)) {
            CompoundTag unit = (CompoundTag) moduleTag;
            String nodeId = unit.getStringOr(ModuleTree.NODE_ID, "");
            CompoundTag node = (states.get(nodeId) instanceof net.minecraft.nbt.CompoundTag)
                    ? states.getCompoundOrEmpty(nodeId) : new CompoundTag();
            node.putString("node_id", nodeId);
            node.putString("module_id", unit.getStringOr(ModuleTree.MODULE_ID, ""));
            applyModuleStates(definition, root, unit, node);
            states.put(nodeId, node);
        }
        mirrorRootState(tag);
        writeAmmoState(tag);
    }

    /** Upgrade a legacy stack without materializing a copy of the full module list. */
    public static void repairModuleData(ItemStack stack) {
        Identifier id = contentId(stack);
        if (id == null) return;
        GunDefinition definition = com.sgr792.gwo.content.WeaponContentRegistry.get(id);
        if (definition == null) return;
        CompoundTag current = data(stack);
        String currentRootNodeId = current.getStringOr(IGunModule.ROOT_NODE_ID_KEY, "");
        if (currentRootNodeId.isBlank()) currentRootNodeId = id.toString();
        if (!(current.get(IGunModule.MODULES_KEY) instanceof net.minecraft.nbt.ListTag)) return;
        ListTag currentModules = current.getListOrEmpty(IGunModule.MODULES_KEY);
        ModuleRepairCache repairs = MODULE_REPAIRS.get();
        if (repairs.matches(stack, definition, currentRootNodeId, currentModules)) return;
        List<ModuleTree.Unit> before = ModuleTree.read(currentModules);
        List<ModuleTree.Unit> repaired = ModuleTreeEditor.repairDefaultModules(before,
                definition.moduleTree().modules(), currentRootNodeId);
        if (sameModuleTree(before, repaired)) {
            repairs.remember(stack, definition, currentRootNodeId, currentModules);
            return;
        }
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> {
            String rootNodeId = tag.getStringOr(IGunModule.ROOT_NODE_ID_KEY, "");
            if (rootNodeId.isBlank()) {
                rootNodeId = id.toString();
                tag.putString(IGunModule.ROOT_NODE_ID_KEY, rootNodeId);
            }
            repairModuleData(tag, definition, rootNodeId);
        });
        CompoundTag updated = data(stack);
        repairs.remember(stack, definition, updated.getStringOr(IGunModule.ROOT_NODE_ID_KEY, ""),
                updated.getListOrEmpty(IGunModule.MODULES_KEY));
    }

    private static void repairModuleData(CompoundTag tag, GunDefinition definition, String rootNodeId) {
        if (definition == null || rootNodeId == null || rootNodeId.isBlank()
                || !(tag.get(IGunModule.MODULES_KEY) instanceof net.minecraft.nbt.ListTag)) {
            return;
        }
        List<ModuleTree.Unit> before = ModuleTree.read(tag.getListOrEmpty(IGunModule.MODULES_KEY));
        List<ModuleTree.Unit> repaired = ModuleTreeEditor.repairDefaultModules(before,
                definition.moduleTree().modules(), rootNodeId);
        if (sameModuleTree(before, repaired)) {
            return;
        }
        CompoundTag migratedStates = ModuleTreeEditor.migrateStates(states(tag), before, repaired);
        tag.put(IGunModule.MODULES_KEY, ModuleTree.write(repaired));
        tag.put(IGunModule.STATES_KEY, migratedStates);
        notifyModuleTreeChanged(tag);
    }

    private static boolean sameModuleTree(List<ModuleTree.Unit> left, List<ModuleTree.Unit> right) {
        if (left.size() != right.size()) return false;
        for (int i = 0; i < left.size(); i++) {
            ModuleTree.Unit a = left.get(i);
            ModuleTree.Unit b = right.get(i);
            if (!a.nodeId().equals(b.nodeId())
                    || !a.parentId().equals(b.parentId())
                    || !a.moduleId().equals(b.moduleId())
                    || !a.slotName().equals(b.slotName())) {
                return false;
            }
        }
        return true;
    }

    private static CompoundTag states(CompoundTag tag) {
        if (!(tag.get(IGunModule.STATES_KEY) instanceof net.minecraft.nbt.CompoundTag)) {
            tag.put(IGunModule.STATES_KEY, new CompoundTag());
        }
        return tag.getCompoundOrEmpty(IGunModule.STATES_KEY);
    }

    private static void applyModuleStates(GunDefinition definition, CompoundTag root,
                                          CompoundTag unit, CompoundTag node) {
        if (definition == null || unit == null || node == null) return;
        String moduleId = unit.getStringOr(ModuleTree.MODULE_ID, "");
        GunDefinition.ModuleDefinition module = definition.moduleTree().modules().get(moduleId);
        if (module == null) return;
        module.states().forEach(node::putString);
        String slot = unit.getStringOr(ModuleTree.SLOT_NAME, "");
        boolean sight = "sight".equalsIgnoreCase(slot);
        if (sight && (booleanState(module, "use_as_sight", false) || booleanState(module, "default_sight", false))) {
            String nodeId = unit.getStringOr(ModuleTree.NODE_ID, "");
            if (!nodeId.isBlank()) root.putString("using_sight", nodeId);
            putFloatState(root, module, "sight_zoom");
            putFloatState(root, module, "scope_rate");
            putFloatState(root, module, "ads_z_compensation");
            putStringState(root, module, "reticle_node");
        }
    }

    private static void refreshModuleStates(CompoundTag tag, GunDefinition definition) {
        if (definition == null) return;
        String rootNodeId = tag.getStringOr(IGunModule.ROOT_NODE_ID_KEY, "");
        if (rootNodeId.isBlank()) return;
        CompoundTag states = states(tag);
        CompoundTag root = (states.get(rootNodeId) instanceof net.minecraft.nbt.CompoundTag)
                ? states.getCompoundOrEmpty(rootNodeId) : new CompoundTag();
        root.putString("node_id", rootNodeId);
        root.putString("module_id", tag.getStringOr(CONTENT_ID, ""));
        if (root.getStringOr("using_sight", "").isBlank()) root.putString("using_sight", IGunModule.NONE);
        if (root.getStringOr("using_ammo_source", "").isBlank()) root.putString("using_ammo_source", rootNodeId);
        if (root.getStringOr("left_arm_hold", "").isBlank()) root.putString("left_arm_hold", rootNodeId);
        if (root.getStringOr("right_arm_hold", "").isBlank()) root.putString("right_arm_hold", rootNodeId);
        root.remove("sight_zoom");
        root.remove("scope_rate");
        root.remove("ads_z_compensation");
        root.remove("reticle_node");
        states.put(rootNodeId, root);
        Set<String> installedNodes = new HashSet<>();
        installedNodes.add(rootNodeId);
        for (Tag moduleTag : tag.getListOrEmpty(IGunModule.MODULES_KEY)) {
            CompoundTag unit = (CompoundTag) moduleTag;
            String nodeId = unit.getStringOr(ModuleTree.NODE_ID, "");
            installedNodes.add(nodeId);
            CompoundTag node = (states.get(nodeId) instanceof net.minecraft.nbt.CompoundTag)
                    ? states.getCompoundOrEmpty(nodeId) : new CompoundTag();
            node.putString("node_id", nodeId);
            node.putString("module_id", unit.getStringOr(ModuleTree.MODULE_ID, ""));
            applyModuleStates(definition, root, unit, node);
            states.put(nodeId, node);
        }
        resetMissingNodeReference(root, "using_sight", IGunModule.NONE, installedNodes);
        resetMissingNodeReference(root, "using_ammo_source", rootNodeId, installedNodes);
        resetMissingNodeReference(root, "left_arm_hold", rootNodeId, installedNodes);
        resetMissingNodeReference(root, "right_arm_hold", rootNodeId, installedNodes);
        mirrorRootState(tag);
        writeAmmoState(tag);
    }

    private static void resetMissingNodeReference(CompoundTag root, String key, String fallback,
                                                  Set<String> installedNodes) {
        String value = root.getStringOr(key, "");
        if (value.isBlank() || IGunModule.NONE.equals(value)) return;
        if (!installedNodes.contains(value)) {
            root.putString(key, fallback);
        }
    }

    private static boolean booleanState(GunDefinition.ModuleDefinition module, String key, boolean fallback) {
        String value = module.states().get(key);
        return value == null || value.isBlank() ? fallback : Boolean.parseBoolean(value);
    }

    private static void putFloatState(CompoundTag target, GunDefinition.ModuleDefinition module, String key) {
        String value = module.states().get(key);
        if (value == null || value.isBlank()) return;
        try {
            target.putFloat(key, Float.parseFloat(value));
        } catch (NumberFormatException ignored) {
        }
    }

    private static void putStringState(CompoundTag target, GunDefinition.ModuleDefinition module, String key) {
        String value = module.states().get(key);
        if (value == null || value.isBlank()) return;
        target.putString(key, value);
    }

    private static void writeAmmoState(CompoundTag tag) {
        CompoundTag states = states(tag);
        String rootNodeId = tag.getStringOr(IGunModule.ROOT_NODE_ID_KEY, "");
        CompoundTag root = (states.get(rootNodeId) instanceof net.minecraft.nbt.CompoundTag)
                ? states.getCompoundOrEmpty(rootNodeId) : new CompoundTag();
        int ammo = Math.clamp(tag.getIntOr(AMMO, 0), 0, Math.max(1, tag.getIntOr(CAPACITY, 0)));
        int capacity = Math.max(1, tag.getIntOr(CAPACITY, 0));
        root.putInt("ammo", ammo);
        root.putInt("capacity", capacity);
        states.put(rootNodeId, root);
        states.putInt("ammo", ammo);
        states.putInt("capacity", capacity);
        notifyChanged(tag);
    }

    public static CompoundTag recalculateProperties(ItemStack stack, GunDefinition definition) {
        CompoundTag properties = GunProperties.recalculate(definition, modulesTag(stack));
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> {
            tag.put(IGunModule.PROPERTIES_KEY, properties.copy());
            applyDerivedProperties(tag, properties);
            notifyChanged(tag);
        });
        return properties;
    }

    private static void applyDerivedProperties(CompoundTag tag, CompoundTag properties) {
        if (properties == null || properties.isEmpty()) return;
        if (properties.contains("capacity")) {
            int capacity = Math.max(1, Math.round(properties.getFloatOr("capacity", 0F)));
            tag.putInt(CAPACITY, capacity);
            tag.putInt(AMMO, Math.clamp(tag.getIntOr(AMMO, 0), 0, capacity));
            if (tag.getIntOr(AMMO, 0) <= 0) {
                tag.putBoolean(CHAMBER_LOADED, false);
                tag.putBoolean(CYCLE_REQUIRED, false);
                tag.putLong(CYCLE_READY_AT_MS, 0L);
            }
            writeAmmoState(tag);
        }
    }

    private static void mirrorRootState(CompoundTag tag) {
        CompoundTag states = states(tag);
        String rootNodeId = tag.getStringOr(IGunModule.ROOT_NODE_ID_KEY, "");
        if (rootNodeId.isBlank() || !(states.get(rootNodeId) instanceof net.minecraft.nbt.CompoundTag)) return;
        CompoundTag root = states.getCompoundOrEmpty(rootNodeId);
        for (String key : root.keySet()) {
            Tag value = root.get(key);
            if (value != null) {
                states.put(key, value.copy());
            }
        }
    }

    private static void notifyChanged(CompoundTag tag) {
        tag.putBoolean(IGunModule.DATA_CHANGED_KEY, true);
        tag.putInt(IGunModule.MODIFY_ID_KEY, tag.getIntOr(IGunModule.MODIFY_ID_KEY, 0) + 1);
    }

    private static void notifyModuleTreeChanged(CompoundTag tag) {
        tag.putInt(IGunModule.MODULE_TREE_REVISION_KEY,
                Math.max(0, tag.getIntOr(IGunModule.MODULE_TREE_REVISION_KEY, 0)) + 1);
        notifyChanged(tag);
    }
}
