package com.sgr792.gwo.entity.target;

import java.util.function.Supplier;
import net.minecraft.world.entity.EntityType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.BaseRailBlock;
import net.minecraft.world.level.gameevent.GameEvent;

public final class TargetCartItem extends Item {
    private final Supplier<? extends EntityType<? extends MovingTargetCart>> type;

    public TargetCartItem(Properties properties, Supplier<? extends EntityType<? extends MovingTargetCart>> type) {
        super(properties);
        this.type = type;
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        var level = context.getLevel();
        BlockPos pos = context.getClickedPos();
        var state = level.getBlockState(pos);
        if (!BaseRailBlock.isRail(state)) return InteractionResult.FAIL;

        var player = context.getPlayer();
        if (player != null && (player.isSpectator() || !level.mayInteract(player, pos))) return InteractionResult.FAIL;
        if (!(level instanceof ServerLevel server)) return InteractionResult.SUCCESS;

        var cart = type.get().create(server, net.minecraft.world.entity.EntitySpawnReason.SPAWN_ITEM_USE);
        var stack = context.getItemInHand();
        if (cart == null || !cart.placeOnRail(pos, context.getHorizontalDirection())
                || cart instanceof StrawTargetCart straw && !straw.mountTarget(server, stack)) {
            if (player != null) player.sendOverlayMessage(Component.translatable("message.gwo.moving_target.clearance"));
            return InteractionResult.FAIL;
        }
        cart.setCustomName(stack.get(DataComponents.CUSTOM_NAME));
        var passenger = cart.getFirstPassenger();
        if (!server.addFreshEntity(cart)) return InteractionResult.FAIL;
        if (passenger != null && !server.addFreshEntity(passenger)) {
            cart.discard();
            return InteractionResult.FAIL;
        }
        stack.consume(1, player);
        server.gameEvent(GameEvent.ENTITY_PLACE, pos, GameEvent.Context.of(player, state));
        if (player != null) player.sendOverlayMessage(Component.translatable("message.gwo.moving_target.controls"));
        return InteractionResult.CONSUME;
    }
}
