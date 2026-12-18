package com.sgr792.gwo.api;

import com.sgr792.gwo.GwoMod;
import com.sgr792.gwo.content.*;
import com.sgr792.gwo.item.ContentWeaponItem;
import com.sgr792.gwo.item.GunData;
import com.sgr792.gwo.modular.ModuleTree;
import com.sgr792.gwo.modular.GunAmmoResolver;
import java.util.List;
import java.util.Optional;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

/** Supported integration facade. Returned data is detached from internal content definitions. */
@org.jetbrains.annotations.ApiStatus.Experimental
public final class GwoApi {
    public static final int API_VERSION = 1;
    private GwoApi() {}

    public enum WeaponKind { FIREARM, MELEE }
    public enum FiringMode { SEMI, BURST, AUTO, CHARGE }

    public record WeaponInfo(Identifier id, String name, WeaponKind kind,
                             int magazineSize, float baseDamage, double range,
                             int projectilesPerShot, int shotCooldownMs, List<FiringMode> fireModes) {
        public WeaponInfo { fireModes = List.copyOf(fireModes); }
    }
    public record AmmoInfo(Identifier id, String name, Identifier family,
                           int maxStackSize, int roundsPerItem, float damageMultiplier,
                           float velocityMultiplier, float armorPenetration) {}
    /** Module IDs are local to sourceWeaponId; id is the shared inventory attachment ID. */
    public record AttachmentInfo(String id, Identifier sourceWeaponId, String moduleId,
                                 String name, String slot, String type, boolean defaultInstalled) {}
    public record InstalledModule(String nodeId, String moduleId, String parentNodeId, String slot) {}
    public record WeaponState(Identifier id, String instanceId, WeaponKind kind,
                              int ammo, int capacity, FiringMode fireMode, Identifier loadedAmmo,
                              boolean chamberLoaded, boolean cycleRequired, List<InstalledModule> modules) {
        public WeaponState { modules = List.copyOf(modules); }
    }
    /** Resolved flight constants, using Minecraft's 20 ticks/second integration units. */
    public record Ballistics(float damage, double velocityPerTick, double gravityPerTick,
                             double airRetentionPerTick, double waterRetentionPerTick,
                             int maxLifeTicks, double maxDistance, float armorPenetration,
                             float headshotMultiplier, int maxEntityHits) {}

    public static List<Identifier> weapons() {
        return WeaponContentRegistry.ids().stream().sorted().toList();
    }
    public static List<Identifier> ammunition() {
        return AmmoContentRegistry.definitions().keySet().stream().sorted().toList();
    }
    /** Includes hidden/default modules; candidates still need normal installation validation. */
    public static List<AttachmentInfo> attachments() {
        var unique = new java.util.TreeMap<String, AttachmentInfo>();
        for (var weapon : weapons()) for (var attachment : attachments(weapon)) {
            unique.putIfAbsent(attachment.id(), attachment);
        }
        return List.copyOf(unique.values());
    }
    public static Optional<WeaponInfo> weapon(Identifier id) {
        if (id == null) return Optional.empty();
        var d = WeaponContentRegistry.get(id);
        return d == null ? Optional.empty() : Optional.of(new WeaponInfo(id, d.displayName().getString(),
                kind(d), d.magazineSize(), d.isMeleeWeapon() ? d.melee().damage() : d.damage(),
                d.isMeleeWeapon() ? d.melee().range() : d.range(), d.projectilesPerShot(),
                d.shotCooldownMs(), d.fireModes().stream().map(m -> FiringMode.valueOf(m.name())).toList()));
    }
    public static Optional<AmmoInfo> ammo(Identifier id) {
        if (id == null) return Optional.empty();
        var d = AmmoContentRegistry.get(id);
        return d == null ? Optional.empty() : Optional.of(new AmmoInfo(id, d.displayName().getString(),
                d.family(), d.maxStackSize(), d.roundsPerItem(), d.damageMultiplier(),
                d.velocityMultiplier(), d.armorPenetration()));
    }
    public static List<AttachmentInfo> attachments(Identifier weaponId) {
        var d = weaponId == null ? null : WeaponContentRegistry.get(weaponId);
        if (d == null || d.moduleTree() == null) return List.of();
        return d.moduleTree().modules().values().stream().filter(m -> !m.embedded())
                .sorted(java.util.Comparator.comparing(GunDefinition.ModuleDefinition::id))
                .map(m -> new AttachmentInfo(CreativeContentIndex.globalAttachmentId(weaponId, m),
                        weaponId, m.id(), m.displayName(), m.slot(), m.type(), m.defaultInstalled())).toList();
    }
    /** Validates both the item type and the loaded definition; NBT alone never identifies a weapon. */
    public static Optional<Identifier> weaponId(ItemStack stack) {
        if (stack == null || stack.isEmpty() || !(stack.getItem() instanceof ContentWeaponItem)) return Optional.empty();
        var id = GunData.contentId(stack);
        var d = id == null ? null : WeaponContentRegistry.get(id);
        if (d == null || d.isMeleeWeapon() != (stack.getItem() instanceof com.sgr792.gwo.item.ContentMeleeItem)) {
            return Optional.empty();
        }
        return Optional.of(id);
    }
    public static Optional<Identifier> ammoId(ItemStack stack) {
        if (stack == null || stack.isEmpty() || !stack.is(GwoMod.AMMO.get())) return Optional.empty();
        var id = GunData.contentId(stack);
        return ammo(id).map(AmmoInfo::id);
    }
    public static Optional<String> attachmentId(ItemStack stack) {
        if (stack == null || stack.isEmpty() || !stack.is(GwoMod.ATTACHMENT.get())) return Optional.empty();
        String id = GunData.attachmentId(stack);
        return id.isBlank() ? Optional.empty() : Optional.of(id);
    }
    public static Optional<WeaponState> state(ItemStack stack) {
        return weaponId(stack).map(id -> {
            // Query a copy: legacy module repair and property calculation must not mutate the caller's stack.
            ItemStack copy = stack.copy();
            var d = WeaponContentRegistry.get(id);
            List<InstalledModule> modules = ModuleTree.read(GunData.modulesTag(copy)).stream()
                    .map(m -> new InstalledModule(m.nodeId(), m.moduleId(), m.parentId(), m.slotName())).toList();
            return new WeaponState(id, GunData.identityId(copy), kind(d), GunData.ammo(copy),
                    GunData.capacity(copy), FiringMode.valueOf(GunData.mode(copy).name()),
                    GunData.loadedAmmoType(copy), GunData.chamberLoaded(copy), GunData.cycleRequired(copy), modules);
        });
    }
    /** Includes installed caliber-conversion modules. Unknown/non-firearm stacks return an empty list. */
    public static List<Identifier> compatibleAmmo(ItemStack stack) {
        return weaponId(stack).filter(id -> WeaponContentRegistry.firearm(id) != null)
                .map(id -> GunAmmoResolver.compatibleAmmo(stack.copy(), WeaponContentRegistry.get(id)))
                .orElseGet(List::of);
    }
    public static Optional<Ballistics> ballistics(ItemStack stack, float charge) {
        if (!Float.isFinite(charge) || charge < 0 || charge > 1) throw new IllegalArgumentException("charge must be in [0, 1]");
        return weaponId(stack).filter(id -> WeaponContentRegistry.firearm(id) != null).map(id -> {
            ItemStack copy = stack.copy();
            var gun = (com.sgr792.gwo.item.ContentGunItem) copy.getItem();
            var p = gun.getModule().resolveBallistics(copy, WeaponContentRegistry.get(id), charge);
            return new Ballistics(p.damage(), p.muzzleVelocityPerTick(), p.gravityPerTick(),
                    p.airVelocityRetention(), p.waterVelocityRetention(), p.maxLifeTicks(), p.maxDistance(),
                    p.armorPenetration(), p.headshotMultiplier(), p.maxEntityHits());
        });
    }
    /** New, empty weapon with default modules and a unique identity. Unknown ID returns EMPTY. */
    public static ItemStack createWeapon(Identifier id) {
        var d = id == null ? null : WeaponContentRegistry.get(id);
        if (d == null) return ItemStack.EMPTY;
        ItemStack stack = GwoMod.weaponStack(id);
        GunData.initialize(stack, id, d);
        return stack;
    }
    /** Creates ammunition items, not rounds. Rejects counts exceeding the content's stack limit. */
    public static ItemStack createAmmo(Identifier id, int count) {
        if (count < 1) throw new IllegalArgumentException("count must be positive");
        var d = id == null ? null : AmmoContentRegistry.get(id);
        if (d == null) return ItemStack.EMPTY;
        if (count > d.maxStackSize()) throw new IllegalArgumentException("count exceeds ammunition stack limit");
        ItemStack stack = new ItemStack(GwoMod.AMMO.get(), count);
        GunData.initializeContentItem(stack, id, d.displayName().getString(), d.modelData());
        stack.set(net.minecraft.core.component.DataComponents.MAX_STACK_SIZE, d.maxStackSize());
        return stack;
    }
    /** Creates one attachment using an explicit gun/module pair, including hidden definitions. */
    public static ItemStack createAttachment(Identifier weaponId, String moduleId) {
        var d = weaponId == null ? null : WeaponContentRegistry.get(weaponId);
        var m = d == null || d.moduleTree() == null || moduleId == null ? null : d.moduleTree().modules().get(moduleId);
        if (m == null || m.embedded()) return ItemStack.EMPTY;
        ItemStack stack = GwoMod.ATTACHMENT.get().getDefaultInstance();
        GunData.initializeAttachmentItem(stack, weaponId, m);
        return stack;
    }
    /** Shared inventory ID lookup; deterministic representative chosen by sorted weapon/module IDs. */
    public static ItemStack createAttachment(String attachmentId) {
        if (attachmentId == null) return ItemStack.EMPTY;
        for (var id : weapons()) for (var m : attachments(id)) {
            if (m.id().equalsIgnoreCase(attachmentId)) return createAttachment(id, m.moduleId());
        }
        return ItemStack.EMPTY;
    }
    /** Gives a copy and drops overflow. Create a fresh weapon for each grant to preserve unique identities. */
    public static void give(ServerPlayer player, ItemStack stack) {
        if (player == null || player.level().getServer() == null || !player.level().getServer().isSameThread()) {
            throw new IllegalStateException("give requires a player on the server thread");
        }
        if (stack == null || stack.isEmpty()) return;
        ItemStack remaining = stack.copy();
        player.getInventory().add(remaining);
        if (!remaining.isEmpty()) player.drop(remaining, false, net.minecraft.util.Prediction.SERVER_ONLY);
        player.getInventory().setChanged();
        player.inventoryMenu.broadcastChanges();
    }
    private static WeaponKind kind(GunDefinition d) { return d.isMeleeWeapon() ? WeaponKind.MELEE : WeaponKind.FIREARM; }
}
