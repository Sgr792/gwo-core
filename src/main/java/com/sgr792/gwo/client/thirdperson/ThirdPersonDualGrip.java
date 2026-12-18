package com.sgr792.gwo.client.thirdperson;

import com.mojang.blaze3d.vertex.PoseStack;
import com.sgr792.gwo.client.jme.JmeBonePoseSampler;
import com.sgr792.gwo.item.ContentWeaponItem;
import com.sgr792.gwo.item.GunData;
import net.minecraft.client.model.ArmedModel;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.entity.state.ArmedEntityRenderState;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.world.entity.player.PlayerModelType;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** Places the two branches of a paired receiver in separate palms or on opposite sides of the torso. */
public final class ThirdPersonDualGrip implements AutoCloseable {
    private static final ThreadLocal<ThirdPersonDualGrip> CURRENT = new ThreadLocal<>();
    private final ThirdPersonDualGrip previous;
    private final ItemStack stack;
    private final HumanoidArm mainArm;
    private final Matrix4f reference;
    private final Matrix4f otherPalm;

    private ThirdPersonDualGrip(ItemStack stack, HumanoidArm mainArm, Matrix4f reference, Matrix4f otherPalm) {
        this.previous = CURRENT.get();
        this.stack = stack;
        this.mainArm = mainArm;
        this.reference = reference;
        this.otherPalm = otherPalm;
        CURRENT.set(this);
    }

    public static <S extends ArmedEntityRenderState> ThirdPersonDualGrip capture(S state, ItemStack stack, HumanoidArm arm,
                                               ArmedModel<S> model, PoseStack poses) {
        if (arm != state.mainArm || !(stack.getItem() instanceof ContentWeaponItem)
                || !GunData.dualWield(stack)) return null;
        boolean slim = state instanceof AvatarRenderState player && player.skin.model() == PlayerModelType.SLIM;
        return new ThirdPersonDualGrip(stack, arm, palm(state, model, arm, poses, slim),
                palm(state, model, arm.getOpposite(), poses, slim));
    }

    static <S extends ArmedEntityRenderState> Matrix4f palm(S state, ArmedModel<S> model, HumanoidArm arm, PoseStack poses, boolean slim) {
        poses.pushPose();
        try {
            if (model instanceof PlayerModel player) {
                (arm == HumanoidArm.RIGHT ? player.rightArm : player.leftArm).translateAndRotate(poses);
            } else {
                model.translateToHand(state, arm, poses);
            }
            // The wide arm's center is one pixel from its pivot, the slim arm's half a pixel.
            float center = (slim ? 0.5f : 1f) / 16f;
            poses.translate(arm == HumanoidArm.RIGHT ? -center : center, 10 / 16f, -2 / 16f);
            return new Matrix4f(poses.last().pose());
        } finally {
            poses.popPose();
        }
    }

    public static ThirdPersonDualGrip stowed(ItemStack stack, PoseStack body) {
        return new ThirdPersonDualGrip(stack, null, new Matrix4f(body.last().pose()), null);
    }

    public static ThirdPersonDualGrip current(ItemStack stack) {
        ThirdPersonDualGrip grip = CURRENT.get();
        return grip != null && ItemStack.matches(grip.stack, stack) ? grip : null;
    }

    public void apply(JmeBonePoseSampler sampler, Matrix4f modelToView) {
        if (sampler.nativeBacked() || !sampler.hasBone("tag_weapon_left") || !sampler.hasBone("tag_weapon_right")
                || Math.abs(reference.determinant()) < 1e-8f || Math.abs(modelToView.determinant()) < 1e-12f) return;
        position(sampler, mainArm, reference, otherPalm, modelToView);
    }

    static void position(JmeBonePoseSampler sampler, HumanoidArm mainArm, Matrix4f reference,
                         Matrix4f otherPalm, Matrix4f modelToView) {
        boolean hasGrips = sampler.hasBone("tag_pistolgrip_attach_left") && sampler.hasBone("tag_pistolgrip_attach_right");
        String anchor = hasGrips ? "tag_pistolgrip_attach_" : "tag_weapon_";
        Vector3f left = sampler.bindGlobal(anchor + "left").getTranslation(new Vector3f());
        Vector3f right = sampler.bindGlobal(anchor + "right").getTranslation(new Vector3f());
        Vector3f midpoint = left.lerp(right, 0.5f, new Vector3f());
        Matrix4f modelToReference = new Matrix4f(reference).invert().mul(modelToView);
        Matrix4f viewToModel = new Matrix4f(modelToView).invert();
        float centerX = modelToReference.transformPosition(midpoint, new Vector3f()).x;
        // Held grips land on each palm's centerline. Holsters reuse the single gun's distance from the body's center.
        boolean stowed = otherPalm == null;
        float spacing = stowed ? Math.abs(centerX) : 0;
        Matrix4f leftFrame = stowed || mainArm == HumanoidArm.LEFT ? reference : otherPalm;
        Matrix4f rightFrame = stowed || mainArm == HumanoidArm.RIGHT ? reference : otherPalm;
        place(sampler, "tag_weapon_left", leftFrame, spacing - centerX, midpoint.sub(left, left), viewToModel, modelToReference);
        place(sampler, "tag_weapon_right", rightFrame, -spacing - centerX, midpoint.sub(right, right), viewToModel, modelToReference);
    }

    private static void place(JmeBonePoseSampler sampler, String root, Matrix4f targetFrame, float lateral,
                              Vector3f toMidpoint, Matrix4f viewToModel, Matrix4f modelToReference) {
        Matrix4f transform = new Matrix4f(viewToModel).mul(targetFrame).translate(lateral, 0, 0)
                .mul(modelToReference).translate(toMidpoint);
        sampler.placeBindSubtree(root, transform);
    }

    @Override public void close() {
        if (previous == null) CURRENT.remove();
        else CURRENT.set(previous);
    }
}
