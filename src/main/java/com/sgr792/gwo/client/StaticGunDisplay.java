package com.sgr792.gwo.client;

import com.sgr792.gwo.client.animation.AnimationPose;
import com.sgr792.gwo.client.animation.GunAnimationCache;
import com.sgr792.gwo.client.animation.GunAnimationSetCache;
import com.sgr792.gwo.client.jme.JmeBonePoseSampler;
import com.sgr792.gwo.client.runtime.ClientModuleTreeCache;
import com.sgr792.gwo.content.GunDefinition;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/** Render-thread resources for an assembled item that displays a single authored frame. */
public final class StaticGunDisplay {
    enum View { TABLE, PREVIEW, WORLD }
    record Pose(AnimationPose animation, JmeBonePoseSampler sampler) {}
    private final EnumMap<View, Pose> poses = new EnumMap<>(View.class);
    private final Map<String, Assembly> assemblies = new LinkedHashMap<>(16, .75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Assembly> eldest) { return size() > 128; }
    };
    private static final IdentityHashMap<GltfModelCache.BakedGltfModel, Map<GunDefinition, StaticGunDisplay>> models =
            new IdentityHashMap<>();

    static StaticGunDisplay of(GltfModelCache.BakedGltfModel model, GunDefinition definition) {
        var definitions = models.computeIfAbsent(model, ignored -> new IdentityHashMap<>());
        return definitions.computeIfAbsent(definition, ignored -> new StaticGunDisplay());
    }

    static GunAnimationCache.AnimationSet animations(GltfModelCache.BakedGltfModel model,
                                                     GunDefinition definition, boolean preview) {
        String state = preview ? definition.modifyScreenTransform().poseClip() : "";
        if (state == null || state.isBlank()) {
            if (definition.transformation() == null) return GunAnimationCache.empty();
            state = definition.poseGraph().baseClip();
        }
        var frames = GunAnimationSetCache.displayFrame(model, definition, state);
        if (!frames.isDone()) return null;
        var set = frames.isCompletedExceptionally() ? GunAnimationCache.empty() : frames.getNow(GunAnimationCache.empty());
        if (preview && set.isEmpty() && definition.transformation() != null)
            return animations(model, definition, false);
        return set;
    }

    Pose pose(View view, GltfModelCache.BakedGltfModel model, Supplier<AnimationPose> create) {
        return poses.computeIfAbsent(view, ignored -> {
            var animation = create.get();
            return new Pose(animation, JmeBonePoseSampler.createFrozen(model, animation));
        });
    }

    public static boolean previewReady(GltfModelCache.BakedGltfModel model, GunDefinition definition,
                                       ClientModuleTreeCache.Snapshot modules) {
        return model != null && assembliesReady(model, definition, modules) && animations(model, definition, true) != null;
    }

    static boolean assembliesReady(GltfModelCache.BakedGltfModel model, GunDefinition definition,
                                   ClientModuleTreeCache.Snapshot modules) {
        return of(model, definition).assemblies.computeIfAbsent(modules.signature(),
                ignored -> new Assembly(definition, modules)).ready();
    }

    private static final class Assembly {
        private final Set<Identifier> meshes = new LinkedHashSet<>();
        private final CompletableFuture<Void> textures;
        private boolean complete;
        Assembly(GunDefinition gun, ClientModuleTreeCache.Snapshot snapshot) {
            Set<Identifier> images = new LinkedHashSet<>();
            images.add(gun.gltfTexture());
            for (var unit : snapshot.units()) {
                var part = gun.moduleTree().modules().get(unit.moduleId());
                if (part == null) continue;
                if (part.model() != null) meshes.add(part.model());
                images.add(part.texture());
            }
            images.remove(null);
            var manager = Minecraft.getInstance().getTextureManager();
            textures = CompletableFuture.allOf(images.stream().map(id -> CompletableFuture.runAsync(
                    () -> manager.getTexture(id), Minecraft.getInstance()))
                    .toArray(CompletableFuture<?>[]::new));
        }
        boolean ready() {
            if (complete) return true;
            boolean available = true, pending = false;
            for (var mesh : meshes) {
                if (GltfModelCache.getIfReady(mesh) != null) continue;
                available = false;
                pending |= GltfModelCache.failureReason(mesh, false).isEmpty();
            }
            complete = available && textures.isDone();
            return !pending && textures.isDone();
        }
    }

    static void clear() {
        for (var definitions : models.values()) for (var display : definitions.values())
            display.poses.values().forEach(p -> p.sampler.close());
        models.clear();
    }
}
