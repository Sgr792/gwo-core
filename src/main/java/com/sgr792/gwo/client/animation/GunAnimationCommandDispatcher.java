package com.sgr792.gwo.client.animation;

import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.client.FirstPersonShellRenderer;
import com.sgr792.gwo.client.sound.GwoClientSoundManager;
import com.sgr792.gwo.client.runtime.RuntimeGunClient;
import com.sgr792.gwo.network.ModPayloads;
import com.sgr792.gwo.sound.GwoSounds;
import com.sgr792.gwo.item.GunData;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.ItemStack;

public final class GunAnimationCommandDispatcher {
    private static final String KEEP_SOUND_TAIL = "keep_tail";

    private GunAnimationCommandDispatcher() {
    }

    public static void start(String stateName, ItemStack stack, GunDefinition definition) {
        if (definition == null || definition.animationCommands().isEmpty()) return;
        List<GunDefinition.AnimationCommand> commands = definition.animationCommands().get(stateName);
        if (commands == null || commands.isEmpty()) return;
        GwoClientSoundManager.stopAnimationSounds();
        String channel = channelFor(stateName);
        RuntimeGunClient.INSTANCE.animations().replaceCommands(channel, stack, commands);
    }

    public static void tick() {
        for (var event : RuntimeGunClient.INSTANCE.animations().pollCommands()) {
            fire(event.stack(), event.command());
        }
    }

    public static void execute(ItemStack stack, GunDefinition.AnimationCommand command) {
        fire(stack, command);
    }

    private static String channelFor(String stateName) {
        if (com.sgr792.gwo.animation.WeaponAnimationNames.isReload(stateName)) return GunAnimationHandler.RELOAD;
        if (com.sgr792.gwo.animation.FireAnimationStates.isFireAction(stateName)) return GunAnimationHandler.RECOIL;
        return switch (stateName) {
            case GunAnimationHandler.RELOAD, GunAnimationHandler.EMPTY_RELOAD,
                    GunAnimationHandler.AIM_RELOAD, GunAnimationHandler.EMPTY_AIM_RELOAD -> GunAnimationHandler.RELOAD;
            case GunAnimationHandler.DRAW, GunAnimationHandler.HOLSTER -> GunAnimationHandler.HAND_ACTION;
            case GunAnimationHandler.INSPECT, GunAnimationHandler.EMPTY_INSPECT -> GunAnimationHandler.INSPECT;
            case GunAnimationHandler.FIRE_PRE, GunAnimationHandler.FIRE, GunAnimationHandler.FIRE_POST,
                    GunAnimationHandler.FIRE_SETTLE, GunAnimationHandler.AIM_FIRE,
                    GunAnimationHandler.AIM_FIRE_SETTLE, GunAnimationHandler.FIRE_LAST,
                    GunAnimationHandler.FIRE_LAST_ADS, GunAnimationHandler.FIRE_LAST_SETTLE,
                    GunAnimationHandler.AIM_FIRE_LAST_SETTLE, GunAnimationHandler.CHARGE_FIRE,
                    GunAnimationHandler.CHARGE_FIRE_LAST, GunAnimationHandler.DRY_FIRE,
                    GunAnimationHandler.AIM_DRY_FIRE -> GunAnimationHandler.RECOIL;
            default -> stateName;
        };
    }

    public static void clear() {
        RuntimeBoneVisibility.clear();
        RuntimeArmPoseOverride.clear();
        RuntimeGunState.clear();
        FirstPersonShellRenderer.clear();
        GwoClientSoundManager.clear();
    }

    private static void fire(ItemStack stack, GunDefinition.AnimationCommand command) {
        if (AnimationCommandRegistry.dispatch(new AnimationCommandRegistry.Context(), command)) {
            return;
        }
        switch (command.type()) {
            case "muzzle_flash" -> muzzleFlash();
            case "sound" -> sound(stack, command);
            case "eject_shell" -> ejectShell();
            default -> {
            }
        }
    }

    private static void muzzleFlash() {
        FirstPersonShellRenderer.requestMuzzleFlash();
    }

    private static void ejectShell() {
        FirstPersonShellRenderer.requestEject();
    }

    private static void sound(ItemStack stack, GunDefinition.AnimationCommand command) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null || minecraft.level == null || command.sound() == null
                || stack == null || stack.isEmpty()) return;
        String channel = command.args().contains(KEEP_SOUND_TAIL)
                ? "animation_tail:" + command.sound()
                : "animation:" + command.sound();
        GwoSounds.playThrottled(1.0F, 1.0F, minecraft.player, command.sound(), channel, 75L);
        net.neoforged.neoforge.client.network.ClientPacketDistributor.sendToServer(new ModPayloads.PlaySoundPayload(
                GunData.identityId(stack), command.sound().toString()));
    }
}
