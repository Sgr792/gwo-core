package com.sgr792.gwo.client.handoff;

import com.sgr792.gwo.client.animation.AnimationDurationResolver;
import com.sgr792.gwo.client.animation.AnimationStateSelector;
import com.sgr792.gwo.client.animation.DeferredHotbarHandoff;
import com.sgr792.gwo.client.animation.FirstDrawTracker;
import com.sgr792.gwo.client.animation.GunDrawHolsterHandler;
import com.sgr792.gwo.client.animation.GunHandoffTaskIdentityPolicy;
import com.sgr792.gwo.client.animation.HolsterAnimationSelector;
import com.sgr792.gwo.client.animation.RuntimeBoneVisibility;
import com.sgr792.gwo.client.accessor.DualHandItemAccessor;
import com.sgr792.gwo.client.render.warmup.GwoRenderWarmup;
import com.sgr792.gwo.client.runtime.ClientAmmoPrediction;
import com.sgr792.gwo.client.runtime.PerRoundActionController;
import com.sgr792.gwo.client.runtime.ResetReason;
import com.sgr792.gwo.client.runtime.RuntimeGunClient;
import com.sgr792.gwo.client.runtime.RuntimeGunTasks;
import com.sgr792.gwo.client.runtime.RuntimeResetGate;
import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.content.WeaponContentRegistry;
import com.sgr792.gwo.item.ContentWeaponItem;
import com.sgr792.gwo.item.GunData;
import java.util.Objects;
import java.util.function.Predicate;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

/** Coordinates render-frame observation with tick-time hotbar handoff commits. */
public final class ClientWeaponHandoffHandler {
    private final FirstDrawTracker firstDrawTracker;
    private final RuntimeResetGate resetGate;

    public ClientWeaponHandoffHandler(FirstDrawTracker firstDrawTracker, RuntimeResetGate resetGate) {
        this.firstDrawTracker = Objects.requireNonNull(firstDrawTracker, "firstDrawTracker");
        this.resetGate = Objects.requireNonNull(resetGate, "resetGate");
    }

    public void observeBeforeRender(Minecraft minecraft,
                                    Predicate<GunDrawHolsterHandler.AnimationEvent> animationSink) {
        Objects.requireNonNull(minecraft, "minecraft");
        Objects.requireNonNull(animationSink, "animationSink");
        if (minecraft.player != null && !minecraft.player.isDeadOrDying()) {
            ItemStack actualMainHand = minecraft.player.getMainHandItem();
            for (GunDrawHolsterHandler.AnimationEvent event
                    : GunDrawHolsterHandler.INSTANCE.observeBeforeRender(
                    actualMainHand, minecraft.player.getInventory().getSelectedSlot(),
                    ClientWeaponHandoffHandler::observedHolsterDuration)) {
                animationSink.test(event);
            }
        }
        GunDrawHolsterHandler.INSTANCE.onRenderTick(minecraft.player == null ? null : minecraft.player.firstPersonHandsAndItems(),
                minecraft.player == null ? ItemStack.EMPTY : minecraft.player.getMainHandItem());
    }

    private static float observedHolsterDuration() {
        return holsterDuration(GunDrawHolsterHandler.INSTANCE.observedStack());
    }

    private static float tickHolsterDuration() {
        ItemStack locked = GunDrawHolsterHandler.INSTANCE.renderLockedStack();
        return isGwoGun(locked) ? holsterDuration(locked) : observedHolsterDuration();
    }

    private static float holsterDuration(ItemStack outgoing) {
        if (!isGwoGun(outgoing)) return 0.0F;
        GunDefinition definition = WeaponContentRegistry.get(GunData.contentId(outgoing));
        String state = HolsterAnimationSelector.select(outgoing, definition, actionAmmo(outgoing, definition));
        return HolsterAnimationSelector.duration(state, definition);
    }

    public void publishPendingDrawIfReady(Minecraft minecraft, ItemStack gun,
                                          GunDefinition definition,
                                          Predicate<GunDrawHolsterHandler.AnimationEvent> animationSink) {
        if (!GunDrawHolsterHandler.INSTANCE.hasPendingDraw()
                || minecraft.gui.screen() != null
                || !minecraft.options.getCameraType().isFirstPerson()
                || !isGwoGun(gun)
                || !GwoRenderWarmup.allowFirstPersonRender(gun)) {
            return;
        }
        // The hand renderer can retain the outgoing item after the new model is ready.
        // Starting the draw here would advance the animation before the player sees it.
        // Keep the draw clock stopped until the hand renderer can submit a GWO stack.
        // Without the accessor, the actual RenderHandEvent remains the safe fallback.
        ItemStack rendered = minecraft.player != null && minecraft.player.firstPersonHandsAndItems()
                instanceof DualHandItemAccessor accessor
                ? accessor.gwo$getMainHandItem() : ItemStack.EMPTY;
        if (!DrawRenderReadinessPolicy.canPublishBeforeRender(isGwoGun(rendered),
                GunDrawHolsterHandler.INSTANCE.shouldRenderLockedStack())) {
            return;
        }
        publishPendingDraw(gun, definition, animationSink);
    }

    public void publishPendingDraw(ItemStack gun, GunDefinition definition,
                                   Predicate<GunDrawHolsterHandler.AnimationEvent> animationSink) {
        if (!GunDrawHolsterHandler.INSTANCE.hasPendingDraw()) return;
        Minecraft minecraft = Minecraft.getInstance();
        if (!DrawRenderReadinessPolicy.canPublish(minecraft.gui.screen() != null,
                minecraft.options.getCameraType().isFirstPerson())) return;
        GunDrawHolsterHandler.AnimationEvent pendingDraw =
                GunDrawHolsterHandler.INSTANCE.onFirstPersonRender(gun, drawPlan(gun, definition));
        if (pendingDraw != null) {
            if (!animationSink.test(pendingDraw)) GunDrawHolsterHandler.INSTANCE.retryDraw(pendingDraw);
        }
    }

    public void cancelBoundTaskIfGunChanged(ItemStack currentGun) {
        String selectedIdentity = isGwoGun(currentGun) ? GunData.identityId(currentGun) : "";
        ItemStack renderLocked = GunDrawHolsterHandler.INSTANCE.renderLockedStack();
        String renderLockedIdentity = isGwoGun(renderLocked) ? GunData.identityId(renderLocked) : "";
        RuntimeGunClient.INSTANCE.tasks().cancelIf(task -> {
            if (!(task instanceof RuntimeGunTasks.BoundGunTask boundTask)) {
                return false;
            }
            return GunHandoffTaskIdentityPolicy.shouldCancel(
                    task.id(), boundTask.boundIdentityId(), selectedIdentity, renderLockedIdentity);
        });
    }

    public HandoffState tick(LocalPlayer player,
                             Predicate<GunDrawHolsterHandler.AnimationEvent> animationSink) {
        ItemStack gun = player.getMainHandItem();
        Identifier heldGun = contentId(gun);
        GunDefinition definition = heldGun == null ? null : WeaponContentRegistry.get(heldGun);

        GunDrawHolsterHandler.AnimationEvent deferredHolster = DeferredHotbarHandoff.beginIfNeeded(
                player, ClientWeaponHandoffHandler::holsterDuration);
        if (deferredHolster != null) {
            if ("drop_cancel".equals(deferredHolster.stateName())) {
                if (!RuntimeGunClient.INSTANCE.tasks().cancelHolsterWithRecovery(
                        GunData.identityId(deferredHolster.stack()), definition, .12F)) {
                    GunDrawHolsterHandler.INSTANCE.retryCanceledHolsterDraw(
                            player.getMainHandItem(), player.getInventory().getSelectedSlot());
                } else {
                    RuntimeBoneVisibility.clear();
                    // The weapon never left the hand. Release any suspended mechanical cycle;
                    // its controller waits for the short recovery task before starting a pump.
                    PerRoundActionController.INSTANCE.onDrawCompleted(player.getMainHandItem());
                }
            } else {
                animationSink.test(deferredHolster);
            }
        }

        gun = player.getMainHandItem();
        heldGun = contentId(gun);
        definition = heldGun == null ? null : WeaponContentRegistry.get(heldGun);
        ItemStack selectedGun = gun;
        GunDefinition selectedDefinition = definition;
        boolean holsterTaskActive = RuntimeGunClient.INSTANCE.tasks().hasActiveTask("drop");
        for (GunDrawHolsterHandler.AnimationEvent event : GunDrawHolsterHandler.INSTANCE.tick(
                gun, player.getInventory().getSelectedSlot(), () -> drawPlan(selectedGun, selectedDefinition),
                ClientWeaponHandoffHandler::tickHolsterDuration, holsterTaskActive)) {
            animationSink.test(event);
        }
        if (DeferredHotbarHandoff.commitIfReady(player, holsterTaskActive)) {
            gun = player.getMainHandItem();
            heldGun = contentId(gun);
            definition = heldGun == null ? null : WeaponContentRegistry.get(heldGun);
            String committedIdentity = heldGun == null ? "" : GunData.identityId(gun);
            ResetReason handoffReset = resetGate.observe(
                    true, player.isDeadOrDying(), committedIdentity);
            if (handoffReset != null) {
                RuntimeGunClient.INSTANCE.reset(handoffReset);
            }
        }
        return new HandoffState(gun, heldGun, definition);
    }

    private GunDrawHolsterHandler.DrawPlan drawPlan(ItemStack stack, GunDefinition definition) {
        if (definition == null) {
            return null;
        }
        // A cold animation bank is not evidence that draw is absent. Retry at first render.
        if (definition.gltfModel() != null) {
            com.sgr792.gwo.client.GltfModelCache.prepareGun(definition.gltfModel());
            if (com.sgr792.gwo.client.GltfModelCache.getGunIfReady(definition.gltfModel()) == null
                    || !com.sgr792.gwo.client.animation.GunAnimationSetCache.sourcesReady(definition)) {
                return null;
            }
        }
        boolean firstDraw = isGwoGun(stack)
                && actionAmmo(stack, definition) > 0
                && firstDrawTracker.shouldPlay(GunData.identityId(stack))
                && supportsAnimationState(definition, "raise_first");
        String requestedState = firstDraw ? "raise_first" : "raise";
        AnimationStateSelector.Selection selection = AnimationStateSelector.resolve(
                "raise", requestedState, stack, definition,
                AnimationStateSelector.Context.capture(stack, definition, false)
                        .withValue("first_draw", Boolean.toString(firstDraw)));
        String state = selection.state();
        return new GunDrawHolsterHandler.DrawPlan("raise", state,
                AnimationDurationResolver.authoredDuration(state, definition), firstDraw);
    }

    private static boolean supportsAnimationState(GunDefinition definition, String state) {
        return definition != null && state != null && !state.isBlank()
                && definition.animationController().channel(state) != null;
    }

    private static int actionAmmo(ItemStack stack, GunDefinition definition) {
        return definition != null && definition.isMeleeWeapon()
                ? 1 : ClientAmmoPrediction.ammo(stack);
    }

    private static Identifier contentId(ItemStack stack) {
        return isGwoGun(stack) ? GunData.contentId(stack) : null;
    }

    private static boolean isGwoGun(ItemStack stack) {
        return stack != null && !stack.isEmpty()
                && stack.getItem() instanceof ContentWeaponItem
                && GunData.contentId(stack) != null;
    }

    public record HandoffState(ItemStack gun, Identifier contentId, GunDefinition definition) {
    }
}
