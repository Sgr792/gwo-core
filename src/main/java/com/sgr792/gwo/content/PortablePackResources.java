package com.sgr792.gwo.content;

import com.sgr792.gwo.content.portable.PortableArchiveCache;
import java.io.*;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.*;
import net.minecraft.server.packs.resources.IoSupplier;

/** Presents decrypted bytes to the same resource loaders used by ordinary packs. */
final class PortablePackResources extends AbstractPackMetadataResources implements net.minecraft.server.packs.PackResources {
    private final PortableArchiveCache.View archive;
    private final PortableArchiveCache cache;
    private final Path file;
    PortablePackResources(PackLocationInfo location, Path file) {
        this(location, file, PortableArchiveCache.shared());
    }
    PortablePackResources(PackLocationInfo location, Path file, PortableArchiveCache cache) {
        super(location);
        this.file = file;
        this.cache = cache;
        try {
            archive = cache.openIfPortable(file);
            if (archive == null) throw new IOException("Not a portable content pack: " + file.getFileName());
            ContentPackDiagnostics.resolved(file, ContentPackDiagnostics.Stage.INDEX, null);
        } catch (IOException failure) {
            ContentPackDiagnostics.record(file, ContentPackDiagnostics.Stage.INDEX, null, failure);
            throw new UncheckedIOException(failure);
        }
    }
    private InputStream read(String path) throws IOException {
        try {
            byte[] bytes = archive.read(path);
            ContentPackDiagnostics.resolved(file, ContentPackDiagnostics.Stage.RESOURCE, path);
            return new ByteArrayInputStream(bytes);
        }
        catch (IOException failure) {
            ContentPackDiagnostics.record(file, ContentPackDiagnostics.Stage.RESOURCE, path, failure);
            throw failure;
        }
    }
    @Override public IoSupplier<InputStream> getRootResource(String... segments) {
        String path = String.join("/", segments);
        if (!archive.contains(path)) return null;
        return () -> read(path);
    }
    @Override public IoSupplier<InputStream> getResource(PackType type, Identifier id) {
        String path = type.getDirectory() + "/" + id.getNamespace() + "/" + id.getPath();
        if (!archive.contains(path)) return null;
        return () -> read(path);
    }
    @Override public void listResources(PackType type, String namespace, String prefix, ResourceOutput output) {
        String start = type.getDirectory() + "/" + namespace + "/";
        for (String path : archive.paths()) {
            if (!path.startsWith(start)) continue;
            String relative = path.substring(start.length());
            if (!relative.startsWith(prefix)) continue;
            Identifier id = Identifier.tryBuild(namespace, relative);
            if (id != null) output.accept(id, () -> read(path));
        }
    }
    @Override public Set<String> getNamespaces(PackType type) {
        Set<String> result = new HashSet<>();
        String start = type.getDirectory() + "/";
        for (String path : archive.paths()) {
            if (!path.startsWith(start)) continue;
            int end = path.indexOf('/', start.length());
            if (end > start.length()) result.add(path.substring(start.length(), end));
        }
        return result;
    }
    @Override public void close() {
        archive.close();
        try { cache.release(file); }
        catch (IOException failure) { throw new UncheckedIOException(failure); }
    }
}
