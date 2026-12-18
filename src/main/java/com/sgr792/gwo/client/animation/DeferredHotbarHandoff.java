package com.sgr792.gwo.client.animation;

import com.sgr792.gwo.item.ContentWeaponItem;
import com.sgr792.gwo.item.GunData;
import com.sgr792.gwo.mixin.MultiPlayerGameModeAccessor;
import com.sgr792.gwo.client.render.warmup.GwoRenderWarmup;
import java.util.function.ToDoubleFunction;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

/**
 * Delays every local selection leaving a GWO gun until the outgoing gun has completed its
 * authored holster. The destination is committed only at the handoff boundary; a GWO target
 * then starts its authored draw when first rendered, while any other renderer takes ownership
 * normally. This keeps GWO-to-GWO and GWO-to-external switches on one transition pipeline.
 */
public final class DeferredHotbarHandoff {
    private static final int HOTBAR_SIZE = 9;

    private static int targetSlot = -1;
    private static long requestGeneration;
    private static long startedRequestGeneration = -1L;
    private static long handoffGeneration = -1L;

    private DeferredHotbarHandoff() {
    }

    public static boolean requestSlot(Inventory inventory, int requestedSlot) {
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        if (player == null || inventory != player.getInventory()
                || requestedSlot < 0 || requestedSlot >= HOTBAR_SIZE) {
            return false;
        }

        // The selected slot still owns the outgoing gun until commit. Selecting it again
        // while a handoff is pending means "cancel that switch", not a duplicate input.
        if (!active() && requestedSlot == inventory.getSelectedSlot()) return false;
        if (active() && requestedSlot == targetSlot) return true;

        if (!active()) {
            ItemStack current = inventory.getSelectedItem();
            if (!isGwo(current)) {
                return false;
            }
        }

        targetSlot = requestedSlot;
        GwoRenderWarmup.requestTarget(inventory.getItem(requestedSlot));
        requestGeneration++;
        return true;
    }

    public static boolean requestScroll(Inventory inventory, double direction) {
        int requestedSlot = scrolledSlot(active() ? targetSlot : inventory.getSelectedSlot(), direction);
        return requestedSlot >= 0 && requestSlot(inventory, requestedSlot);
    }

    public static GunDrawHolsterHandler.AnimationEvent beginIfNeeded(
            LocalPlayer player, float holsterDurationSeconds) {
        return beginIfNeeded(player, stack -> holsterDurationSeconds);
    }

    public static GunDrawHolsterHandler.AnimationEvent beginIfNeeded(
            LocalPlayer player, ToDoubleFunction<ItemStack> holsterDurationSeconds) {
        if (player == null || targetSlot < 0) {
            return null;
        }
        Inventory inventory = player.getInventory();
        if (targetSlot == inventory.getSelectedSlot()) {
            GunDrawHolsterHandler.AnimationEvent canceled = startedRequestGeneration < 0L ? null
                    : GunDrawHolsterHandler.INSTANCE.cancelDeferredHolster(
                    handoffGeneration, inventory.getSelectedItem(), inventory.getSelectedSlot());
            clear();
            return canceled;
        }

        ItemStack current = inventory.getSelectedItem();
        if (startedRequestGeneration < 0L) {
            if (!isGwo(current)) {
                clear();
                return null;
            }
            GunDrawHolsterHandler.DeferredHolsterStart start =
                    GunDrawHolsterHandler.INSTANCE.beginDeferredHolster(
                            current, (float) holsterDurationSeconds.applyAsDouble(current));
            if (start == null) {
                clear();
                return null;
            }
            startedRequestGeneration = requestGeneration;
            handoffGeneration = start.generation();
            return start.animationEvent();
        }

        return null;
    }

    public static boolean commitIfReady(LocalPlayer player, boolean holsterTaskActive) {
        boolean poseComplete = GunDrawHolsterHandler.INSTANCE.deferredHolsterComplete(
                handoffGeneration);
        if (player == null || startedRequestGeneration < 0L
                || !GunDrawHandoffPolicy.canCommitDeferredHandoff(
                poseComplete, holsterTaskActive)) {
            return false;
        }
        Inventory inventory = player.getInventory();
        int committedSlot = targetSlot;
        commitSlot(inventory, committedSlot);
        ItemStack selected = inventory.getSelectedItem();
        boolean accepted = GunDrawHolsterHandler.INSTANCE.acceptDeferredSelection(
                handoffGeneration, selected, committedSlot);
        clear();
        if (accepted) {
            syncSelectedSlot();
        }
        return accepted;
    }

    public static void clear() {
        targetSlot = -1;
        startedRequestGeneration = -1L;
        handoffGeneration = -1L;
        GwoRenderWarmup.clearTarget();
    }

    static int scrolledSlot(int selectedSlot, double direction) {
        int step = (int) Math.signum(direction);
        return step == 0 ? -1 : Math.floorMod(selectedSlot - step, HOTBAR_SIZE);
    }

    private static boolean active() {
        return targetSlot >= 0;
    }

    private static boolean isGwo(ItemStack stack) {
        return stack != null
                && !stack.isEmpty()
                && stack.getItem() instanceof ContentWeaponItem
                && GunData.contentId(stack) != null;
    }

    private static void commitSlot(Inventory inventory, int slot) {
        inventory.setSelectedSlot(slot);
    }

    private static void syncSelectedSlot() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.gameMode instanceof MultiPlayerGameModeAccessor accessor) {
            // Use vanilla's complete path so its lastCarriedIndex advances together with the
            // packet. Sending the packet directly makes vanilla repeat the switch next tick.
            accessor.gwo$ensureHasSentCarriedItem();
        }
    }
}
