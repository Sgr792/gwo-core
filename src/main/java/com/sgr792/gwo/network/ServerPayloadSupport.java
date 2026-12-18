package com.sgr792.gwo.network;

import com.sgr792.gwo.item.GunData;
import com.sgr792.gwo.item.ContentWeaponItem;
import com.sgr792.gwo.content.ContentManifest;
import com.sgr792.gwo.runtime.MechanicalWeaponSnapshot;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.PacketDistributor;

import static com.sgr792.gwo.network.ModPayloads.*;

/** Shared server identity checks, content verification and authoritative response construction. */
final class ServerPayloadSupport {
    private static final Set<UUID> VERIFIED_CLIENTS = new HashSet<>();

    private static final java.util.Map<UUID, Long> expectedGeneration = new java.util.HashMap<>();
    private static long generation;

    private ServerPayloadSupport() {}

    static void recheckContent(java.util.List<ServerPlayer> players) {
        if (players.isEmpty()) return;
        var challenge = new ContentRecheckPayload(++generation);
        for (var player : players) {
            expectGeneration(player.getUUID(), challenge.generation());
            PacketDistributor.sendToPlayer(player, challenge);
        }
    }

    static void expectGeneration(UUID player, long value) {
        VERIFIED_CLIENTS.remove(player);
        expectedGeneration.put(player, value);
    }

    static boolean expects(UUID player, long value) {
        return value > 0 && expectedGeneration.getOrDefault(player, 0L) == value;
    }

    static void handleContentManifest(ContentManifestPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) return;
            if (!expects(player.getUUID(), payload.generation())) return;
            String serverDigest = ContentManifest.digest();
            ContentVerification.Result result = verifyManifest(player.getUUID(), serverDigest, payload.digest());
            if (result != ContentVerification.Result.VERIFIED) {
                com.mojang.logging.LogUtils.getLogger().warn(
                        "GWO content verification rejected player={} reason={} client={} server={}",
                        player.getUUID(), result, ContentVerification.logDigest(payload.digest()),
                        ContentVerification.logDigest(serverDigest));
                String key = ContentVerification.failureTranslationKey(result, serverDigest, payload.digest(),
                        player.level().getServer().isDedicatedServer());
                player.connection.disconnect(Component.translatable(key));
                return;
            }
        });
    }

    static ContentVerification.Result verifyManifest(UUID playerId, String serverDigest, String clientDigest) {
        ContentVerification.Result result = ContentVerification.evaluate(serverDigest, clientDigest);
        if (result == ContentVerification.Result.VERIFIED) VERIFIED_CLIENTS.add(playerId);
        else VERIFIED_CLIENTS.remove(playerId);
        return result;
    }

    static boolean verifiedIdentity(UUID playerId) {
        return playerId != null && VERIFIED_CLIENTS.contains(playerId);
    }

    static boolean verified(ServerPlayer player) {
        return player != null && verifiedIdentity(player.getUUID());
    }

    static ItemStack mainHandGun(ServerPlayer player, String identityId) {
        if (player == null || identityId == null || identityId.isBlank()) return ItemStack.EMPTY;
        ItemStack gun = player.getMainHandItem();
        return gun.getItem() instanceof ContentWeaponItem && identityId.equals(GunData.identityId(gun))
                ? gun : ItemStack.EMPTY;
    }

    static ItemStack findGun(ServerPlayer player, String identityId) {
        if (player == null || identityId == null || identityId.isBlank()) return ItemStack.EMPTY;
        ItemStack main = player.getMainHandItem();
        if (main.getItem() instanceof ContentWeaponItem && identityId.equals(GunData.identityId(main))) return main;
        ItemStack off = player.getOffhandItem();
        if (off.getItem() instanceof ContentWeaponItem && identityId.equals(GunData.identityId(off))) return off;
        for (int slot = 0; slot < player.getInventory().getContainerSize(); slot++) {
            ItemStack candidate = player.getInventory().getItem(slot);
            if (candidate.getItem() instanceof ContentWeaponItem
                    && identityId.equals(GunData.identityId(candidate))) return candidate;
        }
        return ItemStack.EMPTY;
    }

    static boolean acceptServerRequest(UUID playerId, String action, String identityId, long requestId) {
        return ActionRequestSequences.acceptServerRequest(playerId, action, identityId, requestId);
    }

    static boolean acceptServerRequest(ServerPlayer player, String action,
                                               String identityId, long requestId) {
        return player != null && acceptServerRequest(player.getUUID(), action, identityId, requestId);
    }

    static void sendActionResult(ServerPlayer player, String action, String identityId,
                                         long requestId, boolean accepted, ItemStack gun) {
        int ammo = gun == null || gun.isEmpty() ? -1 : GunData.ammo(gun);
        int capacity = gun == null || gun.isEmpty() ? 0 : GunData.capacity(gun);
        int mode = gun == null || gun.isEmpty() ? 0 : GunData.mode(gun).ordinal();
        int modifyId = gun == null || gun.isEmpty() ? 0 : GunData.modifyId(gun);
        Identifier loadedAmmoId = gun == null || gun.isEmpty() ? null : GunData.loadedAmmoType(gun);
        Identifier selectedAmmoId = gun == null || gun.isEmpty() ? null : GunData.selectedAmmoType(gun);
        boolean chamberLoaded = gun != null && !gun.isEmpty() && GunData.chamberLoaded(gun);
        boolean cycleRequired = gun != null && !gun.isEmpty() && GunData.cycleRequired(gun);
        long cycleReadyRemainingMs = gun == null || gun.isEmpty() ? 0L
                : Math.max(0L, GunData.cycleReadyAtMs(gun) - System.currentTimeMillis());
        MechanicalWeaponSnapshot snapshot = new MechanicalWeaponSnapshot(ammo, capacity,
                loadedAmmoId == null ? "" : loadedAmmoId.toString(),
                selectedAmmoId == null ? "" : selectedAmmoId.toString(), mode, modifyId,
                chamberLoaded, cycleRequired, cycleReadyRemainingMs);
        PacketDistributor.sendToPlayer(player, new GunActionResultPayload(
                action, identityId, requestId, accepted, snapshot,
                gun != null && !gun.isEmpty() && GunData.dualWield(gun)
                        ? GunData.handAmmo(gun, com.sgr792.gwo.item.WeaponHand.LEFT) : -1,
                gun != null && !gun.isEmpty() && GunData.dualWield(gun)
                        ? GunData.handAmmo(gun, com.sgr792.gwo.item.WeaponHand.RIGHT) : -1));
    }

    static CompoundTag copyData(ItemStack gun) {
        return gun == null || gun.isEmpty() ? new CompoundTag() : GunData.copyData(gun);
    }

    static void handleWorkbenchCraft(WorkbenchCraftPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player) || !verified(player)) return;
            if (player.containerMenu instanceof com.sgr792.gwo.workbench.WorkbenchMenu menu
                    && menu.containerId == payload.menuId() && menu.stillValid(player)) {
                menu.craft(player, payload.recipe(), payload.batches());
            }
        });
    }

    static void handleFirePrepare(FirePreparePayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (context.player() instanceof ServerPlayer player && verified(player)) {
                ServerFirePreparation.begin(player, payload.identityId());
            }
        });
    }

    static void removePlayer(UUID playerId) {
        VERIFIED_CLIENTS.remove(playerId);
        expectedGeneration.remove(playerId);
        ActionRequestSequences.clearServerRequestSequences(playerId);
    }

    static void clear() {
        VERIFIED_CLIENTS.clear();
        expectedGeneration.clear();
        ActionRequestSequences.clearServerRequestSequences();
        ActionRequestSequences.clearClientResponseSequences();
    }
}
