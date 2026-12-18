package com.sgr792.gwo.network;

import com.sgr792.gwo.api.GwoApi.FiringMode;
import com.sgr792.gwo.api.event.FireModeChangedEvent;
import com.sgr792.gwo.api.event.WeaponActionEvent;
import net.neoforged.neoforge.common.NeoForge;
import com.sgr792.gwo.item.FireMode;
import com.sgr792.gwo.item.GunData;
import com.sgr792.gwo.item.ContentGunItem;
import com.sgr792.gwo.content.WeaponContentRegistry;
import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.melee.ServerMeleeSystem;
import com.sgr792.gwo.modular.ModuleActionStateResolver;
import com.sgr792.gwo.modular.PerRoundReloadTransaction;
import com.sgr792.gwo.modular.PerRoundReloadPath;
import com.sgr792.gwo.modular.GunCyclePolicy;
import com.sgr792.gwo.modular.GunAmmoResolver;
import com.sgr792.gwo.runtime.ActionCatalog;
import com.sgr792.gwo.runtime.RuntimeActionPhase;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.PacketDistributor;

import static com.sgr792.gwo.network.ModPayloads.*;
import static com.sgr792.gwo.network.ServerPayloadSupport.*;

/** Server action lifecycle, reload transactions, mode changes and melee admission. */
final class ServerActionPayloadHandler {
    private static final Map<String, ServerPerRoundReloadSession> PER_ROUND_RELOAD_SESSIONS = new HashMap<>();

    private static final Map<String, ServerActionState> ACTION_STATES = new HashMap<>();

    private ServerActionPayloadHandler() {}

    static void handleActionState(ActionStatePayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player) || !verified(player)) return;
            ItemStack gun = mainHandGun(player, payload.identityId());
            boolean accepted = !gun.isEmpty() && validActionDescriptor(payload.actionId(), payload.phase(),
                    payload.progress()) && !payload.instanceId().isBlank() && payload.sequence() > 0L;
            String key = player.getUUID() + "|" + payload.identityId() + "|" + payload.actionId();
            synchronized (ACTION_STATES) {
                ServerActionState previous = ACTION_STATES.get(key);
                boolean terminal = payload.status() == ActionStatePayload.COMPLETED
                        || payload.status() == ActionStatePayload.CANCELED;
                if (accepted && previous != null) {
                    accepted = acceptsActionStateTransition(
                            previous.instanceId(), previous.sequence(), payload);
                }
                long startedAtMs = previous != null && previous.instanceId().equals(payload.instanceId())
                        ? previous.startedAtMs() : System.currentTimeMillis();
                if (accepted && !terminal) {
                    ACTION_STATES.put(key, new ServerActionState(payload.instanceId(), payload.sequence(),
                            payload.actionId(), payload.state(), payload.phase(), payload.progress(), startedAtMs));
                } else if (accepted) {
                    ACTION_STATES.remove(key);
                }
            }
            if (accepted && payload.status() == ActionStatePayload.CANCELED) {
                ActionCatalog action = ActionCatalog.find(payload.actionId());
                if (action != null && action.family() == ActionCatalog.Family.MELEE) {
                    ServerMeleeSystem.cancel(player.getUUID(), payload.identityId(), payload.instanceId());
                }
            }
            ActionStateSnapshotPayload snapshot = new ActionStateSnapshotPayload(player.getId(),
                    payload.identityId(), payload.instanceId(), payload.sequence(), payload.actionId(),
                    payload.state(), payload.phase(), payload.progress(), payload.status(), accepted);
            PacketDistributor.sendToPlayer(player, snapshot);
            if (accepted) PacketDistributor.sendToPlayersTrackingEntity(player, snapshot);
            if (accepted) NeoForge.EVENT_BUS.post(new WeaponActionEvent(player, gun, payload.actionId(),
                            payload.instanceId(), payload.state(), payload.phase(), payload.sequence(),
                            payload.progress(), payload.status()));
        });
    }

    static boolean perRoundOperationRequiresMainHand(int operation) {
        return operation != PerRoundReloadPayload.CYCLE;
    }

    static boolean validActionDescriptor(String actionId, String phase, int progress) {
        if (ActionCatalog.find(actionId) == null || phase == null || phase.isBlank()
                || progress < 0 || progress > 1000) {
            return false;
        }
        try {
            RuntimeActionPhase.parse(phase);
            return true;
        } catch (IllegalArgumentException ignored) {
            return false;
        }
    }

    static boolean acceptsActionStateTransition(String previousInstanceId, long previousSequence,
                                                ActionStatePayload incoming) {
        if (incoming == null || incoming.sequence() <= previousSequence) return false;
        String previous = previousInstanceId == null ? "" : previousInstanceId;
        return previous.equals(incoming.instanceId()) || incoming.status() == ActionStatePayload.STARTED;
    }

    static boolean serverActionReady(ServerPlayer player, String identityId, String actionId,
                                             long requestId, int delayMs) {
        if (player == null || identityId == null || identityId.isBlank() || requestId <= 0L) return false;
        String key = player.getUUID() + "|" + identityId + "|" + actionId;
        synchronized (ACTION_STATES) {
            ServerActionState state = ACTION_STATES.get(key);
            if (state == null || !state.instanceId().equals(actionId + "#" + requestId)) return false;
            return actionCommitReady(state.startedAtMs(), System.currentTimeMillis(), delayMs);
        }
    }

    static boolean actionCommitReady(long startedAtMs, long nowMs, int delayMs) {
        return Math.max(0L, nowMs) + 50L >= Math.max(0L, startedAtMs) + Math.max(0, delayMs);
    }

    static void handleReload(ReloadPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) return;
            if (!verified(player)) return;
            ActionCatalog reloadAction = ActionCatalog.find(payload.actionId());
            boolean validReloadAction = reloadAction == ActionCatalog.RELOAD
                    || reloadAction == ActionCatalog.FAST_RELOAD;
            if (!validReloadAction || !acceptServerRequest(player, payload.actionId(),
                    payload.identityId(), payload.requestId())) {
                sendActionResult(player, payload.actionId(), payload.identityId(), payload.requestId(), false,
                        findGun(player, payload.identityId()));
                return;
            }
            ItemStack gun = mainHandGun(player, payload.identityId());
            if (gun.isEmpty() || !(gun.getItem() instanceof ContentGunItem contentGun)
                    || WeaponContentRegistry.firearm(GunData.contentId(gun)) == null) {
                sendActionResult(player, payload.actionId(), payload.identityId(), payload.requestId(), false,
                        findGun(player, payload.identityId()));
                return;
            }
            GunDefinition definition = WeaponContentRegistry.get(GunData.contentId(gun));
            if (definition == null || definition.isMeleeWeapon()
                    || com.sgr792.gwo.content.GunTransformation.locked(gun)) {
                sendActionResult(player, payload.actionId(), payload.identityId(), payload.requestId(), false, gun);
                return;
            }
            if (definition != null && definition.perRoundReload() != null
                    && definition.perRoundReload().enabled()) {
                sendActionResult(player, payload.actionId(), payload.identityId(), payload.requestId(), false, gun);
                return;
            }
            if (reloadAction == ActionCatalog.FAST_RELOAD
                    && definition.animationMachine().action("fast_reload") == null) {
                sendActionResult(player, payload.actionId(), payload.identityId(), payload.requestId(), false, gun);
                return;
            }
            int before = GunData.ammo(gun);
            String reloadState = reloadAction == ActionCatalog.FAST_RELOAD
                    ? before <= 0 ? "reload_empty_fast" : "reload_fast"
                    : GunData.reloadState(gun, GunAmmoResolver.ammoChangePending(gun, definition));
            String resolvedReloadState = ModuleActionStateResolver.resolve(gun, reloadState, definition);
            String fallbackCommit = reloadAction == ActionCatalog.FAST_RELOAD ? "fast_reload" : reloadState;
            Map<String, Integer> commits = definition.mechanics().actionCommitMs();
            String commitKey = commits.containsKey(resolvedReloadState) ? resolvedReloadState : fallbackCommit;
            if (!commits.containsKey(commitKey)) {
                sendActionResult(player, payload.actionId(), payload.identityId(), payload.requestId(), false, gun);
                return;
            }
            int commitDelayMs = definition.mechanics().commitDelayMs(commitKey, 0);
            if (!serverActionReady(player, payload.identityId(), payload.actionId(),
                    payload.requestId(), commitDelayMs)) {
                sendActionResult(player, payload.actionId(), payload.identityId(), payload.requestId(), false, gun);
                return;
            }
            Identifier beforeAmmoId = GunData.loadedAmmoType(gun);
            contentGun.getModule().reload(gun, player, payload.actionRemainingMs());
            sendActionResult(player, payload.actionId(), payload.identityId(), payload.requestId(),
                    GunData.ammo(gun) != before
                            || !java.util.Objects.equals(beforeAmmoId, GunData.loadedAmmoType(gun)), gun);
        });
    }

    static void handlePerRoundReload(PerRoundReloadPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player) || !verified(player)) return;
            String action = "per_round_reload_" + payload.operation();
            if (!acceptServerRequest(player, action, payload.identityId(), payload.requestId())) {
                sendActionResult(player, action, payload.identityId(), payload.requestId(), false,
                        findGun(player, payload.identityId()));
                return;
            }
            // A pump cycle may reach its authored mechanical commit frame on the same tick that
            // a deferred holster changes the selected slot. The shot and animation both began
            // while this identity was in the main hand, so allow only the non-ammo-granting CYCLE
            // completion to find that exact gun in the inventory. Reload BEGIN/INSERT/END still
            // require the weapon in hand and therefore cannot be advanced while stowed.
            ItemStack gun = perRoundOperationRequiresMainHand(payload.operation())
                    ? mainHandGun(player, payload.identityId())
                    : findGun(player, payload.identityId());
            GunDefinition definition = gun.isEmpty() ? null : WeaponContentRegistry.get(GunData.contentId(gun));
            boolean cycleOperation = payload.operation() == PerRoundReloadPayload.CYCLE;
            boolean supported = cycleOperation
                    ? definition != null && definition.cycleAction() != null && definition.cycleAction().enabled()
                    : definition != null && definition.perRoundReload() != null
                            && definition.perRoundReload().enabled();
            if (gun.isEmpty() || !supported) {
                sendActionResult(player, action, payload.identityId(), payload.requestId(), false, gun);
                return;
            }
            String sessionKey = player.getUUID() + "|" + payload.identityId();
            long now = System.currentTimeMillis();
            boolean accepted = false;
            switch (payload.operation()) {
                case PerRoundReloadPayload.BEGIN -> {
                    GunCyclePolicy.normalizeAutomaticChamber(gun, definition);
                    var plan = PerRoundReloadTransaction.plan(gun, definition, player);
                    if (plan.accepted()) {
                        PerRoundReloadPath reloadPath = PerRoundReloadPath.resolve(definition, GunData.ammo(gun),
                                GunData.chamberLoaded(gun), GunData.cycleRequired(gun));
                        long firstCommitAt = now + Math.max(0L,
                                definition.perRoundReload().commitDelayMs(reloadPath.initialPhaseKey()));
                        PER_ROUND_RELOAD_SESSIONS.put(sessionKey,
                                new ServerPerRoundReloadSession(payload.sessionId(), 0, firstCommitAt));
                        accepted = true;
                    }
                }
                case PerRoundReloadPayload.INSERT -> {
                    ServerPerRoundReloadSession session = PER_ROUND_RELOAD_SESSIONS.get(sessionKey);
                    if (session != null && session.sessionId() == payload.sessionId()
                            && session.nextOrdinal() == payload.ordinal()
                            && now + 75L >= session.nextCommitAtMs()) {
                        var result = PerRoundReloadTransaction.commitOne(gun, definition, player);
                        accepted = result.accepted();
                        if (accepted) {
                            long nextCommitAt = now + definition.perRoundReload().fallbackDurationMs("insert");
                            PER_ROUND_RELOAD_SESSIONS.put(sessionKey,
                                    new ServerPerRoundReloadSession(session.sessionId(),
                                            session.nextOrdinal() + 1, nextCommitAt));
                        }
                    }
                }
                case PerRoundReloadPayload.END -> {
                    ServerPerRoundReloadSession session = PER_ROUND_RELOAD_SESSIONS.remove(sessionKey);
                    accepted = session != null && session.sessionId() == payload.sessionId();
                    if (accepted && GunCyclePolicy.reloadCompletesChamber(definition, payload.rechamber())) {
                        accepted = PerRoundReloadTransaction.completeReloadRechamber(gun);
                    }
                }
                case PerRoundReloadPayload.CYCLE -> {
                    accepted = PerRoundReloadTransaction.completeRechamber(gun);
                }
                default -> {
                }
            }
            sendActionResult(player, action, payload.identityId(), payload.requestId(), accepted, gun);
        });
    }

    static void handleCycleMode(CycleModePayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) return;
            if (!verified(player)) return;
            if (!acceptServerRequest(player, "cycle_mode", payload.identityId(), payload.requestId())) {
                sendActionResult(player, "cycle_mode", payload.identityId(), payload.requestId(), false,
                        findGun(player, payload.identityId()));
                return;
            }
            ItemStack gun = mainHandGun(player, payload.identityId());
            if (gun.isEmpty()) {
                sendActionResult(player, "cycle_mode", payload.identityId(), payload.requestId(), false,
                        findGun(player, payload.identityId()));
                return;
            }
            var definition = WeaponContentRegistry.get(GunData.contentId(gun));
            if (definition == null || definition.isMeleeWeapon()) {
                sendActionResult(player, "cycle_mode", payload.identityId(), payload.requestId(), false, gun);
                return;
            }
            if (definition.transformation() != null) {
                boolean accepted = player.isAlive() && !player.isSpectator()
                        && com.sgr792.gwo.content.GunTransformation.transform(gun, System.currentTimeMillis());
                if (accepted) {
                    player.getInventory().setChanged();
                    player.inventoryMenu.broadcastChanges();
                }
                sendActionResult(player, "cycle_mode", payload.identityId(), payload.requestId(), accepted, gun);
                return;
            }
            FireMode previousMode = GunData.mode(gun);
            FireMode mode = gun.getItem() instanceof ContentGunItem contentGun
                    && WeaponContentRegistry.firearm(GunData.contentId(gun)) != null
                    ? contentGun.getModule().cycleFireMode(gun)
                    : GunData.cycleMode(gun, definition);
            if (mode != previousMode) NeoForge.EVENT_BUS.post(new FireModeChangedEvent(player, gun,
                            FiringMode.valueOf(previousMode.name()), FiringMode.valueOf(mode.name())));
            sendActionResult(player, "cycle_mode", payload.identityId(), payload.requestId(), true, gun);
        });
    }

    static void handleMelee(MeleePayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player) || !verified(player)) return;
            ActionCatalog meleeAction = ActionCatalog.find(payload.actionId());
            if (meleeAction == null || meleeAction.family() != ActionCatalog.Family.MELEE
                    || !acceptServerRequest(player, payload.actionId(), payload.identityId(), payload.requestId())) {
                sendActionResult(player, payload.actionId(), payload.identityId(), payload.requestId(), false,
                        findGun(player, payload.identityId()));
                return;
            }
            ItemStack gun = mainHandGun(player, payload.identityId());
            if (gun.isEmpty()) {
                sendActionResult(player, payload.actionId(), payload.identityId(), payload.requestId(), false,
                        findGun(player, payload.identityId()));
                return;
            }
            var definition = WeaponContentRegistry.get(GunData.contentId(gun));
            if (definition == null || definition.melee() == null || !definition.melee().enabled()
                    || definition.animationMachine().action(payload.actionId()) == null
                    || (definition.isMeleeWeapon()
                    && definition.melee().attack(payload.actionId(), payload.animationState()) == null)) {
                sendActionResult(player, payload.actionId(), payload.identityId(), payload.requestId(), false, gun);
                return;
            }
            boolean scheduled = ServerMeleeSystem.schedule(player, gun, payload.identityId(),
                    payload.actionId(), payload.animationState(), payload.requestId(), definition);
            sendActionResult(player, payload.actionId(), payload.identityId(), payload.requestId(), scheduled, gun);
        });
    }

    private record ServerPerRoundReloadSession(long sessionId, int nextOrdinal, long nextCommitAtMs) {}

    private record ServerActionState(String instanceId, long sequence, String actionId,
                                     String state, String phase, int progress, long startedAtMs) {}

    static void removePlayer(UUID playerId) {
        String prefix = playerId + "|";
        PER_ROUND_RELOAD_SESSIONS.keySet().removeIf(key -> key.startsWith(prefix));
        ACTION_STATES.keySet().removeIf(key -> key.startsWith(prefix));
    }

    static void clear() {
        PER_ROUND_RELOAD_SESSIONS.clear();
        ACTION_STATES.clear();
    }
}
