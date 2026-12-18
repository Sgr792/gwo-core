package com.sgr792.gwo.client.hud;

import com.mojang.blaze3d.platform.InputConstants;
import com.sgr792.gwo.client.input.ClientInputEventHandler;
import com.sgr792.gwo.workbench.WorkbenchBlock;
import com.sgr792.gwo.workbench.WorkbenchEntity;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.BellBlock;
import net.minecraft.world.level.block.ButtonBlock;
import net.minecraft.world.level.block.CakeBlock;
import net.minecraft.world.level.block.CandleCakeBlock;
import net.minecraft.world.level.block.CaveVines;
import net.minecraft.world.level.block.ChiseledBookShelfBlock;
import net.minecraft.world.level.block.CommandBlock;
import net.minecraft.world.level.block.ComparatorBlock;
import net.minecraft.world.level.block.ComposterBlock;
import net.minecraft.world.level.block.DaylightDetectorBlock;
import net.minecraft.world.level.block.DecoratedPotBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.DragonEggBlock;
import net.minecraft.world.level.block.EnderChestBlock;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.FlowerPotBlock;
import net.minecraft.world.level.block.JigsawBlock;
import net.minecraft.world.level.block.JukeboxBlock;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.LightBlock;
import net.minecraft.world.level.block.NoteBlock;
import net.minecraft.world.level.block.RedStoneOreBlock;
import net.minecraft.world.level.block.RedstoneWireBlock;
import net.minecraft.world.level.block.RepeaterBlock;
import net.minecraft.world.level.block.RespawnAnchorBlock;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.level.block.SignBlock;
import net.minecraft.world.level.block.StructureBlock;
import net.minecraft.world.level.block.SweetBerryBushBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.entity.npc.villager.AbstractVillager;
import net.minecraft.world.entity.vehicle.boat.Boat;
import com.sgr792.gwo.mixin.EntityPassengerInvoker;
import net.minecraft.world.entity.vehicle.minecart.Minecart;
import org.jetbrains.annotations.Nullable;

final class BlockInteractionHint {
    private static BlockPos lastPos;
    private static BlockState lastState;
    private static int lastTick;
    private static boolean available;
    private static InputConstants.Key lastKey;
    private static Component label;

    private BlockInteractionHint() {}

    @Nullable
    static Component message(Minecraft minecraft) {
        var key = ClientInputEventHandler.interactKey();
        var player = minecraft.player;
        var level = minecraft.level;
        if (key.isUnbound() || level == null || player == null || player.isSpectator() || player.isSecondaryUseActive()) return null;
        var target = ClientInputEventHandler.targetForInteraction(minecraft);
        if (target instanceof EntityHitResult entityHit) {
            var entity = entityHit.getEntity();
            boolean canTrade = entity instanceof AbstractVillager trader && !trader.isBaby() && !trader.isTrading()
                    && !trader.isSleeping();
            boolean canRide = !player.isPassenger() && (entity instanceof Boat boat && ((EntityPassengerInvoker) boat).gwo$canAddPassenger(player)
                    || entity instanceof Minecart && !entity.isVehicle());
            return canTrade || canRide ? keyLabel(key) : null;
        }
        if (!(target instanceof BlockHitResult hit)) return null;
        var pos = hit.getBlockPos();
        if (!level.getWorldBorder().isWithinBounds(pos)) return null;
        var state = level.getBlockState(pos);
        // A single block face can contain both actionable and inactive regions.
        boolean preciseHit = state.getBlock() instanceof BellBlock || state.getBlock() instanceof ChiseledBookShelfBlock;
        if (preciseHit || player.tickCount != lastTick || !pos.equals(lastPos) || state != lastState) {
            lastPos = pos.immutable();
            lastState = state;
            lastTick = player.tickCount;
            available = showsHint(level, hit, state, player);
        }
        if (!available) return null;
        return keyLabel(key);
    }

    private static Component keyLabel(net.minecraft.client.KeyMapping key) {
        if (!key.getKey().equals(lastKey)) {
            lastKey = key.getKey();
            label = Component.translatable("hud.gwo.interact", key.getTranslatedKeyMessage());
        }
        return label;
    }

    private static boolean showsHint(ClientLevel level, BlockHitResult hit, BlockState state, Player player) {
        var pos = hit.getBlockPos();
        var block = state.getBlock();
        if (block instanceof DoorBlock door) return door.type().canOpenByHand();
        if (block instanceof TrapDoorBlock trapdoor) return trapdoor.getType().canOpenByHand();
        if (block instanceof ButtonBlock) return !state.getValue(ButtonBlock.POWERED);
        if (block instanceof EnderChestBlock) {
            var above = pos.above();
            return !level.getBlockState(above).isRedstoneConductor(level, above);
        }
        if (block instanceof ShulkerBoxBlock) {
            return level.getBlockEntity(pos) instanceof ShulkerBoxBlockEntity box
                    && ShulkerBoxBlock.canOpen(state, level, pos, box);
        }
        if (block instanceof BellBlock bell) {
            return bell.isProperHit(state, hit.getDirection(), hit.getLocation().y - pos.getY());
        }
        if (block instanceof ChiseledBookShelfBlock shelf) {
            var slot = shelf.getHitSlot(hit, state.getValue(ChiseledBookShelfBlock.FACING));
            return slot.isPresent() && state.getValue(ChiseledBookShelfBlock.SLOT_OCCUPIED_PROPERTIES.get(slot.getAsInt()));
        }
        if (block instanceof SignBlock sign) {
            if (!(level.getBlockEntity(pos) instanceof SignBlockEntity entity)) return false;
            var slot = entity.getSlotPlayerIsFacing(player);
            return entity.getText(slot).hasAnyClickCommands(player.isTextFilteringEnabled())
                    || (!entity.isWaxed() && player.mayBuild() && !sign.otherPlayerIsEditingSign(player, entity)
                    && entity.getText(slot).hasEditableText(player.isTextFilteringEnabled()));
        }
        if (block instanceof RepeaterBlock || block instanceof ComparatorBlock || block instanceof DaylightDetectorBlock) {
            return player.mayBuild();
        }
        if (block instanceof RedstoneWireBlock wire) {
            if (!player.mayBuild()) return false;
            boolean cross = RedstoneWireBlock.isCross(state);
            if (!cross && !RedstoneWireBlock.isDot(state)) return false;
            var next = (cross ? wire.defaultBlockState() : wire.crossState).setValue(RedstoneWireBlock.POWER, state.getValue(RedstoneWireBlock.POWER));
            return wire.getConnectionState(level, next, pos) != state;
        }
        if (block instanceof RedStoneOreBlock) return !state.getValue(RedStoneOreBlock.LIT);
        if (block instanceof ComposterBlock) return state.getValue(ComposterBlock.LEVEL) == ComposterBlock.READY;
        if (block instanceof JukeboxBlock) return state.getValue(JukeboxBlock.HAS_RECORD);
        if (block instanceof FlowerPotBlock pot) return pot.getPotted() != Blocks.AIR;
        if (block instanceof SweetBerryBushBlock) return state.getValue(SweetBerryBushBlock.AGE) >= 2;
        if (block instanceof CaveVines) return CaveVines.hasGlowBerries(state);
        if (block instanceof CakeBlock || block instanceof CandleCakeBlock) return player.canEat(false);
        if (block instanceof RespawnAnchorBlock) {
            int charges = state.getValue(RespawnAnchorBlock.CHARGE);
            return charges > 0 && (charges == RespawnAnchorBlock.MAX_CHARGES || !player.getOffhandItem().is(Items.GLOWSTONE));
        }
        if (block instanceof FenceBlock) return !net.minecraft.world.entity.Leashable.leashableInArea(level, net.minecraft.world.phys.Vec3.atCenterOf(pos), mob -> mob.getLeashHolder() == player).isEmpty();
        if (block instanceof CommandBlock || block instanceof StructureBlock || block instanceof JigsawBlock || block instanceof LightBlock) {
            return player.canUseGameMasterBlocks();
        }
        if (block instanceof WorkbenchBlock) return level.getBlockEntity(WorkbenchBlock.origin(pos, state)) instanceof WorkbenchEntity;
        // The fletching table inherits a crafting menu provider but passes normal use.
        if (block == net.minecraft.world.level.block.Blocks.FLETCHING_TABLE) return false;
        return block instanceof BedBlock || block instanceof LeverBlock || block instanceof FenceGateBlock
                || block instanceof NoteBlock || block instanceof DragonEggBlock || block instanceof DecoratedPotBlock
                || state.getMenuProvider(level, pos) != null;
    }
}
