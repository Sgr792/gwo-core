package com.sgr792.gwo.content;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.minecraft.resources.Identifier;

/**
 * Immutable creative-inventory view over content-pack guns and attachments.
 *
 * <p>The index is rebuilt only when the gun definition map instance changes. Attachment entries
 * are globally de-duplicated by {@code creative_id}; the selected representative still carries
 * its source gun/module pair so its icon can be rendered without loading a second asset model.</p>
 */
public final class CreativeContentIndex {
    private static volatile Map<Identifier, GunDefinition> indexedDefinitions = Map.of();
    private static volatile Snapshot snapshot = Snapshot.empty();

    private CreativeContentIndex() {
    }

    public static Snapshot current() {
        Map<Identifier, GunDefinition> definitions = WeaponContentRegistry.definitions();
        if (definitions == indexedDefinitions) return snapshot;
        synchronized (CreativeContentIndex.class) {
            if (definitions != indexedDefinitions) {
                snapshot = build(definitions);
                indexedDefinitions = definitions;
            }
            return snapshot;
        }
    }

    static Snapshot build(Map<Identifier, GunDefinition> definitions) {
        List<GunEntry> guns = new ArrayList<>();
        Map<String, AttachmentEntry> attachments = new LinkedHashMap<>();
        definitions.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .forEach(entry -> collect(entry.getKey(), entry.getValue(), guns, attachments));
        guns.sort(Comparator.comparingInt(GunEntry::sort)
                .thenComparing(entry -> entry.definition().displayName().getString(), String.CASE_INSENSITIVE_ORDER)
                .thenComparing(entry -> entry.contentId().toString()));
        List<AttachmentEntry> attachmentList = new ArrayList<>(attachments.values());
        attachmentList.sort(Comparator.comparingInt(AttachmentEntry::sort)
                .thenComparing(AttachmentEntry::displayName, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(AttachmentEntry::globalId));
        return new Snapshot(List.copyOf(guns), List.copyOf(attachmentList));
    }

    private static void collect(Identifier contentId, GunDefinition definition, List<GunEntry> guns,
                                Map<String, AttachmentEntry> attachments) {
        if (definition == null) return;
        if (!definition.creativeHidden()) {
            guns.add(new GunEntry(contentId, definition, gunCategory(definition.creativeCategory()),
                    definition.creativeSort()));
        }
        if (definition.moduleTree() == null) return;
        definition.moduleTree().modules().values().stream()
                .sorted(Comparator.comparing(GunDefinition.ModuleDefinition::id))
                .filter(module -> !module.defaultInstalled())
                .filter(module -> !module.embedded())
                .filter(module -> !module.creativeHidden())
                .forEach(module -> {
                    String category = attachmentCategory(module);
                    if (category.isBlank()) return;
                    String globalId = globalAttachmentId(contentId, module);
                    AttachmentEntry candidate = new AttachmentEntry(globalId, contentId, module, category,
                            module.creativeSort());
                    attachments.merge(globalId, candidate, CreativeContentIndex::preferred);
                });
    }

    private static AttachmentEntry preferred(AttachmentEntry first, AttachmentEntry second) {
        Comparator<AttachmentEntry> order = Comparator.comparingInt(AttachmentEntry::sort)
                .thenComparing(AttachmentEntry::displayName, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(entry -> entry.contentId().toString())
                .thenComparing(entry -> entry.module().id());
        return order.compare(first, second) <= 0 ? first : second;
    }

    public static String globalAttachmentId(Identifier contentId,
                                            GunDefinition.ModuleDefinition module) {
        String configured = module == null ? "" : safe(module.creativeId());
        if (!configured.isBlank()) return configured.toLowerCase(Locale.ROOT);
        String namespace = contentId == null ? "gwo" : contentId.getNamespace();
        String moduleId = module == null ? "unknown" : safe(module.id());
        return (namespace + ":" + moduleId).toLowerCase(Locale.ROOT);
    }

    public static String gunCategory(String configured) {
        return switch (safe(configured).toLowerCase(Locale.ROOT)) {
            case "assault_rifle", "assault", "ar", "rifle" -> "assault_rifle";
            case "battle_rifle", "battle" -> "battle_rifle";
            case "smg", "submachine_gun", "submachinegun", "compact" -> "submachine_gun";
            case "rpg", "launcher", "rocket_launcher", "grenade_launcher" -> "launcher";
            case "shotgun" -> "shotgun";
            case "mg", "lmg", "light_machine_gun", "machine_gun", "machinegun" -> "light_machine_gun";
            case "marksman", "marksman_rifle", "dmr" -> "marksman_rifle";
            case "sniper", "sniper_rifle" -> "sniper_rifle";
            case "pistol", "handgun", "revolver" -> "pistol";
            case "melee", "melee_weapon", "knife" -> "melee";
            default -> "assault_rifle";
        };
    }

    public static String attachmentCategory(GunDefinition.ModuleDefinition module) {
        if (module == null) return "";
        String value = safe(module.slot()).isBlank() ? safe(module.type()) : safe(module.slot());
        return switch (AttachmentSlot.canonical(value)) {
            case "muzzle" -> "muzzle";
            case "handguard", "underbarrel", "grip" -> "underbarrel";
            case "barrel" -> "barrel";
            case "laser" -> "laser";
            case "sight", "scope", "optic" -> "sight";
            case "stock", "comb" -> "stock";
            case "rear_grip", "reargrip" -> "rear_grip";
            case "magazine", "extended_mag", "mag" -> "magazine";
            case AttachmentSlot.COSMETIC -> AttachmentSlot.COSMETIC;
            default -> "";
        };
    }

    private static String safe(String value) {
        return value == null ? "" : value.trim();
    }

    public record Snapshot(List<GunEntry> guns, List<AttachmentEntry> attachments) {
        private static Snapshot empty() {
            return new Snapshot(List.of(), List.of());
        }

        public List<GunEntry> guns(String category) {
            String normalized = gunCategory(category);
            return guns.stream().filter(entry -> entry.category().equals(normalized)).toList();
        }

        public List<AttachmentEntry> attachments(String category) {
            String normalized = category == null ? "" : category.toLowerCase(Locale.ROOT);
            return attachments.stream().filter(entry -> entry.category().equals(normalized)).toList();
        }
    }

    public record GunEntry(Identifier contentId, GunDefinition definition, String category, int sort) {
    }

    public record AttachmentEntry(String globalId, Identifier contentId,
                                  GunDefinition.ModuleDefinition module, String category, int sort) {
        public String displayName() {
            return module.displayName();
        }
    }
}
