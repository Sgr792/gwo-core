package com.sgr792.gwo.client.render.fx.muzzleFlash;

import com.mojang.blaze3d.vertex.PoseStack;
import com.sgr792.gwo.client.render.fx.muzzleSmoke.CommonMuzzleSmokeEffects;
import com.sgr792.gwo.client.render.fx.muzzleSmoke.FastMuzzleSmoke;
import com.sgr792.gwo.client.render.fx.muzzleSmoke.MuzzleSmokeRenderer;
import com.sgr792.gwo.client.render.fx.FxBudget;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import com.sgr792.gwo.client.render.GwoGeometryBatch;
import org.joml.Quaternionf;

public final class MuzzleFlash {
    private static final Map<String, MuzzleFlash> REGISTRY = new HashMap<>();
    private static final Random RANDOM = new Random();
    private final List<MuzzleFlashTexture> textures;
    private final boolean randomRotate;
    private final float rotation;
    private final int rotateSeed;
    private FastMuzzleSmoke muzzleSmoke = CommonMuzzleSmokeEffects.COMMON;
    private final int length;

    public MuzzleFlash(String name, List<MuzzleFlashTexture> textures, boolean randomRotate, int rotateSeed) {
        this(name, textures, randomRotate, rotateSeed, 30);
    }

    public MuzzleFlash(String name, List<MuzzleFlashTexture> textures, boolean randomRotate, int rotateSeed, int length) {
        this.textures = textures;
        this.randomRotate = randomRotate && rotateSeed > 0;
        this.rotateSeed = Math.max(0, rotateSeed);
        this.rotation = rotateSeed > 0 ? (float) Math.toRadians(360.0F / rotateSeed) : 0.0F;
        this.length = length;
        REGISTRY.put(name, this);
    }

    public static MuzzleFlash get(String name) {
        return REGISTRY.get(name);
    }

    public boolean shouldRender(long startTime, boolean firstPerson) {
        long elapsed = System.currentTimeMillis() - startTime;
        return elapsed <= length || firstPerson && muzzleSmoke != null;
    }

    public void render(PoseStack.Pose pose, GwoGeometryBatch bufferSource, float scale, float smokeScale,
                       long startTime, boolean firstPerson, int light) {
        render(pose, bufferSource, scale, 1.0F, smokeScale, 0.9F, 1.0F, startTime, firstPerson, light);
    }

    public void render(PoseStack.Pose pose, GwoGeometryBatch bufferSource, float scale, float flameScale, float smokeScale,
                       float flameAlpha, float smokeAlpha, long startTime, boolean firstPerson, int light) {
        if (textures.isEmpty()) return;
        long elapsed = System.currentTimeMillis() - startTime;
        boolean flashAlive = elapsed <= length;
        boolean smokeAlive = firstPerson && muzzleSmoke != null && smokeAlpha > 0.0F;
        if (!flashAlive && !smokeAlive) return;
        renderSmoke(pose, bufferSource, smokeScale, smokeAlpha, startTime, firstPerson, light);
        if (!flashAlive || flameAlpha <= 0.0F) return;
        PoseStack.Pose renderPose = pose.copy();
        float finalFlameScale = finalFlameScale(scale, flameScale);
        renderPose.pose().scale(finalFlameScale, finalFlameScale, finalFlameScale);
        MuzzleFlashTexture texture = textures.get(textures.size() > 1 ? RANDOM.nextInt(textures.size()) : 0);
        if (randomRotate) {
            int seed = Math.max(0, RANDOM.nextInt(6)) % rotateSeed;
            if (seed != 0) {
                renderPose.pose().rotate(new Quaternionf().rotateXYZ(0.0F, 0.0F, seed * rotation));
            }
        }
        texture.render(RANDOM.nextInt(texture.getCount()), renderPose, bufferSource, firstPerson, flameAlpha);
    }

    void renderSmoke(PoseStack.Pose pose, GwoGeometryBatch buffers, float smokeScale,
                     float smokeAlpha, long startTime, boolean firstPerson, int light) {
        if (!firstPerson || muzzleSmoke == null || smokeAlpha <= 0.0F) return;
        if (!FxBudget.allow(FxBudget.Kind.SMOKE, FxBudget.Priority.LOCAL_FIRST_PERSON, 0.0D, true)) return;
        PoseStack.Pose smokePose = pose.copy();
        smokePose.pose().scale(smokeScale, smokeScale, smokeScale);
        MuzzleSmokeRenderer.INSTANCE.renderEffect(muzzleSmoke, smokePose, buffers, startTime, light, smokeAlpha);
    }

    static float finalFlameScale(float scale, float flameScale) {
        return scale * flameScale;
    }

    static float finalSmokeScale(float scale, float smokeScale) {
        return smokeScale;
    }
}
