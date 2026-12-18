package com.sgr792.gwo.entity.target;

import net.minecraft.core.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.*;

public final class TargetBlockEntity extends BlockEntity {
    public long hitTime = -1;
    private long lastSound = Long.MIN_VALUE;
    private boolean legacyExtensions;
    private long nextLegacyCheck;

    public TargetBlockEntity(BlockPos pos, BlockState state) { super(TargetRegistration.ENTITY.get(), pos, state); }
    public Vec3 position() { return Vec3.atBottomCenterOf(worldPosition); }
    public float yaw() { return getBlockState().getValue(TargetBlock.FACING).toYRot(); }
    public double elapsed(float partial) { return level == null || hitTime < 0 ? -1 : Math.max(0, (level.getGameTime() - hitTime + partial) / 20.0); }
    public double angle(float partial) { return TrainingTargetModel.INSTANCE.angle(elapsed(partial)); }

    public boolean bulletHit(BlockHitResult hit) {
        if (level == null || level.isClientSide() || hitTime >= 0) return false;
        long now = level.getGameTime();
        boolean front = !hit.isInside() && hit.getDirection() == getBlockState().getValue(TargetBlock.FACING).getOpposite()
                && hit.getLocation().y >= worldPosition.getY() + TargetBlock.PLATE_BOTTOM / 16.0;
        if (front) { hitTime = now; sync(); }
        if (lastSound == Long.MIN_VALUE || now - lastSound >= 2) {
            level.playSound(null, worldPosition, com.sgr792.gwo.sound.GwoSounds.TRAINING_TARGET_HIT.get(), net.minecraft.sounds.SoundSource.BLOCKS, 1, 1);
            lastSound = now;
        }
        return front;
    }

    public void resetEarly() {
        if (elapsed(0) >= TrainingTargetModel.FALL_SECONDS && elapsed(0) < TrainingTargetModel.RESET_START) {
            hitTime = level.getGameTime() - (long)(TrainingTargetModel.RESET_START * 20);
            sync();
        }
    }

    private void sync() {
        setChanged();
        var state = getBlockState();
        boolean down = hitTime >= 0;
        level.setBlock(worldPosition, state.setValue(TargetBlock.DOWN, down), Block.UPDATE_ALL);
        var above = worldPosition.above();
        var top = level.getBlockState(above);
        if (top.is(state.getBlock()) && top.getValue(TargetBlock.UPPER) && top.getValue(TargetBlock.EXTENSION) == 0)
            level.setBlock(above, top.setValue(TargetBlock.DOWN, down), Block.UPDATE_ALL);
        level.sendBlockUpdated(worldPosition, state, getBlockState(), Block.UPDATE_ALL);
    }

    boolean hasLegacyExtensions() { return legacyExtensions; }

    public static void tick(Level level, BlockPos pos, BlockState state, TargetBlockEntity target) {
        if (target.legacyExtensions && level.getGameTime() >= target.nextLegacyCheck) {
            if (TargetBlock.retireLegacyExtensions(level, pos, state, true)) {
                target.legacyExtensions = false;
                target.setChanged();
            } else target.nextLegacyCheck = level.getGameTime() + 20;
        }
        if (target.hitTime >= 0 && target.elapsed(0) >= TrainingTargetModel.CYCLE_SECONDS) {
            target.hitTime = -1;
            target.sync();
        }
    }

    @Override public void preRemoveSideEffects(BlockPos pos, BlockState state) {
        if (legacyExtensions && level instanceof net.minecraft.server.level.ServerLevel server)
            TargetBlock.retireLegacyExtensions(server, pos, state, false);
    }

    @Override protected void saveAdditional(net.minecraft.world.level.storage.ValueOutput tag) {
        super.saveAdditional(tag);
        tag.putLong("HitTime", hitTime);
        tag.putBoolean("SimpleTargetShape", !legacyExtensions);
    }

    @Override protected void loadAdditional(net.minecraft.world.level.storage.ValueInput tag) {
        super.loadAdditional(tag);
        hitTime = tag.getLongOr("HitTime", -1L);
        legacyExtensions = !tag.getBooleanOr("SimpleTargetShape", false);
    }

    @Override public CompoundTag getUpdateTag(net.minecraft.core.HolderGetter.Provider registries) {
        var tag = new CompoundTag();
        tag.putLong("HitTime", hitTime);
        return tag;
    }

    @Override public ClientboundBlockEntityDataPacket getUpdatePacket() { return ClientboundBlockEntityDataPacket.create(this); }
    @Override public void onDataPacket(net.minecraft.network.Connection connection, net.minecraft.world.level.storage.ValueInput input) { handleUpdateTag(input); }
}
