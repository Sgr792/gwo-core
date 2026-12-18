package com.sgr792.gwo.client.runtime;

import com.sgr792.gwo.item.GunData;
import com.sgr792.gwo.item.WeaponHand;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

/**
 * One render-safe ammo snapshot shared by the HUD, animation state and model renderers.
 * An active reload mask wins after the authored insert/commit point; otherwise local shot
 * prediction wins over the latest authoritative stack state.
 */
public record VisualAmmoState(int ammo, int capacity, Identifier loadedAmmoId,
                              Identifier selectedAmmoId) {
    public static VisualAmmoState resolve(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return empty();
        String identityId = GunData.identityId(stack);
        int capacity = GunData.capacity(stack);
        int authoritativeAmmo = GunData.ammo(stack);
        Identifier loadedAmmoId = GunData.loadedAmmoType(stack);
        Identifier selectedAmmoId = GunData.selectedAmmoType(stack);

        RuntimeTaskVariables variables = RuntimeGunClient.INSTANCE.tasks().variables();
        boolean matchingReload = identityId.equals(
                variables.getString(RuntimeGunTasks.RELOAD_IDENTITY, ""));
        int maskValue = matchingReload
                ? variables.getInt(RuntimeGunTasks.ACTIVE_MASK_MAG_AMMO, Integer.MIN_VALUE)
                : Integer.MIN_VALUE;
        Integer reloadMask = maskValue == Integer.MIN_VALUE ? null : maskValue;
        boolean reloadLoadsSelected = matchingReload && reloadMask != null
                && variables.getInt(RuntimeGunTasks.RELOAD_AMMO_BEFORE, authoritativeAmmo) <= 0;
        Integer predictedAmmo = ClientAmmoPrediction.hasPrediction(identityId)
                ? ClientAmmoPrediction.current(identityId, authoritativeAmmo)
                : null;
        return compose(authoritativeAmmo, capacity, loadedAmmoId, selectedAmmoId,
                reloadMask, reloadLoadsSelected, predictedAmmo);
    }

    static VisualAmmoState compose(int authoritativeAmmo, int capacity,
                                   Identifier loadedAmmoId,
                                   Identifier selectedAmmoId,
                                   Integer reloadMask, boolean reloadLoadsSelected,
                                   Integer predictedAmmo) {
        int safeCapacity = Math.max(1, capacity);
        int visualAmmo = Math.clamp(reloadMask != null
                ? reloadMask
                : predictedAmmo == null ? authoritativeAmmo : predictedAmmo, 0, safeCapacity);
        Identifier visualSelected = selectedAmmoId == null ? loadedAmmoId : selectedAmmoId;
        Identifier visualLoaded = reloadLoadsSelected && reloadMask != null && reloadMask > 0
                ? visualSelected : loadedAmmoId;
        if (visualLoaded == null && visualAmmo > 0) visualLoaded = visualSelected;
        return new VisualAmmoState(visualAmmo, safeCapacity, visualLoaded, visualSelected);
    }

    /** Selects one dual magazine without applying the combined count to both pistols. */
    public static VisualAmmoState forHand(ItemStack stack, WeaponHand hand, VisualAmmoState aggregate) {
        VisualAmmoState total = aggregate == null ? resolve(stack) : aggregate;
        if (stack == null || stack.isEmpty() || hand == null || hand == WeaponHand.SINGLE
                || !GunData.dualWield(stack)) return total;
        var variables = RuntimeGunClient.INSTANCE.tasks().variables();
        boolean matchingReload = GunData.identityId(stack).equals(
                variables.getString(RuntimeGunTasks.RELOAD_IDENTITY, ""));
        int mask = matchingReload
                ? variables.getInt(RuntimeGunTasks.ACTIVE_MASK_MAG_AMMO, Integer.MIN_VALUE)
                : Integer.MIN_VALUE;
        return composeHand(total, hand, ClientDualAmmoPrediction.ammo(stack, WeaponHand.LEFT),
                ClientDualAmmoPrediction.ammo(stack, WeaponHand.RIGHT),
                mask == Integer.MIN_VALUE ? null : mask);
    }

    static VisualAmmoState composeHand(VisualAmmoState total, WeaponHand hand,
                                       int left, int right, Integer reloadMask) {
        int capacity = Math.max(1, total.capacity() / 2);
        left = Math.clamp(left, 0, capacity);
        right = Math.clamp(right, 0, capacity);
        if (reloadMask != null) {
            // Same allocation as GunData.setAmmo: top up left, then right; never redistribute
            // existing rounds just because one magazine is empty or a partial reload commits.
            int target = Math.clamp(reloadMask, 0, capacity * 2);
            int added = target - left - right;
            left = Math.clamp(left + added, 0, capacity);
            right = Math.clamp(target - left, 0, capacity);
        }
        return new VisualAmmoState(hand == WeaponHand.LEFT ? left : right, capacity,
                total.loadedAmmoId(), total.selectedAmmoId());
    }

    public static VisualAmmoState empty() {
        return new VisualAmmoState(0, 1, null, null);
    }
}
