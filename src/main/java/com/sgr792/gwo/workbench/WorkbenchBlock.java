package com.sgr792.gwo.workbench;


import net.minecraft.core.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.*;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.*;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.*;
import net.minecraft.world.level.block.state.*;
import net.minecraft.world.level.block.state.properties.*;
import net.minecraft.world.phys.*;
import net.minecraft.world.phys.shapes.*;

public final class WorkbenchBlock extends BaseEntityBlock {
    public static final EnumProperty<Direction> FACING = BlockStateProperties.HORIZONTAL_FACING;
    public static final IntegerProperty PART = IntegerProperty.create("part", 0, 3);

    public WorkbenchBlock(Properties p) {
        super(p);
        registerDefaultState(
                stateDefinition.any().setValue(FACING, Direction.NORTH).setValue(PART, 0));
    }


    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> b) {
        b.add(FACING, PART);
    }

    public static BlockPos origin(BlockPos pos, BlockState state) {
        int part = state.getValue(PART);
        return pos.relative(state.getValue(FACING).getClockWise(), -(part & 1)).below(part >> 1);
    }

    public static BlockPos position(BlockPos pos, Direction facing, int part) {
        return pos.relative(facing.getClockWise(), part & 1).above(part >> 1);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext c) {
        Direction f = c.getHorizontalDirection().getOpposite();
        BlockPos p = c.getClickedPos();
        for (int i = 0; i < 4; i++) {
            var q = position(p, f, i);
            if (c.getLevel().isOutsideBuildHeight(q)
                    || !c.getLevel().getWorldBorder().isWithinBounds(q)
                    || !c.getLevel().getBlockState(q).canBeReplaced(c)
                    || c.getPlayer() != null
                            && !c.getPlayer()
                                    .mayUseItemAt(q, c.getClickedFace(), c.getItemInHand()))
                return null;
        }
        return defaultBlockState().setValue(FACING, f);
    }

    @Override
    public void setPlacedBy(Level l, BlockPos p, BlockState s, LivingEntity e, ItemStack item) {
        for (int i = 1; i < 4; i++)
            l.setBlock(position(p, s.getValue(FACING), i), s.setValue(PART, i), 3);
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos p, BlockState s) {
        return s.getValue(PART) == 0 ? new WorkbenchEntity(p, s) : null;
    }

    @Override
    protected RenderShape getRenderShape(BlockState s) {
        return RenderShape.INVISIBLE;
    }

    @Override
    protected VoxelShape getShape(BlockState s, BlockGetter l, BlockPos p, CollisionContext c) {
        return WorkbenchModel.shape(s.getValue(FACING), s.getValue(PART));
    }

    @Override
    protected InteractionResult useWithoutItem(
            BlockState state, Level l, BlockPos p, Player player, BlockHitResult hit) {
        if (!l.isClientSide()
                && player instanceof ServerPlayer server
                && l.getBlockEntity(origin(p, state)) instanceof WorkbenchEntity be) {
            var catalog = WorkbenchRecipes.catalog(server.registryAccess());
            if (catalog == null) return InteractionResult.FAIL;
            server.openMenu(
                    new SimpleMenuProvider(
                            (id, inv, who) ->
                                    new WorkbenchMenu(
                                            id, inv, be, catalog.recipes(), catalog.copyPreviews()),
                            be.getDisplayName()) {
                        @Override
                        public void writeClientSideData(
                                net.minecraft.world.inventory.AbstractContainerMenu menu,
                                net.minecraft.network.RegistryFriendlyByteBuf buf) {
                            buf.writeBlockPos(be.getBlockPos());
                            buf.writeBytes(catalog.payload());
                        }
                    });
        }
        return l.isClientSide() ? InteractionResult.SUCCESS : InteractionResult.CONSUME;
    }

    @Override
    protected void affectNeighborsAfterRemoval(BlockState old, net.minecraft.server.level.ServerLevel l, BlockPos p, boolean moving) {
        if (!old.is(l.getBlockState(p).getBlock())) {
            BlockPos root = origin(p, old);
            if (old.getValue(PART) == 0) {
                for (int i = 1; i < 4; i++) {
                    BlockPos q = position(root, old.getValue(FACING), i);
                    BlockState part = l.getBlockState(q);
                    if (part.is(this)
                            && part.getValue(FACING) == old.getValue(FACING)
                            && part.getValue(PART) == i) l.removeBlock(q, false);
                }
            } else if (l.getBlockState(root).is(this)) {
                l.removeBlock(root, false);
            }
        }
        super.affectNeighborsAfterRemoval(old, l, p, moving);
    }

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(
            Level l, BlockState s, BlockEntityType<T> type) {
        return s.getValue(PART) == 0
                ? createTickerHelper(
                        type, WorkbenchRegistration.ENTITY.get(), WorkbenchEntity::tick)
                : null;
    }
}
