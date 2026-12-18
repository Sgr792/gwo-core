package com.sgr792.gwo.client.render.fx;

import com.mojang.blaze3d.systems.RenderSystem;
import com.sgr792.gwo.client.camera.GunWeaponStatus;
import com.sgr792.gwo.client.render.delayed.Stage;
import com.sgr792.gwo.client.render.delayed.Task;
import com.sgr792.gwo.compat.IrisCompat;
import net.minecraft.client.Minecraft;
import net.neoforged.neoforge.client.event.RenderFrameEvent;


public final class FPMuzzleFlashEnvLightingRenderer {
    private static boolean shouldDraw;
    private static float progress;
    private static boolean initialized;

    private FPMuzzleFlashEnvLightingRenderer() {
    }

    public static void init() {
        if (initialized) return;
        Stage.HIGH.addTask(new Task(event -> onRender()).forever());
        initialized = true;
    }

    public static void handleProgress(RenderFrameEvent.Pre event) {
        Minecraft minecraft = Minecraft.getInstance();
        if (!minecraft.options.getCameraType().isFirstPerson()) {
            shouldDraw = false;
            progress = 0.0F;
            return;
        }
        GunWeaponStatus status = GunWeaponStatus.INSTANCE;
        progress = envLightingProgress(IrisCompat.isShaderPackInUse(), status.isHoldingGun(), status.secondsFromLastShoot(),
                status.muzzleFlashIntensity());
        shouldDraw = progress > 0.0F;
    }

    static float envLightingProgress(boolean shaderPackInUse, boolean holdingGun, float secondsFromLastShoot,
                                     float muzzleFlashIntensity) {
        if (!holdingGun || muzzleFlashIntensity <= 0.0F || secondsFromLastShoot > 0.05F) {
            return 0.0F;
        }
        return 0.05F - secondsFromLastShoot;
    }

    private static void onRender() {
        if (!shouldDraw || !Minecraft.getInstance().options.getCameraType().isFirstPerson()) return;
        handleEffect(progress * 3.0F);
    }

    private static void handleEffect(float intensity) {
        if (intensity <= 0.0F) return;
        // AfterLevel runs after the OIT composite has written the closest bound into main depth.
        // The hand pass has not cleared it yet. Sample it in a color-only pass.
        var renderer = Minecraft.getInstance().gameRenderer;
        var target = renderer.mainRenderTarget();
        float far = renderer.gameRenderState().levelRenderState.cameraRenderState.depthFar;
        var device = RenderSystem.getDevice();
        var params = com.sgr792.gwo.client.render.gpu.BoneUniforms.write(
                device, device.createCommandEncoder(), 32, b -> {
                    b.putFloat(intensity).putFloat(IrisCompat.isShaderPackInUse() ? 0.15F : 0.0F);
                    b.putFloat(12.0F).putFloat(9.5F);
                    b.putFloat(0.05F).putFloat(far).putFloat((float) target.width / target.height);
                });
        PostPipeline.FLASH.draw(target.getColorTextureView(), params, target.getDepthTextureView());
    }
}
