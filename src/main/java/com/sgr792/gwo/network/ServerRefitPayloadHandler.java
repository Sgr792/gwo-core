package com.sgr792.gwo.network;

import com.sgr792.gwo.api.GwoApi.InstalledModule;
import com.sgr792.gwo.api.event.AttachmentsChangedEvent;
import net.neoforged.neoforge.common.NeoForge;
import com.sgr792.gwo.item.GunData;
import com.sgr792.gwo.item.ContentWeaponItem;
import com.sgr792.gwo.item.ContentGunItem;
import com.sgr792.gwo.content.WeaponContentRegistry;
import com.sgr792.gwo.modular.ModuleAttachmentRules;
import com.sgr792.gwo.modular.GunPlayerModePolicy;
import com.sgr792.gwo.modular.GunAmmoResolver;
import com.sgr792.gwo.modular.ModuleTree;
import com.sgr792.gwo.modular.ModuleTreeEditor;
import com.sgr792.gwo.modular.RefitInventoryTransaction;
import com.sgr792.gwo.modular.AmmoRefitTransaction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.PacketDistributor;

import static com.sgr792.gwo.network.ModPayloads.*;
import static com.sgr792.gwo.network.ServerPayloadSupport.*;

/** Server inventory-backed ammunition and module-tree refit transactions. */
final class ServerRefitPayloadHandler {
    private static final int MAX_MODULE_UNITS = 128;

    private ServerRefitPayloadHandler() {}

    static void handleRefitAmmo(RefitAmmoPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player) || !verified(player)) return;
            if (!acceptServerRequest(player, "refit_ammo", payload.identityId(), payload.requestId())) {
                ItemStack authoritative = findGun(player, payload.identityId());
                PacketDistributor.sendToPlayer(player, new RefitAmmoResponsePayload(
                        payload.identityId(), payload.requestId(), copyData(authoritative),
                        "stale or duplicate ammunition refit request", false));
                return;
            }
            ItemStack gun = mainHandGun(player, payload.identityId());
            Identifier ammoId = Identifier.tryParse(payload.ammoId());
            var definition = gun.isEmpty() ? null : WeaponContentRegistry.get(GunData.contentId(gun));
            if (!(gun.getItem() instanceof ContentGunItem contentGun) || definition == null || ammoId == null
                    || WeaponContentRegistry.firearm(GunData.contentId(gun)) == null) {
                PacketDistributor.sendToPlayer(player, new RefitAmmoResponsePayload(
                        payload.identityId(), payload.requestId(), copyData(gun),
                        "gun identity is no longer in the main hand or ammunition is invalid", false));
                return;
            }
            int capacity = contentGun.getGun().getAmmoCapacity(gun);
            AmmoRefitTransaction.Result result = AmmoRefitTransaction.apply(
                    player, gun, definition, ammoId, capacity);
            if (result.accepted()) {
                contentGun.getGun().notifyDataChanged(gun);
            }
            PacketDistributor.sendToPlayer(player, new RefitAmmoResponsePayload(
                    payload.identityId(), payload.requestId(), GunData.copyData(gun),
                    result.message(), result.accepted()));
        });
    }

    static void handleCommitModuleTree(CommitModuleTreePayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) return;
            if (!verified(player)) return;
            if (!acceptServerRequest(player, "commit_module_tree", payload.identityId(), payload.requestId())) {
                ItemStack authoritative = findGun(player, payload.identityId());
                PacketDistributor.sendToPlayer(player, new CommitModuleTreeResponsePayload(
                        payload.identityId(), payload.requestId(), copyData(authoritative),
                        "stale or duplicate refit request", false));
                return;
            }
            ItemStack gun = mainHandGun(player, payload.identityId());
            if (!(gun.getItem() instanceof ContentWeaponItem contentGun)) {
                ItemStack authoritative = findGun(player, payload.identityId());
                PacketDistributor.sendToPlayer(player, new CommitModuleTreeResponsePayload(
                        payload.identityId(), payload.requestId(), copyData(authoritative),
                        "gun identity is no longer in the main hand", false));
                return;
            }
            CompoundTag original = GunData.copyData(gun);
            var definition = WeaponContentRegistry.get(GunData.contentId(gun));
            if (definition == null || payload.modules().isEmpty() || payload.modules().size() > MAX_MODULE_UNITS) {
                PacketDistributor.sendToPlayer(player, new CommitModuleTreeResponsePayload(
                        payload.identityId(), payload.requestId(), original,
                        "missing gun definition or empty module tree", false));
                return;
            }
            Identifier contentId = GunData.contentId(gun);
            ListTag currentModules = GunData.modulesTag(gun);
            var currentUnits = ModuleTree.read(currentModules);
            ListTag normalizedModules = ModuleTreeEditor.normalizeSubmittedTree(GunData.rootNodeId(gun),
                    contentId.toString(), definition.moduleTree().modules(), payload.modules());
            var normalizedUnits = ModuleTree.read(normalizedModules);
            var result = ModuleAttachmentRules.validate(contentId, definition, normalizedModules);
            if (!result.valid()) {
                PacketDistributor.sendToPlayer(player, new CommitModuleTreeResponsePayload(
                        payload.identityId(), payload.requestId(), original,
                        result.message(), false));
                return;
            }
            Identifier loadedAmmoId = GunData.loadedAmmoType(gun);
            if (GunData.ammo(gun) > 0 && loadedAmmoId != null
                    && !GunAmmoResolver.policy(definition, normalizedUnits).accepts(loadedAmmoId)) {
                PacketDistributor.sendToPlayer(player, new CommitModuleTreeResponsePayload(
                        payload.identityId(), payload.requestId(), original,
                        "empty the weapon before installing a caliber-conversion attachment", false));
                return;
            }
            var inventoryResult = RefitInventoryTransaction.apply(player, contentId,
                    definition.moduleTree().modules(), currentUnits, normalizedUnits);
            if (!inventoryResult.accepted()) {
                PacketDistributor.sendToPlayer(player, new CommitModuleTreeResponsePayload(
                        payload.identityId(), payload.requestId(), original,
                        inventoryResult.message(), false));
                return;
            }
            CompoundTag migratedStates = ModuleTreeEditor.migrateStates(GunData.statesTag(gun),
                    currentUnits, normalizedUnits);
            boolean magazineChanged = ModuleTreeEditor.slotModuleChanged(currentUnits, normalizedUnits, "magazine");
            int previousAmmo = contentGun.getGun().getAmmoLeft(gun);
            GunData.setModulesAndStatesTag(gun, normalizedModules, migratedStates);
            if (magazineChanged) {
                int newCapacity = contentGun.getGun().getAmmoCapacity(gun);
                contentGun.getGun().setAmmoLeft(gun,
                        GunPlayerModePolicy.ammoAfterMagazineChange(previousAmmo, newCapacity));
            }
            contentGun.getGun().notifyDataChanged(gun);
            if (!currentUnits.equals(normalizedUnits)) NeoForge.EVENT_BUS.post(
                    new AttachmentsChangedEvent(player, gun,
                            currentUnits.stream().map(m -> new InstalledModule(
                                    m.nodeId(), m.moduleId(), m.parentId(), m.slotName())).toList(),
                            normalizedUnits.stream().map(m -> new InstalledModule(
                                    m.nodeId(), m.moduleId(), m.parentId(), m.slotName())).toList()));
            PacketDistributor.sendToPlayer(player, new CommitModuleTreeResponsePayload(
                    payload.identityId(), payload.requestId(), GunData.copyData(gun), "", true));
        });
    }
}
