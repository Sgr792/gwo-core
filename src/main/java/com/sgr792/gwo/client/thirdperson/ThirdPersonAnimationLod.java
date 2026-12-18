package com.sgr792.gwo.client.thirdperson;

import com.sgr792.gwo.client.GltfModelCache;
import com.sgr792.gwo.client.jme.JmeBonePoseSampler;
import com.sgr792.gwo.client.animation.AnimationPose;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.LivingEntity;

/**
 * Distance-based update scheduler and persistent pose storage for third-person guns.
 *
 * <p>Rendering, procedural aim motion, arms, muzzle FX and attachment placement still run every
 * visible frame. Only the expensive authored bone animation is sampled less often at distance.</p>
 */
public final class ThirdPersonAnimationLod {
    static final double NEAR_DISTANCE = 16.0D;
    static final double MEDIUM_DISTANCE = 32.0D;
    private static final long RETAIN_FRAMES = 120L;

    private static final Map<OwnerGunKey, Schedule> SCHEDULES = new HashMap<>();
    private static final Map<GltfModelCache.BakedGltfModel, Map<PoseKey, PoseEntry>> POSES =
            new IdentityHashMap<>();
    private static Object cachedLevel;
    private static long lastPruneFrame = Long.MIN_VALUE;

    private ThirdPersonAnimationLod() {
    }

    public static float sampleTime(LivingEntity owner, String gunIdentity, long gameTick,
                                   long renderFrame, boolean priority) {
        syncLevel();
        if (owner == null || gunIdentity == null || gunIdentity.isBlank()) {
            return gameTick / 20.0F;
        }
        Minecraft minecraft = Minecraft.getInstance();
        boolean local = owner == minecraft.player;
        double distanceSquared = minecraft.gameRenderer.mainCamera().position()
                .distanceToSqr(owner.position());
        int interval = cadenceTicks(distanceSquared, local || priority);
        OwnerGunKey key = new OwnerGunKey(owner.getUUID(), gunIdentity);
        Schedule schedule = SCHEDULES.computeIfAbsent(key, ignored -> new Schedule());
        boolean resumed = schedule.lastRenderedFrame != Long.MIN_VALUE
                && renderFrame - schedule.lastRenderedFrame > 1L;
        schedule.sampleTick = nextSampleTick(schedule.sampleTick, gameTick, interval,
                schedule.lastRenderedFrame == Long.MIN_VALUE || resumed);
        schedule.lastRenderedFrame = renderFrame;
        schedule.lastUsedFrame = renderFrame;
        prune(renderFrame);
        return schedule.sampleTick / 20.0F;
    }

    public static JmeBonePoseSampler sampler(String part, LivingEntity owner, String gunIdentity,
                                             GltfModelCache.BakedGltfModel model, AnimationPose pose) {
        if (owner == null || model == null || pose == null
                || gunIdentity == null || gunIdentity.isBlank()) {
            return JmeBonePoseSampler.create(model, pose);
        }
        syncLevel();
        Map<PoseKey, PoseEntry> byKey = POSES.computeIfAbsent(model, ignored -> new HashMap<>());
        PoseKey key = new PoseKey(owner.getUUID(), gunIdentity, part == null ? "" : part);
        PoseEntry entry = byKey.get(key);
        long frame = com.sgr792.gwo.client.runtime.RuntimeBonePoseCache.frameIndex();
        if (entry == null || entry.clip != pose.clip()
                || model.hasNativePose() && entry.animations != pose.nativeAnimations()) {
            if (entry != null) {
                entry.sampler.close();
                byKey.remove(key);
            }
            entry = new PoseEntry(JmeBonePoseSampler.createIsolated(model, pose), pose.clip(),
                    Float.floatToIntBits(pose.timeSeconds()), frame);
            entry.animations = pose.nativeAnimations();
            byKey.put(key, entry);

        } else if (model.hasNativePose() || entry.timeBits != Float.floatToIntBits(pose.timeSeconds())) {
            // A published native graph can change action/ammo/paired values while its base is held.
            entry.sampler.updateIsolated(pose);
            entry.timeBits = Float.floatToIntBits(pose.timeSeconds());

        } else {

        }
        entry.lastUsedFrame = frame;
        return entry.sampler;
    }

    /** Retire idle native owners even while no third-person entity is being rendered. */
    public static void endFrame(long frame) {
        syncLevel();
        prune(frame);
    }

    public static void clearOwner(UUID ownerId) {
        if (ownerId == null) return;
        SCHEDULES.keySet().removeIf(key -> ownerId.equals(key.ownerId()));
        for (Map<PoseKey, PoseEntry> entries : POSES.values()) {
            retire(entries, (key, entry) -> ownerId.equals(key.ownerId()));
        }
    }

    public static void clear() {
        SCHEDULES.clear();
        for (var entries : POSES.values()) retire(entries, (key, entry) -> true);
        POSES.clear();
        cachedLevel = null;
        lastPruneFrame = Long.MIN_VALUE;
    }

    static int cadenceTicks(double distanceSquared, boolean priority) {
        if (priority) return 1;
        if (!Double.isFinite(distanceSquared) || distanceSquared < 0.0D) return 1;
        if (distanceSquared <= NEAR_DISTANCE * NEAR_DISTANCE) return 1;
        if (distanceSquared <= MEDIUM_DISTANCE * MEDIUM_DISTANCE) return 2;
        return 4;
    }

    static long nextSampleTick(long previousSampleTick, long gameTick, int interval, boolean force) {
        int safeInterval = Math.max(1, interval);
        if (force || previousSampleTick == Long.MIN_VALUE || gameTick < previousSampleTick
                || gameTick - previousSampleTick >= safeInterval) {
            return gameTick;
        }
        return previousSampleTick;
    }

    private static void syncLevel() {
        Object level = Minecraft.getInstance().level;
        if (cachedLevel == level) return;
        clear();
        cachedLevel = level;
        lastPruneFrame = Long.MIN_VALUE;
    }

    private static void prune(long frame) {
        if (lastPruneFrame != Long.MIN_VALUE && frame >= lastPruneFrame
                && frame - lastPruneFrame < RETAIN_FRAMES) return;
        lastPruneFrame = frame;
        SCHEDULES.values().removeIf(schedule -> stale(frame, schedule.lastUsedFrame));
        Iterator<Map<PoseKey, PoseEntry>> models = POSES.values().iterator();
        while (models.hasNext()) {
            Map<PoseKey, PoseEntry> entries = models.next();
            retire(entries, (key, entry) -> stale(frame, entry.lastUsedFrame));
            if (entries.isEmpty()) models.remove();
        }
    }

    private static boolean stale(long frame, long lastUsedFrame) {
        return frame < lastUsedFrame || frame - lastUsedFrame > RETAIN_FRAMES;
    }

    /** Remove only after successful release, so a failed close remains retryable. */
    private static void retire(Map<PoseKey, PoseEntry> entries,
                               java.util.function.BiPredicate<PoseKey, PoseEntry> predicate) {
        RuntimeException failure = null;
        var iterator = entries.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            if (!predicate.test(entry.getKey(), entry.getValue())) continue;
            try { entry.getValue().sampler.close(); iterator.remove(); }
            catch (RuntimeException caught) {
                if (failure == null) failure = caught; else failure.addSuppressed(caught);
            }
        }
        if (failure != null) throw failure;
    }

    private record OwnerGunKey(UUID ownerId, String gunIdentity) {
    }

    private record PoseKey(UUID ownerId, String gunIdentity, String part) {
    }

    private static final class Schedule {
        private long sampleTick = Long.MIN_VALUE;
        private long lastRenderedFrame = Long.MIN_VALUE;
        private long lastUsedFrame = Long.MIN_VALUE;
    }

    private static final class PoseEntry {
        private final JmeBonePoseSampler sampler;
        private final Object clip;
        private com.sgr792.gwo.client.animation.GunAnimationCache.AnimationSet animations;
        private int timeBits;
        private long lastUsedFrame;

        private PoseEntry(JmeBonePoseSampler sampler, Object clip, int timeBits, long lastUsedFrame) {
            this.sampler = sampler;
            this.clip = clip;
            this.timeBits = timeBits;
            this.lastUsedFrame = lastUsedFrame;
        }
    }
}
