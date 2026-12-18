package com.sgr792.gwo.entity.target;

import com.sgr792.gwo.entity.ModEntities;
import java.util.List;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.*;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.phys.Vec3;

public final class TrainingDummyItem extends Item {
    public TrainingDummyItem(Properties properties) { super(properties); }

    @Override public InteractionResult useOn(UseOnContext context) {
        var level = context.getLevel();
        var pos = context.getClickedPos();
        if (!level.getBlockState(pos).canBeReplaced()) pos = pos.relative(context.getClickedFace());
        var player = context.getPlayer();
        var stack = context.getItemInHand();
        if (player != null && (player.isSpectator() || !level.mayInteract(player, pos)
                || !player.mayUseItemAt(pos, context.getClickedFace(), stack))) return InteractionResult.FAIL;
        if (!(level instanceof ServerLevel server)) return InteractionResult.SUCCESS;
        var dummy = new TrainingDummy(ModEntities.TRAINING_DUMMY.get(), server);
        dummy.configure(DummySettings.read(stack));
        Vec3 feet = Vec3.atBottomCenterOf(pos);
        float yaw = context.getHorizontalDirection().getOpposite().toYRot();
        dummy.snapTo(feet.x, feet.y, feet.z, yaw, 0);
        dummy.setYHeadRot(yaw);
        dummy.setYBodyRot(yaw);
        if (!server.noCollision(dummy, dummy.getBoundingBox()) || !server.isUnobstructed(dummy)
                || !server.addFreshEntity(dummy)) return InteractionResult.FAIL;
        stack.consume(1, player);
        server.gameEvent(player, GameEvent.ENTITY_PLACE, feet);
        return InteractionResult.CONSUME;
    }

    @Override public void appendHoverText(ItemStack stack, TooltipContext context, net.minecraft.world.item.component.TooltipDisplay display,
            java.util.function.Consumer<Component> lines, TooltipFlag flag) {
        super.appendHoverText(stack, context, display, lines, flag);
        lines.accept(Component.translatable("item.gwo.training_dummy.settings"));
        lines.accept(Component.translatable("item.gwo.training_dummy.health"));
        lines.accept(Component.translatable("item.gwo.training_dummy.equipment"));
    }
}
