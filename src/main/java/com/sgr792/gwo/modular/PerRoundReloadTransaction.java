package com.sgr792.gwo.modular;

import com.sgr792.gwo.api.event.GunReloadEvent;
import net.neoforged.neoforge.common.NeoForge;
import com.sgr792.gwo.content.AmmoContentRegistry;
import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.item.GunData;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

/** Server-authoritative one-cartridge transaction for tube-fed and other per-round weapons. */
public final class PerRoundReloadTransaction {
    private PerRoundReloadTransaction() {
    }

    public static Plan plan(ItemStack gun, GunDefinition definition, ServerPlayer player) {
        if (gun == null || gun.isEmpty() || definition == null || player == null
                || definition.perRoundReload() == null || !definition.perRoundReload().enabled()) {
            return Plan.rejected("per-round reload is not enabled");
        }
        int ammo = GunData.ammo(gun);
        int capacity = GunData.capacity(gun);
        if (ammo >= capacity) return Plan.rejected("the weapon is already full");
        Identifier target = GunAmmoResolver.reloadAmmo(gun, definition);
        if (target == null || AmmoContentRegistry.get(target) == null
                || !GunAmmoResolver.accepts(gun, definition, target)) {
            return Plan.rejected("the selected ammunition is not compatible");
        }
        Identifier loaded = GunData.loadedAmmoType(gun);
        if (ammo > 0 && loaded != null && !loaded.equals(target)) {
            return Plan.rejected("empty the weapon before changing ammunition type");
        }
        int reserve = GunPlayerModePolicy.hasInfiniteReserve(player)
                ? capacity - ammo
                : GunPlayerModePolicy.matchingAmmoCount(player, target);
        int insertions = Math.min(capacity - ammo, Math.max(0, reserve));
        return insertions <= 0
                ? Plan.rejected("no selected ammunition is available")
                : new Plan(true, "", target, ammo, capacity, insertions);
    }

    public static Result commitOne(ItemStack gun, GunDefinition definition, ServerPlayer player) {
        Plan plan = plan(gun, definition, player);
        if (!plan.accepted()) return Result.rejected(plan.message());
        if (NeoForge.EVENT_BUS.post(new GunReloadEvent.Pre(player, gun,
                        plan.ammoBefore(), plan.ammoId(), true)).isCanceled()) {
            return Result.rejected("reload canceled by integration");
        }
        if (!player.isCreative() && !consumeOne(player, plan.ammoId())) {
            return Result.rejected("ammunition changed or inventory has no space for an opened pack");
        }
        if (plan.ammoBefore() <= 0) GunData.setLoadedAmmoType(gun, plan.ammoId());
        GunData.setAmmo(gun, plan.ammoBefore() + 1);
        NeoForge.EVENT_BUS.post(new GunReloadEvent.Post(player, gun,
                        plan.ammoBefore(), plan.ammoId(), true, GunData.ammo(gun)));
        return new Result(true, "", GunData.ammo(gun), GunData.chamberLoaded(gun), GunData.cycleRequired(gun));
    }

    public static boolean completeRechamber(ItemStack gun) {
        if (gun == null || gun.isEmpty() || !GunData.cycleRequired(gun)) return false;
        long readyAtMs = GunData.cycleReadyAtMs(gun);
        if (readyAtMs > 0L && System.currentTimeMillis() + 75L < readyAtMs) return false;
        return finishChambering(gun);
    }

    public static boolean completeReloadRechamber(ItemStack gun) {
        if (gun == null || gun.isEmpty()) return false;
        return finishChambering(gun);
    }

    private static boolean finishChambering(ItemStack gun) {
        boolean chambered = GunData.ammo(gun) > 0;
        GunData.setChamberState(gun, chambered, false);
        return true;
    }

    public static void afterShot(ItemStack gun, GunDefinition definition) {
        if (gun == null || gun.isEmpty() || definition == null) return;
        if (!GunCyclePolicy.mechanicalCycleEnabled(definition)) {
            GunCyclePolicy.normalizeAutomaticChamber(gun, definition);
            return;
        }
        GunData.setChamberState(gun, false, true);
        long delayMs = definition.cycleAction().rechamberDelayMs()
                + definition.cycleAction().rechamberCommitMs();
        GunData.setCycleReadyAtMs(gun, System.currentTimeMillis() + Math.max(1L, delayMs));
    }

    private static boolean consumeOne(ServerPlayer player, Identifier ammoId) {
        var definition = AmmoContentRegistry.get(ammoId);
        if (definition == null) return false;
        if (definition.roundsPerItem() > 1) {
            return AmmoRefitTransaction.exchangeInventory(player.getInventory(), ammoId, 1, null, 0);
        }
        for (ItemStack stack : player.getInventory().getNonEquipmentItems()) {
            if (!GunPlayerModePolicy.isMatchingAmmo(stack, ammoId)) continue;
            stack.shrink(1);
            player.getInventory().setChanged();
            player.inventoryMenu.broadcastChanges();
            return true;
        }
        return false;
    }

    public record Plan(boolean accepted, String message, Identifier ammoId,
                       int ammoBefore, int capacity, int insertions) {
        private static Plan rejected(String message) {
            return new Plan(false, message == null ? "" : message, null, 0, 0, 0);
        }
    }

    public record Result(boolean accepted, String message, int ammo,
                         boolean chamberLoaded, boolean cycleRequired) {
        private static Result rejected(String message) {
            return new Result(false, message == null ? "" : message, 0, false, false);
        }
    }
}
