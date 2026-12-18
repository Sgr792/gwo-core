package com.sgr792.gwo.entity;

import com.sgr792.gwo.GwoMod;
import com.sgr792.gwo.entity.target.MovingTargetCart;
import com.sgr792.gwo.entity.target.StrawTargetCart;
import com.sgr792.gwo.entity.target.TrainingDummy;
import net.neoforged.neoforge.event.entity.EntityAttributeCreationEvent;
import com.sgr792.gwo.entity.projectile.BulletEntity;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class ModEntities {
    public static final DeferredRegister<EntityType<?>> ENTITIES =
            DeferredRegister.create(Registries.ENTITY_TYPE, GwoMod.MOD_ID);

    public static final DeferredHolder<EntityType<?>, EntityType<BulletEntity>> BULLET =
            ENTITIES.register("bullet", () -> EntityType.Builder
                    .of(BulletEntity::new, MobCategory.MISC)
                    .noSummon()
                    .noSave()
                    .fireImmune()
                    .clientTrackingRange(5)
                    .updateInterval(5)
                    .dontTrackDeltas()
                    .sized(0.0625F, 0.0625F)
                    .build(net.minecraft.resources.ResourceKey.create(Registries.ENTITY_TYPE, net.minecraft.resources.Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, "bullet"))));

    public static final DeferredHolder<EntityType<?>, EntityType<com.sgr792.gwo.entity.target.TrainingTargetEntity>> TRAINING_TARGET =
            ENTITIES.register("training_target", () -> EntityType.Builder
                    .of(com.sgr792.gwo.entity.target.TrainingTargetEntity::new, MobCategory.MISC)
                    .fireImmune().sized(1.0F, 2.0F).clientTrackingRange(10).updateInterval(20)
                    .dontTrackDeltas().build(net.minecraft.resources.ResourceKey.create(Registries.ENTITY_TYPE, net.minecraft.resources.Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, "training_target"))));

    public static final DeferredHolder<EntityType<?>, EntityType<MovingTargetCart>> MOVING_TARGET =
            ENTITIES.register("moving_target", () -> EntityType.Builder
                    .of(MovingTargetCart::new, MobCategory.MISC)
                    .sized(.98F, MovingTargetCart.STANDING_HEIGHT).clientTrackingRange(10).updateInterval(2)
                    .build(net.minecraft.resources.ResourceKey.create(Registries.ENTITY_TYPE, net.minecraft.resources.Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, "moving_target"))));

    public static final DeferredHolder<EntityType<?>, EntityType<TrainingDummy>> TRAINING_DUMMY =
            ENTITIES.register("training_dummy", () -> EntityType.Builder.of(TrainingDummy::new, MobCategory.MISC)
                    .sized(1.125F, 2.10F).eyeHeight(1.90F).clientTrackingRange(10).build(net.minecraft.resources.ResourceKey.create(Registries.ENTITY_TYPE, net.minecraft.resources.Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, "training_dummy"))));

    public static final DeferredHolder<EntityType<?>, EntityType<StrawTargetCart>> STRAW_TARGET_CART =
            ENTITIES.register("straw_target_cart", () -> EntityType.Builder.of(StrawTargetCart::new, MobCategory.MISC)
                    .sized(.98F, .25F).clientTrackingRange(10).updateInterval(2).build(net.minecraft.resources.ResourceKey.create(Registries.ENTITY_TYPE, net.minecraft.resources.Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, "straw_target_cart"))));

    public static void registerAttributes(EntityAttributeCreationEvent event) {
        event.put(TRAINING_DUMMY.get(), TrainingDummy.attributes().build());
    }

    private ModEntities() {
    }
}
