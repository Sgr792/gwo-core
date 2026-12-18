package com.sgr792.gwo.modular;

import com.sgr792.gwo.GwoMod;
import com.sgr792.gwo.content.AmmoContentRegistry;
import com.sgr792.gwo.content.AmmoDefinition;
import com.sgr792.gwo.item.GunData;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

/** Centralizes gameplay differences between creative and survival players. */
public final class GunPlayerModePolicy {
    public static final int CREATIVE_RESERVE_AMMO = 999;

    private GunPlayerModePolicy() {
    }

    public static boolean hasInfiniteReserve(Player player) {
        return player != null && player.isCreative();
    }

    public static int displayedReserveAmmo(boolean creative, int actualReserveAmmo) {
        return creative ? CREATIVE_RESERVE_AMMO : Math.max(0, actualReserveAmmo);
    }

    public static boolean isMatchingAmmo(ItemStack stack, Identifier ammoId) {
        return stack != null && ammoId != null
                && stack.is(GwoMod.AMMO.get())
                && GunData.matchesContent(stack, ammoId);
    }

    public static int matchingAmmoCount(Player player, Identifier ammoId) {
        if (player == null || ammoId == null) return 0;
        AmmoDefinition definition = AmmoContentRegistry.get(ammoId);
        int packSize = definition == null ? 1 : definition.roundsPerItem();
        long count = 0L;
        for (ItemStack stack : player.getInventory().getNonEquipmentItems()) {
            if (isMatchingAmmo(stack, ammoId)) count += (long) stack.getCount() * roundsInItem(stack, packSize);
        }
        return (int) Math.min(Integer.MAX_VALUE, count);
    }

    static final String REMAINING_ROUNDS = "GwoRemainingRounds";

    static int roundsInItem(ItemStack stack, int packSize) {
        if (packSize == 1) return 1;
        var data = stack.getOrDefault(net.minecraft.core.component.DataComponents.CUSTOM_DATA,
                net.minecraft.world.item.component.CustomData.EMPTY).copyTag();
        return data.get(REMAINING_ROUNDS) instanceof net.minecraft.nbt.IntTag
                ? Math.clamp(data.getIntOr(REMAINING_ROUNDS, 1), 1, packSize) : packSize;
    }

    public static boolean canFire(int actualAmmo) {
        return actualAmmo > 0;
    }

    public static int ammoAfterShot(int actualAmmo, int capacity) {
        int safeCapacity = Math.max(1, capacity);
        return Math.max(0, Math.min(actualAmmo, safeCapacity) - 1);
    }

    public static int ammoAfterMagazineChange(int actualAmmo, int newCapacity) {
        int safeCapacity = Math.max(1, newCapacity);
        return Math.clamp(actualAmmo, 0, safeCapacity);
    }

    public static boolean requiresAttachmentInventory(boolean creative) {
        return !creative;
    }
}
