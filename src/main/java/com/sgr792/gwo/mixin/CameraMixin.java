package com.sgr792.gwo.mixin;

import com.sgr792.gwo.client.GltfGunRenderer;
import com.sgr792.gwo.client.camera.GunWeaponStatus;
import com.sgr792.gwo.item.ContentWeaponItem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Camera;
import com.sgr792.gwo.client.camera.CameraAnimationProjection;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import org.joml.Matrix4f;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3fc;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Camera.class)
public abstract class CameraMixin implements com.sgr792.gwo.client.camera.CameraProjection {
    @org.spongepowered.asm.mixin.Unique private boolean gwo$hudProjection;

    @Override public boolean gwo$isHudProjection() { return gwo$hudProjection; }

    @com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod(method = "calculateHudFov(F)F")
    private float gwo$calculateHudFov(float partialTick,
            com.llamalad7.mixinextras.injector.wrapoperation.Operation<Float> original) {
        boolean previous = gwo$hudProjection;
        gwo$hudProjection = true;
        try {
            return original.call(partialTick);
        } finally {
            gwo$hudProjection = previous;
        }
    }

    @Shadow @org.spongepowered.asm.mixin.Final private net.minecraft.client.renderer.Projection projection;

    @ModifyExpressionValue(method = "update", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/Camera;calculateFov(F)F"))
    private float gwo$worldFov(float value) {
        boolean eligible = Minecraft.getInstance().options.getCameraType().isFirstPerson()
                && GunWeaponStatus.INSTANCE.isHoldingGun()
                && !com.sgr792.gwo.client.armor.ClientArmorPlateController.rendering();
        return (float) CameraAnimationProjection.INSTANCE.worldFov(value, eligible);
    }

    // The culling projection is prepared before render-state extraction in 26.4.
    @ModifyExpressionValue(method = "createCullFrustum", at = @At(value = "INVOKE",
            target = "Lorg/joml/Matrix4f;perspective(FFFFZ)Lorg/joml/Matrix4f;"))
    private Matrix4f gwo$cullingProjection(Matrix4f culling) {
        var animation = CameraAnimationProjection.INSTANCE;
        animation.worldProjection(projection.getMatrix(new Matrix4f()));
        return animation.cullingProjection(culling);
    }

    @ModifyExpressionValue(method = "extractRenderState", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/Projection;getMatrix(Lorg/joml/Matrix4f;)Lorg/joml/Matrix4f;"))
    private Matrix4f gwo$worldProjection(Matrix4f matrix) {
        return CameraAnimationProjection.INSTANCE.worldProjection(matrix);
    }

    @Shadow protected abstract void setPosition(Vec3 position);
    @Shadow public abstract Vec3 position();
    @Shadow public abstract boolean isDetached();

    @Inject(method = "alignWithEntity(F)V", at = @At("TAIL"))
    private void gwo$applyGunCameraNode(float partialTick,
                                              CallbackInfo callback) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player != null && !minecraft.options.getCameraType().isMirrored()) {
            ItemStack stack = minecraft.player.getMainHandItem();
            if (com.sgr792.gwo.client.armor.ClientArmorPlateController.rendering()) {
                com.sgr792.gwo.client.armor.ArmorPlateFirstPersonRenderer
                        .sampleFirstPersonCamera(partialTick);
            } else if (stack.getItem() instanceof ContentWeaponItem) {
                // Camera.alignWithEntity already supplies the exact interpolation point for this frame.
                // Sampling again at the old 1.0F default makes authored tag_camera motion jump
                // to the tick endpoint for one frame, which is most visible at draw_first start.
                GltfGunRenderer.sampleFirstPersonCamera(stack, partialTick);
            }
        }
        if (isDetached() || !GunWeaponStatus.INSTANCE.hasCamera()) {
            return;
        }
        Vec3 local = GunWeaponStatus.INSTANCE.cameraLocalOffset();
        if (local.lengthSqr() < 1.0E-8D) {
            return;
        }
        Vec3 clamped = clamp(local, GunWeaponStatus.INSTANCE.cameraPositionMax());
        Camera camera = (Camera) (Object) this;
        Vector3fc left = camera.leftVector();
        Vector3fc up = camera.upVector();
        Vector3fc look = camera.forwardVector();
        Vec3 worldOffset = new Vec3(left.x(), left.y(), left.z()).scale(clamped.x)
                .add(new Vec3(up.x(), up.y(), up.z()).scale(clamped.y))
                .add(new Vec3(look.x(), look.y(), look.z()).scale(clamped.z));
        setPosition(position().add(worldOffset));
    }

    private static Vec3 clamp(Vec3 value, double maxLength) {
        double length = value.length();
        if (length <= maxLength || length <= 1.0E-8D) {
            return value;
        }
        return value.scale(maxLength / length);
    }
}
