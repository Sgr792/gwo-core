package com.sgr792.gwo.client.armor;

import com.sgr792.gwo.GwoMod;
import com.sgr792.gwo.client.animation.ExternalGltfAnimationLoader;
import com.sgr792.gwo.client.animation.GunAnimationCache;
import com.sgr792.gwo.client.runtime.RuntimeAnimationChannelHandler;
import com.sgr792.gwo.content.GunDefinition;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.resources.Identifier;

/** Owns the authored armor-plate enter/loop/exit animation package. */
final class ArmorPlateAnimationRuntime {
    static final String RAISE = "armor_plate_raise";
    static final String IDLE = "armor_plate_idle";
    static final String IDLE_NON_LOOP = "armor_plate_idle_non_loop";
    static final String DROP = "armor_plate_drop";
    static final String EVENT_OPEN = "armor_open";
    static final String EVENT_INSERT_RAISE = "armor_insert_raise";
    static final String EVENT_LOOP_BEGIN = "armor_loop_begin";
    static final String EVENT_COMMIT = "armor_commit";
    static final String EVENT_CLOSE = "armor_close";

    private static final String CHANNEL = "armor_plate";
    private static final Identifier ANIMATIONS = Identifier.fromNamespaceAndPath(
            GwoMod.MOD_ID, "gltf/equipment/armor.anim.glb");
    private static final float RAISE_FALLBACK = frames(46);
    private static final float IDLE_FALLBACK = frames(33);
    private static final float DROP_FALLBACK = frames(11);

    private final RuntimeAnimationChannelHandler channels = new RuntimeAnimationChannelHandler();
    private final com.sgr792.gwo.client.runtime.NativeAnimationClockOwner nativeClock =
            new com.sgr792.gwo.client.runtime.NativeAnimationClockOwner(channels);
    private boolean nativeBound;
    private final float fixedRaiseDuration;
    private final float fixedIdleDuration;
    private final float fixedDropDuration;
    private GunAnimationCache.AnimationSet animations;

    ArmorPlateAnimationRuntime() {
        this(0.0F, 0.0F, 0.0F);
    }

    ArmorPlateAnimationRuntime(float raiseDuration, float idleDuration, float dropDuration) {
        fixedRaiseDuration = Math.max(0.0F, raiseDuration);
        fixedIdleDuration = Math.max(0.0F, idleDuration);
        fixedDropDuration = Math.max(0.0F, dropDuration);
    }

    void startRaise() {
        bindNative();
        channels.start(CHANNEL, RAISE, duration(RAISE, fixedRaiseDuration, RAISE_FALLBACK),
                false, false, 1.0F, 0.0F, null, List.of(
                        command(0.0F, EVENT_OPEN),
                        command(frames(23), EVENT_INSERT_RAISE),
                        command(frames(32), EVENT_COMMIT)), RAISE);
        channels.append(CHANNEL, IDLE, duration(IDLE, fixedIdleDuration, IDLE_FALLBACK),
                true, false, 1.0F, 0.0F, null, List.of(
                        command(0.0F, EVENT_LOOP_BEGIN),
                        command(frames(21), EVENT_COMMIT)), IDLE);
    }

    void startDrop() {
        bindNative();
        channels.start(CHANNEL, DROP, duration(DROP, fixedDropDuration, DROP_FALLBACK),
                false, false, 1.0F, 0.0F, null,
                List.of(command(0.0F, EVENT_CLOSE)), DROP);
    }

    void prepare(long nowMs) {
        channels.prepareStructural(nowMs);
    }

    void clear() {
        channels.clear(CHANNEL);
    }

    List<String> pollEvents() {
        List<RuntimeAnimationChannelHandler.AnimationCommandEvent> events = channels.pollCommands();
        return events.isEmpty() ? List.of()
                : events.stream().map(event -> event.command().type()).toList();
    }

    Sample sample() {
        RuntimeAnimationChannelHandler.Sequence sequence = channels.channel(CHANNEL);
        return sequence == null ? null : new Sample(sequence.clipName(), sequence.logicalState(),
                sequence.timeSeconds(), sequence.progress(), IDLE.equals(sequence.clipName()));
    }

    GunAnimationCache.AnimationSet animations() {
        if (animations != null) return animations;
        GunAnimationCache.AnimationSet loaded = ExternalGltfAnimationLoader.load(ANIMATIONS);
        if (loaded.isEmpty()) {
            animations = loaded;
            return animations;
        }
        animations = withLoopPolicy(loaded);
        return animations;
    }

    static GunAnimationCache.AnimationSet withLoopPolicy(GunAnimationCache.AnimationSet loaded) {
        Map<String, GunAnimationCache.Clip> clips = new HashMap<>();
        loaded.clips().forEach((name, clip) -> clips.put(name,
                new GunAnimationCache.Clip(clip.length(), IDLE.equals(name), clip.bones(), clip.nativeOnly(), clip.nativeSource())));
        return new GunAnimationCache.AnimationSet(Map.copyOf(clips));
    }

    private void bindNative() {
        if (nativeBound || fixedRaiseDuration > 0) return;
        try {
            var target = com.sgr792.gwo.client.jme.ProtectedRuntimeModels.find(
                    Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, "gltf/equipment/armor.glb"));
            if (target != null) bindNative(target);
        } catch (java.io.IOException failure) { throw new java.io.UncheckedIOException(failure); }
    }

    void bindNative(com.sgr792.gwo.client.jme.ProtectedRuntimeModels.Model target) {
        var set = animations();
        nativeClock.bind(target, () -> com.sgr792.gwo.client.jme.ProtectedRuntimeModels.openPose(target, false, set),
                java.util.function.UnaryOperator.identity());
        nativeBound = true;
    }

    com.sgr792.gwo.media.RuntimePose nativePose() {
        bindNative();
        if (!nativeBound) throw new IllegalStateException("Protected armor animation owner unavailable");
        Sample value = sample();
        if (value == null) return null;
        var pose = nativeClock.pose();
        try { pose.configure(new com.sgr792.gwo.media.RuntimePose.Graph(value.clipName(), CHANNEL, value.timeSeconds(), List.of())); }
        catch (java.io.IOException failure) { throw new java.io.UncheckedIOException(failure); }
        return pose;
    }

    void reset() {
        channels.clearAll();
        nativeClock.close();
        nativeBound = false;
        animations = null;
    }

    private float duration(String clipName, float fixed, float fallback) {
        if (fixed > 0.0F) return fixed;
        GunAnimationCache.Clip clip = animations().exactClip(clipName);
        return clip == null || clip.length() <= 0.0F ? fallback : clip.length();
    }

    private static float frames(int frames) {
        return frames / 30.0F;
    }

    private static GunDefinition.AnimationCommand command(float time, String type) {
        return new GunDefinition.AnimationCommand(time, type, List.of(), "", null,
                "", "", 0.0F, 0.0F, type);
    }

    record Sample(String clipName, String logicalState, float timeSeconds,
                  float progress, boolean looping) {
    }
}
