package com.sgr792.gwo.client.render.fx.muzzleSmoke;

import com.sgr792.gwo.client.render.GwoGeometryBatch;
import com.sgr792.gwo.client.render.GwoEffectBatch;
import com.sgr792.gwo.client.render.HandProjection;
import com.mojang.blaze3d.vertex.PoseStack;

public final class MuzzleSmokeRenderer {
    public static final MuzzleSmokeRenderer INSTANCE = new MuzzleSmokeRenderer();

    private MuzzleSmokeRenderer() {
    }

    public void renderOrPushEffect(FastMuzzleSmoke effect, PoseStack.Pose pose, long lastShoot, int light) {
        renderOrPushEffect(effect, pose, lastShoot, light, 1.0F);
    }

    public void renderOrPushEffect(FastMuzzleSmoke effect, PoseStack.Pose pose, long lastShoot, int light,
                                   float alphaMultiplier) {
        if (effect == null) return;
        var batch = GwoGeometryBatch.active();
        if (batch != null) {
            renderEffect(effect, pose, batch, lastShoot, light, alphaMultiplier);
        } else {
            var target = net.minecraft.client.Minecraft.getInstance().gameRenderer.mainRenderTarget();
            GwoEffectBatch.render("GWO smoke", null, target.getColorTextureView(), HandProjection.depth(),
                    b -> renderEffect(effect, pose, b, lastShoot, light, alphaMultiplier));
        }
    }

    public void renderEffect(FastMuzzleSmoke effect, PoseStack.Pose pose,
                             GwoGeometryBatch buffers, long shotTime, int light, float alphaMultiplier) {
        if (effect == null || pose == null || buffers == null) return;
        // The caller's FlashTask already owns this shot and its lifetime. A second queue would
        // enqueue old shots again and render the entire smoke list once per active flash.
        PoseStack.Pose renderPose = pose.copy();
        renderPose.pose().translate(0.0F, 0.0F, -0.0125F);
        int seed = Math.floorMod(Long.hashCode(shotTime), 1000);
        effect.render(shotTime, renderPose, buffers, seed, light, alphaMultiplier);
    }

    public void clear() {
        // No retained smoke here; FirstPersonMuzzleFlashRenderer clears the owning shot tasks.
    }

}
