package com.sgr792.gwo.client.render.fx.muzzleFlash;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.sgr792.gwo.client.render.GwoRenderTypes;
import com.sgr792.gwo.client.render.GwoGeometryBatch;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;
import org.joml.Matrix4f;
import org.joml.Quaternionf;

public final class MuzzleFlashTexture {
    private static final float BASE_ALPHA = 0.9F;
    private static final float QUAD_SIZE = 0.25F;
    private final int count;
    private final RenderType renderType;

    public MuzzleFlashTexture(Identifier texture, int count) {
        this.count = count;
        this.renderType = GwoRenderTypes.getMuzzleFlash(texture);
    }

    public int getCount() {
        return count;
    }

    public void render(int index, PoseStack.Pose pose, GwoGeometryBatch buffer, boolean firstPerson) {
        render(index, pose, buffer, firstPerson, BASE_ALPHA);
    }

    public void render(int index, PoseStack.Pose pose, GwoGeometryBatch buffer, boolean firstPerson, float alpha) {
        if (index < 0 || index >= count) return;
        VertexConsumer consumer = buffer.getBuffer(renderType);
        if (!firstPerson) {
            draw(pose, 0, 0.0F, 0.0F, 0.0F, consumer, index, alpha);
        }
        draw(pose, 2, 1.5707963F, 0.0F, -0.5F, consumer, index, alpha);
        draw(pose, 1, 1.5707963F, -1.5707963F, -0.5F, consumer, index, alpha);
        if (firstPerson) {
            draw(pose, 0, 0.0F, 0.0F, 0.0F, consumer, index, alpha);
        }
    }

    private static void draw(PoseStack.Pose pose, int axis, float rx, float ry, float tz,
                             VertexConsumer consumer, int index, float alpha) {
        PoseStack.Pose renderPose = pose.copy();
        if (tz != 0.0F) {
            renderPose.pose().translate(0.0F, 0.0F, tz);
        }
        if (rx != 0.0F || ry != 0.0F) {
            renderPose.pose().rotate(new Quaternionf().rotateXYZ(rx, ry, 0.0F));
        }
        float[] uv = uv(index, axis);
        if (uv != null) {
            drawQuad(consumer, renderPose.pose(), uv[0], uv[1], uv[2], uv[3], alpha);
        }
    }

    private static float[] uv(int index, int axis) {
        return switch (axis) {
            case 0 -> new float[] {QUAD_SIZE * index, 0.0F, QUAD_SIZE * (index + 1), QUAD_SIZE};
            case 1 -> new float[] {QUAD_SIZE * index, QUAD_SIZE, QUAD_SIZE * (index + 1), QUAD_SIZE * 2.0F};
            case 2 -> new float[] {QUAD_SIZE * index, QUAD_SIZE * 2.0F, QUAD_SIZE * (index + 1), QUAD_SIZE * 3.0F};
            default -> null;
        };
    }

    private static void drawQuad(VertexConsumer consumer, Matrix4f matrix, float u1, float v1, float u2, float v2,
                                 float alpha) {
        consumer.addVertex(matrix, -0.5F, 0.5F, 0.0F).setColor(1.0F, 1.0F, 1.0F, alpha).setUv(u2, v2).setLight(15728880).setOverlay(OverlayTexture.NO_OVERLAY);
        consumer.addVertex(matrix, 0.5F, 0.5F, 0.0F).setColor(1.0F, 1.0F, 1.0F, alpha).setUv(u1, v2).setLight(15728880).setOverlay(OverlayTexture.NO_OVERLAY);
        consumer.addVertex(matrix, 0.5F, -0.5F, 0.0F).setColor(1.0F, 1.0F, 1.0F, alpha).setUv(u1, v1).setLight(15728880).setOverlay(OverlayTexture.NO_OVERLAY);
        consumer.addVertex(matrix, -0.5F, -0.5F, 0.0F).setColor(1.0F, 1.0F, 1.0F, alpha).setUv(u2, v1).setLight(15728880).setOverlay(OverlayTexture.NO_OVERLAY);
    }
}
