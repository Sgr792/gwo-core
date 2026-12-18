package com.sgr792.gwo.api.event;

import com.sgr792.gwo.item.GunData;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.Event;

/** Synchronous logical-server event on NeoForge.EVENT_BUS; never a client prediction. */
public abstract class WeaponEvent extends Event {
    private final ServerPlayer player;
    private final ItemStack weapon;
    private final Identifier weaponId;
    protected WeaponEvent(ServerPlayer player, ItemStack weapon) {
        this.player = player;
        this.weapon = weapon;
        this.weaponId = GunData.contentId(weapon);
    }
    public ServerPlayer getPlayer() { return player; }
    /** Live stack for integration-owned components (e.g. durability). Do not edit GWO internals. */
    public ItemStack getWeapon() { return weapon; }
    /** Captured at event construction, independent of later stack changes. */
    public @org.jetbrains.annotations.Nullable Identifier getWeaponId() { return weaponId; }
}
