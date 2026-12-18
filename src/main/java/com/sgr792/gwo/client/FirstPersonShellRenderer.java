package com.sgr792.gwo.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.sgr792.gwo.client.animation.AnimationPose;
import com.sgr792.gwo.client.camera.GunWeaponStatus;
import com.sgr792.gwo.client.jme.JmeBonePoseSampler;
import com.sgr792.gwo.client.render.context.FirstPersonGunRenderContext;
import com.sgr792.gwo.client.render.delayed.DelayedFirstPersonFxTasks;
import com.sgr792.gwo.client.render.delayed.FirstPersonFxTaskQueue;
import com.sgr792.gwo.client.render.delayed.PendingShotFxEvent;
import com.sgr792.gwo.client.render.delayed.ShotFxEvent;
import com.sgr792.gwo.client.render.delayed.Stage;
import com.sgr792.gwo.client.render.entity.FirstPersonTracerSnapshotManager;
import com.sgr792.gwo.client.render.fx.bulletshell.BulletShellHandler;
import com.sgr792.gwo.client.render.fx.bulletshell.BulletShellRenderer;
import com.sgr792.gwo.client.render.fx.muzzleFlash.FirstPersonMuzzleFlashRenderer;
import com.sgr792.gwo.client.render.fx.muzzleFlash.MuzzleEffectResolver;
import com.sgr792.gwo.client.render.fx.muzzleFlash.MuzzleEffectResolver.MuzzleEffect;
import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.item.GunData;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.client.Minecraft;
import net.minecraft.util.LightCoordsUtil;
import com.sgr792.gwo.client.render.GwoGeometryBatch;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;

public final class FirstPersonShellRenderer {
    private static final int MAX_SHELLS = 20;
    private static final int MAX_PENDING_MUZZLE = 12;
    private static final int MAX_PENDING_SHOTS = 20;
    private static final long SHOT_EJECT_DEDUPE_MS = 500L;
    private static final FirstPersonFxTaskQueue FX_TASKS =
            new FirstPersonFxTaskQueue(MAX_PENDING_SHOTS, MAX_PENDING_MUZZLE, MAX_SHELLS);
    private static final ShellEjectDeduper SHELL_DEDUPER = new ShellEjectDeduper(SHOT_EJECT_DEDUPE_MS);
    private static final List<DelayedFirstPersonFxTasks.Task> TRACER_DRAIN_BUFFER = new ArrayList<>(MAX_PENDING_SHOTS);
    private static final List<DelayedFirstPersonFxTasks.Task> STAGE_DRAIN_BUFFER = new ArrayList<>(MAX_PENDING_SHOTS);
    private static final List<PendingShotFxEvent> PENDING_SHOT_BUFFER = new ArrayList<>(MAX_PENDING_SHOTS);
    private static final AtomicLong SOURCE_FIRE_EVENT_SEQUENCE = new AtomicLong();
    private static final FirstPersonFxViewGate VIEW_GATE = new FirstPersonFxViewGate();

    private FirstPersonShellRenderer() {
    }

    public static void requestEject() {
        if (!acceptsCurrentView()) return;
        if (!SHELL_DEDUPER.allowAnimationEject(System.currentTimeMillis(),
                FX_TASKS.count(DelayedFirstPersonFxTasks.Type.SHOT))) {
            return;
        }
        FX_TASKS.requestAnimationShell();
    }

    /** Queues a mechanically timed ejection such as a pump or bolt cycle. */
    public static void requestMechanicalEject() {
        if (!acceptsCurrentView()) return;
        if (FX_TASKS.count(DelayedFirstPersonFxTasks.Type.ANIMATION_SHELL) > 0) return;
        FX_TASKS.requestAnimationShell();
    }

    public static void requestMuzzleFlash() {
        if (!acceptsCurrentView()) return;
        if (!SHELL_DEDUPER.allowAnimationEject(System.currentTimeMillis(),
                FX_TASKS.count(DelayedFirstPersonFxTasks.Type.SHOT))) {
            return;
        }
        FX_TASKS.requestMuzzle();
    }

    public static void requestShotEffects(ItemStack stack, GunDefinition definition,
                                          long sourceFireEventId, Vec3 direction, Vec3 rayEndpoint,
                                          boolean includeTracer) {
        requestShotEffects(stack, definition, sourceFireEventId, direction, rayEndpoint, includeTracer,
                com.sgr792.gwo.item.WeaponHand.SINGLE);
    }

    public static void requestShotEffects(ItemStack stack, GunDefinition definition,
                                          long sourceFireEventId, Vec3 direction, Vec3 rayEndpoint,
                                          boolean includeTracer, com.sgr792.gwo.item.WeaponHand hand) {
        com.sgr792.gwo.client.render.fx.WeaponHeatEffects.shot(
                com.sgr792.gwo.client.render.fx.WeaponHeatEffects.localOwner(), stack, definition, sourceFireEventId);
        if (!acceptsCurrentView()) return;

            long gameTime = clientGameTime();
            GunDefinition.MuzzleEffectSettings settings = MuzzleEffectResolver.effectiveSettings(stack, definition);
            boolean shotQueued = FX_TASKS.requestPendingShot(new PendingShotFxEvent(sourceGunId(stack),
                    sourceFireEventId, gameTime, direction, rayEndpoint, settings,
                    GunData.loadedAmmoType(stack), includeTracer, hand));
            if (shotQueued) {
                SHELL_DEDUPER.onShotRequested(System.currentTimeMillis(), gameTime);
            }

    }

    static long nextSourceFireEventId() {
        return SOURCE_FIRE_EVENT_SEQUENCE.incrementAndGet();
    }

    static void refreshShotLighting(ItemStack stack, GunDefinition definition) {
        GunWeaponStatus.INSTANCE.markShoot();
        GunDefinition.MuzzleEffectSettings settings = MuzzleEffectResolver.effectiveSettings(stack, definition);
        GunWeaponStatus.INSTANCE.updateMuzzleFlashLighting(shouldEnableMuzzleFlashLighting(settings));
    }

    static boolean shouldEnableMuzzleFlashLighting(GunDefinition.MuzzleEffectSettings settings) {
        return MuzzleEffectResolver.emission(settings).light();
    }

    static boolean shouldRequestMuzzlePoseRefresh(boolean shotQueued) {
        return !shotQueued;
    }

    public static void clear() {
        clearEffects();
        VIEW_GATE.reset();
    }

    public static void updateCameraView(boolean firstPerson) {
        if (VIEW_GATE.update(firstPerson)) clearEffects();
    }

    private static boolean acceptsCurrentView() {
        Minecraft minecraft = Minecraft.getInstance();
        boolean firstPerson = minecraft.options.getCameraType().isFirstPerson();
        updateCameraView(firstPerson);
        if (firstPerson) return true;
        clearEffects();
        return false;
    }

    private static void clearEffects() {
        FX_TASKS.clear();
        FirstPersonTracerSnapshotManager.clear();
        SHELL_DEDUPER.clear();
        BulletShellHandler.clearCache();
        BulletShellRenderer.clear();
        FirstPersonMuzzleFlashRenderer.clear();
    }

    private static long clientGameTime() {
        Minecraft minecraft = Minecraft.getInstance();
        return minecraft.level == null ? Long.MIN_VALUE : minecraft.level.getGameTime();
    }

    private static String sourceGunId(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return "";
        String identity = GunData.identityId(stack);
        return identity == null ? "" : identity;
    }

    public static void capturePending(ItemStack stack, GltfModelCache.BakedGltfModel model, GunDefinition definition, AnimationPose animation,
                                       JmeBonePoseSampler sampler,
                                       PoseStack poseStack, Identifier texture) {
        capturePending(stack, model, definition, animation, sampler, poseStack, texture, null);
    }

    public static void capturePending(ItemStack stack, GltfModelCache.BakedGltfModel model, GunDefinition definition, AnimationPose animation,
                                       JmeBonePoseSampler sampler,
                                       PoseStack poseStack, Identifier texture,
                                       FirstPersonGunRenderContext graphContext) {
        FxRenderSession session = FxRenderSession.of(stack, definition, sampler, poseStack, null, graphContext);
        resolvePendingShots(session);
        captureStagePending(Stage.HIGHEST, session);
        captureStagePending(Stage.HIGH, session);
        captureStagePending(Stage.NORMAL, session);
        captureStagePending(Stage.LOW, session);
        captureStagePending(Stage.LOWEST, session);
    }

    private static void resolvePendingShots(FxRenderSession session) {
        for (PendingShotFxEvent pending : FX_TASKS.drainPendingForGun(session.sourceGunId(), PENDING_SHOT_BUFFER)) {
            FX_TASKS.enqueueResolvedShot(session.resolve(pending));
        }
    }

    public static void captureCurrentMuzzleLight(ItemStack stack, GunDefinition definition,
                                                 JmeBonePoseSampler sampler, PoseStack poseStack,
                                                 FirstPersonGunRenderContext graphContext) {
        FxRenderSession.of(stack, definition, sampler, poseStack, null, graphContext).resolveMuzzleEffect();
    }

    public static void render(PoseStack poseStack, GwoGeometryBatch buffers, int packedLight, int packedOverlay) {
        BulletShellRenderer.renderInFirstPerson(poseStack, buffers, packedLight);
    }

    public static void renderMuzzleFlash(GunDefinition definition, JmeBonePoseSampler sampler,
                                         PoseStack poseStack, GwoGeometryBatch buffers) {
        renderMuzzleFlash(ItemStack.EMPTY, definition, sampler, poseStack, buffers);
    }

    public static void renderMuzzleFlash(ItemStack stack, GunDefinition definition, JmeBonePoseSampler sampler,
                                         PoseStack poseStack, GwoGeometryBatch buffers) {
        Matrix4f gunPose = poseStack == null ? null : poseStack.last().pose();
        renderMuzzleFlash(stack, definition, sampler, gunPose, buffers);
    }

    public static void renderMuzzleFlash(GunDefinition definition, JmeBonePoseSampler sampler,
                                         Matrix4f gunPose, GwoGeometryBatch buffers) {
        renderMuzzleFlash(ItemStack.EMPTY, definition, sampler, gunPose, buffers);
    }

    public static void renderMuzzleFlash(ItemStack stack, GunDefinition definition, JmeBonePoseSampler sampler,
                                         Matrix4f gunPose, GwoGeometryBatch buffers) {
        renderMuzzleFlash(stack, definition, sampler, gunPose, buffers, null);
    }

    public static void renderMuzzleFlash(ItemStack stack, GunDefinition definition, JmeBonePoseSampler sampler,
                                         Matrix4f gunPose, GwoGeometryBatch buffers,
                                         FirstPersonGunRenderContext graphContext) {
        renderMuzzleFlash(stack, definition, sampler, gunPose, buffers, graphContext,
                LightCoordsUtil.FULL_BRIGHT);
    }

    public static void renderMuzzleFlash(ItemStack stack, GunDefinition definition, JmeBonePoseSampler sampler,
                                         Matrix4f gunPose, GwoGeometryBatch buffers,
                                         FirstPersonGunRenderContext graphContext, int packedLight) {
        FxRenderSession session = FxRenderSession.of(stack, definition, sampler, gunPose, buffers, graphContext);
        recordPendingTracers(session);

            MuzzleEffect effect = session.resolveMuzzleEffect();
            GunDefinition.MuzzleEffectSettings settings = effect.settings();
            MuzzleEffectResolver.MuzzleEmission emission = MuzzleEffectResolver.emission(settings);
            float flameAlpha = emission.flameAlpha();
            float smokeAlpha = emission.smokeAlpha();
            GunWeaponStatus weaponStatus = GunWeaponStatus.INSTANCE;
            if (weaponStatus.isUsingScope()) {
                float directFx = MagnifiedScopeOptics.directFxVisibility(
                        weaponStatus.aimingProgress(), 0.50F, 0.92F);
                flameAlpha *= directFx;
                smokeAlpha *= directFx;
            }
            // A stateful smoke cloud is detached into world space when the shot is captured.
            // Mechanical actions can temporarily make an attachment-owned tag_muzzle unavailable;
            // keep rendering the stored cloud instead of aborting its lifetime with the marker.
            FirstPersonMuzzleFlashRenderer.render(effect.visible() ? effect.pose() : null, buffers, settings,
                    flameAlpha, smokeAlpha, packedLight);

    }

    private static void recordPendingTracers(FxRenderSession session) {

            List<DelayedFirstPersonFxTasks.Task> tracers = FX_TASKS.drain(
                    DelayedFirstPersonFxTasks.Type.TRACER, TRACER_DRAIN_BUFFER);
            for (DelayedFirstPersonFxTasks.Task tracer : tracers) {
                session.recordTracer(tracer);
            }

    }

    private static Vec3 matrixTranslation(Matrix4f matrix) {
        if (matrix == null) return null;
        Vector3f translation = matrix.getTranslation(new Vector3f());
        return new Vec3(translation.x(), translation.y(), translation.z());
    }

    private static Vec3 matrixDirection(Matrix4f matrix) {
        if (matrix == null) return null;
        Vector3f direction = matrix.transformDirection(new Vector3f(1.0F, 0.0F, 0.0F));
        if (direction.lengthSquared() < 1.0E-8F) return null;
        return new Vec3(direction.x(), direction.y(), direction.z()).normalize();
    }

    private static Vec3 firstPersonMuzzle(Vec3 direction) {
        if (direction == null || direction.lengthSqr() < 1.0E-6D) return null;
        return new Vec3(0.0D, -0.15D, -0.35D);
    }

    private static void captureVisualMuzzlePosition(MuzzleEffect effect) {
        if (effect == null || effect.rawPose() == null) return;
        Matrix4f pose = effect.rawPose();
        Vector3f translation = pose.getTranslation(new Vector3f());
        Vector3f direction = pose.transformDirection(new Vector3f(1.0F, 0.0F, 0.0F));
        GunWeaponStatus.INSTANCE.updateVisualFirstPersonMuzzlePose(translation, direction);
    }

    private static void captureStagePending(Stage stage, FxRenderSession session) {
        List<DelayedFirstPersonFxTasks.Task> tasks = FX_TASKS.drain(stage, STAGE_DRAIN_BUFFER);
        if (tasks.isEmpty()) return;

            for (DelayedFirstPersonFxTasks.Task task : tasks) {
                captureTask(task, session);
            }

    }

    private static void captureTask(DelayedFirstPersonFxTasks.Task task, FxRenderSession session) {
        switch (task.type()) {
            case SHOT -> session.captureFireEvent(task);
            case MUZZLE -> session.queueMuzzleFlash();
            case TRACER -> session.recordTracer(task);
            case SHELL, ANIMATION_SHELL -> session.throwShell();
        }
    }

    private static MuzzleEffect resolveMuzzleEffect(ItemStack stack, GunDefinition definition,
                                                   JmeBonePoseSampler sampler, Matrix4f gunPose,
                                                   FirstPersonGunRenderContext graphContext) {
        MuzzleEffect effect = MuzzleEffectResolver.resolve(stack, definition, sampler, graphContext, gunPose);
        captureVisualMuzzlePosition(effect);
        GunDefinition.MuzzleEffectSettings settings = effect.settings();
        if (!effect.visible()) {
            GunWeaponStatus.INSTANCE.clearMuzzleFlashLighting();
            return effect;
        }
        GunWeaponStatus.INSTANCE.configureMuzzleFlashLighting(
                settings == null ? null : settings.visual().flameLight());
        GunWeaponStatus.INSTANCE.updateMuzzleFlashPosition(
                MuzzleEffectResolver.muzzleLightPosition(effect.rawPose()),
                settings == null || settings.hasVisibleFlame());
        return effect;
    }

    private static MuzzleEffect resolveMuzzleEffect(ItemStack stack, GunDefinition definition,
                                                   JmeBonePoseSampler sampler, Matrix4f gunPose,
                                                   FirstPersonGunRenderContext graphContext,
                                                   GunDefinition.MuzzleEffectSettings capturedSettings) {
        MuzzleEffect effect = MuzzleEffectResolver.resolve(
                stack, definition, sampler, graphContext, gunPose, capturedSettings);
        captureVisualMuzzlePosition(effect);
        if (!effect.visible()) {
            GunWeaponStatus.INSTANCE.clearMuzzleFlashLighting();
            return effect;
        }
        GunWeaponStatus.INSTANCE.configureMuzzleFlashLighting(
                capturedSettings == null ? null : capturedSettings.visual().flameLight());
        GunWeaponStatus.INSTANCE.updateMuzzleFlashPosition(
                MuzzleEffectResolver.muzzleLightPosition(effect.rawPose()),
                MuzzleEffectResolver.emission(capturedSettings).light());
        return effect;
    }

    static Vector3f muzzleLightPosition(Matrix4f rawMuzzlePose) {
        return MuzzleEffectResolver.muzzleLightPosition(rawMuzzlePose);
    }

    static Matrix4f tracerMuzzlePose(MuzzleEffect effect) {
        return effect == null ? null : effect.rawPose();
    }

    private record FxRenderSession(ItemStack stack,
                                   GunDefinition definition,
                                   JmeBonePoseSampler sampler,
                                   PoseStack poseStack,
                                   Matrix4f gunPose,
                                   GwoGeometryBatch buffers,
                                   FirstPersonGunRenderContext graphContext) {
        static FxRenderSession of(ItemStack stack, GunDefinition definition, JmeBonePoseSampler sampler,
                                  PoseStack poseStack, GwoGeometryBatch buffers,
                                  FirstPersonGunRenderContext graphContext) {
            Matrix4f gunPose = poseStack == null ? null : poseStack.last().pose();
            return new FxRenderSession(stack, definition, sampler, poseStack, gunPose, buffers, graphContext);
        }

        static FxRenderSession of(ItemStack stack, GunDefinition definition, JmeBonePoseSampler sampler,
                                  Matrix4f gunPose, GwoGeometryBatch buffers,
                                  FirstPersonGunRenderContext graphContext) {
            return new FxRenderSession(stack, definition, sampler, null, gunPose, buffers, graphContext);
        }

        void throwShell() {
            BulletShellHandler.throwShell(stack, definition, sampler, poseStack, graphContext);
        }

        void throwShell(ShotFxEvent event) {
            BulletShellHandler.throwShell(stack, definition,
                    event == null ? null : event.firedAmmoId(), event == null ? null : event.brassPose());
        }

        void queueMuzzleFlash() {
            MuzzleEffect effect = resolveMuzzleEffect();
            queueMuzzleFlash(effect);
        }

        void queueMuzzleFlash(MuzzleEffect effect) {
            MuzzleEffectResolver.MuzzleEmission emission = MuzzleEffectResolver.emission(effect.settings());
            if (effect.visible() && (emission.flame() || emission.smoke())) {
                FirstPersonMuzzleFlashRenderer.push(effect.pose(), effect.settings());

            }
        }

        ShotFxEvent resolve(PendingShotFxEvent pending) {
            if (pending.hand() != com.sgr792.gwo.item.WeaponHand.SINGLE) {
                String suffix = "_" + pending.hand().suffix();
                Matrix4f muzzle = handMarker(definition.skeleton().muzzleBone() + suffix);
                Matrix4f brass = handMarker(definition.shellEffect().anchorBone() + suffix);
                return pending.resolve(muzzle, brass);
            }
            MuzzleEffect effect = FirstPersonShellRenderer.resolveMuzzleEffect(
                    stack, definition, sampler, gunPose, graphContext, pending.muzzleSettings());
            Matrix4f brassPose = BulletShellHandler.resolveInitialPose(
                    stack, definition, sampler, poseStack, graphContext);
            return pending.resolve(effect.rawPose(), brassPose);
        }

        private Matrix4f handMarker(String name) {
            var marker = com.sgr792.gwo.client.render.context.RenderGraphMarkerResolver.resolveIndexed(
                    graphContext, sampler, name, null, true);
            if (marker == null) return null;
            return gunPose == null ? new Matrix4f(marker.modelMatrix())
                    : new Matrix4f(gunPose).mul(marker.modelMatrix());
        }

        String sourceGunId() {
            return FirstPersonShellRenderer.sourceGunId(stack);
        }

        void captureFireEvent(DelayedFirstPersonFxTasks.Task shot) {
            ShotFxEvent resolved = shot == null ? null : shot.event();
            if (resolved == null) return;
            GunWeaponStatus.INSTANCE.markShoot();
            MuzzleEffect effect = MuzzleEffectResolver.fromSnapshot(resolved.flashPose(), resolved.muzzleSettings());
            GunWeaponStatus.INSTANCE.updateMuzzleFlashLighting(
                    MuzzleEffectResolver.emission(resolved.muzzleSettings()).light());
            queueMuzzleFlash(effect);
            if (definition == null || definition.shellEffect() == null
                    || definition.shellEffect().ejectOnFire()) {
                throwShell(resolved);
            }
            BulletShellHandler.throwLink(stack, definition, sampler, poseStack, graphContext);
            if (resolved.includeTracer()) {
                recordTracer(resolved, effect);
            }
        }

        void recordTracer(DelayedFirstPersonFxTasks.Task tracer) {
            recordTracer(tracer, resolveMuzzleEffect());
        }

        void recordTracer(DelayedFirstPersonFxTasks.Task tracer, MuzzleEffect effect) {
            ShotFxEvent event = tracer == null ? null : tracer.event();
            if (event == null) {
                event = ShotFxEvent.of("", 0L, Long.MIN_VALUE,
                        tracer == null ? null : tracer.direction());
            }
            recordTracer(event, effect);
        }

        void recordTracer(ShotFxEvent resolved, MuzzleEffect effect) {
            if (resolved == null || resolved.sourceFireEventId() <= 0L) return;
            Vec3 fallbackDirection = resolved == null ? null : resolved.direction();
            Matrix4f currentMuzzlePose = resolved == null ? null : resolved.flashPose();
            if (currentMuzzlePose == null) currentMuzzlePose = tracerMuzzlePose(effect);
            Vec3 muzzle = matrixTranslation(currentMuzzlePose);
            Vec3 muzzleDirection = matrixDirection(currentMuzzlePose);
            if (muzzle == null && fallbackDirection != null) {
                muzzle = firstPersonMuzzle(fallbackDirection);
            }
            FirstPersonTracerSnapshotManager.captureMuzzle(
                    resolved.sourceFireEventId(), muzzle, muzzleDirection);
        }

        MuzzleEffect resolveMuzzleEffect() {
            return FirstPersonShellRenderer.resolveMuzzleEffect(stack, definition, sampler, gunPose, graphContext);
        }

    }

}
