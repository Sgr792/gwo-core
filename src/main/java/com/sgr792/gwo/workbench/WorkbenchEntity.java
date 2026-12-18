package com.sgr792.gwo.workbench;

import net.minecraft.core.*;
import net.minecraft.nbt.*;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.*;
import net.minecraft.world.entity.player.*;
import net.minecraft.world.item.*;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.entity.*;
import net.minecraft.world.level.block.state.BlockState;

import java.util.*;

public final class WorkbenchEntity extends BlockEntity implements Container {
    private ItemStack output = ItemStack.EMPTY, pending = ItemStack.EMPTY;
    private ItemStack displayed = ItemStack.EMPTY;

    public ItemStack displayedStack() {
        return displayed == null ? ItemStack.EMPTY : displayed;
    }

    private final List<ItemStack> refund = new ArrayList<>();
    public String animationType = "ammo";
    public int progress, total;
    public boolean active;
    private long lastCraftTick = Long.MIN_VALUE;
    private long animationStart;

    public WorkbenchEntity(BlockPos p, BlockState s) {
        super(WorkbenchRegistration.ENTITY.get(), p, s);
    }

    public Component getDisplayName() {
        return Component.translatable("block.gwo.gunsmith_workbench");
    }

    public static void tick(Level l, BlockPos p, BlockState s, WorkbenchEntity be) {
        if (l.isClientSide() || !be.active) return;
        long now = l.getGameTime();
        boolean resumed = be.lastCraftTick == Long.MIN_VALUE || now > be.lastCraftTick + 1;
        be.lastCraftTick = now;
        if (++be.progress >= be.total) {
            be.output = be.pending;
            be.pending = ItemStack.EMPTY;
            be.refund.clear();
            be.active = false;
            be.progress = be.total;
            be.sync();
            l.playSound(
                    null,
                    p,
                    net.minecraft.sounds.SoundEvents.SMITHING_TABLE_USE,
                    net.minecraft.sounds.SoundSource.BLOCKS,
                    .6F,
                    1F);
        } else if (resumed) {
            // A tracked chunk can stop ticking outside simulation distance without leaving the
            // client.
            be.sync();
        }
        be.setChanged();
    }

    public boolean start(Player player, WorkbenchRecipe recipe) {
        return start(player, recipe, 1);
    }

    public boolean start(Player player, WorkbenchRecipe recipe, int batches) {
        if (level == null
                || level.isClientSide()
                || player.isSpectator()
                || !stillValid(player)
                || active
                || !output.isEmpty()
                || !WorkbenchRecipes.current(recipe)) return false;
        if (batches < 1
                || batches > 64
                || (!recipe.resultType().equals("ammo") && batches != 1)
                || (long) recipe.ticks() * batches > 32000) return false;
        ItemStack result;
        try {
            result = recipe.result();
            if ((long) result.getCount() * batches
                    > Math.min(
                            result.getMaxStackSize(),
                            recipe.resultType().equals("ammo")
                                    ? com.sgr792.gwo.content.AmmoContentRegistry.get(
                                                    recipe.resultId())
                                            .maxStackSize()
                                    : 1)) return false;
            result.setCount(result.getCount() * batches);
        } catch (Exception e) {
            return false;
        }
        int[] used =
                player.isCreative()
                        ? new int[0]
                        : recipe.allocation(player.getInventory(), batches);
        if (used == null) return false;
        refund.clear();
        for (int i = 0; i < used.length; i++)
            if (used[i] > 0) refund.add(player.getInventory().removeItem(i, used[i]));
        player.getInventory().setChanged();
        pending = result;
        progress = 0;
        total = recipe.ticks() * batches;
        active = true;
        animationType = recipe.resultType();
        lastCraftTick = level.getGameTime();
        setChanged();
        sync();
        return true;
    }

    private void sync() {
        if (level != null)
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
    }

    @Override
    public void preRemoveSideEffects(BlockPos pos, BlockState state) {
        // Drop the queued refund as well as the visible output, exactly once.
        if (level instanceof net.minecraft.server.level.ServerLevel) dropContents();
    }

    public void dropContents() {
        if (level == null || level.isClientSide()) return;
        for (ItemStack stack : refund)
            net.minecraft.world.level.block.Block.popResource(level, worldPosition, stack);
        refund.clear();
        net.minecraft.world.level.block.Block.popResource(level, worldPosition, output);
        output = ItemStack.EMPTY;
        pending = ItemStack.EMPTY;
        active = false;
    }

    @Override
    protected void saveAdditional(net.minecraft.world.level.storage.ValueOutput t) {
        super.saveAdditional(t);
        if (!output.isEmpty()) t.store("Output", ItemStack.CODEC, output);
        if (!pending.isEmpty()) t.store("Pending", ItemStack.CODEC, pending);
        t.store("Refund", ItemStack.CODEC.listOf(), refund);
        writeProgress(t);
    }

    private void writeProgress(net.minecraft.world.level.storage.ValueOutput t) {
        t.putInt("Progress", progress);
        t.putInt("Total", total);
        t.putBoolean("Active", active);
        t.putString("AnimationType", animationType);
    }

    @Override
    protected void loadAdditional(net.minecraft.world.level.storage.ValueInput t) {
        super.loadAdditional(t);
        output = t.read("Output", ItemStack.CODEC).orElse(ItemStack.EMPTY);
        pending = t.read("Pending", ItemStack.CODEC).orElse(ItemStack.EMPTY);
        refund.clear();
        t.read("Refund", ItemStack.CODEC.listOf()).ifPresent(refund::addAll);
        progress = t.getIntOr("Progress", 0);
        total = t.getIntOr("Total", 0);
        active = t.getBooleanOr("Active", false) && !pending.isEmpty();
        animationType = WorkbenchAnimations.type(t.getStringOr("AnimationType", ""));
        lastCraftTick = Long.MIN_VALUE;
    }

    @Override
    public CompoundTag getUpdateTag(net.minecraft.core.HolderGetter.Provider r) {
        var t = net.minecraft.world.level.storage.TagValueOutput.createWithContext(net.minecraft.util.ProblemReporter.DISCARDING, r);
        writeProgress(t);
        // Rebase the client clock on completed work, excluding time spent in unloaded chunks.
        t.putLong("AnimationStart", (level == null ? 0L : level.getGameTime()) - progress);
        ItemStack workpiece = active ? pending : output;
        if (!workpiece.isEmpty()) t.store("Workpiece", ItemStack.CODEC, workpiece.copyWithCount(1));
        return t.buildResult();
    }

    @Override
    public void handleUpdateTag(net.minecraft.world.level.storage.ValueInput t) {
        active = t.getBooleanOr("Active", false);
        animationStart = t.getLongOr("AnimationStart", 0L);
        animationType = WorkbenchAnimations.type(t.getStringOr("AnimationType", ""));
        total = t.getIntOr("Total", 0);
        progress = t.getIntOr("Progress", 0);
        displayed = t.read("Workpiece", ItemStack.CODEC).orElse(ItemStack.EMPTY);
    }

    public double animationSeconds(float partial) {
        if (!active || level == null) return 0;
        return (Math.max(progress, level.getGameTime() - animationStart) + partial) / 20.0;
    }

    @Override
    public void onDataPacket(
            net.minecraft.network.Connection connection,
            net.minecraft.world.level.storage.ValueInput input) {
        handleUpdateTag(input);
    }

    @Override
    public boolean canPlaceItem(int slot, ItemStack stack) {
        return false;
    }

    @Override
    public ClientboundBlockEntityDataPacket getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override
    public int getContainerSize() {
        return 1;
    }

    @Override
    public boolean isEmpty() {
        return output.isEmpty();
    }

    @Override
    public ItemStack getItem(int i) {
        return i == 0 ? output : ItemStack.EMPTY;
    }

    private void outputChanged() {
        setChanged();
        if (level != null && !level.isClientSide()) sync();
    }

    @Override
    public ItemStack removeItem(int i, int n) {
        if (i != 0) return ItemStack.EMPTY;
        ItemStack st = output.split(n);
        if (!st.isEmpty()) outputChanged();
        return st;
    }

    @Override
    public ItemStack removeItemNoUpdate(int i) {
        if (i != 0) return ItemStack.EMPTY;
        ItemStack st = output;
        output = ItemStack.EMPTY;
        if (!st.isEmpty()) outputChanged();
        return st;
    }

    @Override
    public void setItem(int i, ItemStack st) {
        if (i == 0) {
            output = st;
            outputChanged();
        }
    }

    @Override
    public boolean stillValid(Player p) {
        return level != null
                && level.getBlockEntity(worldPosition) == this
                && p.distanceToSqr(
                                worldPosition.getX() + .5,
                                worldPosition.getY() + .5,
                                worldPosition.getZ() + .5)
                        <= 64;
    }

    @Override
    public void clearContent() {
        output = ItemStack.EMPTY;
        outputChanged();
    }
}
