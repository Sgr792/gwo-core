package com.sgr792.gwo.entity.projectile;

import com.sgr792.gwo.entity.ModDamageTypes;
import com.sgr792.gwo.api.event.WeaponDamageEvent;
import com.sgr792.gwo.network.ModPayloads;
import com.sgr792.gwo.armor.ArmorPlateSystem;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import com.sgr792.gwo.entity.target.MovingTargetCart;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.network.protocol.game.ClientboundTakeItemEntityPacket;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerEntity;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.CombatRules;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Enderman;
import net.minecraft.world.entity.player.Player;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BellBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.sounds.BlockSoundSets;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.neoforge.entity.PartEntity;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.NotNull;
import org.joml.Vector3f;

/**
 * A server-authoritative kinetic projectile. The client receives only the immutable initial
 * ballistic state and runs the same deterministic integrator for rendering; collision, damage,
 * impact effects and removal remain authoritative on the server.
 */
public class BulletEntity extends Entity {
    public static final EntityDataAccessor<org.joml.Vector3fc> EXACT_VELOCITY =
            SynchedEntityData.defineId(BulletEntity.class, EntityDataSerializers.VECTOR3);
    private static final EntityDataAccessor<Float> GRAVITY_PER_TICK =
            SynchedEntityData.defineId(BulletEntity.class, EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Float> AIR_VELOCITY_RETENTION =
            SynchedEntityData.defineId(BulletEntity.class, EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Float> WATER_VELOCITY_RETENTION =
            SynchedEntityData.defineId(BulletEntity.class, EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Boolean> TRACER_VISIBLE =
            SynchedEntityData.defineId(BulletEntity.class, EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Long> FIRE_EVENT_ID =
            SynchedEntityData.defineId(BulletEntity.class, EntityDataSerializers.LONG);
    private static final EntityDataAccessor<String> AMMO_ID =
            SynchedEntityData.defineId(BulletEntity.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<Float> TRACER_SIZE_MULTIPLIER =
            SynchedEntityData.defineId(BulletEntity.class, EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Float> TRACER_LENGTH_MULTIPLIER =
            SynchedEntityData.defineId(BulletEntity.class, EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Integer> TRACER_COLOR =
            SynchedEntityData.defineId(BulletEntity.class, EntityDataSerializers.INT);

    private static final EntityDataAccessor<BlockPos> EMBEDDED_BLOCK =
            SynchedEntityData.defineId(BulletEntity.class, EntityDataSerializers.BLOCK_POS);
    private static final EntityDataAccessor<org.joml.Vector3fc> EMBEDDED_OFFSET =
            SynchedEntityData.defineId(BulletEntity.class, EntityDataSerializers.VECTOR3);
    private static final EntityDataAccessor<org.joml.Vector3fc> EMBEDDED_DIRECTION =
            SynchedEntityData.defineId(BulletEntity.class, EntityDataSerializers.VECTOR3);
    private static final EntityDataAccessor<Boolean> EMBEDDED =
            SynchedEntityData.defineId(BulletEntity.class, EntityDataSerializers.BOOLEAN);
    private ItemStack recoverableAmmo = ItemStack.EMPTY;
    private boolean creativeOnlyPickup;
    private int embeddedPickupDelay;
    private int embeddedTicksRemaining;

    // Entity.hurt used to reject damage by default for non-living entities.
    @Override public boolean hurtServer(net.minecraft.server.level.ServerLevel level,
            net.minecraft.world.damagesource.DamageSource source, float amount) {
        return false;
    }

    @Override
    public void playerTouch(@NotNull Player player) {
        if (level().isClientSide() || isRemoved() || !isEmbedded() || embeddedPickupDelay > 0
                || player.isSpectator() || recoverableAmmo.isEmpty()) return;
        if (creativeOnlyPickup) {
            if (!player.isCreative()) return;
        } else {
            if (!player.getInventory().add(recoverableAmmo.copy())) return;
        }
        recoverableAmmo = ItemStack.EMPTY;
        // LivingEntity.take filters out custom projectiles. Send its vanilla packet
        // directly: the client owns both ItemPickupParticle and the pickup sound.
        ((ServerLevel) level()).getChunkSource().sendToTrackingPlayers(this,
                new ClientboundTakeItemEntityPacket(getId(), player.getId(), 1));
        discard();
    }

    private void releaseRecoverableAmmo() {
        if (!creativeOnlyPickup && !recoverableAmmo.isEmpty()) {
            // Place the drop behind the embedded tip, outside the supporting block.
            var direction = getEntityData().get(EMBEDDED_DIRECTION);
            setPos(embeddedPosition().subtract(new Vec3(direction).scale(0.1D)));
            if (level() instanceof ServerLevel server) spawnAtLocation(server, recoverableAmmo.copy());
            recoverableAmmo = ItemStack.EMPTY;
        }
        discard();
    }
    private BlockState embeddedBlockState;

    public boolean isEmbedded() { return getEntityData().get(EMBEDDED); }
    public Vec3 embeddedPosition() {
        var offset = getEntityData().get(EMBEDDED_OFFSET);
        return Vec3.atLowerCornerOf(getEntityData().get(EMBEDDED_BLOCK)).add(offset.x(), offset.y(), offset.z());
    }
    public Vec3 renderDirection() {
        return isEmbedded() ? new Vec3(getEntityData().get(EMBEDDED_DIRECTION)) : getDeltaMovement();
    }
    private void snapToEmbeddedPosition() {
        setPos(embeddedPosition());
        xo = getX(); yo = getY(); zo = getZ();
        xOld = getX(); yOld = getY(); zOld = getZ();
        setDeltaMovement(Vec3.ZERO);
    }
    private boolean embedInBlock(BlockHitResult hit) {
        var ammo = com.sgr792.gwo.content.AmmoContentRegistry.get(getAmmoId());
        if (ammo == null || ammo.ballistics().blockStickTicks() == 0) return false;
        embeddedTicksRemaining = ammo.ballistics().blockStickTicks();
        embeddedPickupDelay = 5;
        embeddedBlockState = level().getBlockState(hit.getBlockPos());
        Vec3 direction = getDeltaMovement().normalize();
        Vec3 tip = hit.getLocation().add(direction.scale(0.035D));
        getEntityData().set(EMBEDDED_BLOCK, hit.getBlockPos());
        getEntityData().set(EMBEDDED_OFFSET, tip.subtract(Vec3.atLowerCornerOf(hit.getBlockPos())).toVector3f());
        getEntityData().set(EMBEDDED_DIRECTION, direction.toVector3f());
        getEntityData().set(TRACER_VISIBLE, false);
        getEntityData().set(EMBEDDED, true);
        snapToEmbeddedPosition();
        return true;
    }

    private int shooterId;
    private LivingEntity shooter;
    private ResolvedBallisticProfile profile;
    private com.sgr792.gwo.content.AmmoDefinition.ExplosionSettings impactExplosion =
            com.sgr792.gwo.content.AmmoDefinition.ExplosionSettings.NONE;
    private int energyImpactColor;
    public void setEnergyImpactColor(int color) { this.energyImpactColor = color; }
    private void emitEnergyImpact(Vec3 location) {
        if (energyImpactColor != 0 && level() instanceof ServerLevel server) {
            PacketDistributor.sendToPlayersTrackingChunk(server, net.minecraft.world.level.ChunkPos.containing(
                    BlockPos.containing(location)), new ModPayloads.EnergyImpactPayload(location, energyImpactColor));
        }
    }
    private float currentDamage = 6.0F;
    private int remainingEntityHits = 1;
    private double traveledDistance;
    private Vec3 launchPosition;
    private final Set<Integer> hitEntityIds = new HashSet<>();
    private Vec3 firstPersonRenderOffset;
    private Vec3 firstPersonShotOrigin;
    private Vec3 firstPersonGunDirection;
    private Vec3 thirdPersonMuzzleOrigin;
    private Vec3 thirdPersonGunDirection;

    public BulletEntity(EntityType<? extends BulletEntity> type, Level level) {
        super(type, level);
    }

    public void configure(LivingEntity shooter, ResolvedBallisticProfile profile,
                          Vec3 direction, boolean tracerVisible, long fireEventId,
                          Identifier ammoId, float tracerLengthMultiplier,
                          float tracerSizeMultiplier, int tracerColor) {
        setShooter(shooter);
        var ammunition = com.sgr792.gwo.content.AmmoContentRegistry.get(ammoId);
        impactExplosion = ammunition == null
                ? com.sgr792.gwo.content.AmmoDefinition.ExplosionSettings.NONE
                : ammunition.ballistics().explosion();
        creativeOnlyPickup = shooter instanceof Player player && player.isCreative();
        if (ammunition != null && ammunition.ballistics().recoverable()
                && ammunition.ballistics().blockStickTicks() > 0 && ammunition.roundsPerItem() == 1) {
            recoverableAmmo = new ItemStack(com.sgr792.gwo.GwoMod.AMMO.get(), 1);
            com.sgr792.gwo.item.GunData.initializeContentItem(recoverableAmmo, ammoId,
                    ammunition.displayName().getString(), ammunition.modelData());
        }
        this.profile = profile;
        this.currentDamage = profile.damage();
        this.remainingEntityHits = profile.maxEntityHits();
        Vec3 normalized = direction == null || direction.lengthSqr() < 1.0E-12D
                ? new Vec3(0.0D, 0.0D, 1.0D) : direction.normalize();
        Vec3 initialVelocity = normalized.scale(profile.muzzleVelocityPerTick());
        super.setDeltaMovement(initialVelocity);
        getEntityData().set(EXACT_VELOCITY, initialVelocity.toVector3f());
        getEntityData().set(GRAVITY_PER_TICK, (float) profile.gravityPerTick());
        getEntityData().set(AIR_VELOCITY_RETENTION, (float) profile.airVelocityRetention());
        getEntityData().set(WATER_VELOCITY_RETENTION, (float) profile.waterVelocityRetention());
        getEntityData().set(TRACER_VISIBLE, tracerVisible);
        getEntityData().set(FIRE_EVENT_ID, fireEventId);
        getEntityData().set(AMMO_ID, ammoId == null ? "" : ammoId.toString());
        getEntityData().set(TRACER_LENGTH_MULTIPLIER, Math.max(0.0F, tracerLengthMultiplier));
        getEntityData().set(TRACER_SIZE_MULTIPLIER, Math.max(0.01F, tracerSizeMultiplier));
        getEntityData().set(TRACER_COLOR, tracerColor);
    }

    public void setShooter(LivingEntity shooter) {
        this.shooter = shooter;
        this.shooterId = shooter == null ? 0 : shooter.getId();
    }

    public LivingEntity getShooter() {
        resolveShooter();
        return shooter;
    }

    public int getShooterId() {
        return shooterId;
    }

    public boolean isTracerVisible() {
        return getEntityData().get(TRACER_VISIBLE);
    }

    public long getFireEventId() {
        return getEntityData().get(FIRE_EVENT_ID);
    }

    // Captured on launch so switching weapons cannot change attribution of a bullet in flight.
    private Identifier sourceWeaponId;

    public void setSourceWeaponId(Identifier id) { sourceWeaponId = id; }
    public Identifier getSourceWeaponId() { return sourceWeaponId; }

    public Identifier getAmmoId() {
        String value = getEntityData().get(AMMO_ID);
        return value.isBlank() ? null : Identifier.tryParse(value);
    }

    public float getTracerSizeMultiplier() {
        return getEntityData().get(TRACER_SIZE_MULTIPLIER);
    }

    public float getTracerLengthMultiplier() {
        return getEntityData().get(TRACER_LENGTH_MULTIPLIER);
    }

    public int getTracerColor() {
        return getEntityData().get(TRACER_COLOR);
    }

    /** Client-only frozen world-space offset from the eye ballistic origin to the shot muzzle. */
    public Vec3 getFirstPersonRenderOffset() {
        return firstPersonRenderOffset;
    }

    public void setFirstPersonRenderOffset(Vec3 offset) {
        firstPersonRenderOffset = offset;
    }

    public Vec3 getFirstPersonShotOrigin() {
        return firstPersonShotOrigin;
    }

    public void setFirstPersonShotOrigin(Vec3 origin) {
        firstPersonShotOrigin = origin;
    }

    public Vec3 getFirstPersonGunDirection() {
        return firstPersonGunDirection;
    }

    public void setFirstPersonGunDirection(Vec3 direction) {
        firstPersonGunDirection = direction == null || direction.lengthSqr() < 1.0E-12D
                ? null : direction.normalize();
    }

    public Vec3 getThirdPersonMuzzleOrigin() {
        return thirdPersonMuzzleOrigin;
    }

    public void setThirdPersonMuzzleOrigin(Vec3 origin) {
        thirdPersonMuzzleOrigin = origin;
    }

    public Vec3 getThirdPersonGunDirection() {
        return thirdPersonGunDirection;
    }

    public void setThirdPersonGunDirection(Vec3 direction) {
        thirdPersonGunDirection = direction == null || direction.lengthSqr() < 1.0E-12D
                ? null : direction.normalize();
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.@NotNull Builder builder) {
        builder.define(EMBEDDED_BLOCK, BlockPos.ZERO);
        builder.define(EMBEDDED_OFFSET, new Vector3f());
        builder.define(EMBEDDED_DIRECTION, new Vector3f(0, 0, 1));
        builder.define(EMBEDDED, false);
        builder.define(EXACT_VELOCITY, new Vector3f());
        builder.define(GRAVITY_PER_TICK, 0.0F);
        builder.define(AIR_VELOCITY_RETENTION, 1.0F);
        builder.define(WATER_VELOCITY_RETENTION, 1.0F);
        builder.define(TRACER_VISIBLE, true);
        builder.define(FIRE_EVENT_ID, 0L);
        builder.define(AMMO_ID, "");
        builder.define(TRACER_LENGTH_MULTIPLIER, 1.0F);
        builder.define(TRACER_SIZE_MULTIPLIER, 1.0F);
        builder.define(TRACER_COLOR, 0xFFFFEBA0);
    }

    @Override
    public void onSyncedDataUpdated(@NotNull EntityDataAccessor<?> key) {
        super.onSyncedDataUpdated(key);
        if (level().isClientSide() && isEmbedded()) {
            snapToEmbeddedPosition();
            return;
        }
        if (EXACT_VELOCITY.equals(key) && level().isClientSide()) {
            var velocity = getEntityData().get(EXACT_VELOCITY);
            super.setDeltaMovement(new Vec3(velocity.x(), velocity.y(), velocity.z()));
        }
    }

    @Override
    public void tick() {
        super.tick();
        if (isEmbedded()) {
            snapToEmbeddedPosition();
            if (!level().isClientSide()) {
                if (embeddedPickupDelay > 0) embeddedPickupDelay--;
                if (--embeddedTicksRemaining <= 0) discard();
                else if (level().getBlockState(getEntityData().get(EMBEDDED_BLOCK)) != embeddedBlockState)
                    releaseRecoverableAmmo();
            }
            return;
        }
        if (level().isClientSide()) {
            tickClientSimulation();
            return;
        }
        resolveShooter();
        if (profile == null) {
            discard();
            return;
        }
        boolean recoverable = !recoverableAmmo.isEmpty();
        if (ProjectileFlightLifetime.expired(tickCount, traveledDistance, profile.maxLifeTicks(), profile.maxDistance(), recoverable)) {
            discard();
            return;
        }

        if (launchPosition == null) launchPosition = position();
        Vec3 start = position();
        Vec3 velocity = getDeltaMovement();
        if (!recoverable && velocity.lengthSqr() < 1.0E-12D) {
            discard();
            return;
        }
        Vec3 end = start.add(velocity);
        BlockHitResult blockHit = clipBlocks(start, end);
        Vec3 entityCheckEnd = blockHit.getType() == HitResult.Type.MISS ? end : blockHit.getLocation();
        EntityImpact entityImpact = closestEntityImpact(start, entityCheckEnd, velocity);
        if (entityImpact != null) {
            if (detonate(entityImpact.location(), entityImpact.hitPart(), entityImpact.damageTarget())) return;
            onHitEntity(entityImpact, start, velocity);
            return;
        }
        if (blockHit.getType() != HitResult.Type.MISS) {
            traveledDistance += start.distanceTo(blockHit.getLocation());
            // Keep the blast center outside the surface, so its own hit block does not
            // occlude nearby targets. Collision and detonation only run on the server.
            if (detonate(blockHit.getLocation().add(
                    Vec3.atLowerCornerOf(blockHit.getDirection().getUnitVec3i()).scale(0.025D)))) return;
            onHitBlock(blockHit);
            return;
        }

        traveledDistance += velocity.length();
        setPos(end);
        setDeltaMovement(velocityAfterTick(velocity, isInWaterAt(end)));
    }

    private boolean detonate(Vec3 location) {
        return detonate(location, null, null);
    }

    private boolean detonate(Vec3 location, Entity hitPart, Entity directTarget) {
        if (!impactExplosion.enabled()) return false;
        if (!isRemoved()) {
            setPos(location);
            GrenadeImpactExplosion.explode(this, impactExplosion, hitPart, directTarget,
                    directTarget == null ? 0 : currentDamage);
            discard();
        }
        return true;
    }

    private void tickClientSimulation() {
        Vec3 velocity = getDeltaMovement();
        var ammunition = com.sgr792.gwo.content.AmmoContentRegistry.get(getAmmoId());
        boolean recoverable = ammunition != null && ammunition.ballistics().recoverable();
        if (!recoverable && velocity.lengthSqr() < 1.0E-12D) {
            var exact = getEntityData().get(EXACT_VELOCITY);
            velocity = new Vec3(exact.x(), exact.y(), exact.z());
        }
        Vec3 end = position().add(velocity);
        setPos(end);
        boolean inWater = isInWaterAt(end);
        setDeltaMovement(clientVelocityAfterTick(velocity, inWater));
        if (inWater) {
            if (recoverable) {
                // Match AbstractArrow's four bubbles at the trailing quarter-step.
                // Client-only: no extra particle packets or duplicate server emission.
                Vec3 bubble = end.subtract(velocity.scale(0.25D));
                for (int i = 0; i < 4; i++) {
                    level().addParticle(ParticleTypes.BUBBLE, bubble.x, bubble.y, bubble.z,
                            velocity.x, velocity.y, velocity.z);
                }
            }
        }
    }

    private BlockHitResult clipBlocks(Vec3 start, Vec3 end) {
        return level().clip(new ClipContext(
                start, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, this) {
            @Override
            public @NotNull VoxelShape getBlockShape(@NotNull BlockState state, @NotNull BlockGetter level,
                                                     @NotNull BlockPos pos) {
                if (state.is(BlockTags.LEAVES)) return Shapes.empty();
                return super.getBlockShape(state, level, pos);
            }
        });
    }

    private EntityImpact closestEntityImpact(Vec3 start, Vec3 end, Vec3 velocity) {
        AABB search = getBoundingBox().expandTowards(velocity)
                .inflate(Math.max(profile.hitboxInflation(), 0.9D));
        List<EntityImpact> impacts = new ArrayList<>();
        for (Entity hitPart : level().getEntities(this, search, this::canHitEntity)) {
            Entity damageTarget = damageTarget(hitPart);
            if (damageTarget == shooter || hitEntityIds.contains(damageTarget.getId())) continue;
            if (damageTarget instanceof Player player) {
                Optional<PlayerBodyHitboxResolver.Hit> playerHit = PlayerBodyHitboxResolver.intersect(
                        player, start, end, profile.hitboxInflation());
                if (playerHit.isEmpty()) continue;
                PlayerBodyHitboxResolver.Hit resolved = playerHit.get();
                impacts.add(new EntityImpact(hitPart, damageTarget, resolved.location(),
                        start.distanceToSqr(resolved.location()), resolved.part()));
                continue;
            }
            if (damageTarget instanceof com.sgr792.gwo.entity.target.TrainingDummy dummy) {
                dummy.clipPlate(start, end, profile.hitboxInflation()).ifPresent(hit -> impacts.add(new EntityImpact(
                        hitPart, dummy, hit, start.distanceToSqr(hit), PlayerBodyHitboxResolver.BodyPart.BODY)));
                continue;
            }
            if (damageTarget instanceof MovingTargetCart cart) {
                cart.clipTarget(start, end).ifPresent(hit -> impacts.add(new EntityImpact(hitPart, cart, hit,
                        start.distanceToSqr(hit), PlayerBodyHitboxResolver.BodyPart.BODY)));
                continue;
            }
            AABB targetBox = hitPart.getBoundingBox().inflate(profile.hitboxInflation());
            Optional<Vec3> intersection = targetBox.contains(start)
                    ? Optional.of(start) : targetBox.clip(start, end);
            if (intersection.isEmpty()) continue;
            impacts.add(new EntityImpact(hitPart, damageTarget, intersection.get(),
                    start.distanceToSqr(intersection.get()), PlayerBodyHitboxResolver.BodyPart.BODY));
        }
        return impacts.stream().min(Comparator.comparingDouble(EntityImpact::distanceSqr)).orElse(null);
    }

    private boolean canHitEntity(Entity entity) {
        if (entity == this || entity.isSpectator() || !entity.isAlive() || !entity.isPickable()) return false;
        Entity core = damageTarget(entity);
        return core != shooter && !hitEntityIds.contains(core.getId());
    }

    private static Entity damageTarget(Entity hitPart) {
        return hitPart instanceof PartEntity<?> part ? part.getParent() : hitPart;
    }

    private void onHitEntity(EntityImpact impact, Vec3 segmentStart, Vec3 incomingVelocity) {
        Entity hitPart = impact.hitPart();
        Entity target = impact.damageTarget();
        double hitDistance = traveledDistance + segmentStart.distanceTo(impact.location());
        if (target instanceof MovingTargetCart cart) {
            finishTargetHit(cart.bulletHit(impact.location(), segmentStart), cart.getId(), impact.location(), hitDistance);
            return;
        }
        if (target instanceof Enderman enderMan) {
            // Preserve vanilla projectile immunity and teleport behavior.
            if (shooter != null) {
                enderMan.hurt(ModDamageTypes.bullet(
                        level().registryAccess(), this, shooter, profile.armorPenetration() > 0.0F), 0.0F);
            }
            discard();
            return;
        }

        float impactDamage = currentDamage * profile.damageMultiplierAt(hitDistance);
        boolean headshot = isHeadshot(target, impact.bodyPart(), impact.location());
        if (headshot) {
            impactDamage *= profile.headshotMultiplier();
        } else {
            impactDamage *= bodyPartMultiplier(impact.bodyPart());
        }
        String damageLocation = headshot ? "head" : switch (impact.bodyPart()) {
            case ABDOMEN -> "abdomen";
            case LEFT_ARM, RIGHT_ARM -> "arms";
            case LEFT_LEG, RIGHT_LEG -> "legs";
            default -> "chest";
        };
        impactDamage *= profile.locationMultiplierAt(hitDistance, damageLocation);
        var integrationHit = new WeaponDamageEvent.Pre(
                WeaponDamageEvent.Kind.BULLET, shooter, target,
                sourceWeaponId, getFireEventId(), impact.location(), headshot, impactDamage);
        if (NeoForge.EVENT_BUS.post(integrationHit).isCanceled()
                || integrationHit.getDamage() == 0.0F) {
            discard();
            return;
        }
        impactDamage = integrationHit.getDamage();
        float requestedDamage = impactDamage;
        boolean aliveBefore = target.isAlive();
        LivingEntity livingTarget = target instanceof LivingEntity living ? living : null;
        int armorPiecesBefore = armorPieces(livingTarget);
        ItemStack helmetBefore = equipmentCopy(livingTarget, EquipmentSlot.HEAD);
        boolean helmetArmored = helmetBefore.has(DataComponents.EQUIPPABLE);
        boolean helmetHeavy = isHeavyHelmet(helmetBefore);
        float platePointsBefore = livingTarget instanceof ServerPlayer player
                ? ArmorPlateSystem.points(player) : 0.0F;
        boolean armored = livingTarget != null
                && (livingTarget.getArmorValue() > 0 || armorPiecesBefore > 0 || platePointsBefore > 0.0F);
        ArmorPlateSystem.Absorption plateAbsorption = null;
        boolean damaged;
        if (target instanceof ServerPlayer playerTarget) {
            Vec3 movementBeforeHit = playerTarget.getDeltaMovement();
            boolean hadImpulse = playerTarget.syncPosition;
            boolean wasHurtMarked = playerTarget.syncVelocity;
            DamageSource source = bulletDamageSource();
            BulletPlateDamage plateHit = !headshot && platePointsBefore > 0
                    ? new BulletPlateDamage(source, playerTarget, profile.armorPenetration()) : null;
            if (plateHit != null) source = plateHit;
            damaged = hitPart.hurtServer((ServerLevel) level(), source, armorAdjustedInputDamage(target, source, impactDamage));
            if (plateHit != null) {
                plateAbsorption = plateHit.absorption();
                damaged |= plateAbsorption != null && plateAbsorption.hitPlate();
            }
            // Player bullets deal normal damage but do not inherit vanilla melee-style knockback.
            if (damaged) {
                playerTarget.setDeltaMovement(movementBeforeHit);
                playerTarget.connection.send(new ClientboundSetEntityMotionPacket(playerTarget));
                playerTarget.syncPosition = hadImpulse;
                playerTarget.syncVelocity = wasHurtMarked;
            }
        } else {
            // Non-player entities intentionally retain the vanilla hit impulse.
            damaged = applyBulletDamage(hitPart, target, impactDamage);
        }

        if (damaged && target instanceof com.sgr792.gwo.entity.target.TrainingDummy dummy
                && shooter instanceof ServerPlayer player && launchPosition != null) {
            PacketDistributor.sendToPlayer(player, new ModPayloads.DummyReadingPayload(getFireEventId(), target.getId(),
                    requestedDamage, dummy.lastHealthLost(), launchPosition.distanceTo(impact.location())));
        }
        if (damaged) {
            NeoForge.EVENT_BUS.post(new WeaponDamageEvent.Post(
                            WeaponDamageEvent.Kind.BULLET, shooter, target,
                            sourceWeaponId, getFireEventId(), impact.location(), headshot, requestedDamage,
                            aliveBefore && livingTarget != null && (!livingTarget.isAlive() || livingTarget.isDeadOrDying())));
        }
        if (damaged && shooter instanceof ServerPlayer shooterPlayer) {
            boolean killed = livingTarget != null
                    && (!livingTarget.isAlive() || livingTarget.isDeadOrDying());
            boolean armorBroken = armorPieces(livingTarget) < armorPiecesBefore;
            // A plate-break alert represents the complete loss of the equipped plate reserve.
            // Crossing an intermediate segment boundary (3 -> 2 or 2 -> 1) remains a normal
            // armor hit; only the final transition to zero emits ARMOR_BREAK.
            if (plateAbsorption != null && plateAbsorption.fullyDepleted()) armorBroken = true;
            boolean helmetBroken = helmetArmored
                    && equipmentCopy(livingTarget, EquipmentSlot.HEAD).isEmpty();
            int feedbackType = ModPayloads.HitFeedbackPayload.classify(
                    headshot, killed, armored, armorBroken,
                    helmetArmored, helmetHeavy, helmetBroken);
            PacketDistributor.sendToPlayer(shooterPlayer, new ModPayloads.HitFeedbackPayload(
                    getFireEventId(), target.getId(), feedbackType, impact.location()));
        }

        emitEnergyImpact(impact.location());
        hitEntityIds.add(target.getId());
        remainingEntityHits--;
        if (remainingEntityHits <= 0) {
            discard();
            return;
        }

        currentDamage *= profile.damageRetention();
        Vec3 retainedVelocity = incomingVelocity.scale(profile.speedRetention());
        Vec3 direction = incomingVelocity.normalize();
        setPos(impact.location().add(direction.scale(0.01D)));
        traveledDistance = hitDistance + 0.01D;
        setDeltaMovement(retainedVelocity);
        // Penetration is the only discontinuous velocity change. Sync it once so the client's
        // deterministic path does not continue with the pre-impact speed.
        getEntityData().set(EXACT_VELOCITY, retainedVelocity.toVector3f());
    }

    private float bodyPartMultiplier(PlayerBodyHitboxResolver.BodyPart part) {
        return switch (part) {
            case CHEST -> profile.bodyDamage().chest();
            case ABDOMEN -> profile.bodyDamage().abdomen();
            case LEFT_ARM, RIGHT_ARM -> profile.bodyDamage().arms();
            case LEFT_LEG, RIGHT_LEG -> profile.bodyDamage().legs();
            default -> 1.0F;
        };
    }

    private boolean isHeadshot(Entity target, PlayerBodyHitboxResolver.BodyPart part,
                               Vec3 hitLocation) {
        if (!(target instanceof LivingEntity) || target.getType().builtInRegistryHolder().is(ModDamageTypes.HEADSHOT_IMMUNE)) {
            return false;
        }
        if (target instanceof Player) return part == PlayerBodyHitboxResolver.BodyPart.HEAD;
        AABB box = target.getBoundingBox();
        double headHeight = box.maxY - box.getYsize() * profile.headshotHeightFraction();
        return hitLocation.y >= headHeight;
    }

    private static int armorPieces(LivingEntity living) {
        if (living == null) return 0;
        int count = 0;
        for (var slot : EquipmentSlot.values()) {
            if (!slot.isArmor()) continue;
            var stack = living.getItemBySlot(slot);
            if (!stack.isEmpty()) count++;
        }
        return count;
    }

    private static ItemStack equipmentCopy(LivingEntity living, EquipmentSlot slot) {
        return living == null ? ItemStack.EMPTY : living.getItemBySlot(slot).copy();
    }

    private static boolean isHeavyHelmet(ItemStack helmet) {
        return helmet.getOrDefault(DataComponents.ATTRIBUTE_MODIFIERS, ItemAttributeModifiers.EMPTY)
                .compute(net.minecraft.world.entity.ai.attributes.Attributes.ARMOR, 0, EquipmentSlot.HEAD) >= 3;
    }

    private DamageSource bulletDamageSource() {
        return ModDamageTypes.bullet(level().registryAccess(), this, shooter, profile.armorPenetration() > 0.0F);
    }

    private boolean applyBulletDamage(Entity hitPart, Entity damageTarget, float amount) {
        DamageSource source = bulletDamageSource();
        float appliedDamage = armorAdjustedInputDamage(damageTarget, source, amount);
        return hitPart.hurtServer((ServerLevel) level(), source, appliedDamage);
    }

    private float armorAdjustedInputDamage(Entity target, DamageSource source, float amount) {
        if (!(target instanceof LivingEntity living)
                || profile.armorPenetration() <= 0.0F || amount <= 0.0F) {
            return amount;
        }
        float armor = living.getArmorValue();
        float toughness = (float) living.getAttributeValue(Attributes.ARMOR_TOUGHNESS);
        if (armor <= 0.0F) return amount;

        float normallyApplied = CombatRules.getDamageAfterAbsorb(living, amount, source, armor, toughness);
        float desiredApplied = Mth.lerp(profile.armorPenetration(), normallyApplied, amount);
        if (desiredApplied <= normallyApplied + 1.0E-4F) return amount;

        // Keep one hurt call so protection, callbacks and death attribution execute exactly once.
        float low = amount;
        float high = Math.max(amount * 2.0F, 1.0F);
        while (CombatRules.getDamageAfterAbsorb(living, high, source, armor, toughness) < desiredApplied
                && high < amount * 128.0F + 128.0F) {
            high *= 2.0F;
        }
        for (int index = 0; index < 18; index++) {
            float middle = (low + high) * 0.5F;
            float reduced = CombatRules.getDamageAfterAbsorb(living, middle, source, armor, toughness);
            if (reduced < desiredApplied) low = middle;
            else high = middle;
        }
        return high;
    }

    private void finishTargetHit(boolean scored, int id, Vec3 hit, double distance) {
        if (scored && shooter instanceof ServerPlayer player && launchPosition != null) {
            float damage = currentDamage * profile.damageMultiplierAt(distance) * profile.locationMultiplierAt(distance, "chest");
            PacketDistributor.sendToPlayer(player, new ModPayloads.TargetReadingPayload(
                    getFireEventId(), id, damage, launchPosition.distanceTo(hit)));
            PacketDistributor.sendToPlayer(player, new ModPayloads.HitFeedbackPayload(getFireEventId(), id,
                    ModPayloads.HitFeedbackPayload.classify(false, false, false, false, false, false, false), hit));
        }
        discard();
    }

    private void onHitBlock(BlockHitResult hit) {
        Level world = level();
        emitEnergyImpact(hit.getLocation().add(Vec3.atLowerCornerOf(hit.getDirection().getUnitVec3i()).scale(0.015D)));
        var target = com.sgr792.gwo.entity.target.TargetBlock.targetAt(world, hit.getBlockPos());
        if (target != null) {
            finishTargetHit(target.bulletHit(hit), target.getBlockPos().hashCode(), hit.getLocation(), traveledDistance);
            return;
        }
        if (!world.isClientSide() && world instanceof ServerLevel serverWorld) {
            BlockPos pos = hit.getBlockPos();
            BlockState state = world.getBlockState(pos);
            Direction direction = hit.getDirection();
            Block block = state.getBlock();
            if (interactWith(pos, state, direction, block)) {
                var sound = state.getSounds().orElse(null);
                boolean metal = sound == BlockSoundSets.METAL || sound == BlockSoundSets.NETHERITE_BLOCK;
                if (metal) world.playSound(null, pos, SoundEvents.ANVIL_LAND, SoundSource.BLOCKS, 0.5F, 1.8F);
                else state.getSounds(world).breakSound().ifPresent(event ->
                        world.playSound(null, pos, event.value(), SoundSource.BLOCKS, 0.8F, 1.0F));
                Vec3 normal = Vec3.atLowerCornerOf(direction.getUnitVec3i());
                Vec3 hitLocation = hit.getLocation();
                float decalHalfSize = Mth.lerp(profile.armorPenetration(), 0.072F, 0.054F);
                ModPayloads.BlockImpactPayload impactPayload = ModPayloads.BlockImpactPayload.create(
                        pos, hitLocation, direction, BulletImpactMaterial.classify(state).ordinal(),
                        decalHalfSize, world.getRandom().nextInt(), Block.getId(state));
                PacketDistributor.sendToPlayersTrackingChunk(
                        serverWorld, net.minecraft.world.level.ChunkPos.containing(pos), impactPayload);
                BlockParticleOption particle = new BlockParticleOption(ParticleTypes.BLOCK, state);
                for (int index = 0; index < (energyImpactColor == 0 ? 8 : 0); index++) {
                    double vx = normal.x * 0.15D + (world.getRandom().nextDouble() - 0.5D) * 0.05D;
                    double vy = normal.y * 0.15D + (world.getRandom().nextDouble() - 0.5D) * 0.05D;
                    double vz = normal.z * 0.15D + (world.getRandom().nextDouble() - 0.5D) * 0.05D;
                    serverWorld.sendParticles(particle, hitLocation.x, hitLocation.y, hitLocation.z,
                            0, vx, vy, vz, 1.0D);
                }
            }
        }
        if (!embedInBlock(hit)) discard();
    }

    private boolean interactWith(BlockPos pos, BlockState state, Direction direction, Block block) {
        if (shooter instanceof ServerPlayer && block instanceof BellBlock bell) {
            bell.attemptToRing(null, level(), pos, direction);
            return false;
        }
        return true;
    }

    private Vec3 velocityAfterTick(Vec3 velocity, boolean inWater) {
        return profile.velocityAfterTick(velocity, inWater);
    }

    private Vec3 clientVelocityAfterTick(Vec3 velocity, boolean inWater) {
        double retention = inWater
                ? getEntityData().get(WATER_VELOCITY_RETENTION)
                : getEntityData().get(AIR_VELOCITY_RETENTION);
        return new Vec3(
                velocity.x * retention,
                velocity.y * retention - getEntityData().get(GRAVITY_PER_TICK),
                velocity.z * retention);
    }

    private boolean isInWaterAt(Vec3 position) {
        return level().getFluidState(BlockPos.containing(position)).is(FluidTags.WATER);
    }

    private void resolveShooter() {
        if (shooter != null || shooterId == 0) return;
        Entity entity = level().getEntity(shooterId);
        if (entity instanceof LivingEntity living) shooter = living;
    }

    @Override
    public void recreateFromPacket(@NotNull ClientboundAddEntityPacket packet) {
        super.recreateFromPacket(packet);
        shooterId = packet.getData();
        resolveShooter();
    }

    @Override
    public @NotNull Packet<ClientGamePacketListener> getAddEntityPacket(@NotNull ServerEntity entity) {
        return new ClientboundAddEntityPacket(this, entity, shooterId);
    }

    @Override
    protected void readAdditionalSaveData(ValueInput tag) {
        // Bullet entities are registered noSave; this method is required by Entity.
    }

    @Override
    protected void addAdditionalSaveData(ValueOutput tag) {
        // Bullet entities are registered noSave; this method is required by Entity.
    }

    @Override
    public boolean shouldRenderAtSqrDistance(double distance) {
        return distance < 6400.0D;
    }

    private record EntityImpact(Entity hitPart, Entity damageTarget, Vec3 location,
                                double distanceSqr, PlayerBodyHitboxResolver.BodyPart bodyPart) {
    }
}
