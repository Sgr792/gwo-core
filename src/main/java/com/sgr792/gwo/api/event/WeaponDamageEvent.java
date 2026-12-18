package com.sgr792.gwo.api.event;

import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.Event;
import net.neoforged.bus.api.ICancellableEvent;
import org.jetbrains.annotations.Nullable;

/** Server-only weapon damage. Pre includes distance/body/exposure modifiers, before armor/plates. */
public abstract class WeaponDamageEvent extends Event {
    public enum Kind { BULLET, MELEE, EXPLOSION }
    private final Kind kind;
    private final Entity attacker;
    private final Entity target;
    private final Identifier weaponId;
    private final long shotId;
    private final Vec3 position;
    private final boolean headshot;
    private float damage;
    protected WeaponDamageEvent(Kind kind, @Nullable Entity attacker, Entity target,
                                @Nullable Identifier weaponId, long shotId, Vec3 position,
                                boolean headshot, float damage) {
        this.kind = kind; this.attacker = attacker; this.target = target; this.weaponId = weaponId;
        this.shotId = shotId; this.position = position; this.headshot = headshot;
        assignDamage(damage);
    }
    public Kind getKind() { return kind; }
    public @Nullable Entity getAttacker() { return attacker; }
    public Entity getTarget() { return target; }
    public @Nullable Identifier getWeaponId() { return weaponId; }
    public long getShotId() { return shotId; }
    public Vec3 getPosition() { return position; }
    public boolean isHeadshot() { return headshot; }
    /** Requested damage before armor. Post does not claim this equals health lost. */
    public float getDamage() { return damage; }
    protected final void assignDamage(float amount) {
        if (!Float.isFinite(amount) || amount < 0) throw new IllegalArgumentException("damage must be finite and nonnegative");
        damage = amount;
    }
    public static final class Pre extends WeaponDamageEvent implements ICancellableEvent {
        public Pre(Kind kind, Entity attacker, Entity target, Identifier weaponId, long shotId,
                   Vec3 position, boolean headshot, float damage) {
            super(kind, attacker, target, weaponId, shotId, position, headshot, damage);
        }
        public void setDamage(float damage) { assignDamage(damage); }
    }
    /** Posted only when hurt/plate absorption succeeds. Includes kills, with isKilled() true. */
    public static final class Post extends WeaponDamageEvent {
        private final boolean killed;
        public Post(Kind kind, Entity attacker, Entity target, Identifier weaponId, long shotId,
                    Vec3 position, boolean headshot, float damage, boolean killed) {
            super(kind, attacker, target, weaponId, shotId, position, headshot, damage);
            this.killed = killed;
        }
        public boolean isKilled() { return killed; }
    }
}
