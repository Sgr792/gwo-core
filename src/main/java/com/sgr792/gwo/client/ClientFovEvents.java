package com.sgr792.gwo.client;

import com.sgr792.gwo.client.runtime.PerRoundActionController;
import com.sgr792.gwo.client.runtime.RuntimeGunClient;
import com.sgr792.gwo.client.animation.RuntimeGunState;
import com.sgr792.gwo.client.camera.GunCameraSystem;
import com.sgr792.gwo.client.camera.GunWeaponStatus;
import com.sgr792.gwo.client.camera.MagnifiedFovMath;
import com.sgr792.gwo.content.WeaponContentRegistry;
import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.item.GunData;
import com.sgr792.gwo.item.ContentWeaponItem;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.client.event.ComputeFovModifierEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;
import com.sgr792.gwo.client.camera.ScopeFovTransition;
import com.sgr792.gwo.GwoMod;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.common.EventBusSubscriber;

/** Owns world/model FOV event handling and its shared transition lifecycle. */
@EventBusSubscriber(modid = GwoMod.MOD_ID, value = Dist.CLIENT)
public final class ClientFovEvents {
    private static final ScopeFovTransition HYBRID_SCOPE_FOV = new ScopeFovTransition();

    private ClientFovEvents() {}

    static ScopeFovTransition transition() { return HYBRID_SCOPE_FOV; }
    static void clear() { HYBRID_SCOPE_FOV.clear(); }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void stabilizeAimedMovementFov(ComputeFovModifierEvent event) {
        GunWeaponStatus status = GunWeaponStatus.INSTANCE;
        if (!status.isHoldingGun()) return;
        // Do not let the tick FOV spring anticipate a threshold the rendered pose
        // has not crossed yet. The frame path supplies the current stabilization.
        float aimProgress = status.worldAimProgress(0.0F);
        if (aimProgress <= 0.0F) return;
        event.setNewFovModifier(MagnifiedFovMath.stableMovementModifier(
                event.getNewFovModifier(), aimProgress));
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void gunModelFov(ViewportEvent.ComputeFov event) {
        if (!(event.getCamera() instanceof com.sgr792.gwo.client.camera.CameraProjection camera && camera.gwo$isHudProjection())) {
            // Keep vanilla movement FOV at hip; all ADS modes use a stable base.
            GunWeaponStatus status = GunWeaponStatus.INSTANCE;
            if (status.isHoldingGun()) {
                float partialTick = (float) Math.clamp(event.getPartialTick(), 0.0, 1.0);
                float progress = status.worldAimProgress(partialTick);
                float magnification = GunCameraSystem.aimZoom(status.definition());
                double baseFov = MagnifiedFovMath.stableAimBase(event.getFOV(),
                        Minecraft.getInstance().options.fov().get(), progress);
                com.sgr792.gwo.client.camera.CameraAnimationProjection.INSTANCE.referenceFov(baseFov);
                var tasks = RuntimeGunClient.INSTANCE.tasks();
                boolean reloadRelief = PerRoundActionController.INSTANCE.reloadContinuesAfterPhase(status.identityId())
                        || ScopeFovTransition.reloadReliefActive(tasks.hasActiveTask("reload"), tasks.actionProgressNow());
                double targetFov = HYBRID_SCOPE_FOV.updateAim(
                        status.identityId(), baseFov, magnification,
                        progress, status.isAiming(), false,
                        status.hybridFovTransitionSeconds(), System.nanoTime(), reloadRelief);
                GunDefinition.CantedAimSettings canted = status.definition() == null
                        ? null : status.definition().cantedAim();
                if (canted != null && canted.enabled()) {
                    float cantedWeight = RuntimeGunState.cantedAimProgress(partialTick);
                    targetFov *= net.minecraft.util.Mth.lerp(
                            cantedWeight, 1.0F, canted.fovMultiplier());
                }
                event.setFOV((float) targetFov);
            } else {
                com.sgr792.gwo.client.camera.CameraAnimationProjection.INSTANCE.referenceFov(event.getFOV());
                HYBRID_SCOPE_FOV.clear();
            }
            return;
        }
        // This branch is the first-person hand projection (calculateHudFov), not the
        // world projection. Keep model_fov stable through the entire ADS transition; scope
        // magnification is applied only to the configured world FOV branch above.
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null) return;
        ItemStack gun = minecraft.player.getMainHandItem();
        if (!(gun.getItem() instanceof ContentWeaponItem) || GunData.contentId(gun) == null) return;
        GunDefinition definition = WeaponContentRegistry.get(GunData.contentId(gun));
        event.setFOV(GunCameraSystem.modelFov(definition, (float) event.getFOV()));
    }
}
