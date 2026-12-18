package com.sgr792.gwo.client.animation;

import com.sgr792.gwo.animation.GunSprintStates;
import com.sgr792.gwo.client.camera.GunWeaponStatus;
import com.sgr792.gwo.client.runtime.RuntimeAnimationEventBus;
import com.sgr792.gwo.client.runtime.RuntimeGunClient;
import com.sgr792.gwo.client.runtime.RuntimeAnimationEvents;
import com.sgr792.gwo.content.WeaponContentRegistry;
import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.item.GunData;
import com.sgr792.gwo.network.ModPayloads;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;

public final class GunSprintingHandler {
    public static final GunSprintingHandler INSTANCE = new GunSprintingHandler();
    private static final float LOOP_HANDOFF_BLEND_SECONDS = 0.10F;
    private static final float SUPER_ENTER_BLEND_SECONDS = 0.10F;
    private static final float SUPER_EXIT_BLEND_SECONDS = 0.15F;
    private static final float MODE_SWITCH_BLEND_SECONDS = 0.30F;

    private float sprintingProgress;
    private float lastSprintingProgress;
    private float groundMotion = 1.0F;
    private float lastGroundMotion = 1.0F;
    private float exitSpeed = 0.12F;
    private boolean sprinting;
    private int cooldownTicks;
    private int fastAimBlendTicks;
    private boolean aimBlendOut;
    private final SuperSprintInputState superSprintInput = new SuperSprintInputState();
    private SuperSprintInputState.Mode mode = SuperSprintInputState.Mode.NONE;
    private String networkSuperSprintIdentity = "";
    private final SprintFlightMotion flightMotion = new SprintFlightMotion();
    private ProceduralSprintStride proceduralStride;
    private String flightWeaponIdentity = "";

    private GunSprintingHandler() {
    }

    public void tick(LocalPlayer player, boolean holdingGun, boolean aiming) {
        lastSprintingProgress = sprintingProgress;
        boolean grounded = player == null || player.onGround();
        RuntimeGunClient.INSTANCE.animations().setSprintGrounded(grounded);
        lastGroundMotion = groundMotion;
        groundMotion = Math.clamp(groundMotion + (grounded ? 0.35F : -0.35F), 0.0F, 1.0F);
        if (player == null || !holdingGun) {
            RuntimeGunClient.INSTANCE.continuousActions().update("sprint", "",
                    GunAnimationHandler.SPRINT_OUT, "exit", 0.0F, false);
            clear(0);
            return;
        }
        boolean shouldSprint = false;
        if (cooldownTicks > 0) {
            cooldownTicks--;
        } else {
            shouldSprint = shouldSprint(player, aiming);
        }

        ItemStack stack = player.getMainHandItem();
        String flightIdentity = GunData.identityId(stack);
        if (!java.util.Objects.equals(flightWeaponIdentity, flightIdentity)) {
            flightMotion.clear();
            proceduralStride = null;
            flightWeaponIdentity = flightIdentity;
        }
        flightMotion.tick(grounded, (float) (player.getY() - player.yOld),
                Math.max(sprintingProgress, shouldSprint ? 1.0F : 0.0F),
                !player.getAbilities().flying && !player.isInWater() && !player.getInBlockState().is(net.minecraft.world.level.block.Blocks.BUBBLE_COLUMN));
        GunDefinition definition = WeaponContentRegistry.get(GunData.contentId(stack));
        SuperSprintInputState.Mode nextMode = superSprintInput.update(
                shouldSprint,
                Minecraft.getInstance().options.keySprint.isDown(),
                GunSprintStates.supportsSuperSprint(definition));
        updateSprintAnimation(stack, nextMode);
        mode = nextMode;
        syncSuperSprintNetwork(stack, mode == SuperSprintInputState.Mode.SUPER);
        sprinting = shouldSprint;
        float weightFactor = (float) Math.exp(-GunWeaponStatus.INSTANCE.weight() * 0.25F);
        float agility = GunWeaponStatus.INSTANCE.agility() * 0.16F;
        float baseExitSpeed = Math.clamp(0.05F + (weightFactor + agility) * 0.1F, 0.05F, 0.25F);
        if (fastAimBlendTicks > 0) {
            fastAimBlendTicks--;
            exitSpeed = Math.max(baseExitSpeed, 0.42F);
        } else {
            exitSpeed = baseExitSpeed;
        }
        if (shouldSprint) {
            sprintingProgress = Math.min(1.0F, sprintingProgress + exitSpeed);
        } else {
            sprintingProgress = Math.max(0.0F, sprintingProgress - exitSpeed);
        }
        if (aimBlendOut && sprintingProgress <= 0.001F) {
            aimBlendOut = false;
            RuntimeGunClient.INSTANCE.animations().clear(GunAnimationHandler.SPRINT);
        }
        if (sprintingProgress > 0 && usesProceduralSprint(definition)) {
            float step = (float) Math.PI * Math.max(0, player.avatarState().getInterpolatedWalkDistance(1) - player.avatarState().getInterpolatedWalkDistance(0));
            if (proceduralStride == null) proceduralStride = new ProceduralSprintStride(grounded, step, player.avatarState().getInterpolatedBob(1));
            else proceduralStride.tick(grounded, step, player.avatarState().getInterpolatedBob(1));
        } else {
            proceduralStride = null;
        }
        String sprintState = mode == SuperSprintInputState.Mode.SUPER
                ? sprinting ? GunAnimationHandler.SUPER_SPRINT_LOOP : GunAnimationHandler.SUPER_SPRINT_OUT
                : sprinting ? GunAnimationHandler.SPRINT_LOOP : GunAnimationHandler.SPRINT_OUT;
        String sprintPhase = sprinting ? sprintingProgress >= 0.999F ? "loop" : "enter" : "exit";
        String machinePhase = mode == SuperSprintInputState.Mode.SUPER
                ? "super_" + sprintPhase : sprintPhase;
        if (definition != null) {
            sprintState = definition.animationMachine().phaseState("sprint", machinePhase, sprintState);
            sprintState = com.sgr792.gwo.client.runtime.RuntimeAnimationMemory.pose(definition,
                    machinePhase, sprintState, GunStateViewer.view(stack, definition).asMap());
        }
        RuntimeGunClient.INSTANCE.continuousActions().update("sprint", GunData.identityId(stack),
                sprintState, sprintPhase, sprintingProgress,
                sprinting || sprintingProgress > 0.001F);
    }

    private boolean shouldSprint(LocalPlayer player, boolean aiming) {
        if (aiming) {
            exitSprinting(10);
            return false;
        }
        boolean requested = player.isSprinting()
                && !Minecraft.getInstance().options.keyAttack.isDown()
                && !player.getAbilities().flying
                && !player.isCrouching()
                && cooldownTicks == 0;
        if (!requested) return false;
        var arbitration = RuntimeGunClient.INSTANCE.tasks()
                .arbitrateExternalAction("sprint", player.getMainHandItem(), true);
        if (!arbitration.allowed()) {
            exitSprinting(10);
            return false;
        }
        return true;
    }

    /** Shared by fire intent and shot commit; visual recovery must not extend this delay. */
    public void onFireInput() {
        exitSprinting(2);
    }

    public void exitSprinting(int cooldownTicks) {
        this.cooldownTicks = Math.max(this.cooldownTicks, cooldownTicks);
    }

    public void fastBlendToAim(ItemStack stack, int cooldownTicks) {
        exitSprinting(cooldownTicks);
        fastAimBlendTicks = Math.max(fastAimBlendTicks, 6);
        aimBlendOut = true;
        sprinting = false;
        mode = SuperSprintInputState.Mode.NONE;
        superSprintInput.clear();
        syncSuperSprintNetwork(stack, false);
    }

    public float progress(float partialTick) {
        return Mth.lerp(partialTick, lastSprintingProgress, sprintingProgress);
    }

    public boolean isSprinting() {
        return sprinting;
    }

    public float groundMotion(float partialTick) {
        return Mth.lerp(partialTick, lastGroundMotion, groundMotion);
    }

    public SprintFlightMotion flightMotion() { return flightMotion; }
    ProceduralSprintStride proceduralStride() { return proceduralStride; }

    static boolean usesProceduralSprint(GunDefinition definition) {
        var sequence = RuntimeGunClient.INSTANCE.animations().channel(GunAnimationHandler.SPRINT);
        return sequence == null || definition != null && definition.animationController().channel(sequence.clipName()) == null;
    }

    public boolean isSuperSprinting() {
        return mode == SuperSprintInputState.Mode.SUPER;
    }

    public void clear(int cooldownTicks) {
        syncSuperSprintNetwork(ItemStack.EMPTY, false);
        sprinting = false;
        mode = SuperSprintInputState.Mode.NONE;
        superSprintInput.clear();
        sprintingProgress = 0.0F;
        lastSprintingProgress = 0.0F;
        groundMotion = lastGroundMotion = 1.0F;
        flightMotion.clear();
        proceduralStride = null;
        flightWeaponIdentity = "";
        RuntimeGunClient.INSTANCE.animations().setSprintGrounded(true);
        this.cooldownTicks = cooldownTicks;
        fastAimBlendTicks = 0;
        aimBlendOut = false;
        RuntimeGunClient.INSTANCE.animations().clear(GunAnimationHandler.SPRINT);
    }

    private void updateSprintAnimation(ItemStack stack, SuperSprintInputState.Mode nextMode) {
        if (nextMode == mode) {
            return;
        }
        if (mode == SuperSprintInputState.Mode.NONE && nextMode != SuperSprintInputState.Mode.NONE) {
            RuntimeGunClient.INSTANCE.animations().fadeDualFireIntoSprint();
        }
        if (nextMode == SuperSprintInputState.Mode.NORMAL) {
            aimBlendOut = false;
            if (mode == SuperSprintInputState.Mode.NONE) {
                dispatch(stack, GunAnimationHandler.SPRINT_IN, false, 0.0F);
                dispatch(stack, GunAnimationHandler.SPRINT_LOOP, true, LOOP_HANDOFF_BLEND_SECONDS);
            } else {
                String transition = modeTransition(stack, false);
                if (!transition.isEmpty()) {
                    dispatch(stack, transition, false, SUPER_EXIT_BLEND_SECONDS);
                    dispatch(stack, GunAnimationHandler.SPRINT_LOOP, true, LOOP_HANDOFF_BLEND_SECONDS);
                } else {
                    dispatch(stack, GunAnimationHandler.SPRINT_LOOP, false, MODE_SWITCH_BLEND_SECONDS);
                }
            }
        } else if (nextMode == SuperSprintInputState.Mode.SUPER) {
            aimBlendOut = false;
            String transition = mode == SuperSprintInputState.Mode.NORMAL ? modeTransition(stack, true) : "";
            boolean blendRunningPose = mode == SuperSprintInputState.Mode.NORMAL && transition.isEmpty();
            dispatch(stack, transition.isEmpty() ? GunAnimationHandler.SUPER_SPRINT_IN : transition,
                    false, blendRunningPose ? MODE_SWITCH_BLEND_SECONDS : SUPER_ENTER_BLEND_SECONDS);
            dispatch(stack, GunAnimationHandler.SUPER_SPRINT_LOOP, true, LOOP_HANDOFF_BLEND_SECONDS);
        } else if (aimBlendOut) {
            return;
        } else if (mode == SuperSprintInputState.Mode.SUPER) {
            dispatch(stack, GunAnimationHandler.SUPER_SPRINT_OUT, false, SUPER_EXIT_BLEND_SECONDS);
        } else {
            dispatch(stack, GunAnimationHandler.SPRINT_OUT, false, SUPER_EXIT_BLEND_SECONDS);
        }
    }

    private static String modeTransition(ItemStack stack, boolean toSuper) {
        return GunSprintStates.modeTransition(WeaponContentRegistry.get(GunData.contentId(stack)), toSuper);
    }

    private void syncSuperSprintNetwork(ItemStack stack, boolean active) {
        String currentIdentity = active ? GunData.identityId(stack) : "";
        if (currentIdentity == null) currentIdentity = "";
        if (active && currentIdentity.isBlank()) active = false;
        if (active && currentIdentity.equals(networkSuperSprintIdentity)) return;
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.getConnection() == null) {
            networkSuperSprintIdentity = "";
            return;
        }
        if (!networkSuperSprintIdentity.isBlank()) {
            net.neoforged.neoforge.client.network.ClientPacketDistributor.sendToServer(
                    new ModPayloads.SuperSprintPayload(networkSuperSprintIdentity, false));
            networkSuperSprintIdentity = "";
        }
        if (active) {
            net.neoforged.neoforge.client.network.ClientPacketDistributor.sendToServer(new ModPayloads.SuperSprintPayload(currentIdentity, true));
            networkSuperSprintIdentity = currentIdentity;
        }
    }

    private static void dispatch(ItemStack stack, String stateName, boolean append, float transitionSeconds) {
        var definition = com.sgr792.gwo.content.WeaponContentRegistry.get(GunData.contentId(stack));
        if (definition != null) {
            String phase = stateName.replace("super_sprint_", "super_").replace("sprint_", "");
            phase = phase.equals("in") ? "enter" : phase.equals("out") ? "exit"
                    : phase.equals("super_in") ? "super_enter" : phase.equals("super_out") ? "super_exit" : phase;
            stateName = definition.animationMachine().phaseState("sprint", phase, stateName);
            stateName = com.sgr792.gwo.client.runtime.RuntimeAnimationMemory.pose(definition,
                    phase, stateName, GunStateViewer.view(stack, definition).asMap());
        }
        var dispatch = RuntimeAnimationEvents.dispatch(stateName, stack, append, transitionSeconds);
        RuntimeGunClient.INSTANCE.events().dispatch(dispatch.eventType(),
                new RuntimeAnimationEventBus.EventContext(stateName, dispatch.params(), stack.copy()));
    }
}
