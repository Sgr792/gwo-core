package com.sgr792.gwo.entity.target;

import net.minecraft.core.*;
import net.minecraft.world.*;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.*;
import net.minecraft.world.level.block.state.*;
import net.minecraft.world.level.block.state.properties.*;
import net.minecraft.world.phys.*;
import net.minecraft.world.phys.shapes.*;

public final class TargetBlock extends BaseEntityBlock {
    public static final EnumProperty<Direction> FACING = BlockStateProperties.HORIZONTAL_FACING;
    public static final BooleanProperty UPPER = BooleanProperty.create("upper");
    public static final BooleanProperty DOWN = BooleanProperty.create("down");
    // Preserve the property so that an old extension cannot deserialize as a real target.
    public static final IntegerProperty EXTENSION = IntegerProperty.create("extension", 0, 2);

    static final int PLATE_BOTTOM = 11;
    private static final VoxelShape POST = Block.box(6, 0, 6, 10, PLATE_BOTTOM, 10);
    private static final VoxelShape LOWER_X = Shapes.or(POST, Block.box(6, PLATE_BOTTOM, 2, 10, 16, 14));
    private static final VoxelShape LOWER_Z = Shapes.or(POST, Block.box(2, PLATE_BOTTOM, 6, 14, 16, 10));
    private static final VoxelShape UPPER_X = Block.box(6, 0, 2, 10, 16, 14);
    private static final VoxelShape UPPER_Z = Block.box(2, 0, 6, 14, 16, 10);
    private static final VoxelShape BASE = Block.box(3, 0, 4, 13, 4, 12);
    private static final VoxelShape BASE_X = Block.box(4, 0, 3, 12, 4, 13);

    public TargetBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH)
                .setValue(UPPER, false).setValue(DOWN, false).setValue(EXTENSION, 0));
    }

    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {
        builder.add(FACING, UPPER, DOWN, EXTENSION);
    }

    public static boolean canPlace(Level level, BlockPos pos, Direction facing, Entity ignored) {
        BlockPos upper = pos.above();
        if (level.isOutsideBuildHeight(upper) || !level.getWorldBorder().isWithinBounds(pos)
                || !level.getWorldBorder().isWithinBounds(upper) || !level.getBlockState(pos).canBeReplaced()
                || !level.getBlockState(upper).canBeReplaced()
                || !level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), Direction.UP)) return false;
        // Leave the visible fall animation enough room, without placing blocks in its path.
        for (int offset = 1; offset <= 2; offset++) {
            BlockPos ahead = pos.relative(facing, offset);
            if (!level.getWorldBorder().isWithinBounds(ahead) || !level.getBlockState(ahead).canBeReplaced()) return false;
        }
        boolean axisX = facing.getAxis() == Direction.Axis.X;
        return level.isUnobstructed(ignored, (axisX ? LOWER_X : LOWER_Z).move(pos.getX(), pos.getY(), pos.getZ()))
                && level.isUnobstructed(ignored, (axisX ? UPPER_X : UPPER_Z).move(upper.getX(), upper.getY(), upper.getZ()));
    }

    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        var pos = context.getClickedPos();
        var facing = context.getHorizontalDirection();
        return canPlace(context.getLevel(), pos, facing, null) && (context.getPlayer() == null
                || context.getPlayer().mayUseItemAt(pos.above(), context.getClickedFace(), context.getItemInHand()))
                ? defaultBlockState().setValue(FACING, facing) : null;
    }

    @Override public void setPlacedBy(Level level, BlockPos pos, BlockState state, LivingEntity placer, ItemStack item) {
        level.setBlock(pos.above(), state.setValue(UPPER, true), Block.UPDATE_ALL);
    }

    @Override public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return state.getValue(UPPER) || state.getValue(EXTENSION) != 0 ? null : new TargetBlockEntity(pos, state);
    }

    @Override protected RenderShape getRenderShape(BlockState state) { return RenderShape.INVISIBLE; }

    @Override protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        if (state.getValue(EXTENSION) != 0) return Shapes.empty();
        boolean axisX = state.getValue(FACING).getAxis() == Direction.Axis.X;
        boolean upper = state.getValue(UPPER);
        if (state.getValue(DOWN)) return upper ? Shapes.empty() : (axisX ? BASE_X : BASE);
        if (upper) return axisX ? UPPER_X : UPPER_Z;
        return axisX ? LOWER_X : LOWER_Z;
    }

    public static TargetBlockEntity targetAt(Level level, BlockPos pos) {
        var state = level.getBlockState(pos);
        if (!(state.getBlock() instanceof TargetBlock) || state.getValue(EXTENSION) != 0) return null;
        var root = state.getValue(UPPER) ? pos.below() : pos;
        return level.getBlockEntity(root) instanceof TargetBlockEntity target ? target : null;
    }

    @Override protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (player.isSpectator() || !player.mayBuild()) return InteractionResult.PASS;
        if (!level.isClientSide()) {
            var target = targetAt(level, pos);
            if (target != null) target.resetEarly();
        }
        return level.isClientSide() ? InteractionResult.SUCCESS : InteractionResult.CONSUME;
    }

    static boolean retireLegacyExtensions(Level level, BlockPos root, BlockState state, boolean loadedOnly) {
        var facing = state.getValue(FACING);
        boolean complete = true;
        for (int offset = 1; offset <= 2; offset++) {
            var part = root.relative(facing, offset);
            if (loadedOnly && !level.hasChunkAt(part)) { complete = false; continue; }
            var old = level.getBlockState(part);
            if (old.is(state.getBlock()) && old.getValue(EXTENSION) == offset && old.getValue(FACING) == facing)
                level.removeBlock(part, false);
        }
        return complete;
    }

    @Override protected void affectNeighborsAfterRemoval(BlockState state, net.minecraft.server.level.ServerLevel level, BlockPos pos, boolean moving) {
        if (!state.is(level.getBlockState(pos).getBlock()) && state.getValue(EXTENSION) == 0) {
            boolean upper = state.getValue(UPPER);
            var otherPos = upper ? pos.below() : pos.above();
            var other = level.getBlockState(otherPos);
            if (other.is(this) && other.getValue(EXTENSION) == 0 && other.getValue(UPPER) != upper)
                level.removeBlock(otherPos, false);
        }
        super.affectNeighborsAfterRemoval(state, level, pos, moving);
    }

    @Override protected BlockState updateShape(BlockState state, net.minecraft.world.level.LevelReader level,
            net.minecraft.world.level.ScheduledTickAccess ticks, BlockPos pos, Direction direction,
            BlockPos neighborPos, BlockState neighbor, net.minecraft.util.RandomSource random) {
        if (!state.getValue(UPPER) && state.getValue(EXTENSION) == 0 && direction == Direction.DOWN
                && !neighbor.isFaceSturdy(level, neighborPos, Direction.UP)) return Blocks.AIR.defaultBlockState();
        return super.updateShape(state, level, ticks, pos, direction, neighborPos, neighbor, random);
    }

    @Override public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        return !level.isClientSide() && !state.getValue(UPPER) && state.getValue(EXTENSION) == 0
                ? createTickerHelper(type, TargetRegistration.ENTITY.get(), TargetBlockEntity::tick) : null;
    }
}
