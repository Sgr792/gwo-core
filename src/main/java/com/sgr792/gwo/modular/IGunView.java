package com.sgr792.gwo.modular;

import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.item.FireMode;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

public interface IGunView {
    Identifier contentId(ItemStack stack);
    GunDefinition definition(ItemStack stack);
    int getAmmoLeft(ItemStack stack);
    int getAmmoCapacity(ItemStack stack);
    FireMode getFireMode(ItemStack stack);
    boolean isStuck(ItemStack stack);
    String getUsingSightId(ItemStack stack);
    float getWeight(ItemStack stack);
    float getStability(ItemStack stack);
    float getRecoilControl(ItemStack stack);
    float getAgility(ItemStack stack);
    float getImpulse(ItemStack stack);
    float getAimingSpeed(ItemStack stack);
    float getScopeRate(ItemStack stack);
    String getReticleNode(ItemStack stack);
    String rootNodeId(ItemStack stack);
    CompoundTag rootNodeTag(ItemStack stack);
    ListTag getModulesTag(ItemStack stack);
    String getIdentityId(ItemStack stack);
    int getModifyId(ItemStack stack);
    boolean dataChanged(ItemStack stack);
}
