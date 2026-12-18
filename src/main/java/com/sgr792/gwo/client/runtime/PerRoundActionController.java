package com.sgr792.gwo.client.runtime;

import com.sgr792.gwo.client.animation.AnimationDurationResolver;
import com.sgr792.gwo.client.animation.AnimationStateSelector;
import com.sgr792.gwo.client.FirstPersonShellRenderer;
import com.sgr792.gwo.content.WeaponContentRegistry;
import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.item.ContentWeaponItem;
import com.sgr792.gwo.item.GunData;
import com.sgr792.gwo.modular.GunAmmoResolver;
import com.sgr792.gwo.modular.PerRoundReloadPath;
import com.sgr792.gwo.modular.GunCyclePolicy;
import com.sgr792.gwo.network.ModPayloads.PerRoundReloadPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

import java.util.HashSet;
import java.util.Set;

/**
 * Coordinates the authoritative mechanical transactions for authored tube reload and pump-action
 * sequences without hard-coding a gun id. Finite animation ownership always remains in
 * {@link RuntimeGunTaskHandler}; this coordinator never clears or writes animation layers itself.
 */
public final class PerRoundActionController {
    public static final PerRoundActionController INSTANCE = new PerRoundActionController();

    private ReloadSession reload;
    private CycleSession cycle;
    private final Set<String> suspendedCycleIdentities = new HashSet<>();

    private PerRoundActionController() {
    }

    public boolean startReload(ItemStack gun, GunDefinition definition, int targetAmmo) {
        if (reload != null || cycle != null || gun == null || gun.isEmpty() || definition == null
                || definition.perRoundReload() == null || !definition.perRoundReload().enabled()) return false;
        int current = GunData.ammo(gun);
        int safeTarget = Math.clamp(targetAmmo, current, GunData.capacity(gun));
        if (safeTarget <= current) return false;
        String identity = GunData.identityId(gun);
        long sessionId = ClientGunActionSequences.next(identity);
        GunCyclePolicy.normalizeAutomaticChamber(gun, definition);
        PerRoundReloadPath path = PerRoundReloadPath.resolve(definition, current,
                GunData.chamberLoaded(gun), GunData.cycleRequired(gun));
        reload = new ReloadSession(identity, sessionId, safeTarget, 0, current,
                path, false,
                null, 0L, 0L, false);
        beginVisualAmmoPrediction(identity, current, GunData.capacity(gun));
        net.neoforged.neoforge.client.network.ClientPacketDistributor.sendToServer(new PerRoundReloadPayload(identity, sessionId, sessionId,
                PerRoundReloadPayload.BEGIN, 0, false));
        return startReloadPhase(gun, definition, phase(reload.path().initialPhaseKey()));
    }

    public void tick() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null) {
            clear();
            return;
        }
        ItemStack gun = minecraft.player.getMainHandItem();
        GunDefinition definition = gun.getItem() instanceof ContentWeaponItem
                ? WeaponContentRegistry.get(GunData.contentId(gun)) : null;
        if (reload == null) GunCyclePolicy.normalizeAutomaticChamber(gun, definition);
        tickReload(gun, definition);
        if (cycle == null && reload == null && definition != null
                && definition.cycleAction() != null && definition.cycleAction().enabled()
                && GunData.cycleRequired(gun)) {
            scheduleRechamber(gun, definition, com.sgr792.gwo.client.input.ClientInputEventHandler.aimRequested());
        }
        tickCycle(gun, definition);
    }

    public boolean requestReloadStopForFire() {
        if (reload == null) return false;
        reload = reload.withStopRequested(true);
        return true;
    }

    public boolean reloadActive() {
        return reload != null;
    }

    /** Start and insert clips may finish repeatedly before the closing clip begins. */
    public boolean reloadContinuesAfterPhase(String identity) {
        if (reload == null || !reload.identity().equals(identity)) return false;
        return switch (reload.phase()) {
            case START, EMPTY_CHAMBER_START, EMPTY_START, INSERT -> true;
            case END, END_RECHAMBER, EMPTY_CHAMBER_END -> false;
        };
    }

    /** Presentation only. The first round travels on the chamber marker before the server chambers it. */
    public boolean showsIncomingChamberRound(ItemStack gun, GunDefinition definition, int visibleFrame) {
        if (reload == null || visibleFrame < 0 || !reload.path().directChamberLoad()
                || !valid(gun, definition, reload.identity())) return false;
        if (reload.phase() != Phase.EMPTY_CHAMBER_START) return reload.predictedAmmo() > 0;
        int length = definition.perRoundReload().frameLength(Phase.EMPTY_CHAMBER_START.key);
        long showAfterMs = Math.round(visibleFrame * (double) reload.phaseDurationMs() / length);
        return System.currentTimeMillis() - reload.phaseStartedMs() >= showAfterMs;
    }

    public boolean cycleActive() {
        return cycle != null;
    }

    public void onServerResult(String action, boolean accepted) {
        if (action == null || !action.startsWith("per_round_reload_")) return;
        if (action.endsWith(Integer.toString(PerRoundReloadPayload.END))) {
            clearVisualAmmoPrediction();
            return;
        }
        if (accepted) {
            reassertVisualAmmoPrediction();
            return;
        }
        if (action.endsWith(Integer.toString(PerRoundReloadPayload.BEGIN))) {
            RuntimeGunClient.INSTANCE.tasks().cancelIf(task -> "reload".equals(task.id()));
            reload = null;
            clearVisualAmmoPrediction();
            return;
        }
        if (action.endsWith(Integer.toString(PerRoundReloadPayload.INSERT)) && reload != null) {
            int authoritative = authoritativeAmmo(reload.identity());
            reload = reload.withPredictedAmmo(authoritative);
            setVisualAmmoPrediction(authoritative);
            reload = reload.withStopRequested(true);
        }
    }

    public void scheduleRechamber(ItemStack gun, GunDefinition definition, boolean aiming) {
        if (gun == null || gun.isEmpty() || definition == null || definition.cycleAction() == null
                || !definition.cycleAction().enabled()) return;
        String identity = GunData.identityId(gun);
        if (cycle != null && cycle.identity().equals(identity)) return;
        // A stowed pump keeps its mechanical state on the item, but must not reconstruct an
        // animation from an elapsed wall-clock deadline while its authored draw is still active.
        // DRAW_COMPLETE is the only event allowed to release this suspended identity.
        if (suspendedCycleIdentities.contains(identity)) return;
        GunDefinition.PerRoundReloadSettings settings = definition.cycleAction();
        long now = System.currentTimeMillis();
        long completionReadyAtMs = GunData.cycleReadyAtMs(gun);
        if (!GunData.cycleRequired(gun) || completionReadyAtMs <= 0L) {
            completionReadyAtMs = rechamberCompletionReadyAt(now, settings);
            GunData.setCycleReadyAtMs(gun, completionReadyAtMs);
        }
        GunData.setChamberState(gun, false, true);
        long readyAtMs = rechamberStartReadyAt(now, completionReadyAtMs, settings);
        cycle = new CycleSession(identity, aiming, readyAtMs,
                false, 0L, false, false);
    }

    /** Suspends an unfinished pump cycle at the exact authored holster transition. */
    public void onHolsterStarted(ItemStack gun) {
        if (gun == null || gun.isEmpty() || !(gun.getItem() instanceof ContentWeaponItem)
                || GunData.contentId(gun) == null || !GunData.cycleRequired(gun)) return;
        String identity = GunData.identityId(gun);
        suspendedCycleIdentities.add(identity);
        if (cycle != null && cycle.identity().equals(identity)) cycle = null;
        RuntimeGunClient.INSTANCE.tasks().cancelIf(task -> "rechamber".equals(task.id()));
    }

    /** Resumes a suspended pump on the first tick after this exact gun finishes drawing. */
    public void onDrawCompleted(ItemStack gun) {
        if (gun == null || gun.isEmpty() || !(gun.getItem() instanceof ContentWeaponItem)
                || GunData.contentId(gun) == null) return;
        String identity = GunData.identityId(gun);
        if (!suspendedCycleIdentities.remove(identity) || !GunData.cycleRequired(gun)) return;
        boolean aiming = com.sgr792.gwo.client.input.ClientInputEventHandler.aimRequested();
        cycle = new CycleSession(identity, aiming, System.currentTimeMillis(),
                false, 0L, false, false);
    }

    public void clear() {
        reload = null;
        cycle = null;
        suspendedCycleIdentities.clear();
        clearVisualAmmoPrediction();
        RuntimeGunClient.INSTANCE.tasks().cancelIf(task ->
                "reload".equals(task.id()) || "rechamber".equals(task.id()));
    }

    private void tickReload(ItemStack gun, GunDefinition definition) {
        if (reload == null) return;
        if (!valid(gun, definition, reload.identity())) {
            endReload(gun, definition, false);
            return;
        }
        GunDefinition.PerRoundReloadSettings settings = definition.perRoundReload();
        long phaseElapsedMs = Math.max(0L, System.currentTimeMillis() - reload.phaseStartedMs());
        if (commitDue(reload.phase().key, reload.committed(), phaseElapsedMs, settings)) {
            int before = reload.predictedAmmo();
            if (before < reload.targetAmmo()) {
                Identifier ammoId = GunAmmoResolver.reloadAmmo(gun, definition);
                if (before <= 0 && ammoId != null) GunData.setLoadedAmmoType(gun, ammoId);
                int after = before + 1;
                GunData.setAmmo(gun, after);
                setVisualAmmoPrediction(after);
                int ordinal = reload.ordinal();
                long requestId = ClientGunActionSequences.next(reload.identity());
                net.neoforged.neoforge.client.network.ClientPacketDistributor.sendToServer(new PerRoundReloadPayload(reload.identity(), requestId,
                        reload.sessionId(), PerRoundReloadPayload.INSERT, ordinal, false));
                reload = reload.withCommitted(ordinal + 1, after);
            }
        }
        if (RuntimeGunClient.INSTANCE.tasks().hasActiveTask("reload")) return;
        if (RuntimeGunClient.INSTANCE.tasks().hasTask()) {
            endReload(gun, definition, false);
            return;
        }
        advanceReload(gun, definition);
    }

    private void advanceReload(ItemStack gun, GunDefinition definition) {
        Phase phase = reload.phase();
        switch (phase) {
            case EMPTY_CHAMBER_START -> startReloadPhase(gun, definition,
                    reload.stopRequested() || reload.predictedAmmo() >= reload.targetAmmo()
                            ? Phase.EMPTY_CHAMBER_END : Phase.EMPTY_START);
            case START -> startReloadPhase(gun, definition,
                    reload.stopRequested() || reload.predictedAmmo() >= reload.targetAmmo()
                            ? Phase.END : Phase.INSERT);
            case EMPTY_START -> startReloadPhase(gun, definition,
                    reload.stopRequested() || reload.predictedAmmo() >= reload.targetAmmo()
                            ? completionPhase(reload.path()) : Phase.INSERT);
            case INSERT -> {
                boolean done = reload.stopRequested() || reload.predictedAmmo() >= reload.targetAmmo();
                if (!done) startReloadPhase(gun, definition, Phase.INSERT);
                else startReloadPhase(gun, definition, completionPhase(reload.path()));
            }
            case END -> endReload(gun, definition, reload.path().completesChamberAtEnd());
            case END_RECHAMBER -> endReload(gun, definition, true);
            case EMPTY_CHAMBER_END -> endReload(gun, definition, reload.predictedAmmo() > 0);
        }
    }

    private boolean startReloadPhase(ItemStack gun, GunDefinition definition, Phase phase) {
        String state = resolveState("reload", gun, definition,
                definition.perRoundReload().clip(phase.key));
        long duration = durationMs(state, definition, definition.perRoundReload().fallbackDurationMs(phase.key));
        boolean accepted = RuntimeGunClient.INSTANCE.tasks().start(RuntimeGunTasks.perRoundReloadPhase(
                duration, state, reload.identity(), gun)).startedNow();
        if (!accepted) {
            endReload(gun, definition, false);
            return false;
        }
        long now = System.currentTimeMillis();
        reload = reload.withPhase(phase, now, duration);
        return true;
    }

    private void endReload(ItemStack gun, GunDefinition definition, boolean rechamber) {
        if (reload == null) return;
        rechamber = GunCyclePolicy.reloadCompletesChamber(definition, rechamber);
        if (gun != null && !gun.isEmpty()) {
            GunData.setAmmo(gun, reload.predictedAmmo());
            setVisualAmmoPrediction(reload.predictedAmmo());
        }
        if (gun != null && !gun.isEmpty() && rechamber) {
            GunData.setChamberState(gun, reload.predictedAmmo() > 0, false);
        }
        long requestId = ClientGunActionSequences.next(reload.identity());
        net.neoforged.neoforge.client.network.ClientPacketDistributor.sendToServer(new PerRoundReloadPayload(reload.identity(), requestId,
                reload.sessionId(), PerRoundReloadPayload.END, reload.ordinal(), rechamber));
        reload = null;
    }

    private static void beginVisualAmmoPrediction(String identity, int ammo, int capacity) {
        RuntimeTaskVariables variables = RuntimeGunClient.INSTANCE.tasks().variables();
        variables.setString(RuntimeGunTasks.RELOAD_IDENTITY, identity);
        variables.setInt(RuntimeGunTasks.RELOAD_AMMO_BEFORE, Math.max(0, ammo));
        variables.setInt(RuntimeGunTasks.RELOAD_CAPACITY, Math.max(1, capacity));
        variables.remove(RuntimeGunTasks.ACTIVE_MASK_MAG_AMMO);
    }

    private static void setVisualAmmoPrediction(int ammo) {
        RuntimeGunClient.INSTANCE.tasks().variables().setInt(
                RuntimeGunTasks.ACTIVE_MASK_MAG_AMMO, Math.max(0, ammo));
    }

    private void reassertVisualAmmoPrediction() {
        if (reload == null) return;
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null) return;
        ItemStack gun = minecraft.player.getMainHandItem();
        if (gun.isEmpty() || !reload.identity().equals(GunData.identityId(gun))) return;
        int predicted = Math.max(reload.predictedAmmo(), GunData.ammo(gun));
        reload = reload.withPredictedAmmo(predicted);
        GunData.setAmmo(gun, predicted);
        setVisualAmmoPrediction(predicted);
    }

    private static int authoritativeAmmo(String identity) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null) return 0;
        ItemStack gun = minecraft.player.getMainHandItem();
        return gun.isEmpty() || !identity.equals(GunData.identityId(gun))
                ? 0 : Math.max(0, GunData.ammo(gun));
    }

    private static void clearVisualAmmoPrediction() {
        RuntimeTaskVariables variables = RuntimeGunClient.INSTANCE.tasks().variables();
        variables.remove(RuntimeGunTasks.ACTIVE_MASK_MAG_AMMO);
        variables.remove(RuntimeGunTasks.RELOAD_AMMO_BEFORE);
        variables.remove(RuntimeGunTasks.RELOAD_CAPACITY);
        variables.remove(RuntimeGunTasks.RELOAD_IDENTITY);
    }

    private void tickCycle(ItemStack gun, GunDefinition definition) {
        if (cycle == null) return;
        if (!validCycle(gun, definition, cycle.identity())) {
            if (!cycle.committed() && GunCyclePolicy.mechanicalCycleEnabled(definition)) {
                suspendedCycleIdentities.add(cycle.identity());
            }
            cycle = null;
            RuntimeGunClient.INSTANCE.tasks().cancelIf(task -> "rechamber".equals(task.id()));
            return;
        }
        GunDefinition.PerRoundReloadSettings settings = definition.cycleAction();
        if (!cycle.started()) {
            long now = System.currentTimeMillis();
            if (!rechamberDue(now, cycle.readyAtMs())) return;
            // A pump cycle is a separate mechanical state. Once its timer expires it owns the
            // action layer even if the visual fire task is still fading; unrelated actions block it.
            if (RuntimeGunClient.INSTANCE.tasks().hasTask()
                    && !RuntimeGunClient.INSTANCE.tasks().hasActiveTask("fire")) return;
            String state = resolveState("rechamber", gun, definition,
                    settings.clip("rechamber"), cycle.aiming());
            long duration = durationMs(state, definition, settings.fallbackDurationMs("rechamber"));
            RuntimeGunTaskHandler.StartResult start = RuntimeGunClient.INSTANCE.tasks().start(
                    RuntimeGunTasks.rechamber(duration, state, cycle.identity(), gun));
            if (!start.startedNow()) {
                // QUEUED is only an arbitration result; RuntimeGunTaskHandler does not retain the
                // task itself. Keep this mechanical session alive and retry after draw/holster/fire
                // releases the action layer. Dropping it here leaves cycleRequired set on the gun
                // with no controller left to finish it after a rapid weapon handoff.
                if (!GunData.cycleRequired(gun)) cycle = null;
                return;
            }
            cycle = new CycleSession(cycle.identity(), cycle.aiming(), cycle.readyAtMs(),
                    true, now, false, false);
            return;
        }
        long cycleElapsedMs = Math.max(0L, System.currentTimeMillis() - cycle.startedMs());
        if (!cycle.ejected() && cycleElapsedMs >= settings.rechamberEjectMs()) {
            FirstPersonShellRenderer.requestMechanicalEject();
            cycle = new CycleSession(cycle.identity(), cycle.aiming(), cycle.readyAtMs(),
                    true, cycle.startedMs(), true, cycle.committed());
        }
        if (!cycle.committed() && cycleElapsedMs >= settings.rechamberCommitMs()) {
            GunData.setChamberState(gun, GunData.ammo(gun) > 0, false);
            long requestId = ClientGunActionSequences.next(cycle.identity());
            net.neoforged.neoforge.client.network.ClientPacketDistributor.sendToServer(new PerRoundReloadPayload(cycle.identity(), requestId, requestId,
                    PerRoundReloadPayload.CYCLE, 0, true));
            cycle = new CycleSession(cycle.identity(), cycle.aiming(), cycle.readyAtMs(),
                    true, cycle.startedMs(), cycle.ejected(), true);
        }
        if (!RuntimeGunClient.INSTANCE.tasks().hasActiveTask("rechamber")) {
            if (unfinishedCycleNeedsRetry(cycle.committed(), GunData.cycleRequired(gun))) {
                // Holster has enough priority to cancel a rechamber before the selected slot is
                // actually committed. At that moment this gun is still the main-hand stack, so
                // the invalid-identity branch above cannot yet classify it as a handoff. Retain
                // the unfinished mechanical cycle here; if the handoff proceeds it will become a
                // suspended identity, otherwise it retries once the blocking action releases.
                cycle = new CycleSession(cycle.identity(), cycle.aiming(),
                        System.currentTimeMillis(), false, 0L, false, false);
                return;
            }
            cycle = null;
        }
    }

    private static String resolveState(String action, ItemStack gun, GunDefinition definition, String state) {
        return resolveState(action, gun, definition, state,
                com.sgr792.gwo.client.input.ClientInputEventHandler.aimRequested());
    }

    private static String resolveState(String action, ItemStack gun, GunDefinition definition,
                                       String state, boolean aiming) {
        String selected = aiming ? definition.pairedAimActions().getOrDefault(state, state) : state;
        return AnimationStateSelector.resolve(action, selected, gun, definition,
                AnimationStateSelector.Context.capture(gun, definition, aiming)
                        .withValue("base_state", state)).state();
    }

    private static long durationMs(String state, GunDefinition definition, long fallbackMs) {
        float seconds = AnimationDurationResolver.duration(state, definition, fallbackMs / 1000.0F);
        return Math.max(1L, Math.round(seconds * 1000.0F));
    }

    static boolean commitDue(String phase, boolean committed, long elapsedMs,
                             GunDefinition.PerRoundReloadSettings settings) {
        if (committed || settings == null || !settings.enabled()) return false;
        long delayMs = settings.commitDelayMs(phase);
        return delayMs >= 0L && elapsedMs >= delayMs;
    }

    static boolean rechamberDue(long nowMs, long readyAtMs) {
        return nowMs >= readyAtMs;
    }

    static boolean unfinishedCycleNeedsRetry(boolean committed, boolean cycleRequired) {
        return !committed && cycleRequired;
    }

    /** Keep the fire owner alive across the tick boundary until the mechanical cycle takes over. */
    public static long fireHandoffDuration(long authoredDurationMs,
                                          GunDefinition.PerRoundReloadSettings settings) {
        long authored = Math.max(40L, authoredDurationMs);
        if (settings == null || !settings.enabled()) return authored;
        // The cycle polls on client ticks and may start while the fire task is active.
        // Only its ownership lifetime is extended; the clip still stops at its authored endpoint.
        return Math.max(authored, Math.max(0L, settings.rechamberDelayMs()) + 100L);
    }

    static long rechamberCompletionReadyAt(long nowMs,
                                            GunDefinition.PerRoundReloadSettings settings) {
        if (settings == null || !settings.enabled()) return Math.max(0L, nowMs);
        return Math.max(0L, nowMs) + Math.max(0L, settings.rechamberDelayMs())
                + Math.max(0L, settings.rechamberCommitMs());
    }

    static long rechamberStartReadyAt(long nowMs, long completionReadyAtMs,
                                      GunDefinition.PerRoundReloadSettings settings) {
        if (settings == null || !settings.enabled()) return Math.max(0L, nowMs);
        if (completionReadyAtMs <= 0L) {
            return Math.max(0L, nowMs) + Math.max(0L, settings.rechamberDelayMs());
        }
        // The item stores the authoritative mechanical commit deadline. Subtract the authored
        // commit marker to recover the original animation start deadline after the gun is stowed.
        // If that point has already passed, the animation restarts immediately on re-equip instead
        // of adding a fresh delay every time the selected slot changes.
        return Math.max(Math.max(0L, nowMs), Math.max(0L,
                completionReadyAtMs - Math.max(0L, settings.rechamberCommitMs())));
    }

    private static Phase completionPhase(PerRoundReloadPath path) {
        return phase(path.completionPhaseKey());
    }

    private static Phase phase(String key) {
        for (Phase phase : Phase.values()) {
            if (phase.key.equals(key)) return phase;
        }
        throw new IllegalArgumentException("Unknown per-round reload phase: " + key);
    }

    private static boolean valid(ItemStack gun, GunDefinition definition, String identity) {
        return gun != null && !gun.isEmpty() && definition != null
                && definition.perRoundReload() != null && definition.perRoundReload().enabled()
                && identity.equals(GunData.identityId(gun));
    }

    private static boolean validCycle(ItemStack gun, GunDefinition definition, String identity) {
        return gun != null && !gun.isEmpty() && definition != null
                && definition.cycleAction() != null && definition.cycleAction().enabled()
                && identity.equals(GunData.identityId(gun));
    }

    private enum Phase {
        START("start"), INSERT("insert"), END("end"), END_RECHAMBER("end_rechamber"),
        EMPTY_CHAMBER_START("empty_chamber_start"), EMPTY_START("empty_start"),
        EMPTY_CHAMBER_END("empty_chamber_end");

        private final String key;
        Phase(String key) { this.key = key; }
    }

    private record ReloadSession(String identity, long sessionId, int targetAmmo, int ordinal,
                                 int predictedAmmo,
                                 PerRoundReloadPath path, boolean stopRequested,
                                 Phase phase, long phaseStartedMs, long phaseDurationMs,
                                 boolean committed) {
        ReloadSession withPhase(Phase next, long started, long duration) {
            return new ReloadSession(identity, sessionId, targetAmmo, ordinal, predictedAmmo, path,
                    stopRequested, next, started, duration, false);
        }
        ReloadSession withCommitted(int nextOrdinal, int nextPredictedAmmo) {
            return new ReloadSession(identity, sessionId, targetAmmo, nextOrdinal, nextPredictedAmmo, path,
                    stopRequested, phase, phaseStartedMs, phaseDurationMs, true);
        }
        ReloadSession withPredictedAmmo(int nextPredictedAmmo) {
            return new ReloadSession(identity, sessionId, targetAmmo, ordinal,
                    Math.max(0, nextPredictedAmmo), path,
                    stopRequested, phase, phaseStartedMs, phaseDurationMs, committed);
        }
        ReloadSession withStopRequested(boolean requested) {
            return new ReloadSession(identity, sessionId, targetAmmo, ordinal, predictedAmmo, path,
                    requested, phase, phaseStartedMs, phaseDurationMs, committed);
        }
    }

    private record CycleSession(String identity, boolean aiming, long readyAtMs,
                                boolean started,
                                long startedMs, boolean ejected, boolean committed) {}
}
