package com.sgr792.gwo.client.animation;

import com.mojang.logging.LogUtils;
import com.sgr792.gwo.client.GltfModelCache;
import com.sgr792.gwo.content.GunDefinition;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;

/** Resolves embedded and external glTF animation clips into one immutable set per gun model. */
public final class GunAnimationSetCache {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Map<Key, GunAnimationCache.AnimationSet> CACHE = new HashMap<>();
    private static final Map<GltfModelCache.BakedGltfModel, Map<GunDefinition, GunAnimationCache.AnimationSet>>
            DEFINITION_CACHE = new IdentityHashMap<>();
    private static final Map<GltfModelCache.BakedGltfModel, Map<GunDefinition, Map<String, CompletableFuture<GunAnimationCache.AnimationSet>>>>
            DISPLAY_FRAMES = new IdentityHashMap<>();
    private static final Map<Identifier, CompletableFuture<GunAnimationCache.AnimationSet>> SOURCE_FUTURES =
            new ConcurrentHashMap<>();
    private static final Map<Identifier, Long> SOURCE_FAILURES = new ConcurrentHashMap<>();
    private static final java.util.concurrent.atomic.AtomicLong SOURCE_GENERATION =
            new java.util.concurrent.atomic.AtomicLong();
    private static final ExecutorService SOURCE_LOADER = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "GWO animation preloader");
        thread.setDaemon(true);
        return thread;
    });

    private GunAnimationSetCache() {
    }

    public static GunAnimationCache.AnimationSet resolve(
            GltfModelCache.BakedGltfModel model, GunDefinition definition) {
        return resolve(model, definition,
                com.sgr792.gwo.client.runtime.RenderPreparationOptions.animationCache());
    }

    static synchronized GunAnimationCache.AnimationSet resolve(
            GltfModelCache.BakedGltfModel model, GunDefinition definition, boolean reuseDefinition) {
        try {
            return resolveLoaded(model, definition, reuseDefinition);
        } catch (RuntimeException failure) {
            // A temporary source failure must not cache a partial/fallback merged animation set.
            return model == null ? GunAnimationCache.empty() : model.embeddedAnimations();
        }
    }

    /** Playback must not bind a protected clock to an incomplete fallback animation bank. */
    public static synchronized GunAnimationCache.AnimationSet resolveForPlayback(
            GltfModelCache.BakedGltfModel model, GunDefinition definition) {
        return resolveLoaded(model, definition, true);
    }

    private static GunAnimationCache.AnimationSet resolveLoaded(
            GltfModelCache.BakedGltfModel model, GunDefinition definition, boolean reuseDefinition) {
        GunAnimationCache.AnimationSet embedded = model == null
                ? GunAnimationCache.empty() : model.embeddedAnimations();
        if (model == null || definition == null || definition.animationSources().isEmpty()) {
            return embedded;
        }
        if (reuseDefinition) {
            Map<GunDefinition, GunAnimationCache.AnimationSet> definitions = DEFINITION_CACHE.get(model);
            GunAnimationCache.AnimationSet cached = definitions == null ? null : definitions.get(definition);
            if (cached != null) return cached;
            GunAnimationCache.AnimationSet loaded = load(model, embedded, definition.animationSources(),
                    controllerClips(definition));
            if (definitions == null) {
                definitions = new IdentityHashMap<>();
                DEFINITION_CACHE.put(model, definitions);
            }
            definitions.put(definition, loaded);
            return loaded;
        }
        Set<String> controllerClips = controllerClips(definition);
        Key key = new Key(model, definition.animationSources(), controllerClips);
        return CACHE.computeIfAbsent(key, ignored -> load(model, embedded,
                definition.animationSources(), controllerClips));
    }

    /** Static workbench poses have a separate cache and never start a playback-bank load. */
    public static synchronized CompletableFuture<GunAnimationCache.AnimationSet> workbenchIdle(
            GltfModelCache.BakedGltfModel model, GunDefinition definition) {
        return displayFrame(model, definition, "idle");
    }

    public static synchronized CompletableFuture<GunAnimationCache.AnimationSet> displayFrame(
            GltfModelCache.BakedGltfModel model, GunDefinition definition, String state) {
        String name = definition.animationClip(state);
        var byDefinition = DISPLAY_FRAMES.computeIfAbsent(model, ignored -> new IdentityHashMap<>());
        var frames = byDefinition.computeIfAbsent(definition, ignored -> new HashMap<>());
        return frames.computeIfAbsent(name, ignored -> CompletableFuture.supplyAsync(() -> {
            var clip = displayClip(model, definition, name);
            if (clip != null) return new GunAnimationCache.AnimationSet(Map.of(name, clip));
            var idle = "idle".equals(name) ? null : displayClip(model, definition, "idle");
            return idle == null ? GunAnimationCache.empty() : new GunAnimationCache.AnimationSet(Map.of("idle", idle));
        }, SOURCE_LOADER));
    }

    private static GunAnimationCache.Clip displayClip(GltfModelCache.BakedGltfModel model,
                                                       GunDefinition definition, String name) {
        var sources = definition.animationSources();
        for (int i = sources.size() - 1; i >= 0; i--) {
            var source = sources.get(i);
            var full = SOURCE_FUTURES.get(source);
            var clip = successful(full) ? full.join().exactClip(name) : ExternalGltfAnimationLoader.loadFirstFrame(source, name);
            if (clip != null && (controllerClips(definition).contains(name)
                    || (clip.nativeOnly() ? model.acceptsNativeClip(clip)
                    : clip.bones().keySet().stream().anyMatch(bone -> model.nodeInfo(bone) != null)))) return clip;
        }
        return model.embeddedAnimations().exactClip(name);
    }

    /** Starts pure GLB byte decoding before the weapon reaches the render path. */
    public static void prepareSources(GunDefinition definition) {
        if (definition == null) return;
        long generation = SOURCE_GENERATION.get();
        for (Identifier source : definition.animationSources()) {
            var current = SOURCE_FUTURES.get(source);
            if (successful(current)) SOURCE_FAILURES.remove(source);
            else if (current != null && current.isDone()) SOURCE_FAILURES.putIfAbsent(source, System.nanoTime());
            Long failed = SOURCE_FAILURES.get(source);
            if (failed != null) {
                if (System.nanoTime() - failed < 1_000_000_000L) continue;
                SOURCE_FAILURES.remove(source, failed);
                var previous = SOURCE_FUTURES.get(source);
                if (previous != null && previous.isDone()) SOURCE_FUTURES.remove(source, previous);
            }
            SOURCE_FUTURES.computeIfAbsent(source, ignored ->
                    CompletableFuture.supplyAsync(() -> {
                        var result = ExternalGltfAnimationLoader.load(source);
                        if (result.isEmpty() && SOURCE_GENERATION.get() == generation) {
                            SOURCE_FAILURES.put(source, System.nanoTime());
                        }
                        return result;
                    }, SOURCE_LOADER));
        }
    }

    public static boolean sourcesReady(GunDefinition definition) {
        if (definition == null || definition.animationSources().isEmpty()) return true;
        prepareSources(definition);
        for (Identifier source : definition.animationSources()) {
            CompletableFuture<GunAnimationCache.AnimationSet> future = SOURCE_FUTURES.get(source);
            if (future == null || !future.isDone() || future.isCompletedExceptionally()
                    || future.isCancelled() || future.join().isEmpty()) return false;
        }
        return true;
    }

    /** A failed/empty bank is distinct from an unfinished asynchronous decode. */
    public static String sourceFailureReason(GunDefinition definition) {
        if (definition == null) return "";
        for (Identifier source : definition.animationSources()) {
            var future = SOURCE_FUTURES.get(source);
            if (future != null && future.isDone() && !successful(future)) {
                return "Empty, unavailable or failed external animation source: " + source;
            }
        }
        return "";
    }

    /** Keeps all successful/in-use banks; merged caches cannot contain failed partial banks. */
    public static void retryFailed() {
        for (var entry : SOURCE_FUTURES.entrySet()) {
            if (entry.getValue().isDone() && !successful(entry.getValue())) {
                SOURCE_FUTURES.remove(entry.getKey(), entry.getValue());
                SOURCE_FAILURES.remove(entry.getKey());
            }
        }
    }

    private static boolean successful(CompletableFuture<GunAnimationCache.AnimationSet> future) {
        return future != null && future.isDone() && !future.isCompletedExceptionally()
                && !future.isCancelled() && !future.join().isEmpty();
    }

    public static synchronized Optional<GunAnimationCache.AnimationSet> resolveIfReady(
            GltfModelCache.BakedGltfModel model, GunDefinition definition) {
        if (!sourcesReady(definition)) return Optional.empty();
        return Optional.of(resolve(model, definition));
    }

    public static synchronized void clear() {
        SOURCE_GENERATION.incrementAndGet();
        CACHE.clear();
        DEFINITION_CACHE.clear();
        DISPLAY_FRAMES.clear();
        SOURCE_FUTURES.values().forEach(future -> future.cancel(true));
        SOURCE_FUTURES.clear();
        SOURCE_FAILURES.clear();
    }

    private static GunAnimationCache.AnimationSet load(GltfModelCache.BakedGltfModel model,
                                                        GunAnimationCache.AnimationSet embedded,
                                                        List<Identifier> configuredSources,
                                                        Set<String> controllerClips) {
        Set<String> modelBones = new HashSet<>();
        model.nodeNames().forEach(modelBones::add);
        List<SourceAnimations> sources = new ArrayList<>();
        for (Identifier source : configuredSources) {
            try {
                if (successful(SOURCE_FUTURES.get(source))) SOURCE_FAILURES.remove(source);
                Long failed = SOURCE_FAILURES.get(source);
                if (failed != null && System.nanoTime() - failed < 1_000_000_000L) {
                    throw new IllegalStateException("Animation source is waiting for retry: " + source);
                }
                if (failed != null) {
                    SOURCE_FAILURES.remove(source, failed);
                    SOURCE_FUTURES.remove(source);
                }
                CompletableFuture<GunAnimationCache.AnimationSet> future = SOURCE_FUTURES.get(source);
                GunAnimationCache.AnimationSet animations = future == null
                        ? ExternalGltfAnimationLoader.load(source)
                        : future.join();
                if (animations.isEmpty()) {
                    SOURCE_FAILURES.put(source, System.nanoTime());
                    throw new IllegalStateException("Empty or unavailable animation source: " + source);
                }
                sources.add(new SourceAnimations(source, animations));
            } catch (RuntimeException exception) {
                throw new IllegalStateException("Failed to load external gun animation source " + source, exception);
            }
        }
        GunAnimationCache.AnimationSet merged = merge(embedded, sources, modelBones, controllerClips,model::acceptsNativeClip);
        if (merged == embedded) {
            LOGGER.warn("No compatible external animation clips were loaded from {}; using embedded animations",
                    configuredSources);
        }
        return merged;
    }

    static GunAnimationCache.AnimationSet merge(GunAnimationCache.AnimationSet embedded,
                                                 List<SourceAnimations> sources,
                                                 Set<String> modelBones) {
        return merge(embedded, sources, modelBones, Set.of());
    }

    static GunAnimationCache.AnimationSet merge(GunAnimationCache.AnimationSet embedded,
                                                 List<SourceAnimations> sources,
                                                 Set<String> modelBones,
                                                 Set<String> controllerClips) {
        return merge(embedded,sources,modelBones,controllerClips,clip->{throw new IllegalStateException("Native compatibility resolver required");});
    }
    static GunAnimationCache.AnimationSet merge(GunAnimationCache.AnimationSet embedded,
                                                 List<SourceAnimations> sources,Set<String> modelBones,
                                                 Set<String> controllerClips,java.util.function.Predicate<GunAnimationCache.Clip> nativeCompatibility) {
        GunAnimationCache.AnimationSet base = embedded == null ? GunAnimationCache.empty() : embedded;
        if (sources == null || sources.isEmpty()) return base;
        Map<String, GunAnimationCache.Clip> clips = new LinkedHashMap<>(base.clips());
        int acceptedTotal = 0;
        for (SourceAnimations source : sources) {
            if (source == null || source.animations() == null || source.animations().isEmpty()) {
                if (source != null) LOGGER.warn("External animation source {} contains no animation clips", source.id());
                continue;
            }
            int accepted = 0;
            Set<String> missingBones = new HashSet<>();
            for (Map.Entry<String, GunAnimationCache.Clip> entry : source.animations().clips().entrySet()) {
                GunAnimationCache.Clip clip = entry.getValue();
                if (clip == null) continue;
                long matchingBones = clip.bones().keySet().stream().filter(modelBones::contains).count();
                boolean explicitlyControlled = controllerClips != null
                        && controllerClips.contains(entry.getKey());
                boolean incompatible=clip.nativeOnly()? !explicitlyControlled&&!nativeCompatibility.test(clip)
                        :!modelBones.isEmpty()&&matchingBones==0L&&!explicitlyControlled;
                if (incompatible) {
                    LOGGER.warn("Skipping external animation {} from {} because none of its bones exist in the gun model",
                            entry.getKey(), source.id());
                    continue;
                }
                clip.bones().keySet().stream()
                        .filter(bone -> !modelBones.isEmpty() && !modelBones.contains(bone))
                        .forEach(missingBones::add);
                clips.put(entry.getKey(), clip);
                accepted++;
            }
            acceptedTotal += accepted;
            if (!missingBones.isEmpty()) {
                LOGGER.warn("External animation source {} references {} bone(s) absent from the gun model: {}",
                        source.id(), missingBones.size(), missingBones.stream().sorted().limit(12).toList());
            }
            LOGGER.info("Loaded {} compatible external animation clip(s) from {}", accepted, source.id());
        }
        return acceptedTotal == 0 ? base : new GunAnimationCache.AnimationSet(Map.copyOf(clips));
    }

    private static Set<String> controllerClips(GunDefinition definition) {
        if (definition == null || definition.animationController() == null
                || definition.animationController().channels() == null) {
            return Set.of();
        }
        Set<String> clips = new HashSet<>();
        definition.animationController().channels().values().forEach(channel -> {
            if (channel != null && channel.clip() != null && !channel.clip().isBlank()) {
                clips.add(definition.animationClip(channel.clip()));
            }
        });
        return Set.copyOf(clips);
    }

    record SourceAnimations(Identifier id, GunAnimationCache.AnimationSet animations) {
    }

    private record Key(GltfModelCache.BakedGltfModel model, List<Identifier> sources,
                       Set<String> controllerClips) {
        private Key {
            sources = List.copyOf(sources);
            controllerClips = Set.copyOf(controllerClips);
        }
    }
}
