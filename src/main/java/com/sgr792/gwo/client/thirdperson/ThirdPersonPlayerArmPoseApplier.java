package com.sgr792.gwo.client.thirdperson;

import com.sgr792.gwo.client.camera.GunWeaponStatus;
import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.content.WeaponContentRegistry;
import com.sgr792.gwo.item.ContentWeaponItem;
import com.sgr792.gwo.item.GunData;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.resources.Identifier;
import net.minecraft.util.context.ContextKey;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

public final class ThirdPersonPlayerArmPoseApplier {
    private static final float VIEW_FOLLOW_PITCH_SCALE = 1.0F;
    private static final float VIEW_FOLLOW_YAW_SCALE = 0.25F;
    private static final float VIEW_FOLLOW_MAX_PITCH = 45.0F;
    private static final float VIEW_FOLLOW_MAX_YAW = 60.0F;
    private static final Map<UUID, Snapshot> SNAPSHOTS = new HashMap<>();
    private static final Map<UUID, ActivePose> ACTIVE_POSES = new HashMap<>();

    private static final ContextKey<ActivePose> POSE = new ContextKey<>(Identifier.fromNamespaceAndPath("gwo", "arms"));

    public static void extract(LivingEntity entity, AvatarRenderState state) {
        state.setRenderData(POSE, activePose(entity));
        var item = state.getMainHandItemStack();
        if (item.getItem() instanceof ContentWeaponItem && GunData.dualWield(item)) {
            if (state.leftArmPose == HumanoidModel.ArmPose.ITEM) state.leftArmPose = HumanoidModel.ArmPose.EMPTY;
            if (state.rightArmPose == HumanoidModel.ArmPose.ITEM) state.rightArmPose = HumanoidModel.ArmPose.EMPTY;
        }
    }

    public static void applyAfterSetup(AvatarRenderState state, PlayerModel model) {
        applyAfterSetup(state.getRenderData(POSE), model, state.yRot, state.xRot);
    }

    private ThirdPersonPlayerArmPoseApplier() {
    }

    public static void apply(UUID playerId, AvatarRenderState model, GunDefinition.ThirdPersonPoseSettings settings,
                             float progress) {
        if (playerId == null || model == null || settings == null || !settings.enabled()) return;
        SNAPSHOTS.computeIfAbsent(playerId, ignored -> Snapshot.capture(model));
        ACTIVE_POSES.put(playerId, new ActivePose(settings, Math.clamp(progress, 0.0F, 1.0F)));
        HumanoidModel.ArmPose armPose = armPoseForProgress(progress);
        model.rightArmPose = armPose;
        model.leftArmPose = armPose;
    }

    public static void applyAfterSetup(LivingEntity entity, PlayerModel model) {
        applyAfterSetup(entity, model, 0.0F, 0.0F);
    }

    public static void applyAfterSetup(LivingEntity entity, PlayerModel model,
                                       float netHeadYaw, float headPitch) {
        if (entity == null || model == null) return;
        applyAfterSetup(activePose(entity), model, netHeadYaw, headPitch);
    }

    private static void applyAfterSetup(ActivePose activePose, PlayerModel model, float netHeadYaw, float headPitch) {
        if (activePose == null) return;
        applyArm(model.rightArm, activePose.settings().rightArm(), activePose.progress(), netHeadYaw, headPitch);
        applyArm(model.leftArm, activePose.settings().leftArm(), activePose.progress(), netHeadYaw, headPitch);
        // In 26.4 the sleeves are children of the arms and inherit their full transform.
    }

    public static void restore(UUID playerId, AvatarRenderState model) {
        if (playerId == null || model == null) return;
        ACTIVE_POSES.remove(playerId);
        Snapshot snapshot = SNAPSHOTS.remove(playerId);
        if (snapshot != null) {
            snapshot.restore(model);
        }
    }

    public static void clear() {
        SNAPSHOTS.clear();
        ACTIVE_POSES.clear();
    }

    static HumanoidModel.ArmPose armPoseForProgress(float progress) {
        return HumanoidModel.ArmPose.EMPTY;
    }

    private static void applyArm(ModelPart arm, GunDefinition.ThirdPersonArmPose pose, float progress,
                                 float netHeadYaw, float headPitch) {
        suppressVanillaArmSwing(arm, progress);
        float[] rotation = rotationDegrees(pose, progress);
        float[] viewFollow = viewFollowDegrees(netHeadYaw, headPitch, progress);
        arm.xRot += radians(rotation[0]);
        arm.xRot += radians(viewFollow[0]);
        arm.yRot += radians(rotation[1]);
        arm.yRot += radians(viewFollow[1]);
        arm.zRot += radians(rotation[2]);
    }

    static float[] rotationDegrees(GunDefinition.ThirdPersonArmPose pose, float progress) {
        float t = Math.clamp(progress, 0.0F, 1.0F);
        float[] lowered = pose.loweredRotation();
        float[] raised = pose.raisedRotation();
        return new float[] {
                lerp(lowered[0], raised[0], t),
                lerp(lowered[1], raised[1], t),
                lerp(lowered[2], raised[2], t)
        };
    }

    static float[] viewFollowDegrees(float netHeadYaw, float headPitch, float progress) {
        float weight = smoothstep(Math.clamp(progress, 0.0F, 1.0F));
        float pitch = Math.clamp(headPitch, -VIEW_FOLLOW_MAX_PITCH, VIEW_FOLLOW_MAX_PITCH);
        float yaw = Math.clamp(netHeadYaw, -VIEW_FOLLOW_MAX_YAW, VIEW_FOLLOW_MAX_YAW);
        return new float[] {
                pitch * VIEW_FOLLOW_PITCH_SCALE * weight,
                yaw * VIEW_FOLLOW_YAW_SCALE * weight
        };
    }

    static void suppressVanillaArmSwing(ModelPart arm, float progress) {
        float remaining = 1.0F - smoothstep(Math.clamp(progress, 0.0F, 1.0F));
        arm.xRot *= remaining;
        arm.yRot *= remaining;
        arm.zRot *= remaining;
    }

    private static ActivePose activePose(LivingEntity entity) {
        ActivePose activePose = ACTIVE_POSES.get(entity.getUUID());
        if (activePose != null) return activePose;
        if (!(entity instanceof Player player)) return null;
        ItemStack stack = player.getMainHandItem();
        if (!(stack.getItem() instanceof ContentWeaponItem) || GunData.contentId(stack) == null) return null;
        GunDefinition definition = WeaponContentRegistry.get(GunData.contentId(stack));
        if (definition == null || !definition.thirdPersonPose().enabled()) return null;
        float progress = ThirdPersonGunPoseStates.progress(player, 1.0F);
        if (entity == Minecraft.getInstance().player) {
            progress = ThirdPersonGunPoseStates.effectiveRenderProgress(progress,
                    GunWeaponStatus.INSTANCE.aimingProgress(1.0F));
        }
        if (!shouldApplyPose(progress)) return null;
        return new ActivePose(definition.thirdPersonPose(), progress);
    }

    static boolean shouldApplyPose(float progress) {
        return progress >= 0.0F;
    }

    private static float lerp(float from, float to, float progress) {
        return from + (to - from) * progress;
    }

    private static float smoothstep(float progress) {
        return progress * progress * (3.0F - 2.0F * progress);
    }

    private static float radians(float degrees) {
        return (float) Math.toRadians(degrees);
    }

    private record Snapshot(HumanoidModel.ArmPose rightArmPose, HumanoidModel.ArmPose leftArmPose) {
        private static Snapshot capture(AvatarRenderState model) {
            return new Snapshot(model.rightArmPose, model.leftArmPose);
        }

        private void restore(AvatarRenderState model) {
            model.rightArmPose = rightArmPose;
            model.leftArmPose = leftArmPose;
        }
    }

    private record ActivePose(GunDefinition.ThirdPersonPoseSettings settings, float progress) {}
}
