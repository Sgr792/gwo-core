package com.sgr792.gwo.workbench;

import com.sgr792.gwo.GwoMod;

import net.minecraft.core.registries.Registries;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;
import net.neoforged.neoforge.common.extensions.IMenuTypeExtension;
import net.neoforged.neoforge.registries.*;

public final class WorkbenchRegistration {
    public static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks("gwo");
    public static final DeferredBlock<WorkbenchBlock> BLOCK =
            BLOCKS.registerBlock(
                    "gunsmith_workbench",
                    WorkbenchBlock::new,
                    () -> BlockBehaviour.Properties.of()
                            .mapColor(MapColor.METAL)
                            .strength(3.5F)
                            .sound(net.minecraft.world.level.block.sounds.BlockSoundSets.METAL)
                            .noOcclusion()
                            .pushReaction(PushReaction.IMMOVEABLE));
    public static final DeferredRegister<BlockEntityType<?>> ENTITIES =
            DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, "gwo");
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<WorkbenchEntity>>
            ENTITY =
                    ENTITIES.register(
                            "gunsmith_workbench",
                            () ->
                                    new BlockEntityType<>(WorkbenchEntity::new, BLOCK.get()));
    public static final DeferredRegister<MenuType<?>> MENUS =
            DeferredRegister.create(Registries.MENU, "gwo");
    public static final DeferredHolder<MenuType<?>, MenuType<WorkbenchMenu>> MENU =
            MENUS.register(
                    "gunsmith_workbench", () -> IMenuTypeExtension.create(WorkbenchMenu::client));
    public static final DeferredItem<net.minecraft.world.item.BlockItem> ITEM =
            GwoMod.ITEMS.registerSimpleBlockItem("gunsmith_workbench", BLOCK);

    public static void register(net.neoforged.bus.api.IEventBus bus) {
        BLOCKS.register(bus);
        ENTITIES.register(bus);
        MENUS.register(bus);
    }
}
