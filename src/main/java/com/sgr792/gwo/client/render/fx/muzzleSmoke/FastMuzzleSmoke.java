package com.sgr792.gwo.client.render.fx.muzzleSmoke;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.sgr792.gwo.client.render.GwoRenderTypes;
import com.sgr792.gwo.client.render.GwoGeometryBatch;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import org.joml.Matrix4f;
import org.joml.Vector2f;

public final class FastMuzzleSmoke {
    private final int length;
    private final float size;
    private final float spread;
    private final Vector2f alphas;
    private final Identifier texture;
    private final int columnNum;
    private boolean randomRotate;

    public FastMuzzleSmoke(int length, float size, float spread, Vector2f alphas,
                           Identifier texture, int columnNum) {
        this.length = length;
        this.size = size;
        this.spread = Math.max(1.0F, spread) * size;
        this.alphas = alphas;
        this.texture = texture;
        this.columnNum = Math.clamp(columnNum, 1, 4);
    }

    public FastMuzzleSmoke randomRotate() {
        this.randomRotate = true;
        return this;
    }

    int length() {
        return length;
    }

    void render(long lastShoot, PoseStack.Pose pose, GwoGeometryBatch bufferSource, int randomSeed, int light) {
        render(lastShoot, pose, bufferSource, randomSeed, light, 1.0F);
    }

    void render(long lastShoot, PoseStack.Pose pose, GwoGeometryBatch bufferSource, int randomSeed, int light,
                float alphaMultiplier) {
        long timeDist = System.currentTimeMillis() - lastShoot;
        if (timeDist >= length) return;
        VertexConsumer vertexConsumer = bufferSource.getBuffer(GwoRenderTypes.getMuzzleFlash(texture));
        float progress = (float) timeDist / length;
        float renderSize = Mth.lerp(progress, size, spread) * (0.8333333F + randomSeed % 50 / 300.0F);
        float alpha = Math.clamp(Mth.lerp(progress, alphas.x, alphas.y) * alphaMultiplier, 0.0F, 1.0F);
        int column = randomSeed % columnNum;
        int index = (int) (progress * 4.0F);
        pose.pose().translate(0.0F, 0.0F, -progress * 0.05F);
        if (randomRotate) {
            pose.pose().rotateZ((randomSeed % 360) * 0.017453292F);
        }
        pose.pose().scale(renderSize, renderSize, 1.0F);
        draw(pose.pose(), vertexConsumer, alpha, column, index, light);
    }

    private static void draw(Matrix4f matrix, VertexConsumer consumer, float alpha, int column, int index, int light) {
        float u1 = index * 0.25F;
        float u2 = u1 + 0.25F;
        float v1 = column * 0.25F;
        float v2 = v1 + 0.25F;
        consumer.addVertex(matrix, -0.5F, 0.5F, 0.0F).setColor(1.0F, 1.0F, 1.0F, alpha).setUv(u1, v1).setLight(light).setOverlay(OverlayTexture.NO_OVERLAY);
        consumer.addVertex(matrix, 0.5F, 0.5F, 0.0F).setColor(1.0F, 1.0F, 1.0F, alpha).setUv(u2, v1).setLight(light).setOverlay(OverlayTexture.NO_OVERLAY);
        consumer.addVertex(matrix, 0.5F, -0.5F, 0.0F).setColor(1.0F, 1.0F, 1.0F, alpha).setUv(u2, v2).setLight(light).setOverlay(OverlayTexture.NO_OVERLAY);
        consumer.addVertex(matrix, -0.5F, -0.5F, 0.0F).setColor(1.0F, 1.0F, 1.0F, alpha).setUv(u1, v2).setLight(light).setOverlay(OverlayTexture.NO_OVERLAY);
    }
}
