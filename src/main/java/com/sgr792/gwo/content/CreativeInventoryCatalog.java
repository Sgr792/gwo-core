package com.sgr792.gwo.content;

import com.sgr792.gwo.GwoMod;
import com.sgr792.gwo.item.GunData;
import java.util.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

/** A screen-local view of the vanilla tab stacks. Filtering never changes stack data. */
public final class CreativeInventoryCatalog {
    public static final String CORE_PACK = "@gwo";
    public static final List<String> GUN_TYPES = List.of("assault_rifle", "battle_rifle", "submachine_gun",
            "shotgun", "light_machine_gun", "marksman_rifle", "sniper_rifle", "pistol", "launcher");
    public static final List<String> PART_TYPES = List.of("sight", "muzzle", "underbarrel", "barrel",
            "laser", "stock", "rear_grip", "magazine");

    public enum Category { ALL, GUNS, MELEE, ATTACHMENTS, AMMO, COSMETICS, OTHER }

    public record Selection(Category category, String subtype, String pack, String query) {
        public static Selection all() { return new Selection(Category.ALL, "", "", ""); }
    }

    public record Metadata(String id, String name, Category category, String subtype,
                           Set<String> packs, int sort, Set<String> tags) {
        public Metadata {
            packs = Set.copyOf(packs);
            tags = Set.copyOf(tags);
        }
    }

    public record Entry(ItemStack stack, Metadata metadata) {}
    private record IndexedEntry(Entry entry, String firstPack, String text, List<String> tags) {
        IndexedEntry(Entry entry) {
            this(entry, entry.metadata.packs.isEmpty() ? "" : Collections.min(entry.metadata.packs),
                    (entry.metadata.name + " " + entry.metadata.id + " " + String.join(" ", entry.metadata.packs))
                            .toLowerCase(Locale.ROOT),
                    entry.metadata.tags.stream().map(tag -> tag.toLowerCase(Locale.ROOT)).toList());
        }
    }

    private final List<IndexedEntry> entries;
    private final List<String> packs;

    public CreativeInventoryCatalog(List<Entry> entries) {
        this.entries = entries.stream().map(IndexedEntry::new).sorted(Comparator
                .comparingInt((IndexedEntry e) -> e.entry.metadata.category.ordinal())
                .thenComparingInt(e -> subtypeOrder(e.entry.metadata))
                .thenComparing(IndexedEntry::firstPack)
                .thenComparingInt(e -> e.entry.metadata.sort)
                .thenComparing(e -> e.entry.metadata.id)).toList();
        this.packs = entries.stream().flatMap(e -> e.metadata.packs.stream()).distinct().sorted().toList();
    }

    public static CreativeInventoryCatalog from(Collection<ItemStack> stacks) {
        // Shared attachments retain every pack that offers them, not just the chosen icon donor.
        Map<String, Set<String>> attachmentPacks = new HashMap<>();
        WeaponContentRegistry.definitions().forEach((id, def) -> {
            if (def.moduleTree() == null) return;
            for (var module : def.moduleTree().modules().values()) {
                if (module.defaultInstalled() || module.embedded() || module.creativeHidden()) continue;
                attachmentPacks.computeIfAbsent(CreativeContentIndex.globalAttachmentId(id, module),
                        key -> new TreeSet<>()).add(source(ExternalContentPacks.weaponSource(id), id));
            }
        });
        List<Entry> entries = new ArrayList<>();
        for (ItemStack stack : stacks) {
            Identifier id = GunData.contentId(stack);
            String identity = id == null ? BuiltInRegistries.ITEM.getKey(stack.getItem()).toString() : id.toString();
            Category category = Category.OTHER;
            String subtype = "";
            int sort = 0;
            Set<String> packs = Set.of(CORE_PACK);
            if (stack.is(GwoMod.AMMO.get()) && id != null) {
                category = Category.AMMO;
                packs = Set.of(source(ExternalContentPacks.ammoSource(id), id));
            } else if (stack.is(GwoMod.ATTACHMENT.get()) && id != null) {
                GunDefinition def = WeaponContentRegistry.get(id);
                var module = def == null || def.moduleTree() == null ? null
                        : def.moduleTree().modules().get(GunData.moduleId(stack));
                identity = GunData.attachmentId(stack);
                subtype = CreativeContentIndex.attachmentCategory(module);
                category = "cosmetic".equals(subtype) ? Category.COSMETICS : Category.ATTACHMENTS;
                sort = module == null ? 0 : module.creativeSort();
                packs = attachmentPacks.getOrDefault(identity,
                        Set.of(source(ExternalContentPacks.weaponSource(id), id)));
            } else if (id != null && WeaponContentRegistry.get(id) != null) {
                GunDefinition def = WeaponContentRegistry.get(id);
                category = def.isMeleeWeapon() ? Category.MELEE : Category.GUNS;
                subtype = CreativeContentIndex.gunCategory(def.creativeCategory());
                sort = def.creativeSort();
                packs = Set.of(source(ExternalContentPacks.weaponSource(id), id));
            }
            Set<String> tags = new HashSet<>();
            stack.typeHolder().tags().forEach(tag -> tags.add(tag.location().toString()));
            entries.add(new Entry(stack, new Metadata(identity, stack.getHoverName().getString(),
                    category, subtype, packs, sort, tags)));
        }
        return new CreativeInventoryCatalog(entries);
    }

    private static String source(String source, Identifier id) {
        return source == null || source.isBlank() ? id.getNamespace() : source;
    }

    public List<Entry> filter(Selection selection) {
        Search search = Search.of(selection);
        return entries.stream().filter(search::matches).map(IndexedEntry::entry).toList();
    }

    public List<String> packs() {
        return packs;
    }

    public static boolean matches(Metadata entry, Selection selection) {
        return Search.of(selection).matches(new IndexedEntry(new Entry(null, entry)));
    }

    private record Search(Selection selection, String tag, String[] words) {
        static Search of(Selection selection) {
            String query = selection.query.strip().toLowerCase(Locale.ROOT);
            if (query.startsWith("#")) return new Search(selection, query.substring(1), null);
            return new Search(selection, null, query.isEmpty() ? new String[0] : query.split("\\s+"));
        }

        boolean matches(IndexedEntry indexed) {
            Metadata entry = indexed.entry.metadata;
            if (selection.category != Category.ALL && entry.category != selection.category) return false;
            if (!selection.subtype.isEmpty() && !entry.subtype.equals(selection.subtype)) return false;
            if (!selection.pack.isEmpty() && !entry.packs.contains(selection.pack)) return false;
            if (tag != null) {
                for (String value : indexed.tags) if (value.contains(tag)) return true;
                return false;
            }
            for (String word : words) if (!indexed.text.contains(word)) return false;
            return true;
        }
    }

    private static int subtypeOrder(Metadata data) {
        List<String> types = data.category == Category.GUNS ? GUN_TYPES : PART_TYPES;
        return Math.max(0, types.indexOf(data.subtype));
    }
}
