package com.sgr792.gwo.api.event;

import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.ICancellableEvent;

/** Actual inventory transaction, not reload animation start/end. Per-round weapons post per insertion. */
public abstract class GunReloadEvent extends WeaponEvent {
    private final int ammoBefore;
    private final Identifier ammoId;
    private final boolean perRound;
    protected GunReloadEvent(ServerPlayer p, ItemStack w, int before, Identifier ammoId, boolean perRound) {
        super(p, w); this.ammoBefore = before; this.ammoId = ammoId; this.perRound = perRound;
    }
    public int getAmmoBefore() { return ammoBefore; }
    public Identifier getAmmoId() { return ammoId; }
    public boolean isPerRound() { return perRound; }
    public static final class Pre extends GunReloadEvent implements ICancellableEvent {
        public Pre(ServerPlayer p, ItemStack w, int before, Identifier ammoId, boolean perRound) {
            super(p, w, before, ammoId, perRound);
        }
    }
    public static final class Post extends GunReloadEvent {
        private final int ammoAfter;
        public Post(ServerPlayer p, ItemStack w, int before, Identifier ammoId, boolean perRound, int after) {
            super(p, w, before, ammoId, perRound); ammoAfter = after;
        }
        public int getAmmoAfter() { return ammoAfter; }
    }
}
