package com.sgr792.gwo.client.animation;

import com.sgr792.gwo.item.ContentWeaponItem;
import com.sgr792.gwo.item.GunData;
import com.sgr792.gwo.client.accessor.DualHandItemAccessor;
import net.minecraft.client.player.FirstPersonHandsAndItems;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.function.DoubleSupplier;
import java.util.function.Supplier;

public final class GunDrawHolsterHandler {
    public static final GunDrawHolsterHandler INSTANCE = new GunDrawHolsterHandler();

    private int lastSelected = -1;
    private State state = State.IDLE;
    private float equipProgress = 0.0F;
    private float lastEquipProgress = 0.0F;
    private float timer;
    private float durationTicks = 1.0F;
    private long transitionGeneration;
    private long pendingDrawGeneration = -1L;
    private long deferredHandoffGeneration = -1L;
    private boolean forcedInventoryReplacement;
    private int forcedReplacementSlot = -1;
    private ItemStack forcedOutgoingStack = ItemStack.EMPTY;
    private ItemStack deferredOutgoingStack = ItemStack.EMPTY;

    private ItemStack previousStack = ItemStack.EMPTY;
    private ItemStack targetStack = ItemStack.EMPTY;
    private ItemStack renderLockedStack = ItemStack.EMPTY;
    private ItemStack lastRenderLockedStack = ItemStack.EMPTY;
    private boolean externalEquipRequested;

    private GunDrawHolsterHandler() {
    }

    public List<AnimationEvent> tick(ItemStack newStack, int selectedSlot,
                                     DrawPlan drawPlan, float holsterDurationSeconds,
                                     boolean holsterTaskActive) {
        return tick(newStack, selectedSlot, () -> drawPlan, () -> holsterDurationSeconds, holsterTaskActive);
    }

    public List<AnimationEvent> tick(ItemStack newStack, int selectedSlot,
                                     Supplier<DrawPlan> drawPlan, DoubleSupplier holsterDurationSeconds,
                                     boolean holsterTaskActive) {
        ArrayList<AnimationEvent> events = new ArrayList<>(2);
        observeTransition(newStack, selectedSlot, holsterDurationSeconds, events);
        updateProgress(drawPlan, holsterTaskActive, events);
        return events;
    }

    /**
     * Captures an inventory replacement that happened between client ticks. Creative inventory
     * clicks mutate the selected stack immediately, before the next ClientTick.Post. Publishing
     * the transition from RenderFrame.Pre keeps the outgoing gun as render owner on that very
     * first frame; the regular tick then advances the already-created handoff exactly once.
     */
    public List<AnimationEvent> observeBeforeRender(ItemStack newStack, int selectedSlot,
                                                    float holsterDurationSeconds) {
        return observeBeforeRender(newStack, selectedSlot, () -> holsterDurationSeconds);
    }

    public List<AnimationEvent> observeBeforeRender(ItemStack newStack, int selectedSlot,
                                                    DoubleSupplier holsterDurationSeconds) {
        if (state == State.IDLE && !forcedInventoryReplacement
                && !isGun(previousStack) && !isGun(newStack)) {
            lastSelected = selectedSlot;
            return List.of();
        }
        ArrayList<AnimationEvent> events = new ArrayList<>(1);
        observeTransition(newStack, selectedSlot, holsterDurationSeconds, events);
        return events;
    }

    private void observeTransition(ItemStack newStack, int selectedSlot,
                                   DoubleSupplier holsterDurationSeconds,
                                   List<AnimationEvent> events) {
        boolean forcedReplacement = forcedReplacement(selectedSlot);
        ItemStack transitionPrevious = forcedReplacement ? forcedOutgoingStack : previousStack;
        boolean previousIsGun = isGun(transitionPrevious);
        boolean currentIsGun = isGun(newStack);
        boolean selectionChanged = lastSelected != selectedSlot
                || (state == State.WAITING_FOR_RENDER
                ? isGunChanged(targetStack, newStack)
                : forcedReplacement
                || previousIsGun && currentIsGun && isGunChanged(transitionPrevious, newStack));
        GunDrawHandoffPolicy.Action action = GunDrawHandoffPolicy.decide(
                state == State.WAITING_FOR_RENDER,
                state == State.HOLSTERING,
                previousIsGun, currentIsGun, selectionChanged);

        switch (action) {
            case WAIT_FOR_FIRST_RENDER -> waitForFirstRender(newStack);
            case RELEASE_TO_EXTERNAL -> {
                // A non-GWO renderer may already have started its own equip animation. Do not
                // keep drawing the outgoing GWO stack over it: there is no generic way to pause
                // an arbitrary renderer until our holster clip completes.
                releaseToExternalItem();
            }
            case HOLSTER_TO_GWO -> startHolster(
                    transitionPrevious, newStack, (float) holsterDurationSeconds.getAsDouble(), events);
            case RETARGET_HOLSTER -> retargetHolster(newStack);
            case NONE -> {
            }
        }
        lastSelected = selectedSlot;
        // Only GWO stacks can be the outgoing owner of a later handoff. Copying a vanilla
        // stack here on every render frame also copies its components at the frame rate.
        previousStack = currentIsGun ? newStack.copy() : ItemStack.EMPTY;
        if (forcedReplacement) clearForcedInventoryReplacement();
    }

    public void markSelectedCreativeReplacement(ItemStack outgoingStack, ItemStack incomingStack,
                                                int selectedSlot) {
        if (selectedSlot < 0 || !isGun(outgoingStack) || !isGun(incomingStack)) return;
        // Creative inventory also calls setItem for authoritative ammo/component updates.
        // Those copies still represent the held gun and must not interrupt reload or draw.
        if (!isGunChanged(outgoingStack, incomingStack)) return;
        if (!forcedInventoryReplacement) {
            forcedOutgoingStack = outgoingStack.copy();
        }
        forcedInventoryReplacement = true;
        forcedReplacementSlot = selectedSlot;
    }

    /**
     * Starts a pending draw only after that exact GWO gun has acquired first-person rendering.
     * This keeps the authored draw timeline from expiring behind another renderer's outgoing item.
     */
    public boolean hasPendingDraw() {
        return PendingDrawGate.ready(state == State.WAITING_FOR_RENDER, pendingDrawGeneration, transitionGeneration);
    }

    public AnimationEvent onFirstPersonRender(ItemStack renderedStack, DrawPlan drawPlan) {
        if (state != State.WAITING_FOR_RENDER
                || pendingDrawGeneration != transitionGeneration
                || !isGun(renderedStack)
                || isGunChanged(targetStack, renderedStack)
                || drawPlan == null) {
            return null;
        }
        ArrayList<AnimationEvent> events = new ArrayList<>(1);
        startDraw(renderedStack, drawPlan, events);
        pendingDrawGeneration = -1L;
        return events.getFirst();
    }

    /** A rejected task must not consume the only draw event or advance its visible clock. */
    public void retryDraw(AnimationEvent event) {
        if (event != null && "raise".equals(event.stateName()) && state == State.DRAWING
                && !isGunChanged(renderLockedStack, event.stack())) {
            waitForFirstRender(event.stack());
        }
    }

    public DeferredHolsterStart beginDeferredHolster(ItemStack stack, float holsterDurationSeconds) {
        if (!isGun(stack)) {
            return null;
        }
        boolean waitingForUnseenDraw = state == State.WAITING_FOR_RENDER
                && !isGun(renderLockedStack) && isGun(targetStack)
                && !isGunChanged(targetStack, stack);
        transitionGeneration++;
        deferredHandoffGeneration = transitionGeneration;
        pendingDrawGeneration = -1L;
        if (state == State.HOLSTERING && isGun(renderLockedStack)) {
            // A rapid GWO -> GWO -> external switch must not restart holster with the
            // intermediate gun. Keep the outgoing authored clip and only replace its target.
            targetStack = ItemStack.EMPTY;
            deferredOutgoingStack = renderLockedStack.copy();
            return new DeferredHolsterStart(deferredHandoffGeneration, null);
        }
        deferredOutgoingStack = stack.copy();
        ArrayList<AnimationEvent> events = new ArrayList<>(1);
        // A newly selected weapon may still be waiting for its first rendered frame. There
        // is no visible outgoing pose to holster, and its draw clock has not started yet.
        startHolster(stack, ItemStack.EMPTY, waitingForUnseenDraw ? 0.0F : holsterDurationSeconds, events);
        return new DeferredHolsterStart(deferredHandoffGeneration,
                events.isEmpty() ? null : events.getFirst());
    }

    public boolean deferredHolsterComplete(long generation) {
        return generation >= 0L
                && generation == deferredHandoffGeneration
                && generation == transitionGeneration
                && state == State.IDLE;
    }

    public boolean acceptDeferredSelection(long generation, ItemStack selectedStack, int selectedSlot) {
        if (!deferredHolsterComplete(generation)) {
            return false;
        }
        deferredHandoffGeneration = -1L;
        deferredOutgoingStack = ItemStack.EMPTY;
        lastSelected = selectedSlot;
        previousStack = isGun(selectedStack) ? selectedStack.copy() : ItemStack.EMPTY;
        if (isGun(selectedStack)) {
            waitForFirstRender(selectedStack);
        } else {
            releaseToExternalItem();
            lastSelected = selectedSlot;
            previousStack = ItemStack.EMPTY;
        }
        return true;
    }

    /** Withdraws a pending switch while the same outgoing weapon is still selected. */
    public AnimationEvent cancelDeferredHolster(long generation, ItemStack selectedStack, int selectedSlot) {
        if (generation < 0L || generation != deferredHandoffGeneration
                || generation != transitionGeneration || !isGun(selectedStack)
                || !isGun(deferredOutgoingStack) || isGunChanged(deferredOutgoingStack, selectedStack)) {
            return null;
        }
        transitionGeneration++;
        deferredHandoffGeneration = pendingDrawGeneration = -1L;
        deferredOutgoingStack = ItemStack.EMPTY;
        state = State.IDLE;
        timer = 0.0F;
        durationTicks = 1.0F;
        equipProgress = lastEquipProgress = 1.0F;
        lastSelected = selectedSlot;
        previousStack = selectedStack.copy();
        renderLockedStack = selectedStack.copy();
        targetStack = ItemStack.EMPTY;
        clearForcedInventoryReplacement();
        return new AnimationEvent("drop_cancel", selectedStack.copy());
    }

    /** No outgoing pose was visible: retain first-render draw readiness instead of faking it. */
    public void retryCanceledHolsterDraw(ItemStack selectedStack, int selectedSlot) {
        if (!isGun(selectedStack)) return;
        lastSelected = selectedSlot;
        previousStack = selectedStack.copy();
        waitForFirstRender(selectedStack);
    }

    private void updateProgress(Supplier<DrawPlan> pendingDrawPlan, boolean holsterTaskActive,
                                List<AnimationEvent> events) {
        lastEquipProgress = equipProgress;
        if (state == State.IDLE || state == State.WAITING_FOR_RENDER) {
            return;
        }

        timer += 1.0F;
        float t = Math.clamp(timer / Math.max(1.0F, durationTicks), 0.0F, 1.0F);
        float eased = smoothStep(t);
        if (state == State.HOLSTERING) {
            equipProgress = 1.0F - eased;
            if (t >= 1.0F) {
                equipProgress = 0.0F;
                // The configured pose duration is rounded to client ticks, while the Runtime
                // animation task follows the authored clip clock. The pose timer can therefore
                // finish one tick earlier. Keep ownership of the outgoing holster pose until the
                // task has actually released it, so GWO -> GWO cannot expose one idle frame.
                if (!GunDrawHandoffPolicy.canFinishHolsterPose(true, holsterTaskActive)) {
                    return;
                }
                if (isGun(targetStack)) {
                    DrawPlan drawPlan = pendingDrawPlan.get();
                    if (GunDrawHandoffPolicy.shouldWaitForFirstRenderableDraw(
                            drawPlan != null, drawPlan != null && drawPlan.durationSeconds() > 0.0F)) {
                        // Every authored draw starts at its first visible frame, including
                        // normal/random variants after creative inventory replacements.
                        waitForFirstRender(targetStack);
                    } else {
                        startDraw(targetStack, drawPlan, events);
                    }
                } else {
                    state = State.IDLE;
                    renderLockedStack = ItemStack.EMPTY;
                    targetStack = ItemStack.EMPTY;
                }
            }
        } else if (state == State.DRAWING) {
            equipProgress = eased;
            if (t >= 1.0F) {
                equipProgress = 1.0F;
                state = State.IDLE;
                events.add(new AnimationEvent("raise_complete", renderLockedStack.copy()));
            }
        }
    }

    /** The authored ready marker was reached and an operation took ownership of the pose. */
    public AnimationEvent finishDrawRecovery() {
        if (state != State.DRAWING) return null;
        state = State.IDLE;
        timer = durationTicks;
        equipProgress = lastEquipProgress = 1.0F;
        return new AnimationEvent("raise_complete", renderLockedStack.copy());
    }

    private void startHolster(ItemStack from, ItemStack to, float durationSeconds, List<AnimationEvent> events) {
        if (!Float.isFinite(durationSeconds) || durationSeconds <= 0.0F) {
            // No authored holster: release the outgoing owner immediately. Do not create a
            // timer whose falling equip progress would synthesize a lowering animation.
            if (isGun(to)) {
                waitForFirstRender(to);
            } else {
                state = State.IDLE;
                timer = 0.0F;
                equipProgress = lastEquipProgress = 1.0F;
                renderLockedStack = ItemStack.EMPTY;
                targetStack = ItemStack.EMPTY;
            }
            return;
        }
        state = State.HOLSTERING;
        timer = 0.0F;
        durationTicks = Math.max(1.0F, durationSeconds * 20.0F);
        lastEquipProgress = equipProgress;
        renderLockedStack = from.copy();
        targetStack = to.copy();
        if (isGun(from)) {
            events.add(new AnimationEvent("drop", from.copy()));
        }
    }

    private void startDraw(ItemStack stack, DrawPlan plan, List<AnimationEvent> events) {
        DrawPlan drawPlan = plan == null ? DrawPlan.standard(0.0F) : plan;
        if (drawPlan.durationSeconds() <= 0.0F) {
            state = State.IDLE;
            timer = 0.0F;
            equipProgress = lastEquipProgress = 1.0F;
            renderLockedStack = stack.copy();
            targetStack = ItemStack.EMPTY;
            events.add(new AnimationEvent("raise_complete", stack.copy()));
            return;
        }
        state = State.DRAWING;
        timer = 0.0F;
        durationTicks = Math.max(1.0F, drawPlan.durationSeconds() * 20.0F);
        lastEquipProgress = equipProgress;
        renderLockedStack = stack.copy();
        targetStack = ItemStack.EMPTY;
        events.add(new AnimationEvent("raise", stack.copy(), drawPlan.actionId(),
                drawPlan.animationState(), drawPlan.firstDraw()));
    }

    private void retargetHolster(ItemStack stack) {
        if (state != State.HOLSTERING || !isGun(renderLockedStack) || !isGun(stack)) {
            return;
        }
        transitionGeneration++;
        pendingDrawGeneration = -1L;
        deferredHandoffGeneration = -1L;
        targetStack = stack.copy();
    }

    private void waitForFirstRender(ItemStack stack) {
        transitionGeneration++;
        pendingDrawGeneration = transitionGeneration;
        state = State.WAITING_FOR_RENDER;
        timer = 0.0F;
        durationTicks = 1.0F;
        equipProgress = 0.0F;
        lastEquipProgress = 0.0F;
        renderLockedStack = ItemStack.EMPTY;
        targetStack = stack.copy();
    }

    private void releaseToExternalItem() {
        transitionGeneration++;
        clearTransition();
    }

    public ItemStack renderLockedStack() {
        return renderLockedStack;
    }

    public void onRenderTick(FirstPersonHandsAndItems renderer, ItemStack actualMainHandStack) {
        if (isRenderLockedStackChanged(lastRenderLockedStack, renderLockedStack)) {
            lastRenderLockedStack = renderLockedStack.copy();
        }
        if (!(renderer instanceof DualHandItemAccessor accessor)) {
            return;
        }
        if (!isGun(actualMainHandStack)) {
            // The authored GWO holster has already moved the old gun fully out of view. If the
            // vanilla renderer still owns that old stack, lower its equip height immediately
            // and let FirstPersonHandsAndItems.tick install and raise the external item exactly once.
            // Replacing mainHandItem here would show the external item at height=1 first and then
            // vanilla would lower/raise it again, producing the duplicated hand extension.
            if (isGun(accessor.gwo$getMainHandItem()) && !externalEquipRequested) {
                renderer.itemUsed(InteractionHand.MAIN_HAND);
                externalEquipRequested = true;
            } else if (!isGun(accessor.gwo$getMainHandItem())) {
                externalEquipRequested = false;
            }
            return;
        }
        externalEquipRequested = false;
        // Within a GWO-to-GWO handoff, keep rendering the outgoing GWO stack until its authored
        // holster completes. The external-item branch above never reaches this lock.
        if (shouldRenderLockedStack()) {
            accessor.gwo$setMainHandItem(renderLockedStack);
        }
    }

    public boolean shouldRenderLockedStack() {
        return GunDrawHandoffPolicy.outgoingOwnsRender(
                state == State.HOLSTERING, isGun(renderLockedStack));
    }

    public ItemStack observedStack() {
        return forcedInventoryReplacement ? forcedOutgoingStack : previousStack;
    }

    public float equipProgress(float partialTick) {
        return Mth.lerp(partialTick, lastEquipProgress, equipProgress);
    }

    public void clear() {
        lastSelected = -1;
        transitionGeneration++;
        clearTransition();
    }

    private void clearTransition() {
        state = State.IDLE;
        equipProgress = 0.0F;
        lastEquipProgress = 0.0F;
        timer = 0.0F;
        durationTicks = 1.0F;
        pendingDrawGeneration = -1L;
        deferredHandoffGeneration = -1L;
        deferredOutgoingStack = ItemStack.EMPTY;
        previousStack = ItemStack.EMPTY;
        targetStack = ItemStack.EMPTY;
        renderLockedStack = ItemStack.EMPTY;
        lastRenderLockedStack = ItemStack.EMPTY;
        externalEquipRequested = false;
        clearForcedInventoryReplacement();
    }

    private static boolean isGun(ItemStack stack) {
        return stack != null
                && !stack.isEmpty()
                && stack.getItem() instanceof ContentWeaponItem
                && GunData.contentId(stack) != null;
    }

    private static boolean isGunChanged(ItemStack previous, ItemStack current) {
        if (com.sgr792.gwo.content.GunTransformation.samePhysicalWeapon(previous, current)) return false;
        Identifier previousId = GunData.contentId(previous);
        Identifier currentId = GunData.contentId(current);
        return previous.getItem() != current.getItem()
                || GunDrawHandoffPolicy.gunInstanceChanged(
                previousId == null ? "" : previousId.toString(),
                currentId == null ? "" : currentId.toString(),
                GunData.identityId(previous), GunData.identityId(current));
    }

    private boolean forcedReplacement(int selectedSlot) {
        return forcedInventoryReplacement && forcedReplacementSlot == selectedSlot
                && isGun(forcedOutgoingStack);
    }

    private void clearForcedInventoryReplacement() {
        forcedInventoryReplacement = false;
        forcedReplacementSlot = -1;
        forcedOutgoingStack = ItemStack.EMPTY;
    }

    private static boolean isRenderLockedStackChanged(ItemStack oldStack, ItemStack newStack) {
        if (oldStack == newStack) {
            return false;
        }
        if (oldStack.isEmpty() != newStack.isEmpty()) {
            return true;
        }
        if (oldStack.isEmpty()) {
            return false;
        }
        return isGunChanged(oldStack, newStack);
    }

    private static float smoothStep(float value) {
        float t = Math.clamp(value, 0.0F, 1.0F);
        return t * t * (3.0F - 2.0F * t);
    }

    private enum State {
        IDLE,
        WAITING_FOR_RENDER,
        HOLSTERING,
        DRAWING
    }

    public record DrawPlan(String actionId, String animationState,
                           float durationSeconds, boolean firstDraw) {
        public DrawPlan {
            actionId = actionId == null || actionId.isBlank() ? "raise" : actionId;
            animationState = animationState == null || animationState.isBlank()
                    ? actionId : animationState;
            durationSeconds = Float.isFinite(durationSeconds) ? Math.max(0.0F, durationSeconds) : 0.0F;
        }

        public static DrawPlan standard(float durationSeconds) {
            return new DrawPlan("raise", "raise", durationSeconds, false);
        }
    }

    public record AnimationEvent(String stateName, ItemStack stack,
                                 String actionId, String animationState,
                                 boolean firstDraw) {
        public AnimationEvent(String stateName, ItemStack stack) {
            this(stateName, stack, stateName, stateName, false);
        }
    }

    public record DeferredHolsterStart(long generation, AnimationEvent animationEvent) {}
}
