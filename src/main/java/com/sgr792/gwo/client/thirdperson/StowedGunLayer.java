package com.sgr792.gwo.client.thirdperson;

import com.mojang.blaze3d.vertex.PoseStack;
import com.sgr792.gwo.compat.IrisCompat;
import com.sgr792.gwo.content.WeaponContentRegistry;
import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.item.ContentWeaponItem;
import com.sgr792.gwo.item.GunData;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.entity.ClientAvatarEntity;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.state.ArmedEntityRenderState;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.resources.Identifier;
import net.minecraft.util.context.ContextKey;
import net.minecraft.world.entity.Avatar;
import net.neoforged.neoforge.client.renderstate.AvatarRenderStateModifier;
import net.neoforged.neoforge.client.renderstate.RegisterRenderStateModifiersEvent;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.joml.Quaternionf;

/** Renders the player's offhand gun as a passive weapon attached to the torso. */
public final class StowedGunLayer extends RenderLayer<AvatarRenderState, PlayerModel> {
    public StowedGunLayer(RenderLayerParent<AvatarRenderState, PlayerModel> parent) {
        super(parent);
    }

    private record Stowed(ItemStack item, ItemStackRenderState model, GunDefinition definition, boolean visible) {}
    private static final ContextKey<Stowed> STOWED = new ContextKey<>(Identifier.fromNamespaceAndPath("gwo", "stowed"));

    public static void registerState(RegisterRenderStateModifiersEvent event) {
        event.registerAvatarEntityModifier(new AvatarRenderStateModifier() {
            @Override public <T extends Avatar & ClientAvatarEntity> void accept(T avatar, AvatarRenderState state) {
                ThirdPersonPlayerArmPoseApplier.extract(avatar, state);
                if (!(avatar instanceof AbstractClientPlayer player)) return;
                ItemStack stack = player.getOffhandItem();
                GunDefinition definition = stowedDefinition(player, stack);
                if (definition == null) return;
                var item = new ItemStackRenderState();
                boolean visible = visible(player, definition.offhandStowed());
                if (visible) Minecraft.getInstance().getItemModelResolver()
                        .updateForLiving(item, stack, ItemDisplayContext.FIXED, player);
                state.setRenderData(STOWED, new Stowed(stack.copy(), item, definition, visible));
            }
        });
    }

    public static boolean hasStowedItem(ArmedEntityRenderState state) {
        return state.getRenderData(STOWED) != null;
    }

    @Override
    public void submit(PoseStack poseStack, SubmitNodeCollector collector, int packedLight,
                       AvatarRenderState state, float netHeadYaw, float headPitch) {
        Stowed stowed = state.getRenderData(STOWED);
        if (stowed == null || !stowed.visible()) return;
        GunDefinition definition = stowed.definition();
        ItemStack stack = stowed.item();
        GunDefinition.OffhandStowedSettings settings = definition.offhandStowed();
        if (IrisCompat.isRenderingShadowPass() && !settings.castShadow()) return;
        float[] translation = settings.translation();
        float[] rotation = settings.rotation();
        float scale = settings.scale();
        poseStack.pushPose();
        try {
            getParentModel().body.translateAndRotate(poseStack);
            try (var grip = definition.dualWield() ? ThirdPersonDualGrip.stowed(stack, poseStack) : null;
                 var ignored = StowedGunRenderContext.enter()) {
                poseStack.translate(translation[0], translation[1], translation[2]);
                poseStack.rotate(stowedRotation(rotation));
                poseStack.scale(scale, scale, scale);
                stowed.model().submit(poseStack, collector, packedLight, OverlayTexture.NO_OVERLAY, state.outlineColor);
            }
        } finally {
            poseStack.popPose();
        }
    }

    /**
     * Applies body-space roll last. This keeps rotation.z intuitive: 45 degrees
     * always means a 45-degree diagonal across the player's back, independent of
     * the model-facing correction in rotation.x/rotation.y.
     */
    static Quaternionf stowedRotation(float[] rotation) {
        return new Quaternionf()
                .rotationZ((float) Math.toRadians(rotation[2]))
                .rotateY((float) Math.toRadians(rotation[1]))
                .rotateX((float) Math.toRadians(rotation[0]));
    }

    public static boolean isStowedOffhand(net.minecraft.world.entity.LivingEntity entity,
                                          ItemStack stack) {
        return stowedDefinition(entity, stack) != null;
    }

    /**
     * Returns whether this stack is authored as a stowed offhand weapon without consulting the
     * player's current inventory. FirstPersonHandsAndItemsRenderer can submit its cached offhand stack for one
     * frame after the swap-hands packet has already moved that gun into the main hand.
     */
    public static boolean hidesFirstPersonOffhand(ItemStack stack) {
        if (stack == null || stack.isEmpty()
                || !(stack.getItem() instanceof ContentWeaponItem)
                || GunData.contentId(stack) == null) {
            return false;
        }
        GunDefinition definition = WeaponContentRegistry.get(GunData.contentId(stack));
        return definition != null && definition.offhandStowed().enabled();
    }

    static boolean withinRenderDistance(double distanceSquared, float maxRenderDistance) {
        if (maxRenderDistance <= 0.0F) return false;
        double limit = maxRenderDistance;
        return distanceSquared <= limit * limit;
    }

    private static GunDefinition stowedDefinition(net.minecraft.world.entity.LivingEntity entity,
                                                  ItemStack stack) {
        if (!(entity instanceof net.minecraft.world.entity.player.Player)
                || stack == null
                || stack.isEmpty()
                || !ItemStack.matches(stack, entity.getOffhandItem())
                || !(stack.getItem() instanceof ContentWeaponItem)
                || GunData.contentId(stack) == null) {
            return null;
        }
        GunDefinition definition = WeaponContentRegistry.get(GunData.contentId(stack));
        return definition != null && definition.offhandStowed().enabled() ? definition : null;
    }

    private static boolean visible(AbstractClientPlayer player,
                                   GunDefinition.OffhandStowedSettings settings) {
        Minecraft minecraft = Minecraft.getInstance();
        if (player.isSpectator() || player.isInvisible()) return false;
        if (player == minecraft.player && minecraft.options.getCameraType().isFirstPerson()) return false;
        if (IrisCompat.isRenderingShadowPass() && !settings.castShadow()) return false;
        double distanceSquared = minecraft.gameRenderer.mainCamera().position()
                .distanceToSqr(player.position());
        return withinRenderDistance(distanceSquared, settings.maxRenderDistance());
    }
}
