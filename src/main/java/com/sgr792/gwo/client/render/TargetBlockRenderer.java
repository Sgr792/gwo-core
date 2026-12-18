package com.sgr792.gwo.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.sgr792.gwo.client.render.entity.TrainingTargetRenderer;
import com.sgr792.gwo.entity.target.TargetBlockEntity;
import com.sgr792.gwo.entity.target.TrainingTargetModel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

public final class TargetBlockRenderer implements BlockEntityRenderer<TargetBlockEntity, TargetBlockRenderer.State> {
    public static final class State extends BlockEntityRenderState {
        float yaw;
        double angle;
    }

    public TargetBlockRenderer(BlockEntityRendererProvider.Context context) {}

    @Override public AABB getRenderBoundingBox(TargetBlockEntity be) {
        return TrainingTargetModel.renderBounds(be.position(), be.yaw());
    }

    @Override public State createRenderState() { return new State(); }

    @Override public void extractRenderState(TargetBlockEntity be, State state, float partial, Vec3 camera,
                                              ModelFeatureRenderer.CrumblingOverlay overlay) {
        BlockEntityRenderer.super.extractRenderState(be, state, partial, camera, overlay);
        state.yaw = be.yaw();
        state.angle = be.angle(partial);
    }

    @Override public void submit(State state, PoseStack poses, SubmitNodeCollector collector, CameraRenderState camera) {
        poses.pushPose();
        try (var batch = new GwoGeometryBatch(collector)) {
            poses.translate(.5, 0, .5);
            TrainingTargetRenderer.renderModel(state.yaw, state.angle, poses, batch, state.lightCoords);
        } finally {
            poses.popPose();
        }
    }
}
