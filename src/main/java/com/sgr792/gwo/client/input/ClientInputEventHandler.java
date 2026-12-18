package com.sgr792.gwo.client.input;

import com.mojang.blaze3d.platform.InputConstants;
import com.sgr792.gwo.GwoMod;
import com.sgr792.gwo.client.GunInteractionInput;
import com.sgr792.gwo.client.animation.DeferredHotbarHandoff;
import com.sgr792.gwo.client.SprintFireInput;
import com.sgr792.gwo.item.ContentGunItem;
import com.sgr792.gwo.item.ContentWeaponItem;
import com.sgr792.gwo.item.GunData;
import com.sgr792.gwo.workbench.WorkbenchBlock;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import org.jetbrains.annotations.Nullable;

@EventBusSubscriber(modid = GwoMod.MOD_ID, value = Dist.CLIENT)
public final class ClientInputEventHandler {
    private static final KeyMapping.Category CATEGORY = KeyMapping.Category.register(
            net.minecraft.resources.Identifier.fromNamespaceAndPath("gwo", "controls"));
    private static final KeyMapping AIM = new KeyMapping("key.gwo.aim", InputConstants.Type.MOUSE, InputConstants.MOUSE_BUTTON_RIGHT, CATEGORY);
    private static final KeyMapping INTERACT = new KeyMapping("key.gwo.interact", KeyConflictContext.IN_GAME,
            InputConstants.Type.KEYBOARD, InputConstants.KEY_O, CATEGORY);
    private static final AimInputState AIM_STATE = new AimInputState();

    public static void tickAim(Minecraft minecraft, boolean blocked) {
        boolean clicked = false;
        while (AIM.consumeClick()) clicked = true;
        var player = minecraft.player;
        var gun = player == null ? net.minecraft.world.item.ItemStack.EMPTY : player.getMainHandItem();
        var definition = com.sgr792.gwo.content.WeaponContentRegistry.get(GunData.contentId(gun));
        boolean eligible = !blocked && minecraft.gui.screen() == null && minecraft.isWindowActive()
                && player != null && !player.isDeadOrDying() && definition != null
                && !definition.isMeleeWeapon() && !definition.dualWield() && gun.getItem() instanceof ContentWeaponItem;
        AIM_STATE.update(GunData.identityId(gun), eligible, AIM.isDown(), clicked,
                minecraft.options.keySprint.isDown(), com.sgr792.gwo.config.GwoClientConfig.TOGGLE_AIM.get());
    }

    public static boolean aimRequested() { return AIM_STATE.requested(); }
    public static boolean secondaryFireDown() { return AIM.isDown(); }

    @SubscribeEvent
    public static void deferHotbarScroll(InputEvent.MouseScrollingEvent event) {
        var player = Minecraft.getInstance().player;
        if (player == null || player.isSpectator()) return;
        int wheel = event.getAccumulatedScrollY();
        if (wheel == 0) wheel = -event.getAccumulatedScrollX();
        if (DeferredHotbarHandoff.requestScroll(player.getInventory(), wheel)) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void gunMousePress(InputEvent.MouseButton.Post event) {
        if (event.getAction() != InputConstants.PRESS) return;
        int button = event.getButton();
        if (INTERACT.isActiveAndMatches(InputConstants.Type.MOUSE.getOrCreate(button))) interactWithTarget();
        SprintFireInput.INSTANCE.capturePress((Minecraft.getInstance().options.keyAttack.matches(InputConstants.Type.MOUSE.getOrCreate(button)) ? SprintFireInput.PRIMARY : 0)
                | (AIM.matches(InputConstants.Type.MOUSE.getOrCreate(button)) ? SprintFireInput.SECONDARY : 0));
    }

    @SubscribeEvent
    public static void gunKeyPress(InputEvent.Key event) {
        if (event.getAction() != InputConstants.PRESS) return;
        var key = event.getKeyEvent();
        if (INTERACT.isActiveAndMatches(InputConstants.getKey(key))) interactWithTarget();
        SprintFireInput.INSTANCE.capturePress((Minecraft.getInstance().options.keyAttack.matches(key) ? SprintFireInput.PRIMARY : 0)
                | (AIM.matches(key) ? SprintFireInput.SECONDARY : 0));
    }
    public static void clearAim() { AIM_STATE.clear(); }
    public static void cancelToggleAim() { AIM_STATE.cancelToggle(); }

    private static void interactWithTarget() {
        Minecraft minecraft = Minecraft.getInstance();
        var target = targetForInteraction(minecraft);
        if (target == null) return;
        var player = minecraft.player;
        var hand = InteractionHand.MAIN_HAND;
        InteractionResult result;
        if (target instanceof EntityHitResult hit) {
            var entity = hit.getEntity();
            result = minecraft.gameMode.interact(player, entity, hit, hand);
        } else {
            result = minecraft.gameMode.useItemOn(player, hand, (BlockHitResult) target);
        }
        if (result instanceof InteractionResult.Success success && success.swingSource() == InteractionResult.SwingSource.PREDICTED)
            player.swing(hand, player.getItemInHand(hand).getInteractAnimation(), false);
    }

    @Nullable
    public static BlockHitResult interactionTarget(Minecraft minecraft) {
        return targetForInteraction(minecraft) instanceof BlockHitResult block ? block : null;
    }

    @Nullable
    public static HitResult targetForInteraction(Minecraft minecraft) {
        var player = minecraft.player;
        var gameMode = minecraft.gameMode;
        if (player == null || gameMode == null || minecraft.level == null
                || minecraft.gui.screen() != null || minecraft.gui.overlay() != null
                || !minecraft.isWindowActive() || !player.isAlive() || player.isUsingItem()
                || player.isHandsBusy() || gameMode.isDestroying()) return null;
        var stack = player.getMainHandItem();
        boolean holdingGun = stack.getItem() instanceof ContentGunItem && GunData.contentId(stack) != null;
        if (holdingGun && minecraft.hitResult instanceof EntityHitResult hit) {
            var entity = hit.getEntity();
            return entity.isAlive() && minecraft.level.getWorldBorder().isWithinBounds(entity.blockPosition())
                    && player.isWithinEntityInteractionRange(entity, 0.0) ? hit : null;
        }
        if (minecraft.hitResult instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK
                && player.isWithinBlockInteractionRange(hit.getBlockPos(), 0.0)
                && minecraft.level.getWorldBorder().isWithinBounds(hit.getBlockPos())) {
            if (holdingGun) return hit;
            // The workbench has its own interaction even with an empty hand or the bench item selected.
            if (!player.isSecondaryUseActive()
                    && minecraft.level.getBlockState(hit.getBlockPos()).getBlock() instanceof WorkbenchBlock) return hit;
        }
        return null;
    }

    public static KeyMapping interactKey() {
        return INTERACT;
    }

    private static final KeyMapping RELOAD = key("key.gwo.reload", InputConstants.KEY_R);
    private static final KeyMapping CYCLE_MODE = key("key.gwo.cycle_mode", InputConstants.KEY_B);
    private static final KeyMapping TACTICAL_STANCE = key("key.gwo.melee", InputConstants.KEY_V);
    private static final KeyMapping TOGGLE_LASER = key("key.gwo.toggle_laser", InputConstants.KEY_K);
    private static final KeyMapping INSPECT = key("key.gwo.inspect", InputConstants.KEY_I);
    private static final KeyMapping REFIT = key("key.gwo.refit", InputConstants.KEY_M);
    private static final KeyMapping ARMOR_PLATE = key("key.gwo.armor_plate", InputConstants.KEY_G);

    private ClientInputEventHandler() {
    }

    private static KeyMapping key(String translationKey, int defaultKey) {
        return new KeyMapping(translationKey, InputConstants.Type.KEYBOARD, defaultKey, CATEGORY);
    }

    public static void registerKeys(RegisterKeyMappingsEvent event) {
        event.register(AIM);
        event.register(INTERACT);
        event.register(RELOAD);
        event.register(CYCLE_MODE);
        event.register(TACTICAL_STANCE);
        event.register(TOGGLE_LASER);
        event.register(INSPECT);
        event.register(REFIT);
        event.register(ARMOR_PLATE);
    }

    public static KeyMapping cycleModeKey() {
        return CYCLE_MODE;
    }

    public static KeyMapping tacticalStanceKey() {
        return TACTICAL_STANCE;
    }

    public static boolean armorPlateDown() {
        return ARMOR_PLATE.isDown();
    }

    public static boolean consumeReload() {
        return RELOAD.consumeClick();
    }

    public static boolean consumeCycleMode() {
        return CYCLE_MODE.consumeClick();
    }

    public static boolean consumeTacticalStance() {
        return TACTICAL_STANCE.consumeClick();
    }

    public static boolean consumeToggleLaser() {
        return TOGGLE_LASER.consumeClick();
    }

    public static boolean consumeInspect() {
        return INSPECT.consumeClick();
    }

    public static boolean consumeRefit() {
        return REFIT.consumeClick();
    }

    @SubscribeEvent
    public static void screenOpening(net.neoforged.neoforge.client.event.ScreenEvent.Opening event) {
        // Paused screens may prevent client ticks, so clear the latch at the UI boundary.
        if (event.getNewScreen() != null) {
            clearAim();
            SprintFireInput.INSTANCE.clear();
        }
    }

    @SubscribeEvent
    public static void interceptGunInteraction(InputEvent.InteractionKeyMappingTriggered event) {
        Minecraft minecraft = Minecraft.getInstance();
        boolean holdingGun = minecraft.player != null
                && minecraft.player.getMainHandItem().getItem() instanceof ContentWeaponItem
                && GunData.contentId(minecraft.player.getMainHandItem()) != null;
        boolean itemFrameUse = event.isUseItem()
                && minecraft.hitResult instanceof net.minecraft.world.phys.EntityHitResult entityHit
                && entityHit.getEntity() instanceof net.minecraft.world.entity.decoration.ItemFrame;
        if (GunInteractionInput.shouldCancelGunInteraction(
                holdingGun, event.isAttack(), event.isUseItem(), itemFrameUse)) {
            event.setSwingHand(false);
            event.setCanceled(true);
        }
    }
}
