package com.sgr792.gwo.client.render.entity;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import com.sgr792.gwo.entity.target.TrainingDummy;
import com.sgr792.gwo.entity.target.StrawTargetCart;
import com.sgr792.gwo.entity.target.TargetCartRailPose;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.renderer.entity.ArmorModelSet;
import net.minecraft.client.renderer.entity.state.HumanoidRenderState;
import net.minecraft.client.renderer.entity.HumanoidMobRenderer;
import net.minecraft.client.renderer.item.ItemModelResolver;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer;

public final class TrainingDummyRenderer extends EntityRenderer<TrainingDummy, TrainingDummyRenderer.State>
        implements RenderLayerParent<TrainingDummyRenderer.State, HumanoidModel<TrainingDummyRenderer.State>> {
    private final HumanoidModel<State> armorPose;
    private final HumanoidArmorLayer<State, HumanoidModel<State>, HumanoidModel<State>> armor;
    private final ItemModelResolver resolver;
    private static final TargetHardware BASE = new TargetHardware("training_dummy_base");
    private static final TargetHardware CART_MOUNT = new TargetHardware("training_dummy_cart_mount");
    private static final TargetHardware BOARD = new TargetHardware("training_dummy_board");

    public static final class State extends HumanoidRenderState {
        Vec3 mount;
        float yaw, fold, size;
    }

    public static void registerModels(ModelEvent.RegisterStandalone event) {
        BASE.register(event);
        CART_MOUNT.register(event);
        BOARD.register(event);
    }

    public TrainingDummyRenderer(EntityRendererProvider.Context context) {
        super(context);
        shadowRadius = .4F;
        resolver = context.getItemModelResolver();
        armorPose = new HumanoidModel<>(context.bakeLayer(ModelLayers.PLAYER));
        var models = ArmorModelSet.<HumanoidModel<State>>bake(ModelLayers.PLAYER_ARMOR, context.getModelSet(),
                part -> new HumanoidModel<State>(part) {
                    @Override public void setupAnim(State state) {
                        resetPose();
                        leftArm.zRot = (float) Math.toRadians(-7);
                        rightArm.zRot = -leftArm.zRot;
                        leftLeg.y = rightLeg.y = 11;
                        leftLeg.yScale = rightLeg.yScale = .92F;
                    }
                });
        armor = new HumanoidArmorLayer<>(this, models, context.getEquipmentRenderer());
    }

    @Override public HumanoidModel<State> getModel() { return armorPose; }

    public static Vec3 mountedOrigin(StrawTargetCart cart, float tick) {
        var origin = TargetCartRailPose.renderPosition(cart, tick);
        var track = TargetCartRailPose.sample(cart, origin, Mth.lerp(tick, cart.yRotO, cart.getYRot()));
        return track.deck().add(0, StrawTargetCart.TARGET_Y - StrawTargetCart.DECK, 0);
    }

    @Override public State createRenderState() { return new State(); }

    @Override public void extractRenderState(TrainingDummy entity, State state, float tick) {
        super.extractRenderState(entity, state, tick);
        HumanoidMobRenderer.extractHumanoidRenderState(entity, state, tick, resolver);
        state.size = entity.getScale();
        state.mount = entity.getVehicle() instanceof StrawTargetCart cart
                ? mountedOrigin(cart, tick).subtract(TargetCartRailPose.renderPosition(entity, tick)) : null;
        state.yaw = entity.getYRot();
        state.fold = (float) entity.foldAngle(tick);
    }

    @Override public void submit(State state, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
        float size = state.size;
        pose.pushPose();
        if (state.mount != null) pose.translate(state.mount.x, state.mount.y, state.mount.z);
        pose.rotate(Axis.YP.rotationDegrees(-state.yaw));
        drawHardware(state.mount == null ? BASE : CART_MOUNT, state, pose, collector);
        double hinge = TrainingDummy.HINGE_HEIGHT * size;
        double hingeZ = -2.75 / 16 * size;
        pose.translate(0, hinge, hingeZ);
        pose.rotate(Axis.XP.rotationDegrees(state.fold));
        pose.translate(0, -hinge, -hingeZ);
        drawHardware(BOARD, state, pose, collector);
        // The straw shoulders sit 25.5 model pixels above the bottom of the base.
        pose.translate(0, 25.5 / 16 * size, 0);
        pose.rotate(Axis.YP.rotationDegrees(180));
        pose.scale(-size, -size, size);
        armor.submit(pose, collector, state.lightCoords, state, 0, 0);
        pose.popPose();
        super.submit(state, pose, collector, camera);
    }

    private static void drawHardware(TargetHardware part, State state, PoseStack pose, SubmitNodeCollector collector) {
        pose.pushPose();
        pose.scale(2 * state.size, 2 * state.size, 2 * state.size);
        pose.translate(-.5, 0, -.5);
        part.submit(pose, collector, part == BOARD, state.lightCoords, state.outlineColor);
        pose.popPose();
    }
}
