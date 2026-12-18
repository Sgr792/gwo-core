package com.sgr792.gwo.modular;

import com.sgr792.gwo.content.WeaponContentRegistry;
import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.item.FireMode;
import com.sgr792.gwo.item.GunData;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

public abstract class Gun extends Module implements IGunModule {
    protected Gun(Identifier id) {
        super(id);
    }

    @Override
    public Identifier contentId(ItemStack stack) {
        return GunData.contentId(stack);
    }

    @Override
    public GunDefinition definition(ItemStack stack) {
        return WeaponContentRegistry.get(contentId(stack));
    }

    @Override
    public FireMode getFireMode(ItemStack stack) {
        return GunData.mode(stack);
    }

    @Override
    public boolean isStuck(ItemStack stack) {
        return rootNodeTag(stack).getBooleanOr("stuck", false);
    }

    @Override
    public String getUsingSightId(ItemStack stack) {
        String value = GunData.usingSightId(stack);
        return value.isBlank() ? NONE : value;
    }

    @Override
    public int getAmmoLeft(ItemStack stack) {
        return GunData.ammo(stack);
    }

    @Override
    public void setAmmoLeft(ItemStack stack, int ammo) {
        GunData.setAmmo(stack, ammo);
    }

    @Override
    public int getAmmoCapacity(ItemStack stack) {
        return GunData.capacity(stack);
    }

    @Override
    public String rootNodeId(ItemStack stack) {
        return GunData.rootNodeId(stack);
    }

    @Override
    public CompoundTag rootNodeTag(ItemStack stack) {
        return GunData.rootNodeTag(stack);
    }

    @Override
    public ListTag getModulesTag(ItemStack stack) {
        return GunData.modulesTag(stack);
    }

    @Override
    public void setModulesTag(ItemStack stack, ListTag modules) {
        GunData.setModulesTag(stack, modules);
    }

    @Override
    public void setPropertiesTag(ItemStack stack, CompoundTag properties) {
        GunData.setPropertiesTag(stack, properties);
    }

    @Override
    public String getIdentityId(ItemStack stack) {
        return GunData.identityId(stack);
    }

    @Override
    public int getModifyId(ItemStack stack) {
        return GunData.modifyId(stack);
    }

    @Override
    public void setModifyId(ItemStack stack, int modifyId) {
        GunData.setModifyId(stack, modifyId);
    }

    @Override
    public void notifyDataChanged(ItemStack stack) {
        GunData.notifyDataChanged(stack);
    }

    @Override
    public boolean dataChanged(ItemStack stack) {
        return GunData.dataChanged(stack);
    }

    protected float property(ItemStack stack, String key, float fallback) {
        CompoundTag properties = GunData.propertiesTag(stack);
        return properties.contains(key) ? properties.getFloatOr(key, 0F) : fallback;
    }

    @Override
    public float getWeight(ItemStack stack) {
        return property(stack, "weight", 1.0F);
    }

    @Override
    public float getStability(ItemStack stack) {
        return property(stack, "stability", 1.0F);
    }

    @Override
    public float getRecoilControl(ItemStack stack) {
        return property(stack, "recoil_control", 1.0F);
    }

    @Override
    public float getAgility(ItemStack stack) {
        return property(stack, "agility", 1.0F);
    }

    @Override
    public float getImpulse(ItemStack stack) {
        return property(stack, "impulse", 1.0F);
    }

    @Override
    public float getAimingSpeed(ItemStack stack) {
        return property(stack, "aiming_speed", 1.0F);
    }

    @Override
    public float getScopeRate(ItemStack stack) {
        return Math.max(1.0F, GunData.scopeRate(stack));
    }

    @Override
    public String getReticleNode(ItemStack stack) {
        String value = GunData.reticleNode(stack);
        return value.isBlank() ? "" : value;
    }
}
