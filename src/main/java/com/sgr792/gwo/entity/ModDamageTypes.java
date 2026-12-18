package com.sgr792.gwo.entity;

import com.sgr792.gwo.GwoMod;
import net.minecraft.core.Holder;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;

/** Damage-type keys used by server-authoritative GWO projectiles. */
public final class ModDamageTypes {
    public static final ResourceKey<DamageType> BULLET = key("bullet");
    public static final ResourceKey<DamageType> ARMOR_PIERCING_BULLET = key("armor_piercing_bullet");
    public static final TagKey<DamageType> BULLETS = TagKey.create(
            Registries.DAMAGE_TYPE, id("bullets"));
    public static final TagKey<EntityType<?>> HEADSHOT_IMMUNE = TagKey.create(
            Registries.ENTITY_TYPE, id("headshot_immune"));

    private ModDamageTypes() {
    }

    public static DamageSource bullet(RegistryAccess access, Entity projectile, Entity shooter,
                                      boolean armorPiercing) {
        ResourceKey<DamageType> key = armorPiercing ? ARMOR_PIERCING_BULLET : BULLET;
        Holder.Reference<DamageType> holder = access.lookupOrThrow(Registries.DAMAGE_TYPE)
                .getOrThrow(key);
        return new DamageSource(holder, projectile, shooter);
    }

    private static ResourceKey<DamageType> key(String path) {
        return ResourceKey.create(Registries.DAMAGE_TYPE, id(path));
    }

    private static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, path);
    }
}
