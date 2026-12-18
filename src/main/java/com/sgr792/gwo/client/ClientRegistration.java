package com.sgr792.gwo.client;

import com.sgr792.gwo.GwoMod;
import com.sgr792.gwo.client.hud.GunHudEventHandler;
import com.sgr792.gwo.client.input.ClientInputEventHandler;
import com.sgr792.gwo.client.resource.ClientResourceReloadHandler;
import com.sgr792.gwo.client.camera.ScopeFovTransition;
import com.sgr792.gwo.client.render.entity.BulletRenderer;
import com.sgr792.gwo.client.render.entity.MovingTargetRenderer;
import com.sgr792.gwo.client.render.fx.FPMuzzleFlashEnvLightingRenderer;
import com.sgr792.gwo.client.render.fx.BulletDecalManager;
import com.sgr792.gwo.client.render.fx.LaserEffectRenderer;
import com.sgr792.gwo.client.thirdperson.StowedGunLayer;
import com.sgr792.gwo.entity.ModEntities;
import com.sgr792.gwo.item.GunData;
import com.sgr792.gwo.item.ContentWeaponItem;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.client.event.RegisterHudLayersEvent;
import net.minecraft.client.core.registries.ClientRegistries;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.gui.screens.MenuScreens;
import net.minecraft.core.registries.BuiltInRegistries;
import net.neoforged.neoforge.registries.RegisterEvent;
import net.neoforged.neoforge.client.event.AddClientReloadListenersEvent;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.extensions.common.IClientItemExtensions;
import net.neoforged.neoforge.client.extensions.common.RegisterClientExtensionsEvent;

/** Client resource, renderer and HUD registration; no gameplay event state. */
final class ClientRegistration {
    private ClientRegistration() {
    }

    public static void register(net.neoforged.bus.api.IEventBus modBus, GltfGunRenderer renderer,
                         ScopeFovTransition scopeFov, Runnable resetManifest) {
        ClientPayloadHandlers.register();
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(
                com.sgr792.gwo.client.render.gpu.BoneFeatureRenderer::register);
        modBus.addListener(ClientInputEventHandler::registerKeys);
        modBus.addListener(com.sgr792.gwo.client.gui.RefitPreviewRenderer::register);
        modBus.addListener(com.sgr792.gwo.client.render.GwoRenderTypes::register);
        modBus.addListener(com.sgr792.gwo.client.render.gpu.BonePipeline::register);
        modBus.addListener(WorkbenchTypography::registerResources);
        modBus.addListener((RegisterClientExtensionsEvent event) -> registerClientExtensions(event, renderer));
        modBus.addListener((AddClientReloadListenersEvent event) ->
                ClientResourceReloadHandler.register(event, scopeFov, resetManifest));
        modBus.addListener(com.sgr792.gwo.client.render.fx.PostPipeline::register);
        modBus.addListener(com.sgr792.gwo.client.render.scope.OpticPipeline::register);
        modBus.addListener(ClientRegistration::registerEntityRenderers);
        modBus.addListener(StowedGunLayer::registerState);
        modBus.addListener(com.sgr792.gwo.client.render.scope.ThermalSightRenderer::registerState);
        modBus.addListener(MovingTargetRenderer::registerModel);
        modBus.addListener(com.sgr792.gwo.client.render.entity.TrainingDummyRenderer::registerModels);
        modBus.addListener(ClientRegistration::registerPlayerLayers);
        modBus.addListener((RegisterHudLayersEvent event) -> registerHud(event, renderer));
    }

    public static void registerClientExtensions(RegisterClientExtensionsEvent event, GltfGunRenderer renderer) {
        LaserEffectRenderer.init();
        com.sgr792.gwo.client.render.fx.FlashlightModuleRenderer.init();
        BulletDecalManager.init();
        FPMuzzleFlashEnvLightingRenderer.init();
        IClientItemExtensions weaponExtensions = new IClientItemExtensions() {
            @Override
            public net.minecraft.client.model.HumanoidModel.ArmPose getArmPose(
                    net.minecraft.world.entity.LivingEntity entity,
                    net.minecraft.world.InteractionHand hand, ItemStack stack) {
                if (hand == net.minecraft.world.InteractionHand.OFF_HAND
                        && StowedGunLayer.isStowedOffhand(entity, stack)) {
                    return net.minecraft.client.model.HumanoidModel.ArmPose.EMPTY;
                }
                return null;
            }

            @Override
            public boolean applyCustomHandTransform(PoseStack poseStack, net.minecraft.client.renderer.state.level.PlayerRenderState player, HumanoidArm arm,
                                                   ItemStack itemInHand, float partialTick,
                                                   float equipProcess, float swingProcess) {
                if (itemInHand.getItem() instanceof ContentWeaponItem && GunData.contentId(itemInHand) != null) {
                    return true;
                }
                return false;
            }
        };
        java.util.List<net.minecraft.world.item.Item> renderedItems = new java.util.ArrayList<>();
        GwoMod.GUN_CATEGORY_ITEMS.values().forEach(item -> renderedItems.add(item.get()));
        renderedItems.add(GwoMod.TRANSFORMING_GUN.get());
        renderedItems.add(GwoMod.MELEE_WEAPON.get());
        renderedItems.add(GwoMod.ATTACHMENT.get());
        event.registerItem(weaponExtensions, renderedItems.toArray(net.minecraft.world.item.Item[]::new));
    }

    public static void registerEntityRenderers(RegisterEvent event) {
        event.register(ClientRegistries.ITEM_MODEL_TYPE, net.minecraft.resources.Identifier.fromNamespaceAndPath("gwo", "content"),
                () -> GwoItemModel.Unbaked.CODEC);
        event.register(ClientRegistries.MENU_SCREEN, entries -> entries.register(
                BuiltInRegistries.MENU.getKey(com.sgr792.gwo.workbench.WorkbenchRegistration.MENU.get()),
                (MenuScreens.ScreenConstructor<com.sgr792.gwo.workbench.WorkbenchMenu, WorkbenchScreen>) WorkbenchScreen::new));
        event.register(ClientRegistries.ENTITY_RENDERER, entries -> {
            entries.register(ModEntities.BULLET.getId(), (EntityRendererProvider<com.sgr792.gwo.entity.projectile.BulletEntity>) BulletRenderer::new);
            entries.register(ModEntities.TRAINING_DUMMY.getId(), (EntityRendererProvider<com.sgr792.gwo.entity.target.TrainingDummy>)
                    com.sgr792.gwo.client.render.entity.TrainingDummyRenderer::new);
            // NeoForge's renderer registry requires a distinct provider per entity ID.
            entries.register(ModEntities.MOVING_TARGET.getId(),
                    (EntityRendererProvider<com.sgr792.gwo.entity.target.MovingTargetCart>) MovingTargetRenderer::new);
            entries.register(ModEntities.STRAW_TARGET_CART.getId(),
                    (EntityRendererProvider<com.sgr792.gwo.entity.target.MovingTargetCart>) MovingTargetRenderer::new);
            entries.register(ModEntities.TRAINING_TARGET.getId(), (EntityRendererProvider<com.sgr792.gwo.entity.target.TrainingTargetEntity>)
                    com.sgr792.gwo.client.render.entity.TrainingTargetRenderer::new);
        });
        event.register(ClientRegistries.BLOCK_ENTITY_RENDERER, entries -> {
            entries.register(com.sgr792.gwo.workbench.WorkbenchRegistration.ENTITY.getId(),
                    (BlockEntityRendererProvider<com.sgr792.gwo.workbench.WorkbenchEntity, com.sgr792.gwo.client.render.WorkbenchRenderer.State>)
                            com.sgr792.gwo.client.render.WorkbenchRenderer::new);
            entries.register(com.sgr792.gwo.entity.target.TargetRegistration.ENTITY.getId(),
                    (BlockEntityRendererProvider<com.sgr792.gwo.entity.target.TargetBlockEntity, com.sgr792.gwo.client.render.TargetBlockRenderer.State>)
                            com.sgr792.gwo.client.render.TargetBlockRenderer::new);
        });
    }

    public static void registerPlayerLayers(EntityRenderersEvent.AddLayers event) {
        for (net.minecraft.world.entity.player.PlayerModelType skin : event.getSkins()) {
            var renderer = event.getPlayerRenderer(skin);
            if (renderer != null) {
                renderer.addLayer(new StowedGunLayer(renderer));
            }
        }
    }

    public static void registerHud(RegisterHudLayersEvent event, GltfGunRenderer renderer) {
        GunHudEventHandler.register(event, renderer,
                ClientInputEventHandler.cycleModeKey(), ClientInputEventHandler.tacticalStanceKey());
    }
}
