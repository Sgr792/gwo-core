package com.sgr792.gwo.client.runtime;

import com.sgr792.gwo.runtime.ActionCatalog;
import com.sgr792.gwo.runtime.RuntimeActionPhase;

import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import net.minecraft.world.item.ItemStack;

public final class RuntimeGunTaskHandler {
    private static final int MAX_SUSPENDED_TASKS = 8;
    private static final int MAX_HISTORY = 16;

    private final RuntimeAnimationEventBus events;
    private final RuntimeAnimationChannelHandler animations;
    private long ownerSequence;
    private long actionGeneration;
    private ActiveTask active;
    private final Deque<ActiveTask> suspended = new ArrayDeque<>();
    private final Deque<HistoryEntry> history = new ArrayDeque<>();
    private final RuntimeTaskVariables idleVariables = new RuntimeTaskVariables();
    private final List<LifecycleListener> lifecycleListeners = new CopyOnWriteArrayList<>();
    private LifecycleSnapshot lastLifecycleSnapshot;
    private WeaponStateSnapshot stateSnapshot = WeaponStateSnapshot.idle(0L);

    public RuntimeGunTaskHandler(RuntimeAnimationEventBus events) {
        this(events, null);
    }

    public RuntimeGunTaskHandler(RuntimeAnimationEventBus events, RuntimeAnimationChannelHandler animations) {
        this.events = events;
        this.animations = animations;
    }

    public StartResult start(Task task) {
        return start(task, 0L);
    }

    /** Starts a task with the same sequence carried by its authoritative network request. */
    public StartResult start(Task task, long requestedSequence) {
        return start(task, requestedSequence, null);
    }

    /** Commits admitted gameplay state before start events and zero-time presentation callbacks. */
    public StartResult start(Task task, long requestedSequence, Runnable onAdmitted) {
        if (task == null) return StartResult.REJECTED;
        ActionCatalog.require(task.id());
        if (requestedSequence > 0L && requestedSequence <= actionGeneration) {
            history("reject", task, "stale_sequence_" + requestedSequence);
            return StartResult.REJECTED;
        }
        AnimationInterruptPolicy.Resolution resolution = active == null
                ? AnimationInterruptPolicy.Resolution.DEFAULT
                : AnimationInterruptPolicy.resolve(active.task(), active.variables(), task, progress(active.task()));
        if (active != null && resolution.decision() == AnimationInterruptPolicy.Decision.REJECT) {
            history("reject", task, "policy_blocked_by_" + active.task().id());
            return StartResult.REJECTED;
        }
        if (active != null && resolution.decision() == AnimationInterruptPolicy.Decision.QUEUE) {
            history("buffer", task, "policy_blocked_by_" + active.task().id());
            return StartResult.QUEUED;
        }
        boolean policyInterrupt = resolution.decision() == AnimationInterruptPolicy.Decision.INTERRUPT
                || resolution.decision() == AnimationInterruptPolicy.Decision.PAUSE_RESUME;
        if (active != null && !policyInterrupt
                && (!task.canInterrupt(active.task()) || !active.task().canBeInterruptedBy(task))) {
            if (task.queueWhenBlocked()) {
                history("buffer", task, "blocked_by_" + active.task().id());
                return StartResult.QUEUED;
            }
            history("reject", task, "blocked_by_" + active.task().id());
            return StartResult.REJECTED;
        }
        if (active != null) {
            if (resolution.decision() == AnimationInterruptPolicy.Decision.PAUSE_RESUME
                    || (resolution.decision() == AnimationInterruptPolicy.Decision.DEFAULT
                    && active.task().resumeAfterInterrupt())) {
                active.task().onPause(active.variables());
                publishLifecycle(active, LifecycleStatus.PAUSED, true);
                history("pause", active.task(), "by_" + task.id());
                RuntimeAnimationChannelHandler.SuspendedChannels pausedChannels = animations == null
                        ? null : animations.suspendOwner(active.ownerId());
                active = new ActiveTask(active.task(), active.variables(), System.currentTimeMillis(),
                        active.owner(), pausedChannels);
                suspended.addFirst(active);
                trimSuspendedStack();
            } else {
                if (animations != null && resolution.transitionSeconds() > 0.0F
                        && ActionCatalog.require(active.task().id()).family() == ActionCatalog.Family.MELEE
                        && ActionCatalog.require(task.id()).family() == ActionCatalog.Family.MELEE) {
                    // Direct input inside the chain window must retain the outgoing pose
                    // before cancellation removes its owned channel, just like buffered input.
                    animations.retainTransition("hand_action", resolution.transitionSeconds());
                } else {
                    RuntimeActionTransitions.retainBeforeCancel(animations, active.task(),
                            active.ownerId(), task, resolution.transitionSeconds());
                }
                cancelActive("by_" + task.id(), false);
            }
        }
        long generation = requestedSequence > 0L
                ? ActionSequenceClock.observe(requestedSequence) : ActionSequenceClock.next();
        actionGeneration = generation;
        ActiveTask next = new ActiveTask(task.started(), new RuntimeTaskVariables(), 0L,
                nextOwner(task, generation), null);
        active = next;
        if (onAdmitted != null) onAdmitted.run();
        next.task().onStart(next.variables());
        long startedNow = System.currentTimeMillis();
        updateActionGraph(next, startedNow, false);
        dispatchStartEvents(next.task(), resolution.transitionSeconds(), next.owner());
        dispatchTimedAnimationEvents(next, startedNow);
        dispatchTimedCallbacks(next, startedNow);
        history("start", next.task(), resolution.decision() == AnimationInterruptPolicy.Decision.DEFAULT
                ? "direct" : "policy_" + resolution.decision().name().toLowerCase(Locale.ROOT)
                + ":" + resolution.reason());
        publishLifecycle(next, LifecycleStatus.STARTED, true);
        enforceAnimationOwnership();
        return StartResult.STARTED;
    }

    public void tick() {
        if (active == null) return;

            long now = System.currentTimeMillis();
            active.task().onTick(now, active.variables());
            updateActionGraph(active, now, true);
            dispatchTimedAnimationEvents(active, now);
            dispatchTimedCallbacks(active, now);
            publishLifecycle(active, LifecycleStatus.UPDATED, false);
            if (active.task().isCompleted(now)) {
                publishLifecycle(active, LifecycleStatus.COMPLETED, true);
                active.task().onComplete(active.variables());
                history("complete", active.task(), "duration");
                discardLiveAnimations(active);
                active.variables().clear();
                active = null;
                stateSnapshot = idleSnapshot();
                resumeNext();
            }
            enforceAnimationOwnership();

    }

    public boolean hasTask() {
        return active != null;
    }

    public boolean hasActiveTask(String id) {
        return active != null && java.util.Objects.equals(active.task().id(), id);
    }

    public boolean hasActiveFamily(com.sgr792.gwo.runtime.ActionCatalog.Family family) {
        if (active == null || family == null) return false;
        com.sgr792.gwo.runtime.ActionCatalog action =
                com.sgr792.gwo.runtime.ActionCatalog.find(active.task().id());
        return action != null && action.family() == family;
    }

    /** Cancels this exact weapon's holster without replaying draw or resuming older actions. */
    public boolean cancelHolsterWithRecovery(String identityId, float seconds) {
        return cancelHolsterWithRecovery(identityId, null, seconds, false);
    }

    public boolean cancelHolsterWithRecovery(String identityId,
            com.sgr792.gwo.content.GunDefinition currentDefinition, float seconds) {
        return cancelHolsterWithRecovery(identityId, currentDefinition, seconds, true);
    }

    private boolean cancelHolsterWithRecovery(String identityId,
            com.sgr792.gwo.content.GunDefinition currentDefinition, float seconds, boolean checkBinding) {
        if (identityId == null || identityId.isBlank() || active == null
                || !"drop".equals(active.task().id())
                || !(active.task() instanceof RuntimeGunTasks.BoundGunTask bound)
                || !identityId.equals(bound.boundIdentityId())) return false;

        String state = active.variables().getString(RuntimeGunTasks.ACTION_STATE, "drop");
        int oldProgress = active.variables().getInt(RuntimeGunTasks.ACTION_PROGRESS,
                Math.round(progress(active.task()) * 1000.0F));
        Map<String, String> oldVariables = Map.copyOf(active.variables().asStringMap());
        boolean compatible = !checkBinding || sameRecoveryBinding(
                holsterDefinition(active.task()), currentDefinition);
        boolean timed = Float.isFinite(seconds) && seconds > 0.0F;
        var captured = animations == null || !compatible || !timed
                ? null : animations.captureRecovery(active.ownerId());

        cancelActive("holster_withdraw", false);
        // A recovery must not complete into a reload/inspect paused before the holster.
        cancelMatching(ignored -> true, "holster_withdraw_suspended", false);
        if (captured == null || captured.isEmpty()) return false;

        long durationMs = Math.max(1L, Math.round(Math.min(seconds, 1.0F) * 1000.0F));
        Task recovery = new RuntimeGunTasks.GunActionTask(ActionCatalog.HOLSTER_CANCEL.id(), state,
                3, 0L, durationMs, true, true, List.of(),
                RuntimeActionGraph.single(ActionCatalog.HOLSTER_CANCEL.id(), state), List.of(), identityId);
        if (!start(recovery).startedNow()) {
            animations.discard(captured);
            return false;
        }
        animations.recover(captured, active.ownerId(), durationMs, oldProgress, oldVariables);
        enforceAnimationOwnership();
        return true;
    }

    static boolean sameRecoveryBinding(com.sgr792.gwo.content.GunDefinition source,
                                       com.sgr792.gwo.content.GunDefinition current) {
        return RuntimeGunClient.sameAnimationBinding(source, current)
                && java.util.Objects.equals(source.poseGraph(), current.poseGraph());
    }

    private static com.sgr792.gwo.content.GunDefinition holsterDefinition(Task task) {
        if (!(task instanceof AnimationDispatchTask animation)) return null;
        for (AnimationDispatch dispatch : animation.startEvents()) {
            String configured = dispatch.params().get("content");
            var id = configured == null
                    ? com.sgr792.gwo.item.GunData.contentId(dispatch.stack())
                    : net.minecraft.resources.Identifier.tryParse(configured);
            if (id != null) return com.sgr792.gwo.content.WeaponContentRegistry.get(id);
        }
        return null;
    }

    /**
     * Routes continuous states such as ADS and sprint through the same arbitration table as timed
     * actions without pretending that they are finite animation tasks.
     */
    public ExternalActionResult arbitrateExternalAction(String id, ItemStack stack,
                                                        boolean cancelOnInterrupt) {
        if (id == null || id.isBlank() || active == null) {
            return ExternalActionResult.ALLOWED;
        }
        Task probe = new ExternalActionTask(id, stack);
        AnimationInterruptPolicy.Resolution resolution = AnimationInterruptPolicy.resolve(
                active.task(), active.variables(), probe, progress(active.task()));
        return switch (resolution.decision()) {
            case ALLOW -> ExternalActionResult.ALLOWED;
            case INTERRUPT -> {
                if (!cancelOnInterrupt) {
                    yield ExternalActionResult.ALLOWED;
                }
                String interruptedId = active.task().id();
                boolean leavingShot = animations != null && "sprint".equals(id)
                        && ActionCatalog.require(interruptedId).family() == ActionCatalog.Family.FIRE;
                var outgoing = leavingShot ? animations.captureRecovery(active.ownerId()) : null;
                int outgoingProgress = leavingShot ? Math.round(progress(active.task()) * 1000.0F) : 0;
                cancelActive("external_" + id, true);
                if (outgoing != null && !outgoing.isEmpty()) {
                    if (active == null) {
                        // The shot has ended. Only its sampled visual pose may outlive that task.
                        animations.recover(outgoing, "", RuntimeAnimationChannelHandler.FIRE_TO_SPRINT_MS,
                                outgoingProgress, java.util.Map.of());
                    } else {
                        animations.discard(outgoing);
                    }
                }
                yield new ExternalActionResult(true, true, interruptedId);
            }
            case REJECT, QUEUE, PAUSE_RESUME -> new ExternalActionResult(false, false, "");
            case DEFAULT -> {
                boolean allowed = !"sprint".equals(id) || !active.task().blockSprinting();
                yield new ExternalActionResult(allowed, false, "");
            }
        };
    }

    /** Render-time progress derived from the task clock, independent of the 20 Hz variable publisher. */
    public float actionProgressNow() {
        if (active == null) return 0.0F;
        Task task = active.task();
        if (task.durationMs() <= 0L) return 1.0F;
        return Math.clamp((System.currentTimeMillis() - task.startedMs()) / (float) task.durationMs(), 0.0F, 1.0F);
    }

    public boolean cancelIf(java.util.function.Predicate<Task> predicate) {
        return predicate != null && cancelMatching(entry -> predicate.test(entry.task()), "predicate", true);
    }

    public boolean cancelInstance(String instanceId) {
        return instanceId != null && cancelMatching(entry -> instanceId.equals(entry.ownerId()), "instance", true);
    }

    /** Cancels only the visual action owned by the rejected authoritative request. */
    public boolean cancelRejectedAction(String actionId, String identityId, long generation) {
        if (generation <= 0L) return false;
        String expectedAction = actionId == null ? "" : actionId;
        return cancelMatching(entry -> entry.generation() == generation
                && expectedAction.equals(entry.task().id())
                && (!(entry.task() instanceof RuntimeGunTasks.BoundGunTask bound)
                    || identityId == null || identityId.isBlank()
                    || identityId.equals(bound.boundIdentityId())), "server_rejected", false);
    }

    private boolean cancelMatching(java.util.function.Predicate<ActiveTask> predicate,
                                   String reason, boolean resume) {
        boolean canceled = false;
        // Remove paused matches first, so canceling the active task cannot resume one of them.
        var iterator = suspended.iterator();
        while (iterator.hasNext()) {
            ActiveTask entry = iterator.next();
            if (!predicate.test(entry)) continue;
            iterator.remove();
            publishLifecycle(entry, LifecycleStatus.CANCELED, true);
            entry.task().onCancel(entry.variables());
            if (animations != null) animations.discard(entry.suspendedChannels());
            history("cancel", entry.task(), reason);
            entry.variables().clear();
            canceled = true;
        }
        if (active != null && predicate.test(active)) {
            cancelActive(reason, resume);
            canceled = true;
        }
        return canceled;
    }

    public boolean acceptsAnimationOwner(String ownerId) {
        return ownerId == null || ownerId.isBlank()
                || active != null && ownerId.equals(active.ownerId());
    }

    public List<String> consistencyViolations() {
        if (animations == null) return List.of();
        String allowed = active == null ? "" : active.ownerId();
        return animations.foreignOwnedChannels(allowed).stream()
                .map(channel -> "animation channel '" + channel + "' is owned by a non-active task")
                .toList();
    }

    public int invariantRepairCount() {
        return invariantRepairCount;
    }

    /** Only explicitly authored recovery windows can release an action early. */
    public ExternalActionResult finishRecovery(String operation, ItemStack stack) {
        if (active == null || !AnimationInterruptPolicy.readyForOperation(
                active.task(), active.variables(), operation, progress(active.task()))) {
            return new ExternalActionResult(false, false, "");
        }
        return arbitrateExternalAction(operation, stack, true);
    }

    public boolean blockShoot() {
        return active != null && active.task().blockShoot();
    }

    public boolean allowSprinting() {
        return active == null || !active.task().blockSprinting();
    }

    public RuntimeTaskVariables variables() {
        return active == null ? idleVariables : active.variables();
    }

    public List<String> debugLines() {
        List<String> lines = new ArrayList<>();
        long now = System.currentTimeMillis();
        if (active == null) {
            lines.add("task: none");
        } else {
            Task task = active.task();
            long elapsed = Math.max(0L, now - task.startedMs());
            float progress = task.durationMs() <= 0L ? 1.0F : Math.clamp(elapsed / (float) task.durationMs(), 0.0F, 1.0F);
            String state = active.variables().getString(RuntimeGunTasks.ACTION_STATE, task.id());
            lines.add(String.format(Locale.ROOT, "task: %s state=%s %.0f%% %d/%d ms",
                    task.id(), state, progress * 100.0F, elapsed, task.durationMs()));
            lines.add(taskLine("task.active", active, now));
        }
        if (!suspended.isEmpty()) {
            lines.add("task.suspended: " + suspended.stream().map(task -> task.task().id()).toList());
            int index = 0;
            for (ActiveTask task : suspended) {
                lines.add(taskLine("task.suspended[" + index++ + "]", task, now));
            }
        }
        if (!history.isEmpty()) {
            int index = 0;
            for (HistoryEntry entry : history) {
                lines.add(String.format(Locale.ROOT, "task.history[%d]: %s %s reason=%s age=%dms",
                        index++, entry.event(), entry.taskId(), entry.reason(),
                        Math.max(0L, now - entry.timeMs())));
                if (index >= 6) break;
            }
        }
        List<String> violations = consistencyViolations();
        if (!violations.isEmpty()) {
            lines.addAll(violations.stream().map(value -> "task.invariant: " + value).toList());
        }
        if (invariantRepairCount > 0) {
            lines.add("task.invariant_repairs: " + invariantRepairCount);
        }
        addActionSummary(lines, variables());
        lines.addAll(variables().debugLines());
        return lines;
    }

    private static String taskLine(String prefix, ActiveTask activeTask, long now) {
        Task task = activeTask.task();
        long elapsed = Math.max(0L, now - task.startedMs());
        float progress = task.durationMs() <= 0L ? 1.0F : Math.clamp(elapsed / (float) task.durationMs(), 0.0F, 1.0F);
        return String.format(Locale.ROOT, "%s: %s group=%s priority=%d progress=%d/1000 blockShoot=%s blockSprint=%s resume=%s",
                prefix, task.id(), task.interruptGroup(), task.priority(), Math.round(progress * 1000.0F),
                task.blockShoot(), task.blockSprinting(), task.resumeAfterInterrupt());
    }

    private static void addActionSummary(List<String> lines, RuntimeTaskVariables variables) {
        String actionId = variables.getString(RuntimeGunTasks.ACTION_ID, "");
        if (actionId.isBlank()) {
            return;
        }
        String actionState = variables.getString(RuntimeGunTasks.ACTION_STATE, actionId);
        String actionPhase = variables.getString(RuntimeGunTasks.ACTION_PHASE, "action");
        int progress = variables.getInt(RuntimeGunTasks.ACTION_PROGRESS, 0);
        lines.add(String.format(Locale.ROOT, "action: %s %s phase=%s %d/1000", actionId, actionState, actionPhase,
                Math.clamp(progress, 0, 1000)));
    }

    public void clear() {
        if (active != null) {
            cancelActive("clear", false);
        }
        for (ActiveTask task : suspended) {
            publishLifecycle(task, LifecycleStatus.CANCELED, true);
            task.task().onCancel(task.variables());
            if (animations != null) animations.discard(task.suspendedChannels());
            history("cancel", task.task(), "clear_suspended");
            task.variables().clear();
        }
        suspended.clear();
        active = null;
        stateSnapshot = WeaponStateSnapshot.idle(actionGeneration);
        idleVariables.clear();
        enforceAnimationOwnership();
    }

    private void resumeNext() {
        while (active == null && !suspended.isEmpty()) {
            ActiveTask next = suspended.removeFirst();
            long pausedMs = next.pausedAtMs() <= 0L ? 0L
                    : Math.max(0L, System.currentTimeMillis() - next.pausedAtMs());
            active = new ActiveTask(next.task().shiftedBy(pausedMs), next.variables(), 0L,
                    next.owner(), null);
            boolean restoredChannels = animations != null && animations.resume(next.suspendedChannels());
            active.task().onResume(active.variables());
            updateActionGraph(active, System.currentTimeMillis(), false);
            history("resume", active.task(), "suspended");
            if (active.task().dispatchStartEventsOnResume() && !restoredChannels) {
                dispatchStartEvents(active.task(), 0.0F, active.owner());
            }
            publishLifecycle(active, LifecycleStatus.RESUMED, true);
        }
    }

    private void trimSuspendedStack() {
        while (suspended.size() > MAX_SUSPENDED_TASKS) {
            ActiveTask dropped = suspended.removeLast();
            publishLifecycle(dropped, LifecycleStatus.CANCELED, true);
            dropped.task().onCancel(dropped.variables());
            if (animations != null) animations.discard(dropped.suspendedChannels());
            history("cancel", dropped.task(), "suspended_overflow");
            dropped.variables().clear();
        }
    }

    private static float progress(Task task) {
        if (task == null || task.durationMs() <= 0L) return 1.0F;
        return Math.clamp((System.currentTimeMillis() - task.startedMs()) / (float) task.durationMs(), 0.0F, 1.0F);
    }

    private int invariantRepairCount;

    private void cancelActive(String reason, boolean resumeSuspended) {
        if (active == null) return;
        ActiveTask canceled = active;
        publishLifecycle(canceled, LifecycleStatus.CANCELED, true);
        canceled.task().onCancel(canceled.variables());
        history("cancel", canceled.task(), reason);
        discardLiveAnimations(canceled);
        canceled.variables().clear();
        active = null;
        stateSnapshot = idleSnapshot();
        if (resumeSuspended) resumeNext();
        enforceAnimationOwnership();
    }

    private void discardLiveAnimations(ActiveTask canceled) {
        if (animations == null || canceled == null) return;
        animations.discardOwner(canceled.ownerId());
    }

    public void enforceAnimationOwnership() {
        if (animations == null) return;
        String allowed = active == null ? "" : active.ownerId();
        int discarded = animations.discardForeignOwners(allowed);
        invariantRepairCount += discarded;
    }

    private void history(String event, Task task, String reason) {
        if (task == null) return;
        history.addFirst(new HistoryEntry(System.currentTimeMillis(), event, task.id(), task.interruptGroup(),
                reason == null ? "" : reason));
        while (history.size() > MAX_HISTORY) {
            history.removeLast();
        }
    }

    /** Polls presentation events at render-frame precision; client tick remains the fallback. */
    public void pollTimedCallbacks() {
        if (active != null) dispatchTimedCallbacks(active, System.currentTimeMillis());
    }

    public void addLifecycleListener(LifecycleListener listener) {
        if (listener != null && !lifecycleListeners.contains(listener)) lifecycleListeners.add(listener);
    }

    public void removeLifecycleListener(LifecycleListener listener) {
        lifecycleListeners.remove(listener);
    }

    public LifecycleSnapshot lifecycleSnapshot() {
        return lastLifecycleSnapshot;
    }

    public WeaponStateSnapshot stateSnapshot() {
        return stateSnapshot;
    }

    public long generation() {
        return actionGeneration;
    }

    public String activeOwnerId() {
        return active == null ? "" : active.ownerId();
    }

    public void updateContinuousAction(ActionCatalog action, boolean enabled, int progress) {
        if (action == null || action.finite()) return;
        boolean aiming = action == ActionCatalog.AIM ? enabled : stateSnapshot.aiming();
        boolean sprinting = action == ActionCatalog.SPRINT ? enabled : stateSnapshot.sprinting();
        int aimProgress = action == ActionCatalog.AIM ? progress : stateSnapshot.aimProgress();
        int sprintProgress = action == ActionCatalog.SPRINT ? progress : stateSnapshot.sprintProgress();
        int altModeProgress = action == ActionCatalog.WEAPON_ALT_MODE ? progress
                : stateSnapshot.altModeProgress();
        int poseProgress = action == ActionCatalog.POSE ? progress : stateSnapshot.poseProgress();
        int chargeProgress = action == ActionCatalog.CHARGE ? progress : stateSnapshot.chargeProgress();
        stateSnapshot = new WeaponStateSnapshot(stateSnapshot.action(), stateSnapshot.state(),
                stateSnapshot.phase(), stateSnapshot.variant(), stateSnapshot.progress(),
                stateSnapshot.generation(), stateSnapshot.hand(), aiming, sprinting,
                aimProgress, sprintProgress, altModeProgress, poseProgress, chargeProgress);
    }

    private void publishLifecycle(ActiveTask value, LifecycleStatus status, boolean force) {
        if (value == null || lifecycleListeners.isEmpty()) return;
        RuntimeTaskVariables variables = value.variables();
        Task task = value.task();
        String state = variables.getString(RuntimeGunTasks.ACTION_STATE, task.id());
        String phase = variables.getString(RuntimeGunTasks.ACTION_PHASE, RuntimeActionPhase.ACTION.id());
        int publishedProgress = status == LifecycleStatus.COMPLETED ? 1000
                : variables.getInt(RuntimeGunTasks.ACTION_PROGRESS,
                Math.round(progress(task) * 1000.0F));
        String identity = task instanceof RuntimeGunTasks.BoundGunTask bound
                ? bound.boundIdentityId() : identity(task);
        LifecycleSnapshot snapshot = new LifecycleSnapshot(value.ownerId(), identity, task.id(), state, phase,
                Math.clamp(publishedProgress, 0, 1000), value.generation(), status);
        if (!force && lastLifecycleSnapshot != null
                && snapshot.samePublishedState(lastLifecycleSnapshot)) return;
        lastLifecycleSnapshot = snapshot;
        for (LifecycleListener listener : lifecycleListeners) listener.onLifecycle(snapshot);
    }

    private static String identity(Task task) {
        if (!(task instanceof AnimationDispatchTask animationTask) || animationTask.startEvents().isEmpty()) return "";
        ItemStack stack = animationTask.startEvents().getFirst().stack();
        return stack == null || stack.isEmpty() ? "" : com.sgr792.gwo.item.GunData.identityId(stack);
    }

    private void updateActionGraph(ActiveTask activeTask, long nowMs, boolean publishMarker) {
        if (activeTask == null) return;
        Task task = activeTask.task();
        RuntimeActionGraph graph = task.actionGraph();
        long elapsed = Math.max(0L, nowMs - task.startedMs());
        RuntimeActionGraph.Node node = graph.nodeAt(elapsed);
        RuntimeTaskVariables variables = activeTask.variables();
        String previousState = variables.getString(RuntimeGunTasks.ACTION_STATE, "");
        variables.setString(RuntimeGunTasks.ACTION_ID, task.id());
        variables.setString(RuntimeGunTasks.ACTION_STATE, node.state());
        int normalized = task.durationMs() <= 0L ? 1000
                : Math.round(Math.clamp(elapsed / (float) task.durationMs(), 0.0F, 1.0F) * 1000.0F);
        RuntimeActionPhase phase = MeleeActionTiming.phase(task, normalized, node.phase());
        variables.setString(RuntimeGunTasks.ACTION_PHASE, phase.id());
        variables.setInt(RuntimeGunTasks.ACTION_PROGRESS, normalized);
        ActionCatalog action = ActionCatalog.require(task.id());
        String variant = task.actionStateName();
        stateSnapshot = new WeaponStateSnapshot(action, node.state(), phase, variant,
                normalized, activeTask.generation(), task.hand(),
                stateSnapshot.aiming(), stateSnapshot.sprinting(),
                stateSnapshot.aimProgress(), stateSnapshot.sprintProgress(),
                stateSnapshot.altModeProgress(), stateSnapshot.poseProgress(),
                stateSnapshot.chargeProgress());
        if (publishMarker && !previousState.isBlank() && !previousState.equals(node.state())) {
            publishLifecycle(activeTask, LifecycleStatus.MARKER, true);
        }
    }

    public enum StartResult {
        STARTED,
        QUEUED,
        REJECTED;

        public boolean accepted() { return this != REJECTED; }
        public boolean startedNow() { return this == STARTED; }
    }

    public enum LifecycleStatus { STARTED, UPDATED, MARKER, PAUSED, RESUMED, COMPLETED, CANCELED }

    @FunctionalInterface
    public interface LifecycleListener {
        void onLifecycle(LifecycleSnapshot snapshot);
    }

    public record LifecycleSnapshot(String instanceId, String identityId, String actionId,
                                    String state, String phase, int progress,
                                    long generation, LifecycleStatus status) {
        public LifecycleSnapshot {
            instanceId = instanceId == null ? "" : instanceId;
            identityId = identityId == null ? "" : identityId;
            actionId = actionId == null ? "" : actionId;
            state = state == null ? "" : state;
            phase = phase == null ? "" : phase;
            progress = Math.clamp(progress, 0, 1000);
            generation = Math.max(0L, generation);
            status = status == null ? LifecycleStatus.UPDATED : status;
        }

        private boolean samePublishedState(LifecycleSnapshot other) {
            return other != null && instanceId.equals(other.instanceId)
                    && state.equals(other.state) && phase.equals(other.phase)
                    && progress / 25 == other.progress / 25 && status == other.status;
        }
    }

    public interface Task {
        String id();

        int priority();

        long startedMs();

        long durationMs();

        default boolean gameplayCommitted() { return true; }

        default boolean blockShoot() {
            return true;
        }

        /** Main hand is zero; the field is retained end-to-end for future dual-hand mechanics. */
        default int hand() {
            return 0;
        }

        default boolean blockSprinting() {
            return false;
        }

        default boolean resumeAfterInterrupt() {
            return false;
        }

        default String interruptGroup() {
            return id();
        }

        default String actionStateName() {
            return id();
        }

        default RuntimeActionGraph actionGraph() {
            return RuntimeActionGraph.single(id(), actionStateName());
        }

        default List<TimedCallback> timedCallbacks() {
            return List.of();
        }

        default boolean canInterrupt(Task active) {
            return active == null || priority() >= active.priority();
        }

        default boolean canBeInterruptedBy(Task incoming) {
            return incoming != null && incoming.priority() >= priority();
        }

        default boolean dispatchStartEventsOnResume() {
            return false;
        }

        default boolean queueWhenBlocked() {
            return false;
        }

        default Task started() {
            return new BasicTask(id(), priority(), System.currentTimeMillis(), durationMs(), blockShoot(),
                    blockSprinting(), hand());
        }

        /** Moves the task clock forward by the real time spent suspended. */
        default Task shiftedBy(long pausedMs) {
            return this;
        }

        default void onStart() {
        }

        default void onStart(RuntimeTaskVariables variables) {
            onStart();
        }

        default void onTick(long nowMs) {
        }

        default void onTick(long nowMs, RuntimeTaskVariables variables) {
            onTick(nowMs);
        }

        default void onCancel() {
        }

        default void onCancel(RuntimeTaskVariables variables) {
            onCancel();
        }

        default void onPause(RuntimeTaskVariables variables) {
        }

        default void onResume(RuntimeTaskVariables variables) {
        }

        default void onComplete() {
        }

        default void onComplete(RuntimeTaskVariables variables) {
            onComplete();
        }

        default boolean isCompleted(long nowMs) {
            return durationMs() > 0L && nowMs - startedMs() >= durationMs();
        }
    }

    public interface AnimationDispatchTask extends Task {
        List<AnimationDispatch> startEvents();
    }

    public record TimedCallback(long timeMs, Runnable callback) {
        public TimedCallback {
            timeMs = Math.max(0L, timeMs);
        }
    }

    public record AnimationDispatch(WeaponEvent eventType, String stateName,
                                    ItemStack stack, Map<String, String> params, long timeMs) {
        public AnimationDispatch(WeaponEvent eventType, String stateName,
                                 ItemStack stack, Map<String, String> params) {
            this(eventType, stateName, stack, params, 0L);
        }

        public AnimationDispatch {
            params = params == null ? Map.of() : Map.copyOf(params);
            stack = stack == null ? ItemStack.EMPTY : stack.copy();
            timeMs = Math.max(0L, timeMs);
        }
    }

    public record BasicTask(String id, int priority, long startedMs, long durationMs,
                            boolean blockShoot, boolean blockSprinting, int hand) implements Task {
        public BasicTask(String id, int priority, long startedMs, long durationMs,
                         boolean blockShoot, boolean blockSprinting) {
            this(id, priority, startedMs, durationMs, blockShoot, blockSprinting, 0);
        }

        public BasicTask {
            hand = Math.max(0, hand);
        }

        @Override
        public Task shiftedBy(long pausedMs) {
            return new BasicTask(id, priority, startedMs + Math.max(0L, pausedMs), durationMs,
                    blockShoot, blockSprinting, hand);
        }
    }

    private record ExternalActionTask(String id, ItemStack stack) implements AnimationDispatchTask {
        private ExternalActionTask {
            stack = stack == null ? ItemStack.EMPTY : stack.copy();
        }

        @Override public int priority() { return 0; }
        @Override public long startedMs() { return System.currentTimeMillis(); }
        @Override public long durationMs() { return 1L; }
        @Override public boolean blockShoot() { return false; }
        @Override public boolean blockSprinting() { return false; }
        @Override public List<AnimationDispatch> startEvents() {
            return List.of(new AnimationDispatch(WeaponEvent.POSE, id, stack, Map.of()));
        }
    }

    public record ExternalActionResult(boolean allowed, boolean interrupted, String interruptedTask) {
        private static final ExternalActionResult ALLOWED = new ExternalActionResult(true, false, "");

        public ExternalActionResult {
            interruptedTask = interruptedTask == null ? "" : interruptedTask;
        }
    }

    private record ActiveTask(Task task, RuntimeTaskVariables variables, long pausedAtMs,
                              ActionOwnerToken owner,
                              RuntimeAnimationChannelHandler.SuspendedChannels suspendedChannels) {
        String ownerId() { return owner == null ? "" : owner.id(); }
        long generation() { return owner == null ? 0L : owner.generation(); }
    }

    private record HistoryEntry(long timeMs, String event, String taskId, String group, String reason) {}

    private void dispatchStartEvents(Task task, float transitionSeconds, ActionOwnerToken owner) {
        if (!(task instanceof AnimationDispatchTask animationTask)) {
            return;
        }
        for (AnimationDispatch dispatch : animationTask.startEvents()) {
            if (dispatch == null || dispatch.eventType() == null || dispatch.stateName() == null
                    || dispatch.stateName().isBlank() || dispatch.timeMs() > 0L) {
                continue;
            }
            dispatchEvent(dispatch, transitionSeconds, owner);
        }
    }

    private void dispatchTimedAnimationEvents(ActiveTask activeTask, long nowMs) {
        if (activeTask == null || !(activeTask.task() instanceof AnimationDispatchTask animationTask)) return;
        long elapsed = Math.max(0L, nowMs - activeTask.task().startedMs());
        List<AnimationDispatch> dispatches = animationTask.startEvents();
        for (int index = 0; index < dispatches.size(); index++) {
            AnimationDispatch dispatch = dispatches.get(index);
            if (dispatch == null || dispatch.timeMs() <= 0L || elapsed < dispatch.timeMs()) continue;
            String firedKey = "animation_dispatch_fired_" + index;
            if (activeTask.variables().getBoolean(firedKey, false)) continue;
            activeTask.variables().setBoolean(firedKey, true);
            dispatchEvent(dispatch, 0.0F, activeTask.owner());
        }
    }

    private void dispatchEvent(AnimationDispatch dispatch, float transitionSeconds, ActionOwnerToken owner) {
        Map<String, String> params = dispatch.params();
        if (transitionSeconds > 0.0F) {
            HashMap<String, String> overridden = new HashMap<>(params);
            overridden.put("transition_seconds", Float.toString(transitionSeconds));
            params = Map.copyOf(overridden);
        }
        if (owner != null && !owner.id().isBlank()) {
            HashMap<String, String> owned = new HashMap<>(params);
            owned.put("task_owner", owner.id());
            params = Map.copyOf(owned);
        }
        Map<String, String> eventParams = params;
        ActionOwnerContext.run(owner, () -> events.dispatch(dispatch.eventType(),
                new RuntimeAnimationEventBus.EventContext(dispatch.stateName(), eventParams, dispatch.stack())));
    }

    private static void dispatchTimedCallbacks(ActiveTask activeTask, long nowMs) {
        if (activeTask == null) return;
        List<TimedCallback> callbacks = activeTask.task().timedCallbacks();
        if (callbacks == null || callbacks.isEmpty()) return;
        long elapsed = Math.max(0L, nowMs - activeTask.task().startedMs());
        for (int index = 0; index < callbacks.size(); index++) {
            TimedCallback timed = callbacks.get(index);
            if (timed == null || timed.callback() == null || elapsed < timed.timeMs()) continue;
            String firedKey = "timed_callback_fired_" + index;
            if (activeTask.variables().getBoolean(firedKey, false)) continue;
            activeTask.variables().setBoolean(firedKey, true);
            ActionOwnerContext.run(activeTask.owner(), timed.callback());
        }
    }

    private ActionOwnerToken nextOwner(Task task, long generation) {
        ownerSequence = Math.max(ownerSequence + 1L, generation);
        return ActionOwnerToken.create(task == null ? "pose" : task.id(), ownerSequence,
                task == null ? 0 : task.hand());
    }

    private WeaponStateSnapshot idleSnapshot() {
        return new WeaponStateSnapshot(null, "", RuntimeActionPhase.ACTION, "", 0,
                actionGeneration, 0, stateSnapshot.aiming(), stateSnapshot.sprinting(),
                stateSnapshot.aimProgress(), stateSnapshot.sprintProgress(),
                stateSnapshot.altModeProgress(), stateSnapshot.poseProgress(),
                stateSnapshot.chargeProgress());
    }
}
