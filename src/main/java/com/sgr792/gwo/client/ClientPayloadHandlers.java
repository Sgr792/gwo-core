package com.sgr792.gwo.client;

import com.sgr792.gwo.client.camera.GunWeaponStatus;
import com.sgr792.gwo.client.gui.GunRefitScreen;
import com.sgr792.gwo.client.runtime.ClientModuleTreeCache;
import com.sgr792.gwo.client.runtime.ClientAmmoPrediction;
import com.sgr792.gwo.client.runtime.PerRoundActionController;
import com.sgr792.gwo.client.runtime.ClientFireModePrediction;
import com.sgr792.gwo.client.runtime.ClientTacticalStancePrediction;
import com.sgr792.gwo.client.runtime.RuntimeBonePoseCache;
import com.sgr792.gwo.client.runtime.RuntimeActionSync;
import com.sgr792.gwo.client.runtime.RuntimeGunClient;
import com.sgr792.gwo.client.sound.GwoClientSoundManager;
import com.sgr792.gwo.client.sight.HybridSightAnimator;
import com.sgr792.gwo.client.render.fx.BulletDecalManager;
import com.sgr792.gwo.client.render.fx.BulletImpactSmoke;
import com.sgr792.gwo.client.render.entity.FirstPersonTracerSnapshotManager;
import com.sgr792.gwo.content.WeaponContentRegistry;
import com.sgr792.gwo.item.ContentWeaponItem;
import com.sgr792.gwo.item.GunData;
import com.sgr792.gwo.network.ModPayloads;
import com.sgr792.gwo.network.ClientPayloadDispatcher;
import com.sgr792.gwo.modular.HybridSightState;
import com.sgr792.gwo.runtime.MechanicalWeaponSnapshot;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

/** Client-only endpoint for payload work kept out of the dedicated-server class graph. */
public final class ClientPayloadHandlers {
    private ClientPayloadHandlers() {
    }

    public static void register() {
        ClientPayloadDispatcher.install(createDispatcher());
    }

    /** All bindings are checked by javac; no endpoint is resolved by a class or method name. */
    static ClientPayloadDispatcher createDispatcher() {
        return ClientPayloadDispatcher.builder()
                .bind(ModPayloads.OpenDummySettingsPayload.class, payload -> Minecraft.getInstance().gui.setScreen(
                        new com.sgr792.gwo.client.gui.DummySettingsScreen(payload.entityId(), payload.maxHealth())))
                .bind(ModPayloads.ContentRecheckPayload.class, payload -> ClientEvents.recheckContent(payload.generation()))
                .bind(ModPayloads.AnimationTaskPayload.class, ClientPayloadHandlers::handleAnimationTask)
                .bind(ModPayloads.ThirdPersonShotPayload.class, ClientPayloadHandlers::handleThirdPersonShot)
                .bind(ModPayloads.ThirdPersonAimPayload.class, ClientPayloadHandlers::handleThirdPersonAim)
                .bind(ModPayloads.RemoteFireTailPayload.class, ClientPayloadHandlers::handleRemoteFireTail)
                .bind(ModPayloads.CommitModuleTreeResponsePayload.class,
                        ClientPayloadHandlers::handleCommitModuleTreeResponse)
                .bind(ModPayloads.RefitAmmoResponsePayload.class, ClientPayloadHandlers::handleRefitAmmoResponse)
                .bind(ModPayloads.GunActionResultPayload.class, ClientPayloadHandlers::handleGunActionResult)
                .bind(ModPayloads.HybridSightToggleResponsePayload.class,
                        ClientPayloadHandlers::handleHybridSightToggleResponse)
                .bind(ModPayloads.TacticalStanceToggleResponsePayload.class,
                        ClientPayloadHandlers::handleTacticalStanceToggleResponse)
                .bind(ModPayloads.EnergyImpactPayload.class, ClientPayloadHandlers::handleEnergyImpact)
                .bind(ModPayloads.BlockImpactPayload.class, ClientPayloadHandlers::handleBlockImpact)
                .bind(ModPayloads.DummyReadingPayload.class, com.sgr792.gwo.client.hud.TargetReadingHud::accept)
                .bind(ModPayloads.TargetReadingPayload.class, ClientPayloadHandlers::handleTargetReading)
                .bind(ModPayloads.HitFeedbackPayload.class, ClientPayloadHandlers::handleHitFeedback)
                .bind(ModPayloads.ActionStateSnapshotPayload.class, ClientPayloadHandlers::handleActionStateSnapshot)
                .bind(ModPayloads.ArmorPlateStatePayload.class, ClientPayloadHandlers::handleArmorPlateState)
                .build();
    }

    private static void handleAnimationTask(ModPayloads.AnimationTaskPayload payload) {
        com.sgr792.gwo.client.animation.ClientAnimationTasks.play(payload.state());
    }

    private static void handleThirdPersonShot(ModPayloads.ThirdPersonShotPayload payload) {
        ClientThirdPersonShotHandler.markRemoteShot(payload.entityId(), payload.identityId(),
                payload.fireEventId(), payload.shotDirection(), payload.shotEndpoint(), payload.tracerVisible(),
                payload.muzzleModifierState().enabled(), payload.muzzleModifierState().flameEnabled(),
                payload.muzzleModifierState().smokeEnabled(), payload.hand());
    }

    private static void handleThirdPersonAim(ModPayloads.ThirdPersonAimPayload payload) {
        ClientThirdPersonShotHandler.markRemoteAiming(payload.entityId(), payload.identityId(), payload.aiming());
    }

    private static void handleArmorPlateState(ModPayloads.ArmorPlateStatePayload payload) {
        com.sgr792.gwo.client.armor.ClientArmorPlateController.accept(payload);
    }

    public static void handleCommitModuleTreeResponse(ModPayloads.CommitModuleTreeResponsePayload payload) {
        Player player = Minecraft.getInstance().player;
        if (player == null || !ModPayloads.acceptClientResponse(
                "commit_module_tree", payload.identityId(), payload.requestId())) return;
        ItemStack gun = findGun(player, payload.identityId());
        if (!gun.isEmpty() && gun.getItem() instanceof ContentWeaponItem contentGun
                && !payload.data().isEmpty()) {
            contentGun.getGun().fullSyncFromServer(gun, payload.data());
        }
        ClientAmmoPrediction.reconcile(payload.identityId(), payload.requestId());
        ClientFireModePrediction.reconcile(payload.identityId(), payload.requestId());
        ClientModuleTreeCache.invalidateIdentity(payload.identityId());
        RuntimeBonePoseCache.clear();
        GltfGunRenderer.clearFirstPersonPoseFrame();
        GunRefitScreen.handleCommitModuleTreeResponse(payload.identityId(), payload.requestId(),
                payload.data(), payload.success(), payload.message());
    }

    public static void handleRefitAmmoResponse(ModPayloads.RefitAmmoResponsePayload payload) {
        Player player = Minecraft.getInstance().player;
        if (player == null || !ModPayloads.acceptClientResponse(
                "refit_ammo", payload.identityId(), payload.requestId())) return;
        ItemStack gun = findGun(player, payload.identityId());
        if (!gun.isEmpty() && gun.getItem() instanceof ContentWeaponItem contentGun
                && !payload.data().isEmpty()) {
            contentGun.getGun().fullSyncFromServer(gun, payload.data());
        }
        ClientModuleTreeCache.invalidateIdentity(payload.identityId());
        RuntimeBonePoseCache.clear();
        GltfGunRenderer.clearFirstPersonPoseFrame();
        GunRefitScreen.handleRefitAmmoResponse(payload.identityId(), payload.requestId(),
                payload.data(), payload.success(), payload.message());
    }

    public static void handleGunActionResult(ModPayloads.GunActionResultPayload payload) {
        Player player = Minecraft.getInstance().player;
        if (player != null && ("fire_left".equals(payload.action()) || "fire_right".equals(payload.action()))) {
            var hand = "fire_left".equals(payload.action()) ? com.sgr792.gwo.item.WeaponHand.LEFT
                    : com.sgr792.gwo.item.WeaponHand.RIGHT;
            ItemStack gun = findGun(player, payload.identityId());
            boolean current = com.sgr792.gwo.client.runtime.ClientDualAmmoPrediction.reconcile(
                    gun, payload.identityId(), hand, payload.requestId(),
                    hand == com.sgr792.gwo.item.WeaponHand.LEFT ? payload.leftAmmo() : payload.rightAmmo());
            if (current && !payload.accepted()) FirstPersonTracerSnapshotManager.cancelRequest(payload.requestId());
            return;
        }
        if (player == null || !ModPayloads.acceptClientResponse(
                payload.action(), payload.identityId(), payload.requestId())) return;
        ItemStack gun = findGun(player, payload.identityId());
        MechanicalWeaponSnapshot snapshot = payload.mechanicalSnapshot();
        if (!gun.isEmpty()) {
            GunData.applyAuthoritativeState(gun, snapshot.ammo(), snapshot.capacity(),
                    snapshot.fireModeOrdinal(), snapshot.modifyId(),
                    Identifier.tryParse(snapshot.loadedAmmoId()),
                    Identifier.tryParse(snapshot.selectedAmmoId()),
                    snapshot.chamberLoaded(), snapshot.cycleRequired());
            if (payload.leftAmmo() >= 0 && payload.rightAmmo() >= 0) {
                com.sgr792.gwo.client.runtime.ClientDualAmmoPrediction.reloaded(payload.identityId());
                GunData.setDualAmmo(gun, payload.leftAmmo(), payload.rightAmmo());
            }
            GunData.setCycleReadyAtMs(gun, snapshot.cycleRequired()
                    ? System.currentTimeMillis() + snapshot.cycleReadyRemainingMs() : 0L);
        }
        ClientAmmoPrediction.reconcile(payload.identityId(), payload.requestId());
        PerRoundActionController.INSTANCE.onServerResult(payload.action(), payload.accepted());
        if ("fire".equals(payload.action()) && !payload.accepted()) {
            FirstPersonTracerSnapshotManager.cancelRequest(payload.requestId());
        }
        if (!payload.accepted()) {
            RuntimeGunClient.INSTANCE.tasks().cancelRejectedAction(
                    runtimeActionId(payload.action()), payload.identityId(), payload.requestId());
        }
        // The visual selector mode already equals an accepted prediction. Do not clear the
        // complete first-person pose/optic caches here: doing so exposes the model bind pose
        // for a frame, which is visible as an AUTO-position flash while switching to SEMI.
        ClientFireModePrediction.reconcile(payload.identityId(), payload.requestId());
    }

    private static String runtimeActionId(String networkAction) {
        return switch (networkAction == null ? "" : networkAction) {
            case "cycle_mode" -> "switch_fire_mode";
            case "per_round_reload_begin", "per_round_reload_insert", "per_round_reload_end" -> "reload";
            case "per_round_reload_cycle" -> "rechamber";
            default -> networkAction == null ? "" : networkAction;
        };
    }

    public static void handleHybridSightToggleResponse(
            ModPayloads.HybridSightToggleResponsePayload payload) {
        Player player = Minecraft.getInstance().player;
        if (player == null || !ModPayloads.acceptClientResponse(
                "hybrid_sight", payload.identityId(), payload.requestId())) return;
        ItemStack gun = findGun(player, payload.identityId());
        if (gun.isEmpty()) return;
        var definition = WeaponContentRegistry.get(GunData.contentId(gun));
        HybridSightState.ActiveSight active = ClientModuleTreeCache.activeHybrid(gun, definition);
        if (active == null || HybridSightState.magnifierEnabled(gun, active) == payload.enabled()) return;
        HybridSightAnimator.start(gun, active, payload.enabled());
        HybridSightState.setMagnifierEnabled(gun, active, payload.enabled());
        GunWeaponStatus.INSTANCE.refreshHybridSight(gun);
    }

    public static void handleTacticalStanceToggleResponse(
            ModPayloads.TacticalStanceToggleResponsePayload payload) {
        Player player = Minecraft.getInstance().player;
        if (player == null || !ModPayloads.acceptClientResponse(
                "tactical_stance", payload.identityId(), payload.requestId())) return;
        ItemStack gun = findGun(player, payload.identityId());
        if (!gun.isEmpty()) {
            GunData.applyAuthoritativeTacticalStance(gun, payload.enabled());
        }
        ClientTacticalStancePrediction.reconcile(payload.identityId(), payload.requestId());
    }

    public static void handleRemoteFireTail(ModPayloads.RemoteFireTailPayload payload) {
        if (payload.stopOnly()) {
            GwoClientSoundManager.stopRemoteFireTail(payload.entityId());
            return;
        }
        Identifier soundId = Identifier.tryParse(payload.soundName());
        if (soundId == null) return;
        GwoClientSoundManager.playRemoteFireTail(payload.entityId(),
                BuiltInRegistries.SOUND_EVENT.getValue(soundId), payload.volume(), payload.pitch());
    }

    public static void handleEnergyImpact(ModPayloads.EnergyImpactPayload payload) {
        var mc = net.minecraft.client.Minecraft.getInstance();
        var p = payload.location();
        if (mc.level == null || mc.player == null || !Double.isFinite(p.x) || !Double.isFinite(p.y)
                || !Double.isFinite(p.z) || mc.player.distanceToSqr(p) > 48 * 48) return;
        // End-rod sprites are full-bright; short lifetime and a four-particle cap keep impacts cheap.
        int count = mc.options.particles().get() == net.minecraft.server.level.ParticleStatus.MINIMAL ? 1 : 4;
        for (int i=0;i<count;i++) {
            var random=mc.level.getRandom();
            var particle=mc.particleEngine.createParticle(net.minecraft.core.particles.ParticleTypes.END_ROD,
                    p.x,p.y,p.z,(random.nextDouble()-.5)*.12,(random.nextDouble()-.5)*.12,(random.nextDouble()-.5)*.12);
            if(particle != null) {
                if (particle instanceof net.minecraft.client.particle.SingleQuadParticle quad) quad.setColor(((payload.color()>>16)&255)/255F,((payload.color()>>8)&255)/255F,(payload.color()&255)/255F);
                particle.setLifetime(5+random.nextInt(4));
                particle.scale(.5F);
            }
        }
    }

    public static void handleBlockImpact(ModPayloads.BlockImpactPayload payload) {
        BulletDecalManager.accept(payload);
        BulletImpactSmoke.accept(payload);
    }

    public static void handleTargetReading(ModPayloads.TargetReadingPayload payload) {
        com.sgr792.gwo.client.hud.TargetReadingHud.accept(payload);
    }

    public static void handleHitFeedback(ModPayloads.HitFeedbackPayload payload) {
        HitFeedbackPlayer.accept(payload);
    }

    public static void handleActionStateSnapshot(ModPayloads.ActionStateSnapshotPayload payload) {
        RuntimeActionSync.INSTANCE.accept(payload);
    }

    private static ItemStack findGun(Player player, String identityId) {
        if (player == null || identityId == null || identityId.isBlank()) return ItemStack.EMPTY;
        ItemStack main = player.getMainHandItem();
        if (matches(main, identityId)) return main;
        ItemStack off = player.getOffhandItem();
        if (matches(off, identityId)) return off;
        for (int slot = 0; slot < player.getInventory().getContainerSize(); slot++) {
            ItemStack candidate = player.getInventory().getItem(slot);
            if (matches(candidate, identityId)) return candidate;
        }
        return ItemStack.EMPTY;
    }

    private static boolean matches(ItemStack stack, String identityId) {
        return stack.getItem() instanceof ContentWeaponItem && identityId.equals(GunData.identityId(stack));
    }
}
