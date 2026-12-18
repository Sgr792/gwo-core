package com.sgr792.gwo.client;

import com.sgr792.gwo.client.runtime.ClientModuleTreeCache;
import com.sgr792.gwo.client.animation.AnimationDurationResolver;
import static com.sgr792.gwo.client.ClientActionTiming.*;

import com.sgr792.gwo.GwoMod;
import com.sgr792.gwo.client.animation.GunAnimationCommandDispatcher;
import com.sgr792.gwo.client.animation.AnimationMachinePlanner;
import com.sgr792.gwo.client.animation.AnimationStateSelector;
import com.sgr792.gwo.client.animation.DeferredHotbarHandoff;
import com.sgr792.gwo.client.animation.FirstDrawTracker;
import com.sgr792.gwo.client.animation.GunDrawHolsterHandler;
import com.sgr792.gwo.client.animation.HolsterAnimationSelector;
import com.sgr792.gwo.client.animation.GunAnimationHandler;
import com.sgr792.gwo.client.animation.CantedAimInput;
import com.sgr792.gwo.client.animation.GunAnimationStateMachine;
import com.sgr792.gwo.client.animation.GunSprintingHandler;
import com.sgr792.gwo.client.animation.GlobalGunAnimationHandler;
import com.sgr792.gwo.client.animation.RuntimeGunState;
import com.sgr792.gwo.client.camera.GunCameraSystem;
import com.sgr792.gwo.client.hud.DynamicCrosshairHud;
import com.sgr792.gwo.client.hud.HitMarkerHud;
import com.sgr792.gwo.client.handoff.ClientWeaponHandoffHandler;
import com.sgr792.gwo.client.input.ClientInputEventHandler;
import com.sgr792.gwo.client.lifecycle.ClientLifecycleEventHandler;
import com.sgr792.gwo.client.camera.GunWeaponStatus;
import com.sgr792.gwo.client.render.warmup.GwoRenderWarmup;
import com.sgr792.gwo.client.render.entity.FirstPersonTracerSnapshotManager;
import com.sgr792.gwo.client.render.fx.BulletDecalManager;
import com.sgr792.gwo.client.render.fx.LaserModuleRenderer;
import com.sgr792.gwo.client.gui.GunRefitScreen;
import com.sgr792.gwo.client.runtime.ClientAmmoPrediction;
import com.sgr792.gwo.client.runtime.ClientFireModePrediction;
import com.sgr792.gwo.client.runtime.ClientTacticalStancePrediction;
import com.sgr792.gwo.client.runtime.ClientNetworkActionQueue;
import com.sgr792.gwo.client.runtime.ClientGunActionSequences;
import com.sgr792.gwo.client.runtime.MeleeActionTiming;
import com.sgr792.gwo.client.runtime.RuntimeAnimationEvents;
import com.sgr792.gwo.client.runtime.RuntimeGunClient;
import com.sgr792.gwo.client.runtime.RuntimeGunTaskHandler;
import com.sgr792.gwo.client.runtime.RuntimeGunTasks;
import com.sgr792.gwo.client.runtime.RuntimeResetGate;
import com.sgr792.gwo.client.runtime.ResetReason;
import com.sgr792.gwo.client.runtime.PerRoundActionController;
import com.sgr792.gwo.client.sight.HybridSightAnimator;
import com.sgr792.gwo.client.thirdperson.ThirdPersonGunPoseStates;
import com.sgr792.gwo.client.thirdperson.ThirdPersonPlayerArmPoseApplier;
import com.sgr792.gwo.client.thirdperson.StowedGunLayer;
import com.sgr792.gwo.content.WeaponContentRegistry;
import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.item.GunData;
import com.sgr792.gwo.item.ContentWeaponItem;
import com.sgr792.gwo.modular.IAmmoSource;
import com.sgr792.gwo.modular.GunPlayerModePolicy;
import com.sgr792.gwo.modular.GunAmmoResolver;
import com.sgr792.gwo.modular.AmmoRefitTransaction;
import com.sgr792.gwo.modular.HybridSightState;
import com.sgr792.gwo.modular.TacticalStanceEligibility;
import com.sgr792.gwo.melee.MeleeAnimationSelector;
import com.sgr792.gwo.melee.MeleeComboSelector;
import com.sgr792.gwo.melee.MeleeTargeting;
import com.sgr792.gwo.network.ModPayloads.CycleModePayload;
import com.sgr792.gwo.network.ModPayloads.LaserTogglePayload;
import com.sgr792.gwo.network.ModPayloads.HybridSightTogglePayload;
import com.sgr792.gwo.network.ModPayloads.TacticalStanceTogglePayload;
import com.sgr792.gwo.network.ModPayloads.AimStatePayload;
import com.sgr792.gwo.network.ModPayloads.ReloadPayload;
import com.sgr792.gwo.network.ModPayloads.ChargeStatePayload;
import com.sgr792.gwo.network.ModPayloads.ContentManifestPayload;
import com.sgr792.gwo.network.ModPayloads.MeleePayload;
import com.sgr792.gwo.runtime.ActionCatalog;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderHandEvent;

public final class ClientEvents {
    static final GltfGunRenderer GUN_RENDERER = new GltfGunRenderer();
    static final RuntimeResetGate RUNTIME_RESET_GATE = new RuntimeResetGate();
    static final FirstDrawTracker FIRST_DRAW_TRACKER = new FirstDrawTracker();
    static final ClientWeaponHandoffHandler WEAPON_HANDOFF =
            new ClientWeaponHandoffHandler(FIRST_DRAW_TRACKER, RUNTIME_RESET_GATE);
    private static int attackTicks;
    private static boolean attackWasDown;
    private static boolean meleeUseWasDown;
    private static boolean wasAimingGun;
    private static boolean wasTransientAdsAction;
    private static long lastAdsAnimationStructureGeneration = Long.MIN_VALUE;
    private static boolean lastSyncedThirdPersonAiming;
    private static String lastSyncedThirdPersonAimIdentity = "";
    private static long lastSyncedThirdPersonAimMs;
    private static final ClientContentSync CONTENT_SYNC = new ClientContentSync();

    static void recheckContent(long generation) {
        CONTENT_SYNC.request(generation > 0 ? Minecraft.getInstance().getConnection() : null, generation);
    }

    private static String activeChargeIdentity = "";
    private static final ClientActionCoordinator ACTIONS = new ClientActionCoordinator(
            RuntimeGunClient.INSTANCE.tasks(), () -> {
                var event = GunDrawHolsterHandler.INSTANCE.finishDrawRecovery();
                if (event != null) GameBus.triggerDrawHolsterAnimation(event);
            });
    private static final ClientFiringController FIRING = new ClientFiringController(ACTIONS);
    private static final ClientDualWieldController DUAL_FIRING = new ClientDualWieldController(FIRING);
    static {
        ClientFireLoopController.initialize(FIRING::handleClientShootLoop, FIRING::cancelPendingPreFire);
        ClientLifecycleEventHandler.initialize(ClientFovEvents.transition(), RUNTIME_RESET_GATE, FIRST_DRAW_TRACKER);
    }

    public static final class ModBus {
        private ModBus() {}

        public static void register(net.neoforged.bus.api.IEventBus modBus) {
            ClientRegistration.register(modBus, GUN_RENDERER, ClientFovEvents.transition(),
                    CONTENT_SYNC::reload);
            modBus.addListener(com.sgr792.gwo.client.render.fx.GrenadeBlastParticles::register);
        }
    }

    private static int clientAmmo(ItemStack gun) {
        // Gameplay and HUD ammo must follow the authoritative stack plus pending shot
        // prediction. Reload masks are model-only: using them here makes the HUD and
        // trigger logic report a full magazine at the authored visibility frame, before
        // the server reaches mechanics.action_commit_ms.
        return ClientAmmoPrediction.ammo(gun);
    }

    private static int actionAmmo(ItemStack stack, GunDefinition definition) {
        return definition != null && definition.isMeleeWeapon() ? 1 : clientAmmo(stack);
    }

    @EventBusSubscriber(modid = GwoMod.MOD_ID, value = Dist.CLIENT)
    public static final class GameBus {
        @SubscribeEvent
        public static void loggedOut(net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent.LoggingOut event) {
            recheckContent(0);
        }

        static boolean isGwoGun(ItemStack stack) {
            return stack != null
                    && !stack.isEmpty()
                    && stack.getItem() instanceof ContentWeaponItem
                    && GunData.contentId(stack) != null;
        }

        @SubscribeEvent
        public static void clientTick(ClientTickEvent.Post event) {
            Minecraft minecraft = Minecraft.getInstance();
            syncContent(minecraft);
            observeRuntimeReset(minecraft);
            if (minecraft.player == null) {
                clearDisconnectedState();
                return;
            }
            if (minecraft.player.isDeadOrDying()) {
                clearDeathState();
                return;
            }

            FirstPersonShellRenderer.updateCameraView(
                    minecraft.options.getCameraType().isFirstPerson());
            BulletDecalManager.tick();
            HitFeedbackPlayer.tick();
            ClientNetworkActionQueue.drain();
            ClientAmmoPrediction.reapply(minecraft.player.getMainHandItem());
            boolean screenOpen = minecraft.gui.screen() != null;
            boolean plating = tickArmorHandoff(minecraft, screenOpen);
            screenOpen = tickScreenInput(minecraft, screenOpen, plating);
            tickAnimationAndWarmup(minecraft);
            consumeWeaponActions(minecraft, screenOpen, plating);

            ClientWeaponHandoffHandler.HandoffState handoffState = WEAPON_HANDOFF.tick(
                    minecraft.player, GameBus::triggerDrawHolsterAnimation);
            ItemStack gun = handoffState.gun();
            Identifier heldGun = handoffState.contentId();
            GunDefinition definition = handoffState.definition();
            consumeInspectAndAim(minecraft, gun, screenOpen, plating);
            boolean gameplayAiming = tickAiming(minecraft, gun, definition, screenOpen, plating);
            updateAimLifecycle(gun, definition, gameplayAiming);
            updateHybridSight(gun, definition);
            GunSprintingHandler.INSTANCE.tick(minecraft.player, heldGun != null, GunWeaponStatus.INSTANCE.isAiming());
            GunCameraSystem.updateAimSensitivity(definition);
            tickAttackInput(minecraft, gun, definition, screenOpen, plating);

            boolean thirdPersonAiming = ThirdPersonGunPoseStates.shouldRaiseForAiming(
                    gameplayAiming, GunWeaponStatus.INSTANCE.aimingProgress());
            ThirdPersonGunPoseStates.tickLocal(minecraft.player, gun, definition, thirdPersonAiming);
            syncThirdPersonAim(gun, heldGun != null && thirdPersonAiming);
            ClientThirdPersonShotHandler.tickRemotePlayers();
        }

        private static void syncContent(Minecraft minecraft) {
            if (minecraft.player == null) return;
            if (CONTENT_SYNC.requested()) {
                var reply = CONTENT_SYNC.poll(minecraft.getConnection(), minecraft.hasSingleplayerServer(),
                        net.minecraft.util.Util.ioPool());
                if (reply != null) {
                    net.neoforged.neoforge.client.network.ClientPacketDistributor.sendToServer(new ContentManifestPayload(reply.generation(), reply.digest()));
                }
            }
            if (RuntimeGunClient.INSTANCE.contentDefinitionsChanged()) {
                resetReloadedContent(minecraft);
            }
        }

        private static void observeRuntimeReset(Minecraft minecraft) {
            ItemStack observedGun = minecraft.player == null
                    ? ItemStack.EMPTY : minecraft.player.getMainHandItem();
            String observedIdentity = observedGun.getItem() instanceof ContentWeaponItem
                    ? GunData.identityId(observedGun) : "";
            ResetReason resetReason = RUNTIME_RESET_GATE.observe(minecraft.player != null,
                    minecraft.player != null && minecraft.player.isDeadOrDying(), observedIdentity);
            if (resetReason != null) {
                RuntimeGunClient.INSTANCE.reset(resetReason);
                SprintFireInput.INSTANCE.clear();
                ClientInputEventHandler.clearAim();
                if (resetReason == ResetReason.WORLD_JOIN
                        || resetReason == ResetReason.WORLD_LEAVE
                        || resetReason == ResetReason.PLAYER_DIED) {
                    FIRST_DRAW_TRACKER.clear();
                }
                if (resetReason == ResetReason.PLAYER_DIED) {
                    GunDrawHolsterHandler.INSTANCE.clear();
                    DeferredHotbarHandoff.clear();
                }
            }
        }

        private static void clearDisconnectedState() {
            attackTicks = 0;
            attackWasDown = false;
            meleeUseWasDown = false;
            activeChargeIdentity = "";
            ClientFireLoopController.stop();
            wasAimingGun = false;
            wasTransientAdsAction = false;
            lastAdsAnimationStructureGeneration = Long.MIN_VALUE;
            clearThirdPersonAimSync();
            GunAnimationCommandDispatcher.clear();
            GunAnimationHandler.INSTANCE.clear();
            GunDrawHolsterHandler.INSTANCE.clear();
            FIRST_DRAW_TRACKER.clear();
            DeferredHotbarHandoff.clear();
            GunSprintingHandler.INSTANCE.clear(0);
            ClientNetworkActionQueue.clear();
            ClientAmmoPrediction.clear();
            FIRING.clear();
            DUAL_FIRING.clear();
            ClientFireModePrediction.clear();
            ClientTacticalStancePrediction.clear();
            com.sgr792.gwo.network.ModPayloads.clearClientResponseSequences();
            ClientThirdPersonShotHandler.clearRemoteStates();
            FirstPersonTracerSnapshotManager.clear();
            BulletDecalManager.clear();
            HitFeedbackPlayer.clear();
            DynamicCrosshairHud.clear();
            HitMarkerHud.clear();
            ThirdPersonPlayerArmPoseApplier.clear();
            GunWeaponStatus.INSTANCE.clear();
            HybridSightAnimator.clear();
            ClientFovEvents.clear();
            GunCameraSystem.clear();
            GunCameraSystem.restoreSensitivity();
        }

        private static void clearDeathState() {
            // RuntimeResetGate reports the death edge once. Keep draw/holster scheduling
            // suppressed for every subsequent death-screen tick so the still-present
            // LocalPlayer cannot be mistaken for a newly equipped weapon. Respawn then
            // starts exactly one draw from the slot selected by vanilla/server sync.
            GunDrawHolsterHandler.INSTANCE.clear();
            DeferredHotbarHandoff.clear();
        }

        private static boolean tickArmorHandoff(Minecraft minecraft, boolean screenOpen) {
            ItemStack armorHandoffStack = minecraft.player.getMainHandItem();
            boolean armorHandoffGun = isGwoGun(armorHandoffStack);
            boolean armorHolsterActive = RuntimeGunClient.INSTANCE.tasks().hasActiveTask("drop");
            boolean armorDrawActive = RuntimeGunClient.INSTANCE.tasks().hasActiveTask("raise");
            var armorHandoff = com.sgr792.gwo.client.armor.ClientArmorPlateController.tick(
                    minecraft, ClientInputEventHandler.armorPlateDown(),
                    minecraft.options.keyShift.isDown(), screenOpen,
                    armorHandoffGun, armorHolsterActive, armorDrawActive);
            if (armorHandoff != com.sgr792.gwo.client.armor.ClientArmorPlateController.WeaponHandoff.NONE) {
                boolean accepted = triggerArmorPlateWeaponHandoff(armorHandoff, armorHandoffStack);
                com.sgr792.gwo.client.armor.ClientArmorPlateController
                        .confirmWeaponHandoff(armorHandoff, accepted);
            }
            return com.sgr792.gwo.client.armor.ClientArmorPlateController.active();
        }

        private static boolean tickScreenInput(Minecraft minecraft, boolean screenOpen, boolean plating) {
            ClientInputEventHandler.tickAim(minecraft, screenOpen || plating);
            if (screenOpen) {
                stopChargeState(false);
                attackTicks = 0;
                attackWasDown = false;
                meleeUseWasDown = false;
                ClientFireLoopController.stop();
            }

            while (!screenOpen && ClientInputEventHandler.consumeRefit()) {
                GunRefitScreen.openForMainHand();
                ClientInputEventHandler.clearAim();
                screenOpen = minecraft.gui.screen() != null;
            }
            return screenOpen;
        }

        private static void tickAnimationAndWarmup(Minecraft minecraft) {
            GunAnimationHandler.INSTANCE.tick();
            PerRoundActionController.INSTANCE.tick();
            // Fallback for periods without render frames (for example while minimized).
            // Already-consumed commands are not emitted again.
            GunAnimationCommandDispatcher.tick();
            GlobalGunAnimationHandler.INSTANCE.clientTick(minecraft.player);
            GwoRenderWarmup.requestHotbar(minecraft.player);
            WEAPON_HANDOFF.cancelBoundTaskIfGunChanged(minecraft.player.getMainHandItem());
        }

        private static void consumeWeaponActions(Minecraft minecraft, boolean screenOpen, boolean plating) {
            while (!screenOpen && !plating && ClientInputEventHandler.consumeReload()) {
                ItemStack gun = minecraft.player.getMainHandItem();
                GunDefinition reloadDefinition = WeaponContentRegistry.get(GunData.contentId(gun));
                if (reloadDefinition != null && reloadDefinition.isMeleeWeapon()) continue;
                if (RuntimeGunClient.INSTANCE.tasks().hasActiveTask("reload")) continue;
                requestBufferedAction("reload", gun, 350L, () -> tryStartRealReload(
                        minecraft.player.getMainHandItem(), minecraft.player,
                        ClientInputEventHandler.aimRequested()));
            }
            while (!screenOpen && !plating && ClientInputEventHandler.consumeCycleMode()) {
                ItemStack gun = minecraft.player.getMainHandItem();
                GunDefinition modeDefinition = WeaponContentRegistry.get(GunData.contentId(gun));
                if (modeDefinition != null && modeDefinition.isMeleeWeapon()) continue;
                requestBufferedAction("switch_fire_mode", gun, 300L,
                        () -> trySwitchFireMode(minecraft.player.getMainHandItem()));
            }

            while (!screenOpen && ClientInputEventHandler.consumeToggleLaser()) {
                ItemStack laserGun = minecraft.player.getMainHandItem();
                GunDefinition laserDefinition = WeaponContentRegistry.get(GunData.contentId(laserGun));
                if (laserGun.getItem() instanceof ContentWeaponItem
                        && (LaserModuleRenderer.hasInstalledLaser(laserGun, laserDefinition)
                        || com.sgr792.gwo.client.render.fx.FlashlightModuleRenderer.hasInstalled(laserGun, laserDefinition))) {
                    boolean enabled = com.sgr792.gwo.client.render.fx.FlashlightModuleRenderer.hasInstalled(laserGun, laserDefinition)
                            ? !GunData.laserEnabled(laserGun) : LaserModuleRenderer.nextLaserEnabled(laserGun);
                    GunData.setLaserEnabled(laserGun, enabled);
                    net.neoforged.neoforge.client.network.ClientPacketDistributor.sendToServer(new LaserTogglePayload(GunData.identityId(laserGun), enabled));
                }
            }
        }

        private static void consumeInspectAndAim(Minecraft minecraft, ItemStack gun, boolean screenOpen, boolean plating) {
            while (!screenOpen && !plating && ClientInputEventHandler.consumeInspect()) {
                ClientInputEventHandler.cancelToggleAim();
                ItemStack requestedGun = gun;
                requestBufferedAction("inspect", requestedGun, 300L, () -> {
                    ItemStack current = minecraft.player.getMainHandItem();
                    return triggerInspect(current, WeaponContentRegistry.get(GunData.contentId(current)));
                });
            }
            if (!screenOpen && !plating && ClientInputEventHandler.aimRequested()) {
                ACTIONS.finishRecovery("aim", gun);
            }
        }

        private static boolean tickAiming(Minecraft minecraft, ItemStack gun, GunDefinition definition,
                                           boolean screenOpen, boolean plating) {
            boolean rawAiming = !ACTIONS.blocksAiming() && ClientInputEventHandler.aimRequested()
                    && gun.getItem() instanceof ContentWeaponItem
                    && GunData.contentId(gun) != null
                    && (definition == null || !definition.isMeleeWeapon())
                    && !screenOpen && !plating;
            if (rawAiming) {
                rawAiming = RuntimeGunClient.INSTANCE.tasks()
                        .arbitrateExternalAction("aim", gun, false).allowed();
            }
            // A transformation switches the item definition before its model animation ends.
            // Do not retain the old form's ADS hold under that animation: when the transform
            // layer releases, the new form would appear fully aimed for one frame. Holding RMB
            // starts the new form's normal aim-in transition after the transformation completes.
            if (rawAiming && definition != null && definition.transformation() != null
                    && RuntimeGunClient.INSTANCE.tasks().hasActiveTask("switch_fire_mode")) {
                rawAiming = false;
            }
            handleWeaponAltInput(minecraft, gun, definition, rawAiming, screenOpen, plating);
            TacticalStanceEligibility.Result tacticalEligibility =
                    TacticalStanceEligibility.evaluate(gun, definition, ClientModuleTreeCache::activeHybrid);
            boolean tacticalStanceEnabled = ClientTacticalStancePrediction.enabled(gun);
            CantedAimInput.Resolution aimInput = CantedAimInput.resolve(
                    tacticalEligibility.allowed(), tacticalStanceEnabled, rawAiming, screenOpen,
                    GunAnimationHandler.INSTANCE.blocksCantedAiming(),
                    GunAnimationHandler.INSTANCE.blocksAiming());
            boolean cantedRequested = aimInput.cantedRequested();
            GunDefinition.CantedAimSettings cantedSettings = definition == null
                    ? null : definition.cantedAim();
            boolean opticAiming = aimInput.opticAiming();
            boolean previousOpticAiming = GunWeaponStatus.INSTANCE.isOpticAiming();
            boolean previousCantedTarget = RuntimeGunState.cantedAimTarget();
            boolean directCantedHandoff = AimTransitionLifecycle.directCantedHandoff(
                    previousOpticAiming,
                    previousCantedTarget,
                    opticAiming, cantedRequested);
            // Side aim is fully programmatic. It resolves the same final ADS alignment as a
            // mathematical target, but never dispatches aim_in/aim_out on the animation channel:
            //   idle -> canted ADS
            //   canted ADS -> idle
            // Optic state remains separate so tactical stance never enables glass,
            // magnification, reticle projection, or optic sensitivity.
            tickAimTransition(gun, definition, opticAiming, directCantedHandoff);
            boolean cantedTarget = cantedRequested && !opticAiming;
            RuntimeGunState.tickCantedAim(cantedTarget,
                    cantedSettings == null ? 18.0F : cantedSettings.response(),
                    cantedSettings == null ? 1.0F : cantedSettings.damping());
            boolean gameplayAiming = opticAiming || cantedRequested;
            GunWeaponStatus.INSTANCE.tick(minecraft.player, gun, definition,
                    opticAiming, gameplayAiming, directCantedHandoff);
            return gameplayAiming;
        }

        private static void updateAimLifecycle(ItemStack gun, GunDefinition definition, boolean gameplayAiming) {
            float aimProgress = GunWeaponStatus.INSTANCE.aimingProgress();
            boolean aimLifecycleActive = aimProgress > 0.001F || gameplayAiming;
            String aimPhase = gameplayAiming
                    ? aimProgress >= 0.999F ? "loop" : "enter"
                    : "exit";
            String aimState = resolveAimLifecycleState(
                    definition, aimPhase, gameplayAiming, aimProgress);
            RuntimeGunClient.INSTANCE.continuousActions().update("aim", GunData.identityId(gun),
                    aimState, aimPhase, aimProgress, aimLifecycleActive);
        }

        private static void updateHybridSight(ItemStack gun, GunDefinition definition) {
            HybridSightState.ActiveSight activeHybrid = ClientModuleTreeCache.activeHybrid(gun, definition);
            if (activeHybrid != null) {
                HybridSightAnimator.Sample sample = HybridSightAnimator.sample(gun, activeHybrid);
                String altPhase = sample.settled()
                        ? sample.targetMagnified() ? "loop" : "exit"
                        : sample.targetMagnified() ? "enter" : "exit";
                boolean altActive = sample.targetMagnified() || !sample.settled();
                RuntimeGunClient.INSTANCE.continuousActions().update("weapon_alt_mode",
                        GunData.identityId(gun), "hybrid_" + altPhase, altPhase,
                        sample.magnifiedWeight(), altActive);
            } else {
                RuntimeGunClient.INSTANCE.continuousActions().update("weapon_alt_mode",
                        GunData.identityId(gun), "hybrid_out", "exit", 0.0F, false);
            }
        }

        private static void tickAttackInput(Minecraft minecraft, ItemStack gun, GunDefinition definition,
                                           boolean screenOpen, boolean plating) {
            boolean attackDown = !screenOpen
                    && !plating
                    && minecraft.options.keyAttack.isDown() && gun.getItem() instanceof ContentWeaponItem
                    && GunData.contentId(gun) != null;
            boolean dual = definition != null && definition.dualWield();
            boolean secondaryEligible = dual && !screenOpen && !plating && minecraft.isWindowActive()
                    && !(minecraft.hitResult instanceof net.minecraft.world.phys.EntityHitResult hit
                    && hit.getEntity() instanceof net.minecraft.world.entity.decoration.ItemFrame);
            boolean secondaryDown = secondaryEligible && ClientInputEventHandler.secondaryFireDown();
            int buttons = (attackDown ? SprintFireInput.PRIMARY : 0) | (secondaryDown ? SprintFireInput.SECONDARY : 0);
            boolean allowTap = !screenOpen && !plating && minecraft.isWindowActive() && minecraft.player.isAlive();
            int allowed = allowTap ? SprintFireInput.PRIMARY | (secondaryEligible ? SprintFireInput.SECONDARY : 0) : 0;
            buttons = SprintFireInput.INSTANCE.update(gun, definition, buttons, allowed);
            attackDown = (buttons & SprintFireInput.PRIMARY) != 0;
            boolean meleeUseDown = !screenOpen && !plating && definition != null
                    && definition.isMeleeWeapon() && minecraft.options.keyUse.isDown()
                    && !(minecraft.hitResult instanceof net.minecraft.world.phys.EntityHitResult hit
                    && hit.getEntity() instanceof net.minecraft.world.entity.decoration.ItemFrame);
            if (definition != null && definition.isMeleeWeapon()) {
                String meleeAction = com.sgr792.gwo.client.input.MeleeAttackInput.action(
                        attackDown, attackWasDown, meleeUseDown, meleeUseWasDown,
                        definition.melee().combo("melee_heavy") != null);
                if (meleeAction != null) {
                    long bufferMs = MeleeActionTiming.inputBufferWindowMs(definition.melee());
                    var meleeInput = new MeleeComboSelector.Input();
                    requestMeleeAction(meleeAction, gun, definition, bufferMs, meleeInput, () -> {
                        ItemStack current = minecraft.player.getMainHandItem();
                        return triggerMelee(current, WeaponContentRegistry.get(GunData.contentId(current)),
                                minecraft.player, meleeAction, meleeInput);
                    });
                }
            }
            meleeUseWasDown = meleeUseDown;
            DUAL_FIRING.tick(gun, definition, attackDown && minecraft.isWindowActive(),
                    (buttons & SprintFireInput.SECONDARY) != 0);
            tickFireLoop(gun, definition, dual, attackDown);
        }

        private static void tickFireLoop(ItemStack gun, GunDefinition definition, boolean dual, boolean attackDown) {
            if (dual) {
                ClientFireLoopController.stop();
                attackTicks = 0;
            } else if (attackDown) {
                attackTicks++;
                if (RuntimeGunClient.INSTANCE.tasks().hasActiveFamily(ActionCatalog.Family.MELEE)) {
                    ClientFireLoopController.stop();
                    attackTicks = 0;
                } else if (definition != null && definition.isMeleeWeapon()) {
                    ClientFireLoopController.stop();
                } else switch (GunData.mode(gun)) {
                    case SEMI -> {
                        if (!attackWasDown) {
                            ClientFireLoopController.start();
                        }
                    }
                    case BURST -> {
                        if (!attackWasDown) {
                            ClientFireLoopController.startBurst();
                        }
                    }
                    case AUTO -> {
                        // Automatic fire normally keeps the scheduler alive while held, but an
                        // empty magazine may dispatch dry fire only on the initial press.
                        if (!attackWasDown || clientAmmo(gun) > 0) {
                            ClientFireLoopController.start();
                        }
                    }
                    case CHARGE -> {
                        if (!attackWasDown) {
                            activeChargeIdentity = GunData.identityId(gun);
                            net.neoforged.neoforge.client.network.ClientPacketDistributor.sendToServer(new ChargeStatePayload(activeChargeIdentity, true));
                        }
                        float chargeProgress = definition == null || definition.chargeMaxTicks() <= 0
                                ? 0.0F : Math.clamp(attackTicks / (float) definition.chargeMaxTicks(), 0.0F, 1.0F);
                        String chargePhase = chargeProgress >= 1.0F ? "loop" : "enter";
                        RuntimeGunClient.INSTANCE.continuousActions().update("charge",
                                GunData.identityId(gun), chargeProgress >= 1.0F
                                        ? "charge_hold" : "charge_in", chargePhase,
                                chargeProgress, true);
                    }
                }
            } else if (attackWasDown && gun.getItem() instanceof ContentWeaponItem
                    && GunData.mode(gun) == com.sgr792.gwo.item.FireMode.CHARGE) {
                RuntimeGunClient.INSTANCE.continuousActions().update("charge", GunData.identityId(gun),
                        "charge_release", "exit", 1.0F, false);
                if (definition != null && attackTicks >= definition.chargeMinTicks()) {
                    FIRING.triggerClientShot(gun, definition, attackTicks);
                }
                attackTicks = 0;
                ClientFireLoopController.stop();
                stopChargeState(true);
            } else {
                if (!activeChargeIdentity.isBlank()) {
                    RuntimeGunClient.INSTANCE.continuousActions().update("charge", activeChargeIdentity,
                            "charge_cancel", "exit", 0.0F, false);
                    stopChargeState(false);
                }
                attackTicks = 0;
                if (!ClientFireLoopController.burstLatched()) {
                    ClientFireLoopController.releaseTrigger();
                }
            }
            attackWasDown = attackDown;
            if (!dual && SprintFireInput.INSTANCE.primaryReady() && ClientFireLoopController.active()) {
                ClientFireLoopController.bindIdentity(GunData.identityId(gun));
                ClientFireLoopController.latchFirstShot();
            }
        }

        static String resolveAimLifecycleState(GunDefinition definition, String aimPhase,
                                               boolean gameplayAiming, float aimProgress) {
            String fallback = gameplayAiming
                    ? aimProgress >= 0.999F ? "aim_loop" : "ads_up"
                    : "ads_down";
            return definition == null
                    ? fallback
                    : definition.animationMachine().phaseState("aim", aimPhase, fallback);
        }

        private static void requestMeleeAction(String actionId, ItemStack gun, GunDefinition definition,
                                               long ttlMs, MeleeComboSelector.Input input,
                                               java.util.function.BooleanSupplier attempt) {
            // Authored melee combos respond to presses inside their cancel window only.
            // A rejected press must not become an attack later when that window opens.
            boolean meleeWeapon = definition != null && definition.isMeleeWeapon();
            requestBufferedAction(actionId, gun, ttlMs, attempt,
                    () -> meleeWeapon || input.discarded());
        }

        private static void requestBufferedAction(String actionId, ItemStack gun, long ttlMs,
                                                  java.util.function.BooleanSupplier attempt) {
            requestBufferedAction(actionId, gun, ttlMs, attempt, () -> false);
        }

        private static void requestBufferedAction(String actionId, ItemStack gun, long ttlMs,
                                                  java.util.function.BooleanSupplier attempt,
                                                  java.util.function.BooleanSupplier discarded) {
            String identity = GunData.identityId(gun);
            RuntimeGunClient.INSTANCE.inputs().request(actionId, identity, ttlMs, () -> {
                Minecraft minecraft = Minecraft.getInstance();
                if (minecraft.player == null || minecraft.gui.screen() != null
                        || !identity.equals(GunData.identityId(minecraft.player.getMainHandItem()))) {
                    return com.sgr792.gwo.client.runtime.RuntimeInputBuffer.Outcome.DROP;
                }
                if (attempt.getAsBoolean()) {
                    return com.sgr792.gwo.client.runtime.RuntimeInputBuffer.Outcome.EXECUTED;
                }
                if (discarded.getAsBoolean()) {
                    return com.sgr792.gwo.client.runtime.RuntimeInputBuffer.Outcome.DROP;
                }
                return RuntimeGunClient.INSTANCE.tasks().hasTask()
                        ? com.sgr792.gwo.client.runtime.RuntimeInputBuffer.Outcome.BLOCKED
                        : com.sgr792.gwo.client.runtime.RuntimeInputBuffer.Outcome.DROP;
            });
        }

        private static boolean trySwitchFireMode(ItemStack gun) {
            GunDefinition definition = WeaponContentRegistry.get(GunData.contentId(gun));
            if (!(gun.getItem() instanceof ContentWeaponItem) || definition == null
                    || (definition.fireModes().size() <= 1 && definition.transformation() == null)) return false;
            if (definition.transformation() != null) return tryTransformWeapon(gun, definition);
            com.sgr792.gwo.item.FireMode targetMode = nextFireMode(gun, definition);
            boolean aiming = GunAnimationStateMachine.resolveShotAiming(
                    GunWeaponStatus.INSTANCE.isAiming(), GunWeaponStatus.INSTANCE.aimingProgress());
            String fallback = switchFireModeState(targetMode, aiming);
            AnimationStateSelector.Selection selection = AnimationStateSelector.resolve(
                    "switch_fire_mode", fallback, gun, definition,
                    AnimationStateSelector.Context.capture(gun, definition, aiming)
                            .withValue("target_fire_mode", targetMode.name().toLowerCase(java.util.Locale.ROOT)));
            String state = selection.state();
            RuntimeGunTaskHandler.Task switchTask = plannedTask("switch_fire_mode", state, definition,
                    AnimationStateSelector.Context.capture(gun, definition, aiming)
                            .withValue("target_fire_mode", targetMode.name().toLowerCase(java.util.Locale.ROOT)),
                    0, false, false, selection.transitionSeconds(), gun, 0.25F);
            String identityId = GunData.identityId(gun);
            ClientFireLoopController.bindIdentity(identityId);
            long requestId = ClientGunActionSequences.next(identityId);
            if (!RuntimeGunClient.INSTANCE.tasks().start(switchTask, requestId).startedNow()) return false;
            ClientFireModePrediction.predict(gun, targetMode, requestId);
            net.neoforged.neoforge.client.network.ClientPacketDistributor.sendToServer(new CycleModePayload(identityId, requestId));
            return true;
        }

        private static boolean tryTransformWeapon(ItemStack gun, GunDefinition definition) {
            if (RuntimeGunClient.INSTANCE.tasks().hasTask()
                    || com.sgr792.gwo.content.GunTransformation.locked(gun)
                    || com.sgr792.gwo.content.GunTransformation.target(
                            GunData.contentId(gun), definition, WeaponContentRegistry::get) == null) return false;
            GunSprintingHandler.INSTANCE.exitSprinting(20);
            var form = definition.transformation();
            var task = com.sgr792.gwo.client.runtime.RuntimeGunTasks.transformWeapon(
                    form.durationMs(), form.state(), gun);
            String identity = GunData.identityId(gun);
            long requestId = ClientGunActionSequences.next(identity);
            if (!RuntimeGunClient.INSTANCE.tasks().start(task, requestId).startedNow()) return false;
            ClientFireLoopController.stop();
            GunCameraSystem.cancelModelRecoilForAction();
            net.neoforged.neoforge.client.network.ClientPacketDistributor.sendToServer(new CycleModePayload(identity, requestId));
            return true;
        }

        private static boolean tryStartRealReload(ItemStack gun, LocalPlayer player, boolean tactical) {
            return tryStartRealReload(gun, player, tactical, false);
        }

        /** Common entry used by normal reload and optional content-authored fast reload. */
        private static boolean tryStartRealReload(ItemStack gun, LocalPlayer player,
                                                  boolean tactical, boolean fast) {
            // Repeated reload input belongs to the task already in progress. Restarting it would
            // replay phase commands and reset the animation clock even though no new reload began.
            if (RuntimeGunClient.INSTANCE.tasks().hasActiveFamily(ActionCatalog.Family.RELOAD)) return false;
            GunDefinition definition = WeaponContentRegistry.get(GunData.contentId(gun));
            String actionId = fast ? "fast_reload" : "reload";
            if (fast && (definition == null || definition.animationMachine().action(actionId) == null)) {
                return false;
            }
            if (definition != null && definition.perRoundReload() != null
                    && definition.perRoundReload().enabled()) {
                int ammo = GunData.ammo(gun);
                int capacity = GunData.capacity(gun);
                Identifier ammoId = GunAmmoResolver.reloadAmmo(gun, definition);
                if (GunAmmoResolver.ammoChangePending(gun, definition)) {
                    return false;
                }
                int reserve = GunPlayerModePolicy.hasInfiniteReserve(player)
                        ? capacity - ammo : GunPlayerModePolicy.matchingAmmoCount(player, ammoId);
                int targetAmmo = Math.min(capacity, ammo + Math.max(0, reserve));
                if (ammoId == null || targetAmmo <= ammo) {
                    return false;
                }
                GunSprintingHandler.INSTANCE.exitSprinting(20);
                boolean accepted = PerRoundActionController.INSTANCE.startReload(gun, definition, targetAmmo);
                if (accepted) {
                    ClientFireLoopController.stop();
                    GunCameraSystem.cancelModelRecoilForAction();
                }
                return accepted;
            }
            IAmmoSource.ReloadPlan reloadPlan = reloadPlan(gun, player, tactical);
            if (!reloadPlan.allowed()) return false;
            String reloadState = reloadPlan.stateName();
            if (fast) {
                boolean empty = reloadPlan.ammoLeft() <= 0;
                reloadState = (tactical ? "aim_" : "") + (empty ? "reload_empty_fast" : "reload_fast");
            }
            boolean reloadAiming = GunAnimationStateMachine.resolveShotAiming(
                    GunWeaponStatus.INSTANCE.isAiming(), GunWeaponStatus.INSTANCE.aimingProgress());
            AnimationStateSelector.Selection reloadSelection = AnimationStateSelector.resolve(
                    "reload", reloadState, gun, definition,
                    AnimationStateSelector.Context.capture(gun, definition, reloadAiming)
                            .withAmmo(reloadPlan.ammoLeft()));
            String animationState = reloadVisualState(reloadSelection.state(), reloadState, definition);
            boolean exitAimForReload = animationState == null && com.sgr792.gwo.animation.WeaponAnimationNames.isAds(reloadState);
            if (exitAimForReload) {
                reloadState = com.sgr792.gwo.animation.WeaponAnimationNames.hip(reloadState);
                reloadAiming = false;
                reloadSelection = AnimationStateSelector.resolve("reload", reloadState, gun, definition,
                        AnimationStateSelector.Context.capture(gun, definition, false)
                                .withAmmo(reloadPlan.ammoLeft()));
                animationState = reloadVisualState(reloadSelection.state(), definition);
            }
            if (animationState == null) return false;
            if (!animationState.equals(reloadPlan.stateName())) {
                reloadPlan = IAmmoSource.ReloadPlan.allowed(animationState, reloadPlan.expectedAmmo(),
                        reloadPlan.ammoLeft(), reloadPlan.capacity());
            }
            String reloadIdentity = GunData.identityId(gun);
            long reloadRequestId = ClientGunActionSequences.next(reloadIdentity);
            AnimationStateSelector.Context reloadContext = AnimationStateSelector.Context
                    .capture(gun, definition, reloadAiming).withAmmo(reloadPlan.ammoLeft());
            AnimationMachinePlanner.Plan reloadMachinePlan = AnimationMachinePlanner.plan(
                    actionId, animationState, definition, reloadContext,
                    state -> animationMillis(state, definition, 1.6F));
            long durationMs = Math.max(animationMillis(animationState, definition, 1.6F),
                    reloadMachinePlan.durationMs());
            long sendDelayMs;
            try {
                sendDelayMs = reloadCommitDelayMs(animationState,
                        fast ? actionId : reloadState, definition, durationMs);
            } catch (IllegalArgumentException invalidTiming) {
                return false;
            }
            GunSprintingHandler.INSTANCE.exitSprinting(20);
            long fireReadyMs = com.sgr792.gwo.content.OperationReadiness.timeMs(
                    definition, animationState, "fire", durationMs);
            long actionRemainingMs = Math.max(0L, fireReadyMs - sendDelayMs);
            boolean accepted = RuntimeGunClient.INSTANCE.tasks().start(RuntimeGunTasks.reload(durationMs,
                    sendDelayMs,
                    reloadMaskDelayMs(animationState, reloadState, definition),
                    reloadPhases(animationState, reloadState, definition),
                    reloadPhaseRules(animationState, reloadState, definition),
                    definition == null ? null : definition.reloadBones(), reloadPlan,
                    reloadIdentity, () -> net.neoforged.neoforge.client.network.ClientPacketDistributor.sendToServer(new ReloadPayload(actionId, reloadIdentity,
                            reloadRequestId, actionRemainingMs)), gun,
                    reloadMachinePlan, reloadSelection.transitionSeconds()), reloadRequestId).startedNow();
            if (accepted) {
                // Reload supersedes the fire loop and invalidates any 5 ms shot callback that was
                // queued before the reload task took ownership.
                ClientFireLoopController.stop();
                // Decide from the selected reload, regardless of whether it began in ADS or hip fire.
                ACTIONS.reloadStarted(exitAimForReload || !reloadSupportsAiming(animationState, definition));
                // The authored reload clip owns the whole weapon pose from its first frame.
                // Procedural model recoil is applied after bone animation, so clearing only the
                // recoil animation channel still leaves its spring transform on top of reload.
                GunCameraSystem.cancelModelRecoilForAction();
            }
            return accepted;
        }

        private static void syncThirdPersonAim(ItemStack gun, boolean aiming) {
            String identity = "";
            if (gun != null && gun.getItem() instanceof ContentWeaponItem && GunData.contentId(gun) != null) {
                identity = GunData.identityId(gun);
            }
            if (identity.isBlank() && lastSyncedThirdPersonAimIdentity.isBlank()) {
                return;
            }
            String payloadIdentity = identity.isBlank() ? lastSyncedThirdPersonAimIdentity : identity;
            boolean payloadAiming = aiming && !identity.isBlank();
            long now = System.currentTimeMillis();
            boolean keepAlive = payloadAiming && now - lastSyncedThirdPersonAimMs >= 250L;
            boolean changed = payloadAiming != lastSyncedThirdPersonAiming
                    || !payloadIdentity.equals(lastSyncedThirdPersonAimIdentity);
            if (!changed && !keepAlive) {
                return;
            }
            net.neoforged.neoforge.client.network.ClientPacketDistributor.sendToServer(new AimStatePayload(payloadIdentity, payloadAiming));
            lastSyncedThirdPersonAiming = payloadAiming;
            lastSyncedThirdPersonAimIdentity = payloadAiming ? payloadIdentity : "";
            lastSyncedThirdPersonAimMs = now;
        }

        private static void clearThirdPersonAimSync() {
            lastSyncedThirdPersonAiming = false;
            lastSyncedThirdPersonAimIdentity = "";
            lastSyncedThirdPersonAimMs = 0L;
        }

        @SubscribeEvent(priority = EventPriority.HIGHEST)
        public static void hideStowedGunInFirstPersonOffhand(RenderHandEvent event) {
            if (event.getHand() != net.minecraft.world.InteractionHand.OFF_HAND) return;
            if (StowedGunLayer.hidesFirstPersonOffhand(event.getItemStack())) {
                // Swap-hands updates the inventory before FirstPersonHandsAndItemsRenderer releases its cached
                // offhand stack. Suppress that stale frame as well as the ordinary stowed frame,
                // otherwise the gun flashes at the lower-left before its authored draw begins.
                event.setCanceled(true);
            }
        }

        private static void stopChargeState(boolean deferred) {
            String identity = activeChargeIdentity;
            activeChargeIdentity = "";
            if (identity.isBlank()) return;
            Runnable send = () -> net.neoforged.neoforge.client.network.ClientPacketDistributor.sendToServer(new ChargeStatePayload(identity, false));
            if (deferred) ClientNetworkActionQueue.enqueue(send);
            else send.run();
        }

        private static boolean triggerInspect(ItemStack gun, GunDefinition definition) {
            if (definition == null || !(gun.getItem() instanceof ContentWeaponItem) || GunData.contentId(gun) == null) {
                return false;
            }
            if (GunWeaponStatus.INSTANCE.isAiming()
                    || GunWeaponStatus.INSTANCE.aimingProgress() > 0.01F) {
                return false;
            }
            GunSprintingHandler.INSTANCE.exitSprinting(20);
            int actionAmmo = actionAmmo(gun, definition);
            String inspectState = actionAmmo <= 0
                    ? GunAnimationHandler.EMPTY_INSPECT : GunAnimationHandler.INSPECT;
            AnimationStateSelector.Selection inspectSelection = AnimationStateSelector.resolve(
                    "inspect", inspectState, gun, definition,
                    AnimationStateSelector.Context.capture(gun, definition, false)
                            .withAmmo(actionAmmo));
            String animationState = inspectSelection.state();
            boolean accepted = RuntimeGunClient.INSTANCE.tasks().start(plannedTask(
                    "inspect", animationState, definition,
                    AnimationStateSelector.Context.capture(gun, definition, false)
                            .withAmmo(actionAmmo),
                    0, false, true, inspectSelection.transitionSeconds(), gun, 2.0F)).startedNow();
            return accepted;
        }

        private static boolean triggerMelee(ItemStack gun, GunDefinition definition, LocalPlayer player,
                                            String requestedActionId, MeleeComboSelector.Input meleeInput) {
            if (player == null || definition == null || definition.melee() == null
                    || !definition.melee().enabled()
                    || !(gun.getItem() instanceof ContentWeaponItem) || GunData.contentId(gun) == null
                    || RuntimeGunClient.INSTANCE.tasks().hasActiveTask("reload")
                    || RuntimeGunClient.INSTANCE.tasks().hasActiveTask("raise")
                    || RuntimeGunClient.INSTANCE.tasks().hasActiveTask("drop")) {
                return false;
            }
            String identityId = GunData.identityId(gun);
            long requestId = ClientGunActionSequences.next(identityId);
            GunDefinition.MeleeSettings settings = definition.melee();
            String actionId = requestedActionId;
            if (actionId == null || actionId.isBlank()) {
                actionId = GunSprintingHandler.INSTANCE.isSprinting()
                        && definition.animationMachine().action("melee_sprint") != null
                        ? "melee_sprint" : "melee";
            }
            GunDefinition.MeleeAttack authoredAttack = null;
            MeleeComboSelector.Selection comboSelection = null;
            if (definition.isMeleeWeapon()) {
                GunDefinition.MeleeCombo combo = settings.combo(actionId);
                if (combo == null || definition.animationMachine().action(actionId) == null) return false;
                boolean previousAttackActive = RuntimeGunClient.INSTANCE.tasks().hasActiveTask(actionId)
                        && RuntimeGunClient.INSTANCE.tasks().actionProgressNow() < 1.0F;
                comboSelection = meleeInput.select(identityId, actionId, combo,
                        System.currentTimeMillis(), previousAttackActive);
                authoredAttack = comboSelection == null ? null : comboSelection.attack();
                if (authoredAttack == null) return false;
                if (!authoredAttack.variants().isEmpty()) {
                    String variant = AnimationStateSelector.resolve(actionId, authoredAttack.animation(),
                            gun, definition, AnimationStateSelector.Context.capture(gun, definition, false)
                                    .withValue("combo_step", Integer.toString(comboSelection.index() + 1))).state();
                    authoredAttack = authoredAttack.variant(variant);
                    if (authoredAttack == null) return false;
                }
            }
            float targetRange = settings.range()
                    * (authoredAttack == null ? 1.0F : authoredAttack.rangeMultiplier());
            float targetAngle = settings.angle()
                    * (authoredAttack == null ? 1.0F : authoredAttack.angleMultiplier());
            float attackDamage = settings.damage()
                    * (authoredAttack == null ? 1.0F : authoredAttack.damageMultiplier());
            var target = MeleeTargeting.findTarget(player, targetRange, targetAngle);
            boolean predictedFatal = target != null
                    && target.getHealth() + target.getAbsorptionAmount() <= attackDamage;
            String stateName;
            if (authoredAttack != null) {
                stateName = authoredAttack.animation();
            } else if ("melee".equals(actionId)) {
                stateName = MeleeAnimationSelector.select(
                        target != null, predictedFatal, requestId, identityId,
                        java.util.stream.Stream.concat(
                                definition.animationController().channels().keySet().stream(),
                                definition.animationClips().keySet().stream()).distinct().toList());
            } else {
                GunDefinition.AnimationMachineAction action = definition.animationMachine().action(actionId);
                stateName = AnimationStateSelector.resolve(actionId, action.defaultState(), gun, definition,
                        AnimationStateSelector.Context.capture(gun, definition, false)
                                .withValue("melee_result", predictedFatal ? "fatal"
                                        : target != null ? "hit" : "miss")).state();
            }
            float duration = authoredAttack == null ? settings.duration() : authoredAttack.duration();
            MeleeComboSelector.Selection admittedCombo = comboSelection;
            String comboAction = actionId;
            boolean accepted = RuntimeGunClient.INSTANCE.tasks().start(plannedTask(
                    actionId, stateName, definition,
                    AnimationStateSelector.Context.capture(gun, definition, false)
                            .withValue("melee_result", predictedFatal ? "fatal" : target != null ? "hit" : "miss"),
                    3, true, true, 0.0F, gun, duration), requestId,
                    () -> MeleeComboSelector.commit(identityId, comboAction, admittedCombo)).startedNow();
            if (!accepted) return false;
            ClientFireLoopController.stop();
            RuntimeGunClient.INSTANCE.inputs().cancel("fire", identityId);
            stopChargeState(false);
            GunSprintingHandler.INSTANCE.exitSprinting(Math.max(1, Math.round(duration * 20.0F)));
            RuntimeGunClient.INSTANCE.animations().clear(GunAnimationHandler.RECOIL);
            GunCameraSystem.cancelModelRecoilForAction();
            net.neoforged.neoforge.client.network.ClientPacketDistributor.sendToServer(new MeleePayload(actionId, stateName, identityId, requestId));
            return true;
        }

        static boolean triggerDrawHolsterAnimation(GunDrawHolsterHandler.AnimationEvent animationEvent) {
            ItemStack stack = animationEvent.stack();
            if ("raise_complete".equals(animationEvent.stateName())) {
                PerRoundActionController.INSTANCE.onDrawCompleted(stack);
                return true;
            }
            GunDefinition definition = WeaponContentRegistry.get(GunData.contentId(stack));
            if (definition == null) {
                // A malformed or not-yet-published content definition must not turn an equip
                // handoff into a client crash. The handler retains/retries draw ownership; an
                // unavailable holster has no authored task that can be played safely.
                return false;
            }
            if ("drop".equals(animationEvent.stateName())) {
                String holsterState = HolsterAnimationSelector.select(
                        stack, definition, actionAmmo(stack, definition));
                if (HolsterAnimationSelector.duration(holsterState, definition) <= 0.0F) {
                    // Armor-plate handoffs can request drop directly, outside hotbar scheduling.
                    return true;
                }
                if (!RuntimeGunClient.INSTANCE.tryPrepareHandoffAnimation(definition)) return false;
                PerRoundActionController.INSTANCE.onHolsterStarted(stack);
                GunSprintingHandler.INSTANCE.exitSprinting(20);
                RuntimeGunTaskHandler.Task holsterTask = plannedTask("drop", holsterState, definition,
                        AnimationStateSelector.Context.capture(stack, definition, false),
                        3, true, true, 0.0F, stack, 0.35F);
                boolean accepted = RuntimeGunClient.INSTANCE.tasks().start(holsterTask).startedNow();
                if (!accepted) return false;
            } else if ("raise".equals(animationEvent.stateName())) {
                String drawAction = animationEvent.actionId();
                String drawState = animationEvent.animationState();
                if (AnimationDurationResolver.authoredDuration(drawState, definition) <= 0.0F) {
                    PerRoundActionController.INSTANCE.onDrawCompleted(stack);
                    return true;
                }
                if (!RuntimeGunClient.INSTANCE.tryPrepareHandoffAnimation(definition)) return false;
                GunSprintingHandler.INSTANCE.exitSprinting(10);
                boolean accepted = RuntimeGunClient.INSTANCE.tasks().start(plannedTask(
                        drawAction, drawState, definition,
                        AnimationStateSelector.Context.capture(stack, definition, false),
                        3, true, true, 0.0F, stack, 0.6F)).startedNow();
                if (!accepted) return false;
                if (animationEvent.firstDraw()) {
                    FIRST_DRAW_TRACKER.markPlayed(GunData.identityId(stack));
                }
            } else {
                return false;
            }
            return true;
        }

        private static boolean triggerArmorPlateWeaponHandoff(
                com.sgr792.gwo.client.armor.ClientArmorPlateController.WeaponHandoff handoff,
                ItemStack stack) {
            if (!isGwoGun(stack)) return true;
            ClientFireLoopController.stop();
            stopChargeState(false);
            String state = handoff
                    == com.sgr792.gwo.client.armor.ClientArmorPlateController.WeaponHandoff.HOLSTER
                    ? "drop" : "raise";
            return triggerDrawHolsterAnimation(new GunDrawHolsterHandler.AnimationEvent(state, stack.copy()));
        }

        private static void resetReloadedContent(Minecraft minecraft) {
            // /gwo reload publishes new definitions without a client resource-pack reload.
            // Release old actions before queued input, timed callbacks or ADS can use them.
            ClientFireLoopController.stop();
            FIRING.clear();
            DUAL_FIRING.clear();
            RuntimeGunClient.INSTANCE.reset(ResetReason.CONTENT_RELOAD);
            PerRoundActionController.INSTANCE.clear();
            GunAnimationCommandDispatcher.clear();
            GunDrawHolsterHandler.INSTANCE.clear();
            DeferredHotbarHandoff.clear();
            GunSprintingHandler.INSTANCE.clear(0);
            ClientInputEventHandler.clearAim();
            RuntimeGunState.clear();
            GunWeaponStatus.INSTANCE.clear();
            wasAimingGun = false;
            wasTransientAdsAction = false;
            lastAdsAnimationStructureGeneration = Long.MIN_VALUE;
            attackTicks = 0;
            attackWasDown = minecraft.options.keyAttack.isDown();
            meleeUseWasDown = minecraft.options.keyUse.isDown();
            GltfGunRenderer.clearFirstPersonPoseFrame();
            com.sgr792.gwo.client.runtime.RuntimeBonePoseCache.clear();
            com.sgr792.gwo.client.runtime.ClientModuleTreeCache.clear();
            com.sgr792.gwo.client.animation.GunAnimationSetCache.clear();
        }

        private static IAmmoSource.ReloadPlan reloadPlan(ItemStack gun, LocalPlayer player, boolean aiming) {
            if (!(gun.getItem() instanceof ContentWeaponItem contentGun) || GunData.contentId(gun) == null) {
                return IAmmoSource.ReloadPlan.full(0, 0);
            }
            IAmmoSource.ReloadPlan plan = contentGun.getModule().reloadPlan(gun, aiming);
            if (plan.allowed() && player != null) {
                GunDefinition definition = WeaponContentRegistry.get(GunData.contentId(gun));
                Identifier ammoId = GunAmmoResolver.reloadAmmo(gun, definition);
                int reserveAmmo = GunPlayerModePolicy.matchingAmmoCount(player, ammoId);
                boolean changingType = GunAmmoResolver.ammoChangePending(gun, definition);
                AmmoRefitTransaction.Plan exchangePlan = AmmoRefitTransaction.plan(
                        GunPlayerModePolicy.hasInfiniteReserve(player), changingType,
                        plan.ammoLeft(), plan.capacity(), reserveAmmo);
                if (ammoId == null || !exchangePlan.accepted()) {
                    return IAmmoSource.ReloadPlan.missingAmmo(plan.ammoLeft(), plan.capacity());
                }
                plan = IAmmoSource.ReloadPlan.allowed(
                        plan.stateName(), exchangePlan.loadedAmmo(), plan.ammoLeft(), plan.capacity());
            }
            return plan;
        }

        private static String switchFireModeState(com.sgr792.gwo.item.FireMode target, boolean aiming) {
            return switch (target) {
                case SEMI -> aiming ? GunAnimationHandler.AIM_SWITCH_TO_SEMI : GunAnimationHandler.SWITCH_TO_SEMI;
                case BURST -> aiming ? GunAnimationHandler.AIM_SWITCH_TO_BURST : GunAnimationHandler.SWITCH_TO_BURST;
                case AUTO -> aiming ? GunAnimationHandler.AIM_SWITCH_TO_AUTO : GunAnimationHandler.SWITCH_TO_AUTO;
                case CHARGE -> aiming ? GunAnimationHandler.AIM_SWITCH_TO_CHARGE : GunAnimationHandler.SWITCH_TO_CHARGE;
            };
        }

        private static com.sgr792.gwo.item.FireMode nextFireMode(ItemStack gun, GunDefinition definition) {
            if (definition == null || definition.fireModes().isEmpty()) {
                return GunData.mode(gun);
            }
            var modes = definition.fireModes();
            int current = modes.indexOf(ClientFireModePrediction.mode(gun));
            return modes.get((current + 1) % modes.size());
        }

        private static void handleWeaponAltInput(Minecraft minecraft, ItemStack gun,
                                                 GunDefinition definition, boolean rawAiming,
                                                 boolean screenOpen, boolean plating) {
            while (!screenOpen && !plating && ClientInputEventHandler.consumeTacticalStance()) {
                if (com.sgr792.gwo.client.render.scope.RangefinderClient.handleLockInput(gun, definition, rawAiming)) {
                    continue;
                }
                HybridSightState.ActiveSight hybrid = ClientModuleTreeCache.activeHybrid(gun, definition);
                if (rawAiming && hybrid != null) {
                    boolean enabled = !HybridSightState.magnifierEnabled(gun, hybrid);
                    HybridSightAnimator.start(gun, hybrid, enabled);
                    HybridSightState.setMagnifierEnabled(gun, hybrid, enabled);
                    GunWeaponStatus.INSTANCE.refreshHybridSight(gun);
                    String identityId = GunData.identityId(gun);
                    long requestId = ClientGunActionSequences.next(identityId);
                    // Keep the server-side ADS gate current when V is pressed on the first ADS tick.
                    net.neoforged.neoforge.client.network.ClientPacketDistributor.sendToServer(new AimStatePayload(identityId, true));
                    net.neoforged.neoforge.client.network.ClientPacketDistributor.sendToServer(new HybridSightTogglePayload(
                            identityId, requestId, enabled));
                    continue;
                }

                if (rawAiming) {
                    TacticalStanceEligibility.Result eligibility =
                            TacticalStanceEligibility.evaluate(gun, definition, ClientModuleTreeCache::activeHybrid);
                    if (eligibility.allowed()) {
                        boolean enabled = !ClientTacticalStancePrediction.enabled(gun);
                        String identityId = GunData.identityId(gun);
                        long requestId = ClientGunActionSequences.next(identityId);
                        ClientTacticalStancePrediction.predict(gun, enabled, requestId);
                        net.neoforged.neoforge.client.network.ClientPacketDistributor.sendToServer(new AimStatePayload(identityId, true));
                        net.neoforged.neoforge.client.network.ClientPacketDistributor.sendToServer(new TacticalStanceTogglePayload(
                                identityId, requestId, enabled));
                    }
                    // V is reserved for the optic/tactical context while RMB is held.
                    continue;
                }

                long meleeBufferMs = definition == null ? 250L
                        : MeleeActionTiming.inputBufferWindowMs(definition.melee());
                var meleeInput = new MeleeComboSelector.Input();
                requestMeleeAction("melee", gun, definition, meleeBufferMs, meleeInput, () -> {
                    ItemStack current = minecraft.player.getMainHandItem();
                    GunDefinition currentDefinition = WeaponContentRegistry.get(GunData.contentId(current));
                    String requested = currentDefinition != null && currentDefinition.isMeleeWeapon()
                            && currentDefinition.melee().combo("melee_heavy") != null
                            ? "melee_heavy" : null;
                    return triggerMelee(current, currentDefinition, minecraft.player, requested, meleeInput);
                });
            }
        }

        private static void tickAimTransition(ItemStack gun, GunDefinition definition,
                                              boolean aiming, boolean directCantedHandoff) {
            boolean validGun = definition != null
                    && gun.getItem() instanceof ContentWeaponItem
                    && GunData.contentId(gun) != null;
            if (!validGun) {
                wasAimingGun = false;
                wasTransientAdsAction = false;
                lastAdsAnimationStructureGeneration = Long.MIN_VALUE;
                return;
            }
            boolean transientAction = GunAnimationHandler.INSTANCE.activeTransientFirstPersonAction() != null;
            boolean transientActionEnded = wasTransientAdsAction && !transientAction;
            wasTransientAdsAction = transientAction;
            long animationGeneration = RuntimeGunClient.INSTANCE.animations().structuralGeneration();
            boolean animationStructureChanged = lastAdsAnimationStructureGeneration != Long.MIN_VALUE
                    && lastAdsAnimationStructureGeneration != animationGeneration;
            lastAdsAnimationStructureGeneration = animationGeneration;
            if (AimTransitionLifecycle.shouldInvalidateDynamicPose(transientActionEnded,
                    animationStructureChanged, transientAction)) {
                GltfGunRenderer.invalidateFirstPersonDynamicPose();
            }
            var aimTransition = RuntimeGunClient.INSTANCE.animations()
                    .channel(GunAnimationHandler.AIM_TRANSITION);
            boolean transitionMissing = aimTransition == null;
            boolean persistentAimHold = aimTransition != null
                    && GunAnimationHandler.AIM_IN.equals(aimTransition.clipName());
            boolean programmaticCantedHandoff = AimTransitionLifecycle.ownsProgrammaticCantedHandoff(
                    aiming, directCantedHandoff,
                    GunWeaponStatus.INSTANCE.usesProgrammaticOpticAdsDepth());
            if (programmaticCantedHandoff) {
                if (!aiming) {
                    // Optic ADS -> side aim must release aim_in's retained tail in this same tick.
                    // The programmatic side-aim calibration takes over simultaneously, so the
                    // rendered weapon never passes through hip/idle and does not inherit the
                    // ordinary ADS bone space or its fore/aft offset.
                    RuntimeGunClient.INSTANCE.animations().clear(GunAnimationHandler.AIM_TRANSITION);
                    GltfGunRenderer.invalidateFirstPersonDynamicPose();
                }
                // Keep owning the empty transition channel for the complete canted -> optic
                // spring, not just its input edge. Otherwise the missing-channel recovery below
                // dispatches a delayed aim_in halfway through the programmatic handoff and moves
                // the weapon to a second ADS basis for one frame.
                wasAimingGun = aiming;
                return;
            }
            if (!AimTransitionLifecycle.shouldDispatch(
                    aiming, wasAimingGun, transitionMissing, transientActionEnded, persistentAimHold)) {
                return;
            }
            wasAimingGun = aiming;
            if (aiming) {
                GunSprintingHandler.INSTANCE.fastBlendToAim(gun, 10);
            }
            var states = GunAnimationHandler.aimTransitionStates(aiming, definition);
            for (int index = 0; index < states.size(); index++) {
                String state = states.get(index);
                var dispatch = RuntimeAnimationEvents.dispatch(state, gun, index > 0);
                RuntimeGunClient.INSTANCE.events().dispatch(dispatch.eventType(),
                        new com.sgr792.gwo.client.runtime.RuntimeAnimationEventBus.EventContext(
                                state, dispatch.params(), gun.copy()));
            }
        }

    }

}
