package com.sgr792.gwo.entity.target;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.*;
import net.neoforged.neoforge.registries.*;
public final class TargetRegistration {
 private static final DeferredRegister<RecipeSerializer<?>> RECIPES=DeferredRegister.create(Registries.RECIPE_SERIALIZER,"gwo");
 static final DeferredHolder<RecipeSerializer<?>, RecipeSerializer<net.minecraft.world.item.crafting.ShapelessRecipe>> STRAW_CART_RECIPE =
         RECIPES.register("straw_target_cart", StrawTargetCartRecipe::serializer);
 public static final DeferredRegister.Blocks BLOCKS=DeferredRegister.createBlocks("gwo");
 public static final DeferredBlock<TargetBlock> BLOCK=BLOCKS.registerBlock("training_target",TargetBlock::new,() -> BlockBehaviour.Properties.of().mapColor(MapColor.METAL).strength(2F).sound(net.minecraft.world.level.block.sounds.BlockSoundSets.METAL).noOcclusion().pushReaction(PushReaction.IMMOVEABLE));
 public static final DeferredRegister<BlockEntityType<?>> ENTITIES=DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE,"gwo");
 public static final DeferredHolder<BlockEntityType<?>,BlockEntityType<TargetBlockEntity>> ENTITY=ENTITIES.register("training_target",()->new BlockEntityType<>(TargetBlockEntity::new,BLOCK.get()));
 public static void register(net.neoforged.bus.api.IEventBus bus){
     BLOCKS.register(bus);
     ENTITIES.register(bus);
     RECIPES.register(bus);
 }
}
