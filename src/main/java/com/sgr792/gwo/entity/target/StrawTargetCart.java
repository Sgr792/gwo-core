package com.sgr792.gwo.entity.target;

import com.sgr792.gwo.GwoMod;
import com.sgr792.gwo.entity.ModEntities;
import java.util.Optional;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Rail chassis. Its mounted TrainingDummy owns the armor, health and fold cycle. */
public final class StrawTargetCart extends MovingTargetCart {
    // Rest the dummy's bearing blocks (1.75 model pixels above its origin) on the deck.
    public static final double TARGET_Y = DECK - 1.75 / 16.0;

    public StrawTargetCart(EntityType<?> type, Level level) { super(type, level); }

    boolean mountTarget(ServerLevel level, ItemStack kit) {
        var target = ModEntities.TRAINING_DUMMY.get().create(level, net.minecraft.world.entity.EntitySpawnReason.SPAWN_ITEM_USE);
        if (target == null) return false;
        target.configure(DummySettings.read(kit));
        var origin = boardOrigin();
        target.snapTo(origin.x, origin.y + TARGET_Y, origin.z, boardDirection().getOpposite().toYRot(), 0);
        return level.noBlockCollision(target, target.getBoundingBox()) && target.startRiding(this);
    }

    @Override public void tick() {
        // Commands can create a chassis directly. A loaded cart already has its saved passenger here.
        if (firstTick && level() instanceof ServerLevel server && !isVehicle()) {
            if (!mountTarget(server, ItemStack.EMPTY) || !server.addFreshEntity(target())) {
                discard();
                return;
            }
        }
        super.tick();
    }

    private TrainingDummy target() {
        return getFirstPassenger() instanceof TrainingDummy dummy ? dummy : null;
    }

    @Override protected boolean canAddPassenger(Entity passenger) {
        return passenger instanceof TrainingDummy && !isVehicle();
    }

    @Override protected void positionRider(Entity passenger, Entity.MoveFunction move) {
        var origin = boardOrigin();
        move.accept(passenger, origin.x, origin.y + TARGET_Y, origin.z);
        passenger.setYRot(boardDirection().getOpposite().toYRot());
    }

    @Override public void move(MoverType type, Vec3 motion) {
        var dummy = target();
        if (dummy == null) {
            super.move(type, motion);
            return;
        }
        // Reserve room for the upright body even during a fold, so it can always rise.
        AABB deck = getBoundingBox();
        double halfWidth = Math.max(getBbWidth(), dummy.getBbWidth()) * .5;
        setBoundingBox(new AABB(getX() - halfWidth, deck.minY, getZ() - halfWidth,
                getX() + halfWidth, deck.minY + TARGET_Y + dummy.getBbHeight(), getZ() + halfWidth));
        try {
            super.move(type, motion);
        } finally {
            setBoundingBox(makeBoundingBox());
        }
    }

    @Override public Optional<Vec3> clipTarget(Vec3 start, Vec3 end) {
        AABB box = getBoundingBox();
        return box.contains(start) ? Optional.of(start) : box.clip(start, end);
    }

    @Override public AABB hitBoundsAt(Vec3 point) { return getBoundingBox(); }
    @Override public boolean bulletHit(Vec3 hit, Vec3 start) { return false; }
    @Override protected Item getDropItem() { return GwoMod.STRAW_TARGET_CART.get(); }

    @Override public ItemStack getPickResult() {
        var kit = new ItemStack(getDropItem());
        var dummy = target();
        if (dummy != null) dummy.settings().write(kit);
        return kit;
    }

    @Override public InteractionResult interact(Player player, InteractionHand hand, Vec3 hit) {
        var dummy = target();
        if (dummy != null && (player.isShiftKeyDown() || !player.getItemInHand(hand).isEmpty())) {
            return dummy.interactAt(player, Vec3.ZERO, hand);
        }
        return super.interact(player, hand, hit);
    }

    @Override public void destroy(ServerLevel server, Item item) {
        if (!isRemoved() && server.getGameRules().get(GameRules.ENTITY_DROPS)) {
            spawnAtLocation(server, getPickResult());
            var dummy = target();
            if (dummy != null) {
                for (var slot : net.minecraft.world.entity.EquipmentSlot.values()) {
                    if (!slot.isArmor()) continue;
                    var armor = dummy.getItemBySlot(slot);
                    if (!armor.isEmpty()) spawnAtLocation(server, armor.copy());
                }
            }
        }
        kill(server);
    }

    @Override public void remove(RemovalReason reason) {
        var dummy = target();
        super.remove(reason);
        if (reason.shouldDestroy() && dummy != null && !dummy.isRemoved() && !level().isClientSide()) dummy.discard();
    }
}
