package com.sgr792.gwo.mixin;

import com.sgr792.gwo.client.WorkbenchView;
import net.minecraft.client.Camera;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = Camera.class, priority = 900)
public abstract class WorkbenchCameraMixin {
    @Shadow protected abstract void setPosition(Vec3 position);
    @Shadow protected abstract void setRotation(float yaw, float pitch, float roll);

    @Inject(method = "alignWithEntity(F)V", at = @At("TAIL"))
    private void gwo$approachTable(float partialTick, CallbackInfo ci) {
        if ((Object)this != net.minecraft.client.Minecraft.getInstance().gameRenderer.mainCamera()) return;
        var view = WorkbenchView.active();
        if (view == null) return;
        Camera camera = (Camera)(Object)this;
        var pose = view.camera(camera.position(), camera.yRot(), camera.xRot(), camera.getRoll());
        setRotation(pose.yaw(), pose.pitch(), pose.roll());
        setPosition(pose.position());
    }
}
