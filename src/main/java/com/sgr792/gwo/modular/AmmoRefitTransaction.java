package com.sgr792.gwo.modular;

import com.sgr792.gwo.GwoMod;
import com.sgr792.gwo.content.AmmoContentRegistry;
import com.sgr792.gwo.content.AmmoDefinition;
import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.item.GunData;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

/** Selects the next reload ammunition and atomically performs the exchange when reload commits. */
public final class AmmoRefitTransaction {
    private AmmoRefitTransaction() {
    }

    public static Result apply(ServerPlayer player, ItemStack gun, GunDefinition definition,
                               Identifier targetAmmoId, int capacity) {
        if (player == null || gun == null || gun.isEmpty() || definition == null || targetAmmoId == null) {
            return Result.rejected("missing player, gun, definition, or ammunition id");
        }
        AmmoDefinition targetDefinition = AmmoContentRegistry.get(targetAmmoId);
        if (targetDefinition == null || !GunAmmoResolver.accepts(gun, definition, targetAmmoId)) {
            return Result.rejected("the selected ammunition is not compatible with this weapon configuration");
        }

        int currentLoaded = Math.clamp(GunData.ammo(gun), 0, Math.max(1, capacity));
        Identifier currentAmmoId = GunData.loadedAmmoType(gun);
        Identifier previousSelected = GunData.selectedAmmoType(gun);
        if (!player.isCreative() && !(currentLoaded > 0 && targetAmmoId.equals(currentAmmoId))
                && GunPlayerModePolicy.matchingAmmoCount(player, targetAmmoId) <= 0) {
            return Result.rejected("no selected ammunition is available in the inventory");
        }
        GunData.setSelectedAmmoType(gun, targetAmmoId);
        return Result.allowed(currentLoaded, 0, !targetAmmoId.equals(previousSelected));
    }

    public static Result exchangeForReload(ServerPlayer player, ItemStack gun, GunDefinition definition,
                                           Identifier targetAmmoId, int capacity) {
        if (player == null || gun == null || gun.isEmpty() || definition == null || targetAmmoId == null) {
            return Result.rejected("missing player, gun, definition, or ammunition id");
        }
        AmmoDefinition targetDefinition = AmmoContentRegistry.get(targetAmmoId);
        if (targetDefinition == null || !GunAmmoResolver.accepts(gun, definition, targetAmmoId)) {
            return Result.rejected("the selected ammunition is not compatible with this weapon configuration");
        }

        int safeCapacity = Math.max(1, capacity);
        int currentLoaded = Math.clamp(GunData.ammo(gun), 0, safeCapacity);
        Identifier currentAmmoId = GunData.loadedAmmoType(gun);
        boolean changingType = currentLoaded > 0 && !targetAmmoId.equals(currentAmmoId);
        if (changingType && (currentAmmoId == null || AmmoContentRegistry.get(currentAmmoId) == null)) {
            return Result.rejected("the loaded ammunition type is missing from the content pack");
        }

        if (player.isCreative()) {
            GunData.setAmmo(gun, safeCapacity);
            GunData.setLoadedAmmoType(gun, targetAmmoId);
            return Result.allowed(safeCapacity, 0, true);
        }

        Inventory inventory = player.getInventory();
        int available = GunPlayerModePolicy.matchingAmmoCount(player, targetAmmoId);
        Plan plan = plan(false, changingType, currentLoaded, safeCapacity, available);
        if (!plan.accepted()) {
            return Result.rejected(plan.message());
        }

        if (!exchangeInventory(inventory, targetAmmoId, plan.consumedAmmo(), currentAmmoId, plan.returnedAmmo())) {
            return Result.rejected("ammunition changed or inventory has no space for remaining rounds");
        }
        GunData.setAmmo(gun, plan.loadedAmmo());
        GunData.setLoadedAmmoType(gun, targetAmmoId);
        return Result.allowed(plan.loadedAmmo(), plan.returnedAmmo(), true);
    }

    public static Plan plan(boolean creative, boolean changingType, int currentLoaded,
                            int capacity, int targetAvailable) {
        int safeCapacity = Math.max(1, capacity);
        int safeCurrent = Math.clamp(currentLoaded, 0, safeCapacity);
        if (creative) {
            return Plan.allowed(safeCapacity, 0, 0);
        }
        int safeAvailable = Math.max(0, targetAvailable);
        if (safeAvailable <= 0) {
            return Plan.rejected("no selected ammunition is available in the inventory");
        }
        if (changingType) {
            int loaded = Math.min(safeCapacity, safeAvailable);
            return Plan.allowed(loaded, safeCurrent, loaded);
        }
        int loaded = Math.min(safeCapacity, safeCurrent + safeAvailable);
        if (loaded <= safeCurrent) {
            return Plan.rejected("the weapon is already full");
        }
        return Plan.allowed(loaded, 0, loaded - safeCurrent);
    }

    static int itemsForRounds(int rounds, int roundsPerItem) {
        if (rounds <= 0) return 0;
        return 1 + (rounds - 1) / Math.max(1, roundsPerItem);
    }

    /** Stage both deductions and change before touching live inventory slots. */
    static boolean exchangeInventory(Inventory inventory, Identifier targetId, int rounds,
                                     Identifier returnedId, int returnedRounds) {
        var target = AmmoContentRegistry.get(targetId);
        if (target == null) return false;
        List<ItemStack> items = new ArrayList<>(inventory.getNonEquipmentItems());
        int remaining = rounds;
        ItemStack change = ItemStack.EMPTY;
        // Use opened packs before splitting a new one.
        for (int pass = 0; pass < 2 && remaining > 0; pass++) {
            for (int slot = 0; slot < items.size() && remaining > 0; slot++) {
                ItemStack stack = items.get(slot);
                if (!GunPlayerModePolicy.isMatchingAmmo(stack, targetId)) continue;
                int unit = GunPlayerModePolicy.roundsInItem(stack, target.roundsPerItem());
                if ((unit == target.roundsPerItem()) != (pass == 1)) continue;
                int used = Math.min(stack.getCount(), itemsForRounds(remaining, unit));
                long supplied = (long) used * unit;
                items.set(slot, stack.copyWithCount(stack.getCount() - used));
                if (supplied > remaining) change = openedPack(stack, (int) (supplied - remaining));
                remaining -= (int) Math.min(remaining, supplied);
            }
        }
        if (remaining != 0 || (!change.isEmpty() && !insert(items, change, 1, target.maxStackSize()))) return false;
        if (returnedRounds > 0) {
            var returned = AmmoContentRegistry.get(returnedId);
            if (returned == null) return false;
            ItemStack prototype = ammoStack(returnedId, returned, 1);
            int size = returned.roundsPerItem();
            if (!insert(items, prototype, returnedRounds / size, returned.maxStackSize())) return false;
            if (returnedRounds % size != 0 && !insert(items, openedPack(prototype, returnedRounds % size),
                    1, returned.maxStackSize())) return false;
        }
        for (int slot = 0; slot < items.size(); slot++) {
            if (inventory.getNonEquipmentItems().get(slot) != items.get(slot)) inventory.getNonEquipmentItems().set(slot, items.get(slot));
        }
        inventory.setChanged();
        inventory.player.inventoryMenu.broadcastChanges();
        return true;
    }

    private static ItemStack openedPack(ItemStack original, int rounds) {
        ItemStack opened = original.copyWithCount(1);
        net.minecraft.world.item.component.CustomData.update(net.minecraft.core.component.DataComponents.CUSTOM_DATA,
                opened, tag -> tag.putInt(GunPlayerModePolicy.REMAINING_ROUNDS, rounds));
        return opened;
    }

    private static boolean insert(List<ItemStack> items, ItemStack prototype, int count, int limit) {
        int max = Math.min(limit, prototype.getMaxStackSize());
        for (int pass = 0; pass < 2 && count > 0; pass++) {
            for (int slot = 0; slot < items.size() && count > 0; slot++) {
                ItemStack stack = items.get(slot);
                if (pass == 0 ? stack.isEmpty() || !ItemStack.isSameItemSameComponents(stack, prototype)
                        : !stack.isEmpty()) continue;
                int inserted = Math.min(count, max - stack.getCount());
                if (inserted <= 0) continue;
                items.set(slot, prototype.copyWithCount(stack.getCount() + inserted));
                count -= inserted;
            }
        }
        return count == 0;
    }

    private static ItemStack ammoStack(Identifier ammoId, AmmoDefinition definition, int count) {
        ItemStack stack = new ItemStack(GwoMod.AMMO.get(), Math.max(1, count));
        GunData.initializeContentItem(stack, ammoId, definition.displayName().getString(), definition.modelData());
        return stack;
    }

    public record Plan(boolean accepted, String message, int loadedAmmo, int returnedAmmo,
                       int consumedAmmo) {
        private static Plan allowed(int loadedAmmo, int returnedAmmo, int consumedAmmo) {
            return new Plan(true, "", loadedAmmo, returnedAmmo, consumedAmmo);
        }

        private static Plan rejected(String message) {
            return new Plan(false, message == null ? "" : message, 0, 0, 0);
        }
    }

    public record Result(boolean accepted, String message, int loadedAmmo, int returnedAmmo,
                         boolean changed) {
        private static Result allowed(int loadedAmmo, int returnedAmmo, boolean changed) {
            return new Result(true, "", loadedAmmo, returnedAmmo, changed);
        }

        private static Result rejected(String message) {
            return new Result(false, message == null ? "" : message, 0, 0, false);
        }
    }
}
