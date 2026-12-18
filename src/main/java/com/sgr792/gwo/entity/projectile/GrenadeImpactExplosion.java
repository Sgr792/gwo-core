package com.sgr792.gwo.entity.projectile;

import com.sgr792.gwo.content.AmmoDefinition;
import com.sgr792.gwo.GwoMod;
import com.sgr792.gwo.api.event.WeaponDamageEvent;
import com.sgr792.gwo.armor.ArmorPlateSystem;
import com.sgr792.gwo.network.ModPayloads;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import net.minecraft.network.protocol.game.ClientboundExplodePacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.ServerExplosion;
import net.minecraft.util.random.WeightedList;
import java.util.Optional;
import net.minecraft.world.level.EntityBasedExplosionDamageCalculator;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.EventHooks;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.level.ExplosionEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/** One combat hit per target; vanilla owns blast physics, protection and network effects. */
@EventBusSubscriber(modid = GwoMod.MOD_ID)
public final class GrenadeImpactExplosion {
    private GrenadeImpactExplosion() {}

    static void explode(BulletEntity projectile, AmmoDefinition.ExplosionSettings settings,
                        Entity hitPart, Entity directTarget, float directDamage) {
        if (!(projectile.level() instanceof ServerLevel level) || !settings.enabled()) return;
        if (settings.damage() == null) {
            legacyExplode(projectile, settings);
            return;
        }
        var damage = settings.damage();
        var source = new BlastSource(level.damageSources().explosion(projectile, projectile.getShooter()));
        float power = damage.radius() * .5F;
        var particles = new GrenadeBlastOptions(power);
        var interaction = !settings.damageBlocks() ? Explosion.BlockInteraction.KEEP
                : level.getGameRules().get(GameRules.TNT_EXPLOSION_DROP_DECAY)
                    ? Explosion.BlockInteraction.DESTROY_WITH_DECAY : Explosion.BlockInteraction.DESTROY;
        var explosion = new ConfiguredExplosion(level, projectile, source, power, interaction);
        if (EventHooks.onExplosionStart(level, explosion)) return;
        // Vanilla computes block effects, the modifiable victim list and knockback exactly once.
        // 26.4 now destroys blocks inside explode(). Finish health before that phase.
        explosion.beforeBlocks = () -> {
            var visited = Collections.newSetFromMap(new IdentityHashMap<Entity, Boolean>());
            for (Entity part : source.targets) {
                Entity target = part instanceof net.neoforged.neoforge.entity.PartEntity<?> child ? child.getParent() : part;
                if (!visited.add(target) || target == projectile || target.ignoreExplosion(explosion)) continue;
                Vec3 point = nearestPoint(target, explosion.center());
                double distance = point.distanceTo(explosion.center());
                boolean direct = target == directTarget;
                float blastDamage = damage.damageAt(distance, ServerExplosion.getSeenPercent(explosion.center(), target));
                float total = blastDamage + (direct ? directDamage * damage.directHitMultiplier() : 0);
                if (total > 0) applyDamage(projectile, source, target,
                        direct && hitPart != null ? hitPart : part, total, direct ? projectile.position() : point);
            }
        };
        int blocks = explosion.explode();
        for (ServerPlayer player : level.players()) {
            if (player.distanceToSqr(projectile.position()) < 4096) {
                player.connection.send(new ClientboundExplodePacket(explosion.center(), power, blocks,
                        Optional.of(particles), Optional.of(SoundEvents.GENERIC_EXPLODE), WeightedList.of()));
            }
        }
    }

    private static Vec3 nearestPoint(Entity target, Vec3 center) {
        var box = target.getBoundingBox();
        return new Vec3(Math.clamp(center.x, box.minX, box.maxX), Math.clamp(center.y, box.minY, box.maxY),
                Math.clamp(center.z, box.minZ, box.maxZ));
    }

    /** Keep the actual mutable list, so later listeners can remove or add victims. */
    @SubscribeEvent
    public static void captureTargets(ExplosionEvent.Detonate event) {
        if (event.getExplosion() instanceof ConfiguredExplosion blast)
            blast.source.targets = event.getAffectedEntities();
    }

    /** After shield, immunity, armor and magic checks, before absorption hearts/health. */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void absorbPlates(LivingDamageEvent.Pre event) {
        if (!(event.getSource() instanceof BlastSource source)
                || source.activeTarget != event.getEntity() || !(event.getEntity() instanceof ServerPlayer player)
                || event.getNewDamage() <= 0) return;
        source.absorption = ArmorPlateSystem.absorb(player, event.getNewDamage(), 0);
        event.setNewDamage(source.absorption.healthDamage());
        if (source.absorption.hitPlate()) ArmorPlateSystem.sync(player);
    }

    private static void applyDamage(BulletEntity projectile, BlastSource source, Entity target, Entity part,
                                    float damage, Vec3 point) {
        var owner = projectile.getShooter();
        var event = new WeaponDamageEvent.Pre(WeaponDamageEvent.Kind.EXPLOSION, owner, target,
                projectile.getSourceWeaponId(), projectile.getFireEventId(), point, false, damage);
        if (NeoForge.EVENT_BUS.post(event).isCanceled() || event.getDamage() <= 0) return;
        boolean aliveBefore = target.isAlive();
        LivingEntity living = target instanceof LivingEntity entity ? entity : null;
        float plates = target instanceof ServerPlayer player ? ArmorPlateSystem.points(player) : 0;
        boolean armored = plates > 0 || living != null && living.getArmorValue() > 0;
        int pieces = armorPieces(living);
        boolean hurt;
        source.activeTarget = target;
        source.absorption = null;
        try {
            hurt = part.hurtServer((ServerLevel) projectile.level(), source, event.getDamage());
        } finally {
            source.activeTarget = null;
        }
        boolean plateHit = source.absorption != null && source.absorption.hitPlate();
        if (!hurt && !plateHit) return;
        boolean killed = aliveBefore && living != null && (!living.isAlive() || living.isDeadOrDying());
        NeoForge.EVENT_BUS.post(new WeaponDamageEvent.Post(WeaponDamageEvent.Kind.EXPLOSION, owner, target,
                projectile.getSourceWeaponId(), projectile.getFireEventId(), point, false, event.getDamage(), killed));
        if (owner instanceof ServerPlayer player && target != owner) {
            boolean broken = armorPieces(living) < pieces || source.absorption != null && source.absorption.fullyDepleted();
            int feedback = ModPayloads.HitFeedbackPayload.classify(false, killed, armored, broken, false, false, false);
            PacketDistributor.sendToPlayer(player, new ModPayloads.HitFeedbackPayload(
                    projectile.getFireEventId(), target.getId(), feedback, point));
        }
    }

    private static int armorPieces(LivingEntity target) {
        if (target == null) return 0;
        int count = 0;
        for (var slot : net.minecraft.world.entity.EquipmentSlot.values())
            if (slot.isArmor() && !target.getItemBySlot(slot).isEmpty()) count++;
        return count;
    }

    private static final class BlastSource extends DamageSource {
        private List<Entity> targets = List.of();
        private Entity activeTarget;
        private ArmorPlateSystem.Absorption absorption;
        BlastSource(DamageSource original) { super(original.typeHolder(), original.getDirectEntity(), original.getEntity()); }
    }

    private static final class ConfiguredExplosion extends ServerExplosion {
        private Runnable beforeBlocks;
        private final BlastSource source;
        ConfiguredExplosion(ServerLevel level, BulletEntity projectile, BlastSource source, float power,
                            BlockInteraction interaction) {
            super(level, projectile, source, new EntityBasedExplosionDamageCalculator(projectile) {
                @Override public boolean shouldDamageEntity(Explosion blast, Entity target) { return false; }
            }, projectile.position(), power, false, interaction);
            this.source = source;
        }
    }

    public static void afterKnockback(ServerExplosion explosion) {
        if (explosion instanceof ConfiguredExplosion blast && blast.beforeBlocks != null) {
            Runnable callback = blast.beforeBlocks;
            blast.beforeBlocks = null;
            callback.run();
        }
    }

    /** Packs without the new fields retain their previous vanilla damage model. */
    private static void legacyExplode(BulletEntity projectile, AmmoDefinition.ExplosionSettings settings) {
        if (!(projectile.level() instanceof ServerLevel level) || !settings.enabled()) return;
        var before = new IdentityHashMap<LivingEntity, Float>();
        for (var target : level.getEntitiesOfClass(LivingEntity.class,
                projectile.getBoundingBox().inflate(settings.power() * 2.0D))) {
            before.put(target, target.getHealth() + target.getAbsorptionAmount());
        }
        var owner = projectile.getShooter();
        var particles = new GrenadeBlastOptions(settings.power());
        level.explode(projectile, level.damageSources().explosion(projectile, owner), null,
                projectile.getX(), projectile.getY(), projectile.getZ(), settings.power(), false,
                settings.damageBlocks() ? Level.ExplosionInteraction.TNT : Level.ExplosionInteraction.NONE,
                particles, particles, WeightedList.of(), SoundEvents.GENERIC_EXPLODE);
        if (owner instanceof ServerPlayer player) {
            before.forEach((target, health) -> {
                if (target == owner || target.getHealth() + target.getAbsorptionAmount() >= health) return;
                int feedback = ModPayloads.HitFeedbackPayload.classify(false,
                        !target.isAlive() || target.isDeadOrDying(), target.getArmorValue() > 0,
                        false, false, false, false);
                PacketDistributor.sendToPlayer(player, new ModPayloads.HitFeedbackPayload(
                        projectile.getFireEventId(), target.getId(), feedback, target.position()));
            });
        }
    }
}
