package com.sgr792.gwo.entity.target;

import com.sgr792.gwo.GwoMod;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.ShapelessRecipe;

/** Preserve the normal shapeless recipe book entry and transfer only the validated target settings. */
final class StrawTargetCartRecipe extends ShapelessRecipe {
    private StrawTargetCartRecipe(ShapelessRecipe base) {
        super(new CommonInfo(base.showNotification()), new CraftingBookInfo(base.category(), base.group()),
                base.result(), base.placementInfo().ingredients());
    }

    @Override
    public ItemStack assemble(CraftingInput input) {
        ItemStack result = super.assemble(input);
        for (ItemStack ingredient : input.items()) {
            if (ingredient.is(GwoMod.TRAINING_DUMMY.get())) {
                DummySettings settings = DummySettings.read(ingredient);
                if (!settings.equals(DummySettings.DEFAULT)) settings.write(result);
                break;
            }
        }
        return result;
    }

    @Override
    public RecipeSerializer<ShapelessRecipe> getSerializer() {
        return TargetRegistration.STRAW_CART_RECIPE.get();
    }

    static RecipeSerializer<ShapelessRecipe> serializer() {
        return new RecipeSerializer<>(
                ShapelessRecipe.MAP_CODEC.xmap(StrawTargetCartRecipe::new, recipe -> recipe),
                ShapelessRecipe.STREAM_CODEC.map(StrawTargetCartRecipe::new, recipe -> recipe));
    }
}
