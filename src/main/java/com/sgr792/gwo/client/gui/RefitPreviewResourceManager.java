package com.sgr792.gwo.client.gui;

import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

/** Only images actually displayed in the UI enter this screen-local queue. */
final class RefitPreviewResourceManager implements AutoCloseable {
    private final Function<Identifier, CompletableFuture<Void>> loader;
    private final Map<Identifier, CompletableFuture<Void>> images = new LinkedHashMap<>(32, .75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<Identifier, CompletableFuture<Void>> eldest) {
            return size() > 128;
        }
    };
    private boolean closed;

    RefitPreviewResourceManager() {
        // TextureManager creates the GPU handle lazily in 26.4. Keep it on the client executor.
        this(id -> CompletableFuture.runAsync(
                () -> Minecraft.getInstance().getTextureManager().getTexture(id), Minecraft.getInstance()));
    }

    RefitPreviewResourceManager(Function<Identifier, CompletableFuture<Void>> loader) {
        this.loader = loader;
    }

    boolean imageReady(Identifier id) {
        if (closed || id == null) return false;
        var future = images.computeIfAbsent(id, loader);
        return future.isDone() && !future.isCompletedExceptionally();
    }

    @Override public void close() {
        closed = true;
        images.clear();
    }
}
