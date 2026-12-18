package com.sgr792.gwo.client.render.entity;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.sgr792.gwo.entity.target.MovingTargetCart;
import com.sgr792.gwo.entity.target.StrawTargetCart;
import com.sgr792.gwo.entity.target.TrainingTargetModel;
import com.sgr792.gwo.entity.target.TargetCartRailPose;
import com.sgr792.gwo.client.render.QuadVertexBatch;
import java.util.Map;
import com.sgr792.gwo.client.render.GwoGeometryBatch;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.state.level.CameraRenderState;

public final class MovingTargetRenderer extends EntityRenderer<MovingTargetCart, MovingTargetRenderer.State> {
    private static final TargetHardware CHASSIS = new TargetHardware("target_cart_chassis");
    private static final TargetHardware HINGE = new TargetHardware("target_cart_hinge");
    public static final class State extends net.minecraft.client.renderer.entity.state.EntityRenderState {
        net.minecraft.world.phys.Vec3 origin;
        TargetCartRailPose track;
        boolean straw;
        float boardYaw;
        double angle;
    }

    private static final TrainingTargetModel.Geometry BOARD =
            TrainingTargetModel.loadGeometry("gwo_target_cart_board.geo.json");
    private static final Map<String, QuadVertexBatch> BOARD_QUADS = TrainingTargetRenderer.compile(BOARD.cubes());

    public MovingTargetRenderer(EntityRendererProvider.Context context) {
        super(context);
        shadowRadius = .48F;
    }

    public static void registerModel(ModelEvent.RegisterStandalone event) {
        CHASSIS.register(event);
        HINGE.register(event);
    }

    @Override public State createRenderState() { return new State(); }

    @Override public void extractRenderState(MovingTargetCart cart, State state, float partial) {
        super.extractRenderState(cart, state, partial);
        state.origin = TargetCartRailPose.renderPosition(cart, partial);
        state.track = TargetCartRailPose.sample(cart, state.origin, net.minecraft.util.Mth.lerp(partial, cart.yRotO, cart.getYRot()));
        state.straw = cart instanceof StrawTargetCart;
        if (!state.straw) {
            state.boardYaw = cart.boardDirection().toYRot();
            state.angle = cart.angle(partial);
        }
    }

    @Override public void submit(State state, PoseStack poses, SubmitNodeCollector collector, CameraRenderState camera) {
        var track = state.track;
        var origin = state.origin;
        var offset = track.contact().subtract(origin);
        poses.pushPose();
        poses.translate(offset.x, offset.y, offset.z);
        poses.rotate(Axis.YP.rotationDegrees(-track.yaw()));
        poses.rotate(Axis.ZP.rotationDegrees(track.pitch()));
        drawHardware(CHASSIS, poses, collector, state);
        poses.popPose();

        if (!state.straw) {
            poses.pushPose();
            var mount = track.deck().subtract(origin);
            poses.translate(mount.x, mount.y - MovingTargetCart.DECK, mount.z);
            poses.rotate(Axis.YP.rotationDegrees(-state.boardYaw));
            drawHardware(HINGE, poses, collector, state);
            poses.translate(0, MovingTargetCart.BOARD_OFFSET, 0);
            try (var buffers = new GwoGeometryBatch(collector)) {
                TrainingTargetRenderer.renderParts(state.angle, BOARD.pivot(), BOARD_QUADS, poses, buffers, state.lightCoords);
            }
            poses.popPose();
        }
        super.submit(state, poses, collector, camera);
    }

    private static void drawHardware(TargetHardware model, PoseStack poses, SubmitNodeCollector collector, State state) {
        poses.pushPose();
        poses.translate(-1, MovingTargetCart.DECK, -1);
        poses.scale(2, 2, 2);
        model.submit(poses, collector, false, state.lightCoords, state.outlineColor);
        poses.popPose();
    }
}
