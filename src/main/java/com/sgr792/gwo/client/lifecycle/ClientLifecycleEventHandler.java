package com.sgr792.gwo.client.lifecycle;

import com.sgr792.gwo.GwoMod;
import com.sgr792.gwo.client.ClientThirdPersonShotHandler;
import com.sgr792.gwo.client.HitFeedbackPlayer;
import com.sgr792.gwo.client.WorkbenchView;
import com.sgr792.gwo.client.animation.DeferredHotbarHandoff;
import com.sgr792.gwo.client.animation.FirstDrawTracker;
import com.sgr792.gwo.client.armor.ClientArmorPlateController;
import com.sgr792.gwo.client.camera.ScopeFovTransition;
import com.sgr792.gwo.client.hud.DynamicCrosshairHud;
import com.sgr792.gwo.client.hud.HitMarkerHud;
import com.sgr792.gwo.client.hud.HudWeaponIconRenderer;
import com.sgr792.gwo.client.hud.TargetReadingHud;
import com.sgr792.gwo.client.render.entity.FirstPersonTracerSnapshotManager;
import com.sgr792.gwo.client.render.fx.BulletDecalManager;
import com.sgr792.gwo.client.render.fx.FxBudget;
import com.sgr792.gwo.client.render.fx.LaserEffectRenderer;
import com.sgr792.gwo.client.runtime.PerRoundActionController;
import com.sgr792.gwo.client.runtime.ResetReason;
import com.sgr792.gwo.client.runtime.RuntimeGunClient;
import com.sgr792.gwo.client.runtime.RuntimeResetGate;
import com.sgr792.gwo.client.sight.HybridSightAnimator;
import com.sgr792.gwo.melee.MeleeComboSelector;
import java.util.Objects;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.level.LevelEvent;

/** Owns cleanup triggered by client-world and remote-entity lifecycle events. */
@EventBusSubscriber(modid = GwoMod.MOD_ID, value = Dist.CLIENT)
public final class ClientLifecycleEventHandler {
    private static ScopeFovTransition hybridScopeFov;
    private static RuntimeResetGate runtimeResetGate;
    private static FirstDrawTracker firstDrawTracker;

    private ClientLifecycleEventHandler() {
    }

    public static void initialize(ScopeFovTransition scopeFov,
                                  RuntimeResetGate resetGate,
                                  FirstDrawTracker drawTracker) {
        hybridScopeFov = Objects.requireNonNull(scopeFov, "scopeFov");
        runtimeResetGate = Objects.requireNonNull(resetGate, "resetGate");
        firstDrawTracker = Objects.requireNonNull(drawTracker, "drawTracker");
    }

    @SubscribeEvent
    public static void removeRemoteThirdPersonState(EntityLeaveLevelEvent event) {
        Minecraft minecraft = Minecraft.getInstance();
        if (event.getLevel().isClientSide()
                && event.getEntity() instanceof net.minecraft.world.entity.player.Player player) {
            LaserEffectRenderer.removeOwner(player);
            if (player != minecraft.player) ClientThirdPersonShotHandler.removeRemotePlayer(player);
        }
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        ClientArmorPlateController.clearConnectionState();
    }

    @SubscribeEvent
    public static void clearWorldShotEffects(LevelEvent.Unload event) {
        if (!event.getLevel().isClientSide()) return;
        WorkbenchView.onLevelUnload(event.getLevel());
        ClientArmorPlateController.onLevelUnload();
        MeleeComboSelector.clear();
        LaserEffectRenderer.onLevelUnload(event.getLevel());
        com.sgr792.gwo.client.render.fx.FlashlightModuleRenderer.clearOnRenderThread();
        ClientThirdPersonShotHandler.clearRemoteStates();
        FirstPersonTracerSnapshotManager.clear();
        com.sgr792.gwo.client.render.entity.SniperSmokeRibbon.clear();
        BulletDecalManager.clear();
        com.sgr792.gwo.client.render.fx.IrisLaserLayer.destroy();
        com.sgr792.gwo.client.render.IrisExtendRT.clear();
        FxBudget.clear();
        HudWeaponIconRenderer.clear();
        HitFeedbackPlayer.clear();
        DynamicCrosshairHud.clear();
        HitMarkerHud.clear();
        TargetReadingHud.onLevelUnload(event.getLevel());
        HybridSightAnimator.clear();
        hybridScopeFov.clear();
        DeferredHotbarHandoff.clear();
        runtimeResetGate.clear();
        firstDrawTracker.clear();
        RuntimeGunClient.INSTANCE.reset(ResetReason.WORLD_LEAVE);
        PerRoundActionController.INSTANCE.clear();
    }
}
