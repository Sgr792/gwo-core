package com.sgr792.gwo.content;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.mojang.logging.LogUtils;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackSelectionConfig;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.repository.FolderRepositorySource;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.world.level.validation.DirectoryValidator;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.event.AddPackFindersEvent;
import org.slf4j.Logger;

public final class ExternalContentPacks {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Gson GSON = new Gson();
    private static final String FOLDER_NAME = "gwo";
    private static final String README_NAME = "README.txt";
    private static final long MAX_ZIP_ENTRY_BYTES = 512L * 1024L * 1024L;
    private static final long MAX_ZIP_TEXT_BYTES = 16L * 1024L * 1024L;
    private static final int MAX_ZIP_ENTRIES = 10_000;
    private static final PackSelectionConfig ALWAYS_ENABLED =
            new PackSelectionConfig(true, Pack.Position.TOP, false);

    private static volatile Map<Identifier, String> weaponSources = Map.of();
    private static volatile Map<Identifier, String> ammoSources = Map.of();

    public static String weaponSource(Identifier id) {
        return id == null ? null : weaponSources.get(id);
    }

    public static String ammoSource(Identifier id) {
        return id == null ? null : ammoSources.get(id);
    }

    /** Call before a resource reload, not once per individual pack or resource. */
    public static void invalidateResourceCaches() {
        try { com.sgr792.gwo.content.portable.PortableArchiveCache.shared().invalidate(); }
        catch (IOException exception) { LOGGER.error("Failed to close cached portable content packs", exception); }
    }

    /** User-initiated full retry starts a fresh report before Minecraft opens the new packs. */
    public static void beginResourceReload() {
        ContentPackDiagnostics.clear();
        invalidateResourceCaches();
    }

    private ExternalContentPacks() {}

    public static Path folder() {
        return FMLPaths.GAMEDIR.get().resolve(FOLDER_NAME);
    }

    public static void initializeFolder() {
        try {
            Files.createDirectories(folder());
            LOGGER.info("gwo content-pack folder: {}", folder().toAbsolutePath().normalize());
            Path readme = folder().resolve(README_NAME);
            if (Files.notExists(readme)) {
                Files.writeString(readme, """
                        Guns Workshop Origins content packs

                        Put folder or .zip content packs in this folder.
                        A .zip pack must contain pack.mcmeta, weapons, bullets, and assets at its root.
                        Firearm definitions live in weapons/firearms/*.json.
                        Melee weapon definitions live in weapons/melee/*.json.
                        Ammunition definitions live in bullets/*.json.
                        Gameplay, model, texture, animation, and display settings can live in one gun JSON file.
                        pack.mcmeta is generated automatically when missing.

                        Author: Sgr792
                        """, StandardCharsets.UTF_8);
            } else {
                String existing = Files.readString(readme, StandardCharsets.UTF_8);
                String updated = existing.replace(
                        "Put folder, .zip, or signed encrypted .gwopack content packs in this folder.",
                        "Put folder or .zip content packs in this folder.")
                        .replace("Put folder, .zip, or official .gwoc media packs in this folder.",
                                "Put folder or .zip content packs in this folder.")
                        .replace("A .gwopack must be created with the official gwopack-tool.\n", "");
                if (!existing.equals(updated)) Files.writeString(readme, updated, StandardCharsets.UTF_8);
            }
            var index = scan(discoverPackPaths(), Set.of(Section.WEAPONS, Section.AMMO));
            installSources(index.weaponSources, index.ammoSources);
            WeaponContentRegistry.installBootstrapDefinitions(index.weapons);
            AmmoContentRegistry.installBootstrapDefinitions(index.ammo);
        } catch (IOException exception) {
            LOGGER.error("Failed to create gwo content-pack folder", exception);
        }
    }

    private enum Section { WEAPONS, AMMO, RECIPES }

    static final class PackIndex {
        final Map<Identifier, WeaponDefinition> weapons = new HashMap<>();
        final Map<Identifier, AmmoDefinition> ammo = new HashMap<>();
        final Map<String, JsonObject> recipes = new LinkedHashMap<>();
        final Map<Identifier, String> weaponSources = new HashMap<>();
        final Map<Identifier, String> ammoSources = new HashMap<>();
    }

    static PackIndex scanAll() throws IOException {
        return scan(discoverPackPaths(), java.util.EnumSet.allOf(Section.class));
    }

    public static Map<Identifier, WeaponDefinition> scanDefinitions() throws IOException {
        var index = scan(discoverPackPaths(), Set.of(Section.WEAPONS));
        weaponSources = Map.copyOf(index.weaponSources);
        return index.weapons;
    }

    public static Map<Identifier, AmmoDefinition> scanAmmoDefinitions() throws IOException {
        var index = scan(discoverPackPaths(), Set.of(Section.AMMO));
        ammoSources = Map.copyOf(index.ammoSources);
        return index.ammo;
    }

    static void installSources(Map<Identifier, String> weapons, Map<Identifier, String> ammo) {
        weaponSources = Map.copyOf(weapons);
        ammoSources = Map.copyOf(ammo);
    }

    public static Map<String, JsonObject> scanWorkbenchRecipes() throws IOException {
        return scanWorkbenchRecipes(discoverPackPaths());
    }

    static Map<String, JsonObject> scanWorkbenchRecipes(List<Path> packs) {
        return scan(packs, Set.of(Section.RECIPES)).recipes;
    }

    private static PackIndex scan(List<Path> packs, Set<Section> sections) {
        PackIndex index = new PackIndex();
        for (Path path : packs) {
            try {
                if (sections.contains(Section.WEAPONS) && Files.isDirectory(path)
                        && !com.sgr792.gwo.content.portable.PortableArchive.isPortable(path)) {
                    ensureFolderPackMetadata(path);
                }
                try (PackFiles files = packFiles(path)) {
                    String name = path.getFileName().toString();
                    String source = isZipPack(path) ? name.substring(0, name.length() - 4) : name;
                    if (sections.contains(Section.RECIPES)) scanRecipes(path, files, index.recipes);
                    if (sections.contains(Section.WEAPONS)) {
                        Map<Identifier, WeaponDefinition> definitions = new HashMap<>();
                        scanPack(path, files, definitions);
                        index.weapons.putAll(definitions);
                        for (Identifier id : definitions.keySet()) index.weaponSources.put(id, source);
                    }
                    if (sections.contains(Section.AMMO)) {
                        Map<Identifier, AmmoDefinition> definitions = new HashMap<>();
                        scanAmmoPack(path, files, definitions);
                        index.ammo.putAll(definitions);
                        for (Identifier id : definitions.keySet()) index.ammoSources.put(id, source);
                    }
                    ContentPackDiagnostics.retainDefinitionPaths(path, files.paths());
                    ContentPackDiagnostics.resolved(path, ContentPackDiagnostics.Stage.INDEX, null);
                }
            } catch (Exception exception) {
                recordFailure(path, ContentPackDiagnostics.Stage.INDEX, null, exception);
            }
        }
        LOGGER.info("Scanned {} GWO packs for {} ({} weapons, {} ammunition, {} recipes)", packs.size(),
                sections, index.weapons.size(), index.ammo.size(), index.recipes.size());
        return index;
    }

    private static void scanRecipes(Path pack, PackFiles files, Map<String, JsonObject> out) {
        for (String path : files.paths()) {
            if (!path.startsWith("recipes/gunsmith/") || !path.endsWith(".json")) continue;
            try {
                out.put(pack.getFileName() + "/" + path, files.json(path));
                ContentPackDiagnostics.resolved(pack, ContentPackDiagnostics.Stage.DEFINITION, path);
            } catch (Exception error) {
                recordFailure(pack, ContentPackDiagnostics.Stage.DEFINITION, path, error);
            }
        }
    }

    private static void scanAmmoPack(Path pack, PackFiles files, Map<Identifier, AmmoDefinition> definitions) {
        for (String path : files.paths()) {
            if (!isSimpleAmmoDefinition(path)) continue;
            try {
                JsonObject json = files.json(path);
                Identifier id = idFromSimpleDefinition(path, json, "bullets/");
                if (id != null) definitions.put(id, AmmoDefinition.fromJson(id, json));
                ContentPackDiagnostics.resolved(pack, ContentPackDiagnostics.Stage.DEFINITION, path);
            } catch (Exception exception) {
                recordFailure(pack, ContentPackDiagnostics.Stage.DEFINITION, path, exception);
            }
        }
    }

    private static void scanPack(Path pack, PackFiles files, Map<Identifier, WeaponDefinition> definitions) {
        var templates = new ModuleTemplates(files);
        for (String path : files.paths()) {
            try {
                WeaponKind kind = weaponKind(path);
                if (kind != null) {
                    JsonObject json = files.json(path);
                    mergeRenderDefinition(files, path, json, kind);
                    LuaAnimationContent.expand(json, script -> {
                        try { return new String(files.bytes(script), StandardCharsets.UTF_8); }
                        catch (IOException error) { throw new IllegalArgumentException("Cannot read animation script " + script, error); }
                    });
                    templates.mergeInto(json);
                    Identifier id = idFromSimpleDefinition(path, json, kind.folder);
                    if (id != null) {
                        WeaponDefinition definition = kind == WeaponKind.FIREARM
                                ? FirearmDefinition.fromJson(json)
                                : MeleeWeaponDefinition.fromJson(json);
                        GunDefinition runtime = definition.runtime();
                        java.util.List<ContentPackValidator.Warning> warnings =
                                ContentPackValidator.validate(id, runtime, files::modelNames);
                        java.util.List<ContentPackValidator.Warning> fatalWarnings = warnings.stream()
                                .filter(ContentPackValidator.Warning::fatal).toList();
                        if (!fatalWarnings.isEmpty()) {
                            throw new IllegalArgumentException("Fatal animation configuration errors in " + path
                                    + ": " + fatalWarnings.stream()
                                    .map(ContentPackValidator.Warning::message)
                                    .collect(java.util.stream.Collectors.joining("; ")));
                        }
                        warnings.forEach(warning -> LOGGER.warn("gwo content validation warning in {}: {}",
                                path, warning.message()));
                        definitions.put(id, definition);
                    }
                    ContentPackDiagnostics.resolved(pack, ContentPackDiagnostics.Stage.DEFINITION, path);
                }
            } catch (Exception exception) {
                recordFailure(pack, ContentPackDiagnostics.Stage.DEFINITION, path, exception);
            }
        }
    }

    static void mergeModuleDefinitions(PackFiles files, JsonObject json) throws IOException {
        new ModuleTemplates(files).mergeInto(json);
    }

    /** One pack, one scan. Never give a mutable cached tree to a per-weapon override. */
    static final class ModuleTemplates {
        private final PackFiles files;
        private final Map<String, JsonObject> definitions = new HashMap<>();
        private final Map<String, JsonObject> renders = new HashMap<>();

        ModuleTemplates(PackFiles files) {
            this.files = files;
        }

        void mergeInto(JsonObject json) throws IOException {
            if (!json.has("modules") || !json.get("modules").isJsonObject()) return;
            JsonObject modules = json.getAsJsonObject("modules");
            for (Map.Entry<String, com.google.gson.JsonElement> entry : List.copyOf(modules.entrySet())) {
                com.google.gson.JsonElement value = entry.getValue();
                if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()) {
                    JsonObject module = moduleDefinition(value.getAsString());
                    if (module != null) {
                        modules.add(entry.getKey(), module);
                    }
                    continue;
                }
                if (!value.isJsonObject()) continue;
                JsonObject module = value.getAsJsonObject();
                if (module.has("definition") && module.get("definition").isJsonPrimitive()) {
                    JsonObject external = moduleDefinition(module.get("definition").getAsString());
                    if (external != null) {
                        mergeObject(external, module);
                        modules.add(entry.getKey(), external);
                        // moduleDefinition already merged the shared render file. The inline object is
                        // the gun-specific final override (for example, a different compatible socket),
                        // so loading that shared render a second time would incorrectly erase it.
                        continue;
                    }
                }
                mergeModuleRender(null, module);
            }
        }

        private JsonObject moduleDefinition(String configuredPath) throws IOException {
            String path = contentJsonPath(configuredPath);
            if (path == null || path.isBlank()) return null;
            JsonObject template = definitions.get(path);
            if (template == null) {
                if (!files.exists(path)) return null;
                template = files.json(path);
                mergeModuleRender(path, template);
                definitions.put(path, template);
            }
            return template.deepCopy();
        }

        private void mergeModuleRender(String modulePath, JsonObject module) throws IOException {
            String path = moduleRenderPath(modulePath, module);
            if (path == null || path.isBlank()) return;
            JsonObject render = renders.get(path);
            if (render == null) {
                if (!files.exists(path)) return;
                render = files.json(path);
                renders.put(path, render);
            }
            mergeObject(module, render.deepCopy());
        }
    }

    private static String moduleRenderPath(String modulePath, JsonObject module) {
        if (module.has("render") && module.get("render").isJsonPrimitive()) {
            return contentJsonPath(module.get("render").getAsString());
        }
        if (modulePath == null || !modulePath.startsWith("attachments/") || !modulePath.endsWith(".json")) return null;
        return "attachments/render/" + modulePath.substring("attachments/".length(), modulePath.length() - ".json".length())
                + ".render.json";
    }

    private static String contentJsonPath(String configuredPath) {
        if (configuredPath == null || configuredPath.isBlank()) return null;
        String normalized = configuredPath.replace('\\', '/');
        int colon = normalized.indexOf(':');
        if (colon >= 0) {
            normalized = normalized.substring(colon + 1);
        }
        return normalized.endsWith(".json") ? normalized : normalized + ".json";
    }

    private static void mergeObject(JsonObject target, JsonObject source) {
        for (Map.Entry<String, com.google.gson.JsonElement> entry : source.entrySet()) {
            if (target.has(entry.getKey()) && target.get(entry.getKey()).isJsonObject()
                    && entry.getValue().isJsonObject()) {
                mergeObject(target.getAsJsonObject(entry.getKey()), entry.getValue().getAsJsonObject());
            } else {
                target.add(entry.getKey(), entry.getValue());
            }
        }
    }

    private static void mergeRenderDefinition(PackFiles files, String weaponPath, JsonObject json,
                                              WeaponKind kind) throws IOException {
        String renderPath = renderDefinitionPath(weaponPath, json, kind);
        if (renderPath == null || renderPath.isBlank() || !files.exists(renderPath)) return;
        JsonObject render = files.json(renderPath);
        mergeObject(json, render);
    }

    private static String renderDefinitionPath(String weaponPath, JsonObject json, WeaponKind kind) {
        if (json.has("render") && json.get("render").isJsonPrimitive()) {
            String configured = json.get("render").getAsString().replace('\\', '/');
            if (configured.startsWith("gwo:")) {
                configured = configured.substring("gwo:".length());
            }
            return configured.endsWith(".json") ? configured : configured + ".json";
        }
        String normalized = weaponPath.replace('\\', '/');
        String fileName = normalized.substring(kind.folder.length(), normalized.length() - ".json".length());
        return kind.folder + "render/" + fileName + ".render.json";
    }

    private static WeaponKind weaponKind(String path) {
        String normalized = path.replace('\\', '/');
        for (WeaponKind kind : WeaponKind.values()) {
            if (normalized.startsWith(kind.folder)
                    && normalized.endsWith(".json")
                    && normalized.indexOf('/', kind.folder.length()) < 0) {
                return kind;
            }
        }
        return null;
    }

    private static boolean isSimpleAmmoDefinition(String path) {
        String normalized = path.replace('\\', '/');
        return normalized.startsWith("bullets/")
                && normalized.endsWith(".json")
                && normalized.indexOf('/', "bullets/".length()) < 0;
    }

    private static Identifier idFromSimpleDefinition(String path, JsonObject json, String folder) {
        if (json.has("id")) {
            Identifier explicit = Identifier.tryParse(json.get("id").getAsString());
            if (explicit != null) return explicit;
        }
        String normalized = path.replace('\\', '/');
        String fileName = normalized.substring(folder.length(), normalized.length() - ".json".length());
        String namespace = json.has("namespace") ? json.get("namespace").getAsString() : "gwo";
        return Identifier.tryBuild(namespace, fileName);
    }

    private enum WeaponKind {
        FIREARM("weapons/firearms/"),
        MELEE("weapons/melee/");

        private final String folder;

        WeaponKind(String folder) {
            this.folder = folder;
        }
    }

    private static void ensureFolderPackMetadata(Path pack) throws IOException {
        Path minecraftMeta = pack.resolve("pack.mcmeta");
        if (Files.notExists(minecraftMeta)) {
            Files.writeString(minecraftMeta, """
                    {
                      "pack": {
                        "min_format": 104,
                        "max_format": 129,
                        "description": "gwo folder content pack"
                      }
                    }
                    """, StandardCharsets.UTF_8);
        }
    }

    static PackFiles directoryFiles(Path root) throws IOException {
        return directoryFiles(root, com.sgr792.gwo.content.portable.PortableArchiveCache.shared());
    }

    static PackFiles directoryFiles(Path root, com.sgr792.gwo.content.portable.PortableArchiveCache cache) throws IOException {
        var portable = cache.openIfPortable(root);
        if (portable != null) return portableFiles(portable);
        List<String> paths = new ArrayList<>();
        try (var files = Files.walk(root)) {
            files.filter(Files::isRegularFile)
                    .forEach(file -> paths.add(root.relativize(file).toString().replace('\\', '/')));
        }
        return new PackFiles() {
            private Set<String> knownPaths;

            @Override public List<String> paths() { return paths; }
            @Override public boolean exists(String path) {
                String normalized = normalizePackPath(path);
                if (normalized == null) return false;
                if (knownPaths == null) knownPaths = Set.copyOf(paths);
                return knownPaths.contains(normalized);
            }
            @Override public Reader open(String path) throws IOException {
                return Files.newBufferedReader(root.resolve(path), StandardCharsets.UTF_8);
            }
            @Override public byte[] bytes(String path) throws IOException {
                return Files.readAllBytes(root.resolve(path));
            }
            @Override public void close() {}
        };
    }

    static PackFiles zipFiles(Path archive) throws IOException {
        return zipFiles(archive, com.sgr792.gwo.content.portable.PortableArchiveCache.shared());
    }

    static PackFiles zipFiles(Path archive, com.sgr792.gwo.content.portable.PortableArchiveCache cache) throws IOException {
        var portable = cache.openIfPortable(archive);
        if (portable != null) {
            ContentPackDiagnostics.resolved(archive, ContentPackDiagnostics.Stage.INDEX, null);
            return portableFiles(portable);
        }
        ZipFile zip = new ZipFile(archive.toFile(), StandardCharsets.UTF_8);
        Map<String, ZipEntry> entries = new LinkedHashMap<>();
        try {
            Enumeration<? extends ZipEntry> archiveEntries = zip.entries();
            while (archiveEntries.hasMoreElements()) {
                ZipEntry entry = archiveEntries.nextElement();
                if (entry.isDirectory()) continue;
                String path = normalizePackPath(entry.getName());
                if (path == null || entries.putIfAbsent(path, entry) != null) {
                    throw new IOException("Unsafe or duplicate ZIP entry: " + entry.getName());
                }
                if (entries.size() > MAX_ZIP_ENTRIES || entry.getSize() > MAX_ZIP_ENTRY_BYTES) {
                    throw new IOException("ZIP content pack exceeds limits: " + archive);
                }
            }
            if (entries.containsKey("META-INF/gwo/header.bin")
                    || entries.containsKey("META-INF/gwopack/header.bin")
                    || entries.containsKey("META-INF/gwo/secure-assets-v1.bin")
                    || entries.containsKey("META-INF/gwo/secure-assets-v2.bin")) {
                throw new IOException("Legacy native encrypted packs are unsupported; use portable-v1 or ordinary packs: " + archive);
            }
            if (!entries.containsKey("pack.mcmeta")) {
                throw new IOException("ZIP content pack is missing pack.mcmeta: " + archive);
            }
        } catch (IOException | RuntimeException exception) {
            zip.close();
            throw exception;
        }
        List<String> paths = List.copyOf(entries.keySet());
        ContentPackDiagnostics.resolved(archive, ContentPackDiagnostics.Stage.INDEX, null);
        return new PackFiles() {
            @Override public List<String> paths() { return paths; }
            @Override public boolean exists(String path) {
                String normalized = normalizePackPath(path);
                return normalized != null && entries.containsKey(normalized);
            }
            @Override public Reader open(String path) throws IOException {
                return new InputStreamReader(new ByteArrayInputStream(readEntry(path, MAX_ZIP_TEXT_BYTES)),
                        StandardCharsets.UTF_8);
            }
            @Override public byte[] bytes(String path) throws IOException {
                return readEntry(path, MAX_ZIP_ENTRY_BYTES);
            }
            private byte[] readEntry(String path, long limit) throws IOException {
                String normalized = normalizePackPath(path);
                ZipEntry entry = entries.get(normalized);

                if (entry == null) throw new IOException("Missing ZIP entry " + path + " in " + archive);
                if (entry.getSize() > limit) throw new IOException("ZIP entry exceeds size limit: " + path);
                try (var stream = zip.getInputStream(entry)) {
                    byte[] content = stream.readNBytes((int) limit + 1);
                    if (content.length > limit) throw new IOException("ZIP entry exceeds size limit: " + path);
                    return content;
                }
            }
            @Override public void close() throws IOException {
                zip.close();
            }
        };
    }

    private static PackFiles portableFiles(com.sgr792.gwo.content.portable.PortableArchiveCache.View archive) {
        return new PortableFiles(archive);
    }

    private static final class PortableFiles implements PackFiles {
        private final com.sgr792.gwo.content.portable.PortableArchiveCache.View archive;
        private final List<String> paths;
        private PortableFiles(com.sgr792.gwo.content.portable.PortableArchiveCache.View archive) {
            this.archive = archive;
            this.paths = archive.pathList();
        }
        @Override public List<String> paths() { return paths; }
        @Override public boolean exists(String name) {
            String normalized = normalizePackPath(name);
            return normalized != null && archive.contains(normalized);
        }
        @Override public Reader open(String name) throws IOException {
            return new InputStreamReader(new ByteArrayInputStream(
                    archive.read(normalizePackPath(name), (int) MAX_ZIP_TEXT_BYTES)), StandardCharsets.UTF_8);
        }
        @Override public byte[] bytes(String name) throws IOException { return archive.read(normalizePackPath(name)); }
        @Override public void close() { archive.close(); }
    }

    private static PackFiles packFiles(Path path) throws IOException {
        if (Files.isDirectory(path)) {
            PackFiles files = directoryFiles(path);
            ContentPackDiagnostics.resolved(path, ContentPackDiagnostics.Stage.INDEX, null);
            return files;
        }
        if (isZipPack(path)) return zipFiles(path);

        throw new IOException("Unsupported gwo content-pack source: " + path);
    }

    private static List<Path> discoverPackPaths() throws IOException {
        if (!Files.isDirectory(folder())) {
            ContentPackDiagnostics.retainPacks(List.of());
            return List.of();
        }
        try (var entries = Files.list(folder())) {
            List<Path> packs = entries.filter(path -> Files.isDirectory(path) || isZipPack(path))
                    .sorted(Comparator.comparing(path -> path.getFileName().toString(), String.CASE_INSENSITIVE_ORDER))
                    .toList();
            ContentPackDiagnostics.retainPacks(packs);
            return packs;
        }
    }







    private static boolean isZipPack(Path path) {
        return Files.isRegularFile(path)
                && path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".zip");
    }





    static String normalizePackPath(String path) {
        if (path == null) return null;
        String normalized = path.replace('\\', '/');
        while (normalized.startsWith("./")) normalized = normalized.substring(2);
        if (normalized.isBlank() || normalized.startsWith("/")) return null;
        for (String segment : normalized.split("/")) {
            if (segment.isBlank() || ".".equals(segment) || "..".equals(segment)) return null;
        }
        return normalized;
    }

    /** Reads the highest-priority matching file from folder and ZIP content packs. */
    public static byte[] readPackFile(String relativePath) throws IOException {
        return readPackFile(discoverPackPaths(), relativePath);
    }

    static byte[] readPackFile(List<Path> packs, String relativePath) throws IOException {
        return readPackFile(packs, relativePath, ExternalContentPacks::packFiles);
    }

    @FunctionalInterface
    interface PackOpener { PackFiles open(Path path) throws IOException; }

    static byte[] readPackFile(List<Path> packs, String relativePath, PackOpener opener) throws IOException {
        String normalized = normalizePackPath(relativePath);
        if (normalized == null) return null;
        for (int index = packs.size() - 1; index >= 0; index--) {
            Path pack = packs.get(index);
            PackFiles opened;
            try { opened = opener.open(pack); }
            catch (IOException | RuntimeException exception) {
                recordFailure(pack, ContentPackDiagnostics.Stage.INDEX, null, exception);
                continue;
            }
            try (PackFiles files = opened) {
                if (!files.exists(normalized)) continue;
                // Once a verified index claims a path, failing authentication is an error.
                // Never silently substitute an older/lower-priority copy of that asset.
                try {
                    byte[] bytes = files.bytes(normalized);
                    ContentPackDiagnostics.resolved(pack, ContentPackDiagnostics.Stage.RESOURCE, normalized);
                    return bytes;
                }
                catch (IOException | RuntimeException exception) {
                    recordFailure(pack, ContentPackDiagnostics.Stage.RESOURCE, normalized, exception);
                    throw exception;
                }
            }
        }
        return null;
    }

    public static List<Identifier> declaredSounds() throws IOException {
        return declaredSounds(discoverPackPaths());
    }

    static List<Identifier> declaredSounds(List<Path> packs) {
        Set<Identifier> sounds = new java.util.LinkedHashSet<>();
        for (Path pack : packs) {
            try (PackFiles files = packFiles(pack)) {
                for (String path : files.paths()) {
                    String[] parts = path.split("/");
                    if (parts.length != 3 || !"assets".equals(parts[0]) || !"sounds.json".equals(parts[2])) {
                        continue;
                    }
                    try {
                        JsonObject declarations = files.json(path);
                        if (declarations == null) continue;
                        String namespace = parts[1];
                        declarations.entrySet().forEach(entry -> {
                            Identifier id = Identifier.tryBuild(namespace, entry.getKey());
                            if (id != null) sounds.add(id);
                        });
                        ContentPackDiagnostics.resolved(pack, ContentPackDiagnostics.Stage.SOUND, path);
                    } catch (IOException | RuntimeException exception) {
                        recordFailure(pack, ContentPackDiagnostics.Stage.SOUND, path, exception);
                    }
                }
            } catch (IOException | RuntimeException exception) {
                recordFailure(pack, ContentPackDiagnostics.Stage.INDEX, null, exception);
            }
        }
        return List.copyOf(sounds);
    }

    public static void updateManifestDigest(MessageDigest digest, Set<String> runtimeExtensions) throws IOException {
        updateManifestDigest(digest, runtimeExtensions, discoverPackPaths(), ExternalContentPacks::packFiles);
    }

    static void updateManifestDigest(MessageDigest digest, Set<String> runtimeExtensions,
                                     List<Path> packs, PackOpener opener) throws IOException {
        ContentPackDiagnostics.clear(ContentPackDiagnostics.Stage.MANIFEST);
        for (Path pack : packs) {
            String packName = pack.getFileName().toString();
            if (isZipPack(pack)) {
                packName = packName.substring(0, packName.length() - ".zip".length());
            }
            String resource = null;
            try (PackFiles files = opener.open(pack)) {
                List<String> paths = files.paths().stream()
                        .filter(path -> ContentManifestRules.participates(path, runtimeExtensions))
                        .sorted()
                        .toList();
                for (String path : paths) {
                    resource = path;
                    digest.update((packName + "/" + path).getBytes(StandardCharsets.UTF_8));
                    digest.update((byte) 0);
                    digest.update(ContentManifestRules.canonicalBytes(path, files.bytes(path)));
                    digest.update((byte) 0xff);
                }
                resource = null;
            } catch (IOException failure) {
                recordFailure(pack, ContentPackDiagnostics.Stage.MANIFEST, resource, failure);
                throw failure;
            }
        }
    }

    public static void addPackFinders(AddPackFindersEvent event) {
        initializeFolder();
        PackType type = event.getPackType();
        event.addRepositorySource(onLoad -> {

            try {
                FolderRepositorySource.discoverPacks(folder(), new DirectoryValidator(path -> true),
                        (path, resources) -> {
                            String fileName = path.getFileName().toString();
                            String id = "gwo/" + type.getDirectory() + "/" + fileName;
                            PackLocationInfo location = new PackLocationInfo(
                                    id,
                                    Component.literal("gwo: " + fileName),
                                    PackSource.DEFAULT,
                                    Optional.empty());
                            Pack.ResourcesSupplier selectedResources = resources;
                            if (isZipPack(path) || Files.isDirectory(path)) {
                                try (PackFiles ignored = packFiles(path)) {
                                    // Reject obsolete encrypted and malformed ZIPs in the resource picker too.
                                    if (ignored instanceof PortableFiles) {
                                        selectedResources = new Pack.ResourcesSupplier() {
                                            @Override public net.minecraft.server.packs.PackResources openMetadata(PackLocationInfo info) {
                                                return new PortablePackResources(info, path);
                                            }
                                            @Override public java.util.stream.Stream<net.minecraft.server.packs.PackResources> openResources(PackLocationInfo info, Pack.Metadata metadata) {
                            return java.util.stream.Stream.of(new PortablePackResources(info, path));
                                            }
                                        };
                                    }
                                } catch (IOException exception) {
                                    recordFailure(path, ContentPackDiagnostics.Stage.INDEX, null, exception);
                                    return;
                                }
                            }
                            try {
                                Pack pack = Pack.readMetaAndCreate(location, selectedResources, type, ALWAYS_ENABLED);
                                if (pack != null) {
                                    ContentPackDiagnostics.resolved(path, ContentPackDiagnostics.Stage.METADATA, "pack.mcmeta");
                                    onLoad.accept(pack);
                                }
                                else recordFailure(path, ContentPackDiagnostics.Stage.METADATA, "pack.mcmeta",
                                        new IOException("Content pack has invalid pack.mcmeta; Minecraft resources are unavailable"));
                            } catch (RuntimeException exception) {
                                recordFailure(path, ContentPackDiagnostics.Stage.METADATA, "pack.mcmeta", exception);
                            }
                        });
                if (type == PackType.CLIENT_RESOURCES) {
                    PackLocationInfo info = new PackLocationInfo("gwo/ammo_icon_index",
                            Component.literal("GWO ammunition icon index"), PackSource.DEFAULT, Optional.empty());
                    Pack.ResourcesSupplier supplier = new Pack.ResourcesSupplier() {
                        @Override public net.minecraft.server.packs.PackResources openMetadata(PackLocationInfo location) {
                            return new AmmoIconPackResources(location, ammoIconModel());
                        }
                        @Override public java.util.stream.Stream<net.minecraft.server.packs.PackResources> openResources(PackLocationInfo location, Pack.Metadata metadata) {
                            return java.util.stream.Stream.of(new AmmoIconPackResources(location, ammoIconModel()));
                        }
                    };
                    Pack index = Pack.readMetaAndCreate(info, supplier, type,
                            new PackSelectionConfig(true, Pack.Position.TOP, true));
                    if (index != null) onLoad.accept(index);
                }
            } catch (IOException exception) {
                LOGGER.error("Failed to scan gwo content packs", exception);
            }

        });
    }

    private static byte[] ammoIconModel() {
        try {
            return ammoIconModel(discoverPackPaths());
        } catch (IOException exception) {
            throw new java.io.UncheckedIOException("Cannot build ammunition icon index", exception);
        }
    }

    static byte[] ammoIconModel(List<Path> packs) {
        Map<Integer, String> icons = new java.util.TreeMap<>();
        for (Path path : packs) {
            try (PackFiles files = packFiles(path)) {
                Map<Integer, String> combined = new java.util.TreeMap<>(icons);
                String pathInPack = "assets/gwo/models/item/ammo.json";
                if (files.exists(pathInPack)) AmmoIconModels.collect(files.json(pathInPack), combined);
                icons = combined;
                ContentPackDiagnostics.resolved(path, ContentPackDiagnostics.Stage.ICON, "assets/gwo/models/item/ammo.json");
            } catch (IOException | RuntimeException exception) {
                recordFailure(path, ContentPackDiagnostics.Stage.ICON, "assets/gwo/models/item/ammo.json", exception);
            }
        }
        return GSON.toJson(AmmoIconModels.model(icons)).getBytes(StandardCharsets.UTF_8);
    }

    private static void recordFailure(Path pack, ContentPackDiagnostics.Stage stage, String resource, Throwable exception) {
        if (ContentPackDiagnostics.record(pack, stage, resource, exception))
            LOGGER.error("GWO content pack {} failed at {}{}", pack.getFileName(), stage,
                    resource == null ? "" : " (" + resource + ")", exception);
    }

    interface PackFiles extends AutoCloseable {
        List<String> paths();
        Reader open(String path) throws IOException;
        byte[] bytes(String path) throws IOException;

        default boolean exists(String path) {
            String normalized = normalizePackPath(path);
            if (normalized == null) return false;
            return paths().contains(normalized);
        }

        default JsonObject json(String path) throws IOException {
            try (Reader reader = open(path)) {
                return GSON.fromJson(reader, JsonObject.class);
            }
        }

        default Optional<Set<String>> modelNames(Identifier model) {
            for (String path : modelPaths(model)) {
                if (!exists(path)) continue;
                try {
                    byte[] data = bytes(path);
                    return Optional.of(GltfModelNameScanner.names(data, path));
                } catch (IOException exception) {
                    return Optional.empty();
                }
            }
            return Optional.empty();
        }

        private static List<String> modelPaths(Identifier model) {
            if (model == null) return List.of();
            String base = "assets/" + model.getNamespace() + "/" + model.getPath();
            String normalized = base.replace('\\', '/');
            if (normalized.endsWith(".glb") || normalized.endsWith(".gltf")) {
                return List.of(normalized);
            }
            return List.of(normalized, normalized + ".glb", normalized + ".gltf");
        }

        @Override
        void close() throws IOException;
    }
}
