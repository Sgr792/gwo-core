package com.sgr792.gwo.client;
import static com.sgr792.gwo.client.ClientActionTiming.*;

import com.sgr792.gwo.client.animation.AnimationMachinePlanner;
import com.sgr792.gwo.client.animation.AnimationStateSelector;
import com.sgr792.gwo.client.animation.GunDrawHolsterHandler;
import com.sgr792.gwo.client.animation.GunAnimationHandler;
import com.sgr792.gwo.client.animation.GunAnimationStateMachine;
import com.sgr792.gwo.client.animation.GunSprintingHandler;
import com.sgr792.gwo.client.camera.GunCameraSystem;
import com.sgr792.gwo.client.hud.DynamicCrosshairHud;
import com.sgr792.gwo.client.camera.GunWeaponStatus;
import com.sgr792.gwo.client.render.entity.FirstPersonTracerSnapshotManager;
import com.sgr792.gwo.client.runtime.ClientAmmoPrediction;
import com.sgr792.gwo.client.runtime.ClientGunActionSequences;
import com.sgr792.gwo.client.runtime.RuntimeGunClient;
import com.sgr792.gwo.client.runtime.RuntimeGunTaskHandler;
import com.sgr792.gwo.client.runtime.RuntimeGunTasks;
import com.sgr792.gwo.client.runtime.PerRoundActionController;
import com.sgr792.gwo.client.thirdperson.ThirdPersonGunPoseStates;
import com.sgr792.gwo.content.WeaponContentRegistry;
import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.item.GunData;
import com.sgr792.gwo.item.ContentWeaponItem;
import com.sgr792.gwo.item.FireMode;
import com.sgr792.gwo.modular.GunCyclePolicy;
import com.sgr792.gwo.modular.fire.GwoFireModes;
import com.sgr792.gwo.modular.fire.IGwoFireMode;
import com.sgr792.gwo.network.ModPayloads.FirePayload;
import com.sgr792.gwo.runtime.ActionCatalog;
import com.sgr792.gwo.sound.GwoSounds;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

/** Owns scheduled shot admission, preparation, cadence and predicted shot presentation. */
public final class ClientFiringController {
    private final ClientActionCoordinator actions;
    private final PreFireCycle PRE_FIRE = new PreFireCycle();
    private final ClientShotCooldown SHOT_COOLDOWN = new ClientShotCooldown();
    private final ClientShotCooldown leftHandCooldown = new ClientShotCooldown();
    private final ClientShotCooldown rightHandCooldown = new ClientShotCooldown();
    private String preFireOwner = "";

    ClientFiringController(ClientActionCoordinator actions) {
        this.actions = java.util.Objects.requireNonNull(actions);
    }

    void clear() {
        cancelPendingPreFire();
        SHOT_COOLDOWN.clear();
        leftHandCooldown.clear();
        rightHandCooldown.clear();
    }

    int handleClientShootLoop() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null || minecraft.gui.screen() != null) {
            ClientFireLoopController.stop();
            return 0;
        }
        ItemStack gun = minecraft.player.getMainHandItem();
        if (!(gun.getItem() instanceof ContentWeaponItem) || GunData.contentId(gun) == null) {
            ClientFireLoopController.stop();
            return 0;
        }
        GunDefinition definition = WeaponContentRegistry.get(GunData.contentId(gun));
        if (definition == null) {
            ClientFireLoopController.stop();
            return 0;
        }
        boolean gated = gatedFire(definition);
        if (!ClientFireLoopController.matchesIdentity(GunData.identityId(gun))) {
            ClientFireLoopController.stop();
            return 0;
        }
        if (ClientFireLoopController.bufferedSemiShot()
                && !ClientFireLoopController.bufferedSemiShotMatches(GunData.identityId(gun))) {
            ClientFireLoopController.stop();
            return 0;
        }
        ClientFireLoopController.bindIdentity(GunData.identityId(gun));
        if (gated && !minecraft.player.isAlive()) {
            ClientFireLoopController.stop();
            return 0;
        }
        if (gated && !minecraft.options.keyAttack.isDown()) {
            if (!ClientFireLoopController.firstShotPending()) {
                ClientFireLoopController.stop();
                return 0;
            }
            ClientFireLoopController.releaseTrigger();
        }
        if (PRE_FIRE.waiting() && !PRE_FIRE.sameIdentity(GunData.identityId(gun))) {
            ClientFireLoopController.stop();
            return 0;
        }
        com.sgr792.gwo.item.FireMode mode = GunData.mode(gun);
        if (mode == com.sgr792.gwo.item.FireMode.CHARGE) {
            return 0;
        }
        if (!shotCooldownReady(gun)) {
            long remainingMs = SHOT_COOLDOWN.remainingMs(GunData.contentId(gun).toString(),
                    System.currentTimeMillis());
            if (mode == com.sgr792.gwo.item.FireMode.AUTO) {
                // Retry while held; physical release stops this loop. Do not play
                // effects or predict ammo until the persistent cadence admits a shot.
                return (int) Math.max(1L, (remainingMs + 4L) / 5L);
            }
            if (!gated && mode == com.sgr792.gwo.item.FireMode.SEMI
                    && ClientFireLoopController.bufferSemiShot(GunData.identityId(gun), remainingMs)) {
                return (int) Math.max(1L, (remainingMs + 4L) / 5L);
            }
            ClientFireLoopController.stop();
            return 0;
        }
        IGwoFireMode fireMode = GwoFireModes.get(mode);
        ClientFireReadiness.Decision fireControl = clientIntentToFire(gun, definition);
        if (fireControl != ClientFireReadiness.Decision.FIRE) {
            if (fireControl == ClientFireReadiness.Decision.STOP) {
                ClientFireLoopController.stop();
            }
            return 0;
        }
        int delay = fireMode.fireDelaySteps(definition);
        if (gated && ClientAmmoPrediction.ammo(gun) > 0) {
            long preMs = firstShotDelayMillis(definition);
            var decision = PRE_FIRE.poll(GunData.identityId(gun), System.currentTimeMillis(), preMs);
            if (decision == PreFireCycle.Decision.START) {
                var plan = new AnimationMachinePlanner.Plan(preMs,
                        java.util.List.of(new AnimationMachinePlanner.Step(
                                GunAnimationHandler.FIRE_PRE, "enter",
                                com.sgr792.gwo.runtime.RuntimeActionPhase.ENTER, 0, preMs)),
                        java.util.List.of());
                var tasks = RuntimeGunClient.INSTANCE.tasks();
                if (!tasks.start(RuntimeGunTasks.plannedAction("fire", 0, false, true,
                        preMs, plan, 0, gun, GunData.identityId(gun), java.util.List.of())).startedNow()) {
                    ClientFireLoopController.stop();
                    return 0;
                }
                preFireOwner = tasks.activeOwnerId();
                net.neoforged.neoforge.client.network.ClientPacketDistributor.sendToServer(
                        new com.sgr792.gwo.network.ModPayloads.FirePreparePayload(GunData.identityId(gun)));
                ClientFireLoopController.latchFirstShot();
                return 1;
            }
            String owner = RuntimeGunClient.INSTANCE.tasks().activeOwnerId();
            if (PRE_FIRE.waiting() && !owner.equals(preFireOwner)
                    && (!owner.isBlank() || decision == PreFireCycle.Decision.WAIT)) {
                ClientFireLoopController.stop();
                return 0;
            }
            if (decision == PreFireCycle.Decision.WAIT) return 1;
            preFireOwner = "";
        }
        ClientFireLoopController.consumeBufferedSemiShot();
        boolean fired = triggerClientShot(gun, definition, 0);
        if (!fired) {
            ClientFireLoopController.stop();
            return 0;
        }
        GunWeaponStatus.INSTANCE.incrementFireCount();
        boolean firstShot = ClientFireLoopController.firstShotPending();
        ClientFireLoopController.completeFirstShot();
        if (gated) {
            boolean once = "per_trigger".equals(definition.animationMachine().action("fire").preFireMode());
            PRE_FIRE.committed(once);
            // Retain the post-shot cadence window. Starting another preparation on the
            // very next poll would cancel fire before its first visible motion.
        }
        if ((gated || firstShot && mode != FireMode.BURST) && !minecraft.options.keyAttack.isDown()
                || fireMode.shouldStopAfterClientShot(definition, GunWeaponStatus.INSTANCE.fireCount())) {
            ClientFireLoopController.stop();
        }
        return delay;
    }

    private boolean gatedFire(GunDefinition definition) {
        var action = definition == null ? null : definition.animationMachine().action("fire");
        return action != null && !"presentation".equals(action.preFireMode());
    }

    private long firstShotDelayMillis(GunDefinition definition) {
        int configured = definition.animationMachine().action("fire").firstShotDelayMs();
        return configured >= 0 ? configured
                : animationMillis(GunAnimationHandler.FIRE_PRE, definition, 0.03F);
    }

    void cancelPendingPreFire() {
        if (!preFireOwner.isBlank()) RuntimeGunClient.INSTANCE.tasks().cancelInstance(preFireOwner);
        preFireOwner = "";
        PRE_FIRE.reset();
    }

    private ClientFireReadiness.Decision clientIntentToFire(ItemStack gun, GunDefinition definition) {
        actions.finishRecovery("fire", gun);
        if (!PerRoundActionController.INSTANCE.reloadActive()) {
            GunCyclePolicy.normalizeAutomaticChamber(gun, definition);
        }
        boolean melee = RuntimeGunClient.INSTANCE.tasks().hasActiveFamily(ActionCatalog.Family.MELEE);
        // requestReloadStopForFire mutates the reload controller; do not run it during melee.
        boolean reloadStopping = !melee && definition != null
                && PerRoundActionController.INSTANCE.requestReloadStopForFire();
        boolean cycleRequired = !melee && !reloadStopping && definition != null
                && GunCyclePolicy.mechanicalCycleEnabled(definition)
                && (PerRoundActionController.INSTANCE.cycleActive() || GunData.cycleRequired(gun));
        var decision = ClientFireReadiness.action(melee, reloadStopping, cycleRequired,
                definition != null, RuntimeGunClient.INSTANCE.tasks().blockShoot(),
                Minecraft.getInstance().options.keyAttack.isDown());
        if (decision != ClientFireReadiness.Decision.FIRE) return decision;
        GunSprintingHandler.INSTANCE.onFireInput();
        return ClientFireReadiness.pose(GunSprintingHandler.INSTANCE.progress(1.0F),
                GunDrawHolsterHandler.INSTANCE.equipProgress(1.0F));
    }

    boolean triggerClientShot(ItemStack gun, GunDefinition definition, int chargeTicks) {
        if (definition == null) {
            return false;
        }
        actions.finishRecovery("fire", gun);
        // Reject too-early clicks before replacing the previous shot's animation or ammo
        // prediction. Releasing SEMI resets the trigger loop, not the weapon cooldown.
        if (!shotCooldownReady(gun)) return false;
        if (RuntimeGunClient.INSTANCE.tasks().blockShoot()) {
            return false;
        }
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer localPlayer = minecraft.player;
        int ammo = ClientAmmoPrediction.ammo(gun);
        if (ammo <= 0) {
            GunSprintingHandler.INSTANCE.exitSprinting(10);
            GunWeaponStatus status = GunWeaponStatus.INSTANCE;
            boolean aimedDryFire = GunAnimationStateMachine.resolveShotAiming(
                    status.isAiming(), status.aimingProgress());
            String dryState = aimedDryFire
                    ? GunAnimationHandler.AIM_DRY_FIRE
                    : GunAnimationHandler.DRY_FIRE;
            GwoSounds.playThrottled(1.0F, 1.0F, localPlayer, ClientFireSounds.dryFireSound(definition, aimedDryFire),
                    "dry_fire", 90L);
            long dryMs = animationMillis(dryState, definition, 0.16F);
            RuntimeGunClient.INSTANCE.tasks().start(plannedTask("dry_fire", dryState, definition,
                    AnimationStateSelector.Context.capture(gun, definition, aimedDryFire),
                    0, false, true, 0.0F, gun, Math.max(0.08F, dryMs / 1000.0F)));
            return false;
        }
        String identityId = GunData.identityId(gun);
        long requestId = ClientGunActionSequences.next(identityId);
        boolean lastRound = ammo == 1;
        GunWeaponStatus status = GunWeaponStatus.INSTANCE;
        boolean aiming = GunAnimationStateMachine.resolveShotAiming(
                status.isAiming(), status.aimingProgress());
        boolean chargedShot = chargeTicks > 0;
        AnimationStateSelector.Selection shotSelection = GunAnimationStateMachine.resolveShootSelection(
                gun, definition, ammo, aiming, chargedShot);
        String shotState = shotSelection.state();
        AnimationStateSelector.Context fireContext = AnimationStateSelector.Context
                .capture(gun, definition, aiming).withShot(ammo, aiming, chargedShot);
        AnimationMachinePlanner.Plan firePlan = AnimationMachinePlanner.plan(
                "fire", shotState, definition, fireContext,
                state -> animationMillis(state, definition, 0.18F));
        if (gatedFire(definition)) firePlan = AnimationMachinePlanner.fromShot(firePlan);
        Vec3 shotDirection = localPlayer == null ? null
                : Vec3.directionFromRotation(localPlayer.getXRot(), localPlayer.getYRot());
        Vec3 rayEndpoint = localPlayer == null || shotDirection == null ? null
                : localPlayer.getEyePosition().add(shotDirection.scale(22.0D));
        long sourceFireEventId = FirstPersonShellRenderer.nextSourceFireEventId();
        boolean tracerEnabled = definition.tracerEffect() == null || definition.tracerEffect().enabled();
        boolean captureFirstPersonTracer = tracerEnabled
                && minecraft.options.getCameraType().isFirstPerson();
        Runnable commitShot = () -> {
            SHOT_COOLDOWN.committed(GunData.contentId(gun).toString(),
                    System.currentTimeMillis(), definition.shotCooldownMs(), GunData.mode(gun));
            ClientAmmoPrediction.consume(gun, requestId);
            GunCyclePolicy.normalizeAutomaticChamber(gun, definition);
            // Keep the shot impulse, but do not lock movement for the full visual recovery.
            GunSprintingHandler.INSTANCE.onFireInput();
            if (captureFirstPersonTracer && localPlayer != null) {
                org.joml.Vector3f cachedMuzzle =
                        GunWeaponStatus.INSTANCE.visualFirstPersonMuzzleLocalPosition();
                org.joml.Vector3f cachedMuzzleDirection =
                        GunWeaponStatus.INSTANCE.visualFirstPersonMuzzleLocalDirection();
                Vec3 initialMuzzle = cachedMuzzle == null ? null
                        : new Vec3(cachedMuzzle.x(), cachedMuzzle.y(), cachedMuzzle.z());
                Vec3 initialMuzzleDirection = cachedMuzzleDirection == null ? null
                        : new Vec3(cachedMuzzleDirection.x(), cachedMuzzleDirection.y(),
                        cachedMuzzleDirection.z());
                // Register the frozen origin before both zero-time effects and the request.
                FirstPersonTracerSnapshotManager.recordShot(sourceFireEventId, requestId,
                        localPlayer.getEyePosition(), initialMuzzle, initialMuzzleDirection,
                        shotDirection);
            }
        };
        java.util.List<RuntimeGunTaskHandler.TimedCallback> fireCallbacks = new java.util.ArrayList<>();
        for (AnimationMachinePlanner.Event event : firePlan.events()) {
            Runnable callback = switch (event.type()) {
                case "shot_effects" -> () -> {
                    FirstPersonShellRenderer.requestShotEffects(
                            gun, definition, sourceFireEventId, shotDirection, rayEndpoint,
                            captureFirstPersonTracer);
                };
                case "fire_sound" -> () -> {
                    if (localPlayer == null) return;
                    float firePitch = 1.0F;
                    if (lastRound) {
                        com.sgr792.gwo.client.sound.GwoClientSoundManager.stopLocalFireTail();
                    }
                    GwoSounds.playThrottled(1.0F, firePitch, localPlayer,
                            ClientFireSounds.fireSound(gun, definition, lastRound, aiming), "fire", 35L);
                    if (!lastRound) {
                        GwoSounds.playThrottled(0.65F, firePitch, localPlayer,
                                ClientFireSounds.fireInterruptSound(gun, definition), "fire_tail", 0L);
                    }
                };
                case "recoil" -> () -> {
                    GunCameraSystem.onShoot(definition);
                    if (localPlayer != null) {
                        ThirdPersonGunPoseStates.markShot(localPlayer.getUUID(), gun, definition);
                    }
                };
                default -> null;
            };
            if (callback != null) {
                fireCallbacks.add(new RuntimeGunTaskHandler.TimedCallback(event.timeMs(), callback));
            }
        }
        // Shot cadence remains owned by the scheduler. Only the authored visual sequence and
        // presentation events share this action clock; gameplay stays server-authoritative.
        long fireTaskMs = PerRoundActionController.fireHandoffDuration(
                firePlan.durationMs(), definition.cycleAction());
        RuntimeGunTaskHandler.StartResult started = RuntimeGunClient.INSTANCE.tasks().start(RuntimeGunTasks.plannedAction(
                "fire", 0, false, true, fireTaskMs, firePlan,
                shotSelection.transitionSeconds(), gun, identityId, fireCallbacks), requestId, commitShot);
        if (!started.startedNow()) return false;
        if (definition.cycleAction() != null && definition.cycleAction().enabled()) {
            PerRoundActionController.INSTANCE.scheduleRechamber(gun, definition, aiming);
        }
        // The 5 ms fire scheduler already runs on the render thread. Sending here preserves
        // the authored interval; routing through the 20 TPS queue compresses adjacent shots
        // into 50 ms server arrivals and makes otherwise valid automatic rounds get rejected.
        net.neoforged.neoforge.client.network.ClientPacketDistributor.sendToServer(new FirePayload(identityId,
                requestId, sourceFireEventId, shotDirection, rayEndpoint));

        DynamicCrosshairHud.onShot(definition);
        return true;
    }

    private boolean shotCooldownReady(ItemStack gun) {
        var mode = GunData.mode(gun);
        return SHOT_COOLDOWN.ready(GunData.contentId(gun).toString(), System.currentTimeMillis(), mode);
    }

    /** Returns false only while a held click is waiting for the weapon to become ready. */
    boolean triggerDualShot(ItemStack gun, GunDefinition definition, com.sgr792.gwo.item.WeaponHand hand) {
        if (definition == null || !definition.dualWield()) return true;
        String cadenceKey = GunData.contentId(gun).toString();
        var mode = GunData.mode(gun);
        var cooldown = hand == com.sgr792.gwo.item.WeaponHand.LEFT ? leftHandCooldown : rightHandCooldown;
        long now = System.currentTimeMillis();
        if (!cooldown.ready(cadenceKey, now, mode)) return true;
        if (clientIntentToFire(gun, definition) != ClientFireReadiness.Decision.FIRE) return false;
        // Per-hand fire has independent animation channels rather than a shared fire task.
        // Still arbitrate the shot so inspect (including its future sound events) is canceled.
        var admission = RuntimeGunClient.INSTANCE.tasks().arbitrateExternalAction("fire", gun, true);
        if (!admission.allowed()) return false;
        actions.recoveryFinished(admission);
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        if (player == null) return true;
        int ammo = com.sgr792.gwo.client.runtime.ClientDualAmmoPrediction.ammo(gun, hand);
        if (ammo <= 0) {
            GwoSounds.playThrottled(1, 1, player, ClientFireSounds.dryFireSound(definition, false),
                    "dry_" + hand.suffix(), 90L);
            return true;
        }
        String identity = GunData.identityId(gun);
        long request = ClientGunActionSequences.next(identity);
        long event = FirstPersonShellRenderer.nextSourceFireEventId();
        Vec3 direction = Vec3.directionFromRotation(player.getXRot(), player.getYRot());
        Vec3 endpoint = player.getEyePosition().add(direction.scale(22));
        String state = AnimationStateSelector.resolve("fire", "fire_" + hand.suffix(),
                gun, definition, AnimationStateSelector.Context.capture(gun, definition, false)
                        .withShot(ammo, false, false).withValue("module.dual.firing_hand", hand.suffix())).state();
        cooldown.committed(cadenceKey, now, definition.shotCooldownMs(), mode);
        com.sgr792.gwo.client.runtime.ClientDualAmmoPrediction.consume(gun, hand, request);
        GunAnimationHandler.INSTANCE.startState(state, definition, gun);
        boolean tracer = (definition.tracerEffect() == null || definition.tracerEffect().enabled())
                && minecraft.options.getCameraType().isFirstPerson();
        if (tracer) FirstPersonTracerSnapshotManager.recordShot(event, request, player.getEyePosition(),
                new Vec3(hand == com.sgr792.gwo.item.WeaponHand.LEFT ? -0.25D : 0.25D, -0.15D, -0.35D),
                null, direction);
        FirstPersonShellRenderer.requestShotEffects(gun, definition, event, direction, endpoint, tracer, hand);
        GwoSounds.playThrottled(1, 1, player, ClientFireSounds.fireSound(gun, definition, ammo == 1, false),
                "fire_" + hand.suffix(), 0L);
        GunCameraSystem.onShoot(definition);
        ThirdPersonGunPoseStates.markShot(player.getUUID(), gun, definition);
        DynamicCrosshairHud.onShot(definition);
        net.neoforged.neoforge.client.network.ClientPacketDistributor.sendToServer(new FirePayload(identity, request, event, direction, endpoint, hand));
        return true;
    }
}
