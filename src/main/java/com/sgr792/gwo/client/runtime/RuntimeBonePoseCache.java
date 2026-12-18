package com.sgr792.gwo.client.runtime;

import com.sgr792.gwo.client.GltfModelCache;
import com.sgr792.gwo.client.animation.AnimationPose;
import com.sgr792.gwo.client.animation.GunAnimationCache;
import com.sgr792.gwo.content.GunDefinition;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;

public final class RuntimeBonePoseCache {
    private static final Map<GltfModelCache.BakedGltfModel, Map<Key, RuntimeBonePose>> CACHE = new IdentityHashMap<>();
    private static long frameIndex;
    private record NativeKey(GltfModelCache.BakedGltfModel model,Key key){}
    private static final class NativeEntry {
        final RuntimeBonePose pose;
        long lastUsedFrame;
        NativeEntry(RuntimeBonePose pose) { this.pose = pose; this.lastUsedFrame = frameIndex; }
    }
    private static final java.util.LinkedHashMap<NativeKey,NativeEntry> NATIVE=new java.util.LinkedHashMap<>(16,.75f,true);
    private RuntimeBonePoseCache() {
    }

    public static RuntimeBonePose get(GltfModelCache.BakedGltfModel model, AnimationPose pose) {
        return get(model, pose, null, null);
    }

    public static RuntimeBonePose get(GltfModelCache.BakedGltfModel model, AnimationPose pose,
                                      GunDefinition definition, GunAnimationCache.AnimationSet animationSet) {
        return getInternal(model, pose, definition, animationSet, false);
    }

    public static RuntimeBonePose getRuntime(GltfModelCache.BakedGltfModel model,
                                             GunDefinition definition, GunAnimationCache.AnimationSet animationSet) {
        return getRuntime(model, definition, animationSet, null);
    }

    public static RuntimeBonePose getRuntime(GltfModelCache.BakedGltfModel model,
                                             GunDefinition definition, GunAnimationCache.AnimationSet animationSet,
                                             RuntimeBaseSample baseSample) {
        return getRuntime(model, definition, animationSet, baseSample, null);
    }

    public static RuntimeBonePose getRuntime(GltfModelCache.BakedGltfModel model,
                                             GunDefinition definition, GunAnimationCache.AnimationSet animationSet,
                                             RuntimeBaseSample baseSample,
                                             RuntimeAnimationSnapshot animationSnapshot) {
        return getInternal(model, null, definition, animationSet, true, baseSample, animationSnapshot);
    }

    private static RuntimeBonePose getInternal(GltfModelCache.BakedGltfModel model, AnimationPose pose,
                                               GunDefinition definition, GunAnimationCache.AnimationSet animationSet,
                                               boolean runtimeOnly) {
        return getInternal(model, pose, definition, animationSet, runtimeOnly, null);
    }

    private static RuntimeBonePose getInternal(GltfModelCache.BakedGltfModel model, AnimationPose pose,
                                               GunDefinition definition, GunAnimationCache.AnimationSet animationSet,
                                               boolean runtimeOnly, RuntimeBaseSample baseSample) {
        return getInternal(model, pose, definition, animationSet, runtimeOnly, baseSample, null);
    }

    private static RuntimeBonePose getInternal(GltfModelCache.BakedGltfModel model, AnimationPose pose,
                                               GunDefinition definition, GunAnimationCache.AnimationSet animationSet,
                                               boolean runtimeOnly, RuntimeBaseSample baseSample,
                                               RuntimeAnimationSnapshot animationSnapshot) {
        if(model!=null&&model.hasNativePose()) {
            var nativeAnimations = animationSet != null ? animationSet : pose == null ? null : pose.nativeAnimations();
            var key=new NativeKey(model,Key.of(pose,definition,nativeAnimations,runtimeOnly,baseSample,animationSnapshot));
            var cached=NATIVE.get(key);
            if(cached!=null){cached.lastUsedFrame=frameIndex;cached.pose.update(pose,definition,animationSet,baseSample,animationSnapshot);return cached.pose;}
            if(NATIVE.size()>=8){var oldest=NATIVE.entrySet().iterator();var entry=oldest.next();entry.getValue().pose.close();oldest.remove();}
            var created=RuntimeBonePose.bake(model,pose,definition,animationSet,baseSample,animationSnapshot);NATIVE.put(key,new NativeEntry(created));return created;
        }
        Map<Key, RuntimeBonePose> byKey = CACHE.computeIfAbsent(model, ignored -> new HashMap<>());
        Key key = Key.of(pose, definition, animationSet, runtimeOnly, baseSample, animationSnapshot);
        RuntimeBonePose runtimePose = byKey.get(key);
        if (runtimePose == null) {

            runtimePose = RuntimeBonePose.bake(model, pose, definition, animationSet, baseSample,
                    animationSnapshot);
            byKey.put(key, runtimePose);
            return runtimePose; // bake already performed the initial update
        } else {

        }
        runtimePose.update(pose, definition, animationSet, baseSample, animationSnapshot);
        return runtimePose;
    }

    public static void clear() {
        var retired=new java.util.ArrayList<>(CACHE.values().stream().flatMap(values->values.values().stream()).toList());
        NATIVE.values().forEach(entry -> retired.add(entry.pose));NATIVE.clear();
        CACHE.clear();
        RuntimeBonePose.clearStaticCaches();
        Runnable release=()->{
            RuntimeException failure=null;
            for(var pose:retired)try{pose.close();}catch(RuntimeException caught){if(failure==null)failure=caught;else failure.addSuppressed(caught);}
            if(failure!=null)throw failure;
        };
        if(com.mojang.blaze3d.systems.RenderSystem.isOnRenderThread())release.run();
        else net.minecraft.client.Minecraft.getInstance().execute(release::run);
    }

    public static void nextFrame() {
        frameIndex++;
        // Called after rendering has finished. Cached samplers are borrowed only for that
        // frame; retaining inactive ones also retains their native animation sources.
        var entries = NATIVE.values().iterator();
        while (entries.hasNext()) {
            var entry = entries.next();
            if (frameIndex - entry.lastUsedFrame > 2) {
                entries.remove();
                entry.pose.close();
            }
        }
    }

    public static long frameIndex() {
        return frameIndex;
    }

    private record Key(boolean runtimeOnly, String clipName, int definitionId, int animationSetId,
                       String reload, String handAction, String inspect, String recoil) {
        private static Key of(AnimationPose pose, GunDefinition definition, GunAnimationCache.AnimationSet animationSet,
                              boolean runtimeOnly, RuntimeBaseSample baseSample,
                              RuntimeAnimationSnapshot animationSnapshot) {
            String clipName = baseSample == null
                    ? pose == null || pose.clip() == null ? "" : Integer.toHexString(System.identityHashCode(pose.clip()))
                    : baseSample.clipName();
            if (animationSnapshot != null) {
                return new Key(runtimeOnly, clipName, System.identityHashCode(definition), System.identityHashCode(animationSet),
                        "snapshot:" + animationSnapshot.cacheSignature(), "", "", "");
            }
            RuntimeAnimationChannelHandler channels = RuntimeGunClient.INSTANCE.animations();
            return new Key(runtimeOnly, clipName, System.identityHashCode(definition), System.identityHashCode(animationSet),
                    sequenceKey(channels.channel("reload")),
                    sequenceKey(channels.channel("hand_action")),
                    sequenceKey(channels.channel("inspect")),
                    sequenceKey(channels.channel("recoil")) + "|" + sequenceKey(channels.channel("switch_fire_mode"))
                            + "|" + sequenceKey(channels.channel("aim_transition"))
                            + "|" + sequenceKey(channels.channel("sprint"))
                            + "|" + sequenceKey(channels.channel("empty_state")));
        }

        private static String sequenceKey(RuntimeAnimationChannelHandler.Sequence sequence) {
            if (sequence == null) return "";
            return sequence.clipName();
        }
    }
}
