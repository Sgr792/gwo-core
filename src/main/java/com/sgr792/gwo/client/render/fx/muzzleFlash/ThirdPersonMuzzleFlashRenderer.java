package com.sgr792.gwo.client.render.fx.muzzleFlash;

import com.mojang.blaze3d.vertex.PoseStack;
import com.sgr792.gwo.client.render.fx.FxBudget;
import com.sgr792.gwo.client.render.entity.ThirdPersonTracerPoseManager;
import com.sgr792.gwo.compat.IrisCompat;
import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.item.GunData;
import com.sgr792.gwo.client.thirdperson.OwnerQualifiedGunKey;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import com.sgr792.gwo.client.render.GwoGeometryBatch;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;

public final class ThirdPersonMuzzleFlashRenderer {
    private static final int MAX_TASKS = 24;
    private static final long MAX_LIFE_MS = 160L;
    private static final long PENDING_LIFE_MS = 250L;
    private static final Map<OwnerQualifiedGunKey, Long> PENDING_SHOTS = new HashMap<>();
    private static final Map<OwnerQualifiedGunKey, FireSnapshot> FIRE_SNAPSHOTS = new HashMap<>();
    private static final Deque<FlashTask> TASKS = new ArrayDeque<>();
    private static final Deque<DualShot> DUAL_SHOTS = new ArrayDeque<>();
    private static final Vector3f BUDGET_POSITION = new Vector3f();
    private static final PoseStack TASK_POSE = new PoseStack();

    private ThirdPersonMuzzleFlashRenderer() {
    }

    public static void markRemoteShot(UUID ownerId, int entityId, String identityId, long fireEventId,
                                      Vec3 direction, Vec3 endpoint, boolean tracer,
                                      GunDefinition.MuzzleEffectSettings settings,
                                      com.sgr792.gwo.item.WeaponHand hand) {
        markRemoteShot(ownerId, entityId, identityId, fireEventId, direction, endpoint, tracer, settings);
        if (hand == com.sgr792.gwo.item.WeaponHand.SINGLE) return;
        long now = System.currentTimeMillis();
        DUAL_SHOTS.removeIf(s -> now - s.time() > PENDING_LIFE_MS);
        while (DUAL_SHOTS.size() >= MAX_TASKS) DUAL_SHOTS.removeFirst();
        DUAL_SHOTS.addLast(new DualShot(OwnerQualifiedGunKey.of(ownerId, identityId), hand,
                fireEventId, direction, settings, now));
    }

    public static void renderDual(UUID ownerId, ItemStack stack, GunDefinition definition,
                                 com.sgr792.gwo.client.jme.JmeBonePoseSampler sampler,
                                 com.sgr792.gwo.client.render.context.FirstPersonGunRenderContext graph,
                                 Matrix4f gunPose, GwoGeometryBatch buffers) {
        if (!capturePassAllowed(IrisCompat.isRenderingShadowPass()) || buffers == null) return;
        OwnerQualifiedGunKey key = key(ownerId, stack);
        long now = System.currentTimeMillis();
        var iterator = DUAL_SHOTS.iterator();
        while (iterator.hasNext()) {
            var shot = iterator.next();
            if (now - shot.time() > PENDING_LIFE_MS) { iterator.remove(); continue; }
            if (!shot.key().equals(key)) continue;
            var marker = com.sgr792.gwo.client.render.context.RenderGraphMarkerResolver.resolveIndexed(
                    graph, sampler, definition.skeleton().muzzleBone() + "_" + shot.hand().suffix(), null, true);
            if (marker == null) continue;
            Matrix4f raw = new Matrix4f(gunPose).mul(marker.modelMatrix());
            var effect = MuzzleEffectResolver.fromSnapshot(raw, shot.settings());
            if (hasVisibleFlame(shot.settings())) push(key, effect.pose(), shot.settings(), now);
            if (ownerId != null && Minecraft.getInstance().level != null) {
                var player = Minecraft.getInstance().level.getPlayerByUUID(ownerId);
                if (player != null) ThirdPersonTracerPoseManager.capture(player, shot.event(), shot.direction(), raw);
            }
            iterator.remove();
        }
        PENDING_SHOTS.remove(key);
        // Each flash keeps its captured gun's pose; one hand never relocates the other hand's flash.
        renderTasks(key, buffers, now, null);
    }

    private record DualShot(OwnerQualifiedGunKey key, com.sgr792.gwo.item.WeaponHand hand,
                            long event, Vec3 direction, GunDefinition.MuzzleEffectSettings settings, long time) {}

    public static void markShot(UUID ownerId, int entityId, ItemStack stack, long fireEventId,
                                Vec3 shotDirection, Vec3 shotEndpoint) {
        OwnerQualifiedGunKey key = key(ownerId, stack);
        if (key == null) return;
        FIRE_SNAPSHOTS.put(key, new FireSnapshot(
                fireEventId, true, null, shotDirection, System.currentTimeMillis()));
        markPendingForKey(key, System.currentTimeMillis());
    }

    public static void markRemoteShot(UUID ownerId, int entityId, String identityId, long fireEventId,
                                      Vec3 shotDirection, Vec3 shotEndpoint,
                                      boolean tracerVisible,
                                      GunDefinition.MuzzleEffectSettings muzzleModifierState) {
        OwnerQualifiedGunKey key = OwnerQualifiedGunKey.of(ownerId, identityId);
        if (!key.valid() || key.ownerless()) return;
        FIRE_SNAPSHOTS.put(key, new FireSnapshot(fireEventId, true, muzzleModifierState, shotDirection,
                System.currentTimeMillis()));
        markPendingForKey(key, System.currentTimeMillis());
    }

    public static void markRemoteShot(UUID ownerId, int entityId, String identityId, long fireEventId,
                                      Vec3 shotDirection, Vec3 shotEndpoint,
                                      GunDefinition.MuzzleEffectSettings muzzleModifierState) {
        markRemoteShot(ownerId, entityId, identityId, fireEventId,
                shotDirection, shotEndpoint, true, muzzleModifierState);
    }

    public static void markRemoteShot(String identityId, long fireEventId,
                                      GunDefinition.MuzzleEffectSettings muzzleModifierState) {
        OwnerQualifiedGunKey key = OwnerQualifiedGunKey.ownerless(identityId);
        if (!key.valid()) return;
        FIRE_SNAPSHOTS.put(key, new FireSnapshot(fireEventId, true, muzzleModifierState, null,
                System.currentTimeMillis()));
        markPendingForKey(key, System.currentTimeMillis());
    }

    public static void markRemoteShot(UUID ownerId, String identityId, long fireEventId,
                                      GunDefinition.MuzzleEffectSettings muzzleModifierState) {
        OwnerQualifiedGunKey key = OwnerQualifiedGunKey.of(ownerId, identityId);
        if (!key.valid() || key.ownerless()) return;
        FIRE_SNAPSHOTS.put(key, new FireSnapshot(fireEventId, true, muzzleModifierState, null,
                System.currentTimeMillis()));
        markPendingForKey(key, System.currentTimeMillis());
    }

    public static FireSnapshot snapshot(String identityId, GunDefinition.MuzzleEffectSettings fallback) {
        return snapshot(null, identityId, fallback);
    }

    public static FireSnapshot snapshot(UUID ownerId, String identityId,
                                        GunDefinition.MuzzleEffectSettings fallback) {
        OwnerQualifiedGunKey key = OwnerQualifiedGunKey.of(ownerId, identityId);
        FireSnapshot snapshot = key.valid() ? FIRE_SNAPSHOTS.get(key) : null;
        if (snapshot == null || System.currentTimeMillis() - snapshot.requestedAtMs() > PENDING_LIFE_MS) {
            if (snapshot != null) {
                FIRE_SNAPSHOTS.remove(key, snapshot);
                PENDING_SHOTS.remove(key);
            }
            return new FireSnapshot(-1L, false, fallback, null, 0L);
        }
        return snapshot.muzzleModifierState() == null
                ? new FireSnapshot(snapshot.fireEventId(), snapshot.shooting(), fallback,
                        snapshot.shotDirection(),
                        snapshot.requestedAtMs())
                : snapshot;
    }

    public static void discardPending(ItemStack stack) {
        discardPending(null, stack);
    }

    public static void discardPending(UUID ownerId, ItemStack stack) {
        OwnerQualifiedGunKey key = key(ownerId, stack);
        if (key != null) {
            PENDING_SHOTS.remove(key);
        }
    }

    public static void render(ItemStack stack, Matrix4f currentMuzzlePose, GwoGeometryBatch buffers,
                              GunDefinition.MuzzleEffectSettings settings) {
        if (!capturePassAllowed(IrisCompat.isRenderingShadowPass())) return;
        if (currentMuzzlePose == null || buffers == null) return;
        OwnerQualifiedGunKey key = key(null, stack);
        long now = System.currentTimeMillis();
        if (key != null && consumePendingForKey(key, now) && hasVisibleFlame(settings)) {
            push(key, currentMuzzlePose, settings, now);
        }
        renderTasks(key, buffers, now, currentMuzzlePose);
    }

    public static void render(ItemStack stack, MuzzleEffectResolver.MuzzleEffect effect, GwoGeometryBatch buffers,
                              GunDefinition definition) {
        render(null, stack, effect, buffers, definition);
    }

    public static void render(UUID ownerId, ItemStack stack, MuzzleEffectResolver.MuzzleEffect effect,
                              GwoGeometryBatch buffers, GunDefinition definition) {
        if (!capturePassAllowed(IrisCompat.isRenderingShadowPass())) return;
        if (effect == null || effect.rawPose() == null || buffers == null) {
            discardPending(ownerId, stack);
            return;
        }
        OwnerQualifiedGunKey key = key(ownerId, stack);
        long now = System.currentTimeMillis();
        FireSnapshot snapshot = key == null ? null : FIRE_SNAPSHOTS.get(key);
        ShotCapturePlan plan = planShotCapture(key, effect, 0L, now);
        if (plan.recordTracerPose() && ownerId != null && snapshot != null
                && Minecraft.getInstance().level != null) {
            for (net.minecraft.world.entity.player.Player player : Minecraft.getInstance().level.players()) {
                if (ownerId.equals(player.getUUID())) {
                    ThirdPersonTracerPoseManager.capture(player, snapshot.fireEventId(),
                            snapshot.shotDirection(), effect.rawPose());
                    break;
                }
            }
        }
        if (plan.recordFlash()) {
            push(key, effect.pose(), effect.settings(), now);
        }
        renderTasks(key, buffers, now, effect.pose());
    }

    static boolean capturePassAllowed(boolean shadowPass) {
        return !shadowPass;
    }

    public static void clear() {
        DUAL_SHOTS.clear();
        PENDING_SHOTS.clear();
        FIRE_SNAPSHOTS.clear();
        TASKS.clear();
        ThirdPersonTracerPoseManager.clear();

    }

    public static void clearIdentity(String identityId) {
        clearIdentity(null, identityId);
    }

    public static void clearIdentity(UUID ownerId, String identityId) {
        OwnerQualifiedGunKey key = OwnerQualifiedGunKey.of(ownerId, identityId);
        if (!key.valid()) return;
        PENDING_SHOTS.remove(key);
        FIRE_SNAPSHOTS.remove(key);
        DUAL_SHOTS.removeIf(shot -> key.equals(shot.key()));
        TASKS.removeIf(task -> key.equals(task.key()));
    }

    static boolean markPendingForKey(String key, long now) {
        return markPendingForKey(OwnerQualifiedGunKey.ownerless(key), now);
    }

    private static boolean markPendingForKey(OwnerQualifiedGunKey key, long now) {
        if (key == null || !key.valid()) return false;
        retainOwnerIdentity(key);
        PENDING_SHOTS.put(key, now);
        return true;
    }

    private static void retainOwnerIdentity(OwnerQualifiedGunKey active) {
        if (active.ownerless()) return;
        PENDING_SHOTS.keySet().removeIf(key -> active.ownerId().equals(key.ownerId()) && !active.equals(key));
        FIRE_SNAPSHOTS.keySet().removeIf(key -> active.ownerId().equals(key.ownerId()) && !active.equals(key));
        TASKS.removeIf(task -> active.ownerId().equals(task.key().ownerId()) && !active.equals(task.key()));
    }

    static boolean consumePendingForKey(String key, long now) {
        return consumePendingForKey(OwnerQualifiedGunKey.ownerless(key), now);
    }

    private static boolean consumePendingForKey(OwnerQualifiedGunKey key, long now) {
        Long requestedAt = PENDING_SHOTS.remove(key);
        return requestedAt != null && now - requestedAt <= PENDING_LIFE_MS;
    }

    static int pendingCount() {
        return PENDING_SHOTS.size();
    }

    static ShotCapturePlan planShotCapture(String key, MuzzleEffectResolver.MuzzleEffect effect,
                                           long fallbackRequestedAt, long now) {
        return planShotCapture(
                OwnerQualifiedGunKey.ownerless(key), effect, fallbackRequestedAt, now);
    }

    private static ShotCapturePlan planShotCapture(OwnerQualifiedGunKey key, MuzzleEffectResolver.MuzzleEffect effect,
                                                    long fallbackRequestedAt, long now) {
        boolean pending = key != null && consumePendingForKey(key, now);
        if (!pending && fallbackRequestedAt > 0L) {
            pending = now - fallbackRequestedAt <= PENDING_LIFE_MS;
        }
        if (!pending || effect == null || effect.rawPose() == null) {
            return ShotCapturePlan.none();
        }
        boolean recordFlash = effect.visible() && effect.pose() != null && hasVisibleFlame(effect.settings());
        return new ShotCapturePlan(recordFlash, true);
    }

    static void push(OwnerQualifiedGunKey key, Matrix4f muzzlePose,
                     GunDefinition.MuzzleEffectSettings settings, long now) {
        if (TASKS.size() >= MAX_TASKS) {
            TASKS.removeLast();

        }
        TASKS.addFirst(new FlashTask(key, now, new Matrix4f(muzzlePose), settings));

    }

    private static void renderTasks(OwnerQualifiedGunKey key, GwoGeometryBatch buffers, long now,
                                    Matrix4f currentMuzzlePose) {
        renderTasks(key, buffers, now, currentMuzzlePose, (pose, source, startTime, settings) -> {
            MuzzleFlashRenderer.COMMON.render(pose, source, startTime, false, settings,
                    settings == null ? 0.9F : settings.flameAlpha(), 0.0F);
            return true;
        });
    }

    static int renderTasks(String key, GwoGeometryBatch buffers, long now, TaskSubmitter submitter) {
        return renderTasks(OwnerQualifiedGunKey.ownerless(key), buffers, now, null, submitter);
    }

    static int renderTasks(String key, GwoGeometryBatch buffers, long now,
                           Matrix4f currentMuzzlePose, TaskSubmitter submitter) {
        return renderTasks(OwnerQualifiedGunKey.ownerless(key), buffers, now,
                currentMuzzlePose, submitter);
    }

    private static int renderTasks(OwnerQualifiedGunKey key, GwoGeometryBatch buffers, long now,
                                   Matrix4f currentMuzzlePose, TaskSubmitter submitter) {
        int emitted = 0;
        for (Iterator<FlashTask> iterator = TASKS.iterator(); iterator.hasNext();) {
            FlashTask task = iterator.next();
            if (!task.alive(now)) {
                iterator.remove();
                continue;
            }
            if (key == null || !key.equals(task.key())) {
                continue;
            }
            if (IrisCompat.isRenderingShadowPass()) continue;
            Matrix4f renderPose = currentMuzzlePose == null ? task.muzzlePose() : currentMuzzlePose;
            renderPose.getTranslation(BUDGET_POSITION);
            double distanceSquared = BUDGET_POSITION.lengthSquared();
            if (!FxBudget.allow(FxBudget.Kind.MUZZLE,
                    FxBudget.priority(false, distanceSquared), distanceSquared, true)) {
                continue;
            }
            TASK_POSE.last().pose().set(renderPose);
            GunDefinition.MuzzleEffectSettings settings = task.settings();
            for (MuzzleSparkBurst burst : task.sparks) {
                burst.render(buffers, now, settings == null ? 0.9F : settings.flameAlpha());
            }
            if (submitter != null && submitter.submit(TASK_POSE.last(), buffers, task.startTime(), settings)
                    && !task.emissionRecorded()) {
                task.recordEmission();
                emitted++;

            }
        }
        return emitted;
    }

    private static boolean hasVisibleFlame(GunDefinition.MuzzleEffectSettings settings) {
        return settings == null || settings.hasVisibleFlame();
    }

    private static OwnerQualifiedGunKey key(UUID ownerId, ItemStack stack) {
        if (stack == null || stack.isEmpty() || GunData.contentId(stack) == null) return null;
        OwnerQualifiedGunKey key = OwnerQualifiedGunKey.of(ownerId, GunData.identityId(stack));
        return key.valid() ? key : null;
    }

    private static final class FlashTask {
        private final OwnerQualifiedGunKey key;
        private final long startTime;
        private final Matrix4f muzzlePose;
        private final GunDefinition.MuzzleEffectSettings settings;
        private boolean emissionRecorded;
        private final MuzzleSparkBurst[] sparks;

        private FlashTask(OwnerQualifiedGunKey key, long startTime, Matrix4f muzzlePose,
                          GunDefinition.MuzzleEffectSettings settings) {
            this.key = key;
            this.startTime = startTime;
            this.muzzlePose = muzzlePose;
            this.settings = settings;
            this.sparks = MuzzleSparkBurst.capture(muzzlePose, settings, startTime, false);
        }

        private boolean alive(long now) {
            return now - startTime <= Math.max(MAX_LIFE_MS, settings == null ? 0L
                    : settings.visual().maxFlameDurationMs());
        }

        private OwnerQualifiedGunKey key() {
            return key;
        }

        private long startTime() {
            return startTime;
        }

        private Matrix4f muzzlePose() {
            return muzzlePose;
        }

        private GunDefinition.MuzzleEffectSettings settings() {
            return settings;
        }

        private boolean emissionRecorded() {
            return emissionRecorded;
        }

        private void recordEmission() {
            emissionRecorded = true;
        }
    }

    @FunctionalInterface
    interface TaskSubmitter {
        boolean submit(PoseStack.Pose pose, GwoGeometryBatch buffers, long startTime,
                       GunDefinition.MuzzleEffectSettings settings);
    }

    record ShotCapturePlan(boolean recordFlash, boolean recordTracerPose) {
        private static ShotCapturePlan none() {
            return new ShotCapturePlan(false, false);
        }
    }

    public record FireSnapshot(long fireEventId, boolean shooting,
                               GunDefinition.MuzzleEffectSettings muzzleModifierState,
                               Vec3 shotDirection,
                               long requestedAtMs) {}
}
