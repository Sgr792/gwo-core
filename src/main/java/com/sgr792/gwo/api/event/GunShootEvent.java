package com.sgr792.gwo.api.event;

import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.ICancellableEvent;

/** One event pair per shot/cartridge, not per pellet. Burst rounds each have their own pair. */
public abstract class GunShootEvent extends WeaponEvent {
    private final long shotId;
    private final Identifier ammoId;
    private final int ammoBefore;
    private final boolean aiming;
    private final float charge;
    protected GunShootEvent(ServerPlayer player, ItemStack weapon, long shotId,
                            Identifier ammoId, int ammoBefore, boolean aiming, float charge) {
        super(player, weapon);
        this.shotId = shotId; this.ammoId = ammoId; this.ammoBefore = ammoBefore;
        this.aiming = aiming; this.charge = charge;
    }
    /** Correlation with bullet impacts; zero may be used by internal direct callers. */
    public long getShotId() { return shotId; }
    public @org.jetbrains.annotations.Nullable Identifier getAmmoId() { return ammoId; }
    public int getAmmoBefore() { return ammoBefore; }
    public boolean isAiming() { return aiming; }
    public float getCharge() { return charge; }
    /** After eligibility checks, before projectiles/ammunition/cooldown commit. Cancel to veto. */
    public static final class Pre extends GunShootEvent implements ICancellableEvent {
        public Pre(ServerPlayer player, ItemStack weapon, long shotId, Identifier ammoId,
                   int ammoBefore, boolean aiming, float charge) {
            super(player, weapon, shotId, ammoId, ammoBefore, aiming, charge);
        }
    }
    /** Successful committed shot. Use this event for durability; Pre is only an attempt. */
    public static final class Post extends GunShootEvent {
        private final int ammoAfter;
        private final int projectileCount;
        public Post(ServerPlayer player, ItemStack weapon, long shotId, Identifier ammoId,
                    int ammoBefore, boolean aiming, float charge, int ammoAfter, int projectileCount) {
            super(player, weapon, shotId, ammoId, ammoBefore, aiming, charge);
            this.ammoAfter = ammoAfter; this.projectileCount = projectileCount;
        }
        public int getAmmoAfter() { return ammoAfter; }
        public int getProjectileCount() { return projectileCount; }
    }
}
