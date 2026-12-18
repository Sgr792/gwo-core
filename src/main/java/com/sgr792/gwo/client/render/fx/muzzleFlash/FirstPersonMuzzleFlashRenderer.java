package com.sgr792.gwo.client.render.fx.muzzleFlash;

import com.sgr792.gwo.client.render.GwoGeometryBatch;
import com.sgr792.gwo.client.render.GwoEffectBatch;
import com.mojang.blaze3d.vertex.PoseStack;
import com.sgr792.gwo.client.render.fx.FxBudget;
import com.sgr792.gwo.client.render.fx.muzzleSmoke.MuzzleSmokeState;
import com.sgr792.gwo.client.render.fx.muzzleSmoke.MuzzleSmokeRenderer;
import com.sgr792.gwo.compat.IrisCompat;
import com.sgr792.gwo.content.GunDefinition;
import java.util.ArrayList;
import net.minecraft.client.Minecraft;
import net.minecraft.util.LightCoordsUtil;
import org.joml.Matrix4f;

public final class FirstPersonMuzzleFlashRenderer {
    private static final int MAX_TASKS = 12;
    private static final long MAX_LIFE_MS = 220L;
    private static final ArrayList<FlashTask> TASKS = new ArrayList<>(MAX_TASKS);
    private static final MuzzleSmokeState SMOKE = new MuzzleSmokeState();
    private static final PoseStack TASK_POSE = new PoseStack();
    private static DeferredRender deferredRender;

    private FirstPersonMuzzleFlashRenderer() {
    }

    public static void push() {
        push(null, null);
    }

    public static void push(Matrix4f muzzlePose) {
        push(muzzlePose, null);
    }

    public static void push(Matrix4f muzzlePose, GunDefinition.MuzzleEffectSettings settings) {
        if (TASKS.size() >= MAX_TASKS) {
            TASKS.removeFirst();
        }
        TASKS.add(new FlashTask(System.currentTimeMillis(),
                muzzlePose == null ? null : new Matrix4f(muzzlePose), settings));
    }

    public static void render(Matrix4f currentMuzzlePose, GwoGeometryBatch buffers, float scale,
                              float flameScale, float smokeScale, float flameAlpha, float smokeAlpha) {
        GunDefinition.MuzzleEffectSettings settings = new GunDefinition.MuzzleEffectSettings(
                true, true, true, 4, 3, 0.075F, 0.028F, 0.018F,
                scale, flameScale, smokeScale, flameAlpha, smokeAlpha);
        render(currentMuzzlePose, buffers, settings, flameAlpha, smokeAlpha,
                LightCoordsUtil.FULL_BRIGHT);
    }

    public static void render(Matrix4f currentMuzzlePose, GwoGeometryBatch buffers,
                              GunDefinition.MuzzleEffectSettings settings,
                              float flameAlpha, float smokeAlpha) {
        render(currentMuzzlePose, buffers, settings, flameAlpha, smokeAlpha,
                LightCoordsUtil.FULL_BRIGHT);
    }

    public static void render(Matrix4f currentMuzzlePose, GwoGeometryBatch buffers,
                              GunDefinition.MuzzleEffectSettings settings,
                              float flameAlpha, float smokeAlpha, int packedLight) {
        if (IrisCompat.isShaderPackInUse() && !IrisCompat.isRenderingShadowPass()) {
            queueDeferred(currentMuzzlePose, settings, flameAlpha, smokeAlpha, packedLight);
            return;
        }
        renderImmediate(buffers, currentMuzzlePose, settings, flameAlpha, smokeAlpha, packedLight);
    }

    private static void queueDeferred(Matrix4f currentMuzzlePose,
                                      GunDefinition.MuzzleEffectSettings settings,
                                      float flameAlpha, float smokeAlpha, int packedLight) {
        if (!hasWork(System.currentTimeMillis())) return;
        deferredRender = new DeferredRender(currentMuzzlePose == null ? null : new Matrix4f(currentMuzzlePose),
                com.sgr792.gwo.client.render.HandProjection.matrix(),
                settings, flameAlpha, smokeAlpha, packedLight);
    }

    public static void renderDeferred() {
        DeferredRender render = deferredRender;
        deferredRender = null;
        if (render == null || !hasWork(System.currentTimeMillis())) return;
        var target = Minecraft.getInstance().gameRenderer.mainRenderTarget();
        GwoEffectBatch.render("GWO deferred flash", render.projection(), target.getColorTextureView(),
                com.sgr792.gwo.client.render.HandProjection.depth(), b -> renderImmediate(b, render.currentMuzzlePose(),
                        render.settings(), render.flameAlpha(), render.smokeAlpha(), render.packedLight()));
    }

    private static void renderImmediate(GwoGeometryBatch bufferSource, Matrix4f currentMuzzlePose,
                                        GunDefinition.MuzzleEffectSettings currentSettings,
                                        float flameAlpha, float smokeAlpha, int packedLight) {
        long now = System.currentTimeMillis();
        for (int i = TASKS.size() - 1; i >= 0; i--) {
            if (!TASKS.get(i).alive(now)) TASKS.remove(i);
        }
        if (TASKS.isEmpty() && !SMOKE.alive(now)) return;

        for (int i = 0; i < TASKS.size(); i++) {
            FlashTask task = TASKS.get(i);
            if (!task.smokeRecorded) {
                GunDefinition.MuzzleEffectSettings taskSettings = task.settings == null
                        ? currentSettings : task.settings;
                Matrix4f smokePose = task.muzzlePose == null ? currentMuzzlePose : task.muzzlePose;
                SMOKE.recordShot(task.startTime,
                        smokePose,
                        taskSettings);
                task.smokeRecorded = true;
            }
        }

        // Spend the visual budget on the newest flashes first.
        for (int i = TASKS.size() - 1; i >= 0; i--) {
            FlashTask task = TASKS.get(i);
            if (!FxBudget.allow(FxBudget.Kind.MUZZLE,
                    FxBudget.Priority.LOCAL_FIRST_PERSON, 0.0D, true)) {
                continue;
            }
            Matrix4f taskPose = task.muzzlePose == null ? currentMuzzlePose : task.muzzlePose;
            if (taskPose == null) continue;
            TASK_POSE.last().pose().set(taskPose);
            GunDefinition.MuzzleEffectSettings taskSettings = task.settings == null
                    ? currentSettings : task.settings;
            // All first-person smoke is owned by SMOKE, including the built-in atlas fallback.
            // Drawing the legacy expanding quad here would duplicate that shot's smoke.
            MuzzleFlashRenderer.COMMON.render(TASK_POSE.last(), bufferSource, task.startTime, true,
                    taskSettings, flameAlpha, 0.0F);
            for (MuzzleSparkBurst burst : task.sparks) burst.render(bufferSource, now, flameAlpha);
        }
        if (SMOKE.alive(now) && FxBudget.allow(FxBudget.Kind.SMOKE,
                FxBudget.Priority.LOCAL_FIRST_PERSON, 0.0D, true)) {
            SMOKE.render(bufferSource, now, smokeAlpha, packedLight);
        }
        bufferSource.endBatch();
    }

    public static void clear() {
        TASKS.clear();
        SMOKE.clear();
        deferredRender = null;
        MuzzleSmokeRenderer.INSTANCE.clear();
    }

    private static boolean hasWork(long now) {
        return !TASKS.isEmpty() || SMOKE.alive(now);
    }

    private static final class FlashTask {
        private final long startTime;
        private final Matrix4f muzzlePose;
        private final GunDefinition.MuzzleEffectSettings settings;
        private boolean smokeRecorded;
        private final MuzzleSparkBurst[] sparks;

        private FlashTask(long startTime, Matrix4f muzzlePose,
                          GunDefinition.MuzzleEffectSettings settings) {
            this.startTime = startTime;
            this.muzzlePose = muzzlePose;
            this.settings = settings;
            this.sparks = MuzzleSparkBurst.capture(muzzlePose, settings, startTime, true);
        }

        private boolean alive(long now) {
            long configured = settings == null ? 0L : settings.visual().maxFlameDurationMs();
            return now - startTime <= Math.max(MAX_LIFE_MS, configured);
        }
    }

    private record DeferredRender(Matrix4f currentMuzzlePose, Matrix4f projection,
                                  GunDefinition.MuzzleEffectSettings settings,
                                  float flameAlpha, float smokeAlpha, int packedLight) {
    }
}
