package com.sgr792.gwo.entity.target;

import com.sgr792.gwo.GwoMod;
import com.sgr792.gwo.sound.GwoSounds;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.Optional;

public class MovingTargetCart extends AbstractMinecart {
    public static final double DECK = .25;
    public static final double BOARD_OFFSET = .95 / 16.0;
    public static final float STANDING_HEIGHT = (float) (2 + BOARD_OFFSET);
    private static final double CHASSIS_TOP = 5.34 / 16.0;
    private static final double PLATE_BOTTOM = TargetBlock.PLATE_BOTTOM / 16.0 + BOARD_OFFSET;
    private static final EntityDataAccessor<Direction> BOARD = SynchedEntityData.defineId(MovingTargetCart.class, EntityDataSerializers.DIRECTION);
    private static final EntityDataAccessor<Long> HIT_TIME = SynchedEntityData.defineId(MovingTargetCart.class, EntityDataSerializers.LONG);
    private static final EntityDataAccessor<Boolean> HIT_FROM_BACK = SynchedEntityData.defineId(MovingTargetCart.class, EntityDataSerializers.BOOLEAN);
    private long lastSound = Long.MIN_VALUE;

    public MovingTargetCart(EntityType<?> type, Level level) { super(type, level); }

    boolean placeOnRail(BlockPos rail, Direction facing) {
        Vec3 centre = Vec3.atBottomCenterOf(rail);
        var track = new net.minecraft.world.entity.vehicle.minecart.OldMinecartBehavior(this);
        Vec3 position = track.getPos(centre.x, centre.y, centre.z);
        Vec3 ahead = track.getPosOffs(centre.x, centre.y, centre.z, .125);
        if (position == null || ahead == null) return false;

        setPos(position);
        entityData.set(BOARD, facing);
        setYRot((float) Math.toDegrees(Math.atan2(ahead.z - position.z, ahead.x - position.x)));
        yRotO = getYRot();
        return level().noBlockCollision(this, getBoundingBox())
                && level().getEntitiesOfClass(AbstractMinecart.class, getBoundingBox(), Entity::isAlive).isEmpty();
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder data) {
        super.defineSynchedData(data);
        data.define(BOARD, Direction.SOUTH);
        data.define(HIT_TIME, -1L);
        data.define(HIT_FROM_BACK, false);
    }

    public Direction boardDirection() { return entityData.get(BOARD); }
    public boolean down() { return entityData.get(HIT_TIME) >= 0; }
    public double angle(float partial) {
        long hit = entityData.get(HIT_TIME);
        if (hit < 0) return 0;
        double angle = TrainingTargetModel.INSTANCE.angle((level().getGameTime() - hit + partial) / 20.0);
        return entityData.get(HIT_FROM_BACK) ? -angle : angle;
    }

    @Override
    public void tick() {
        super.tick();
        if (!level().isClientSide() && down() && level().getGameTime() - entityData.get(HIT_TIME) >= TrainingTargetModel.CYCLE_SECONDS * 20)
            entityData.set(HIT_TIME, -1L);
    }

    @Override
    public void onSyncedDataUpdated(EntityDataAccessor<?> key) {
        super.onSyncedDataUpdated(key);
        if (HIT_TIME.equals(key)) setBoundingBox(makeBoundingBox());
    }

    @Override
    protected AABB makeBoundingBox(Vec3 position) {
        AABB box = super.makeBoundingBox(position);
        return down() ? new AABB(box.minX, box.minY, box.minZ, box.maxX, box.minY + CHASSIS_TOP, box.maxZ) : box;
    }

    @Override
    public void move(MoverType type, Vec3 movement) {
        if (!down()) {
            super.move(type, movement);
            return;
        }
        // Keep enough room to stand up while the hitbox follows the folded plate.
        setBoundingBox(super.makeBoundingBox(position()));
        try {
            super.move(type, movement);
        } finally {
            setBoundingBox(makeBoundingBox());
        }
    }

    protected Vec3 boardOrigin() {
        return TargetCartRailPose.sample(this, position(), getYRot()).deck().add(0, -DECK, 0);
    }

    private AABB plate(Vec3 origin) {
        boolean alongX = boardDirection().getAxis() == Direction.Axis.Z;
        double x = alongX ? .375 : .125;
        double z = alongX ? .125 : .375;
        return new AABB(-x, PLATE_BOTTOM, -z, x, STANDING_HEIGHT, z).move(origin);
    }

    private static Optional<Vec3> clip(AABB box, Vec3 from, Vec3 to) {
        return box.contains(from) ? Optional.of(from) : box.clip(from, to);
    }

    private AABB chassis() { return new AABB(-.48, 0, -.48, .48, CHASSIS_TOP, .48).move(position()); }

    private AABB post(Vec3 origin) {
        return new AABB(-.125, CHASSIS_TOP, -.125, .125, PLATE_BOTTOM, .125).move(origin);
    }

    public AABB hitBoundsAt(Vec3 point) {
        if (!down()) {
            var origin = boardOrigin();
            var board = plate(origin);
            if (board.inflate(1e-6).contains(point)) return board;
            var support = post(origin);
            if (support.inflate(1e-6).contains(point)) return support;
        }
        return chassis();
    }

    public Optional<Vec3> clipTarget(Vec3 start, Vec3 end) {
        var base = clip(chassis(), start, end);
        if (down()) return base;
        var origin = boardOrigin();
        var board = clip(plate(origin), start, end);
        var post = clip(post(origin), start, end);
        return nearer(start, nearer(start, base, post), board);
    }

    private static Optional<Vec3> nearer(Vec3 start, Optional<Vec3> a, Optional<Vec3> b) {
        if (a.isEmpty()) return b;
        if (b.isEmpty()) return a;
        return start.distanceToSqr(a.get()) <= start.distanceToSqr(b.get()) ? a : b;
    }

    public boolean bulletHit(Vec3 hit, Vec3 start) {
        if (level().isClientSide() || down()) return false;
        long now = level().getGameTime();
        if (lastSound == Long.MIN_VALUE || now - lastSound >= 2) {
            level().playSound(null, getX(), getY(), getZ(), GwoSounds.TRAINING_TARGET_HIT.get(), SoundSource.BLOCKS, 1, 1);
            lastSound = now;
        }
        Vec3 front = Vec3.atLowerCornerOf(boardDirection().getOpposite().getUnitVec3i());
        var origin = boardOrigin();
        double depth = hit.subtract(origin).dot(front);
        if (!plate(origin).inflate(1e-6).contains(hit) || Math.abs(Math.abs(depth) - .125) > 1e-6
                || start.subtract(hit).dot(front) * depth <= 0) return false;

        entityData.set(HIT_FROM_BACK, depth < 0);
        entityData.set(HIT_TIME, now);
        return true;
    }

    public AABB getBoundingBoxForCulling() {
        Direction fold = down() && entityData.get(HIT_FROM_BACK) ? boardDirection().getOpposite() : boardDirection();
        return getBoundingBox().minmax(TrainingTargetModel.renderBounds(position().add(0, BOARD_OFFSET, 0), fold.toYRot()));
    }
    @Override public boolean isRideable() { return false; }
    @Override protected boolean canAddPassenger(Entity passenger) { return false; }
    @Override protected Item getDropItem() { return GwoMod.TARGET_CART.get(); }
    @Override public ItemStack getPickResult() { return new ItemStack(getDropItem()); }

    @Override protected void addAdditionalSaveData(ValueOutput tag) {
        super.addAdditionalSaveData(tag);
        tag.putString("TargetFacing", boardDirection().getName());
        tag.putLong("TargetHit", entityData.get(HIT_TIME));
        if (down()) tag.putBoolean("TargetHitFromBack", entityData.get(HIT_FROM_BACK));
    }

    @Override protected void readAdditionalSaveData(ValueInput tag) {
        super.readAdditionalSaveData(tag);
        entityData.set(BOARD, horizontal(tag.getStringOr("TargetFacing", "south"), Direction.SOUTH));
        entityData.set(HIT_FROM_BACK, tag.getBooleanOr("TargetHitFromBack", false));
        entityData.set(HIT_TIME, tag.getLongOr("TargetHit", -1L));
    }

    private static Direction horizontal(String name, Direction fallback) {
        Direction dir = Direction.byName(name);
        return dir != null && dir.getAxis().isHorizontal() ? dir : fallback;
    }
}
