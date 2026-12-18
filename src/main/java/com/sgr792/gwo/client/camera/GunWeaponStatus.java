package com.sgr792.gwo.client.camera;

import com.sgr792.gwo.GwoMod;
import com.sgr792.gwo.client.animation.GunAnimationHandler;
import com.sgr792.gwo.client.animation.AimAnimationTimeline;
import com.sgr792.gwo.client.sight.HybridSightAnimator;
import com.sgr792.gwo.client.runtime.ClientModuleTreeCache;
import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.item.ContentWeaponItem;
import com.sgr792.gwo.item.GunData;
import com.sgr792.gwo.modular.GunViews;
import com.sgr792.gwo.modular.IGunView;
import com.sgr792.gwo.modular.fire.IGwoFireMode;
import com.sgr792.gwo.modular.ModuleTree;
import com.sgr792.gwo.modular.HybridSightState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

import java.util.Objects;

public final class GunWeaponStatus {
    public static final GunWeaponStatus INSTANCE = new GunWeaponStatus();
    private static final Identifier ADS_SPEED_ID = Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, "ads_speed_modifier");

    private Identifier contentId;
    private ItemStack itemStack = ItemStack.EMPTY;
    private GunDefinition definition;
    private String cameraNode;
    private final Vector3f cameraLocalOffset = new Vector3f();
    private final Vector3f muzzleLocalPosition = new Vector3f();
    private final Vector3f muzzleFlashPosition = new Vector3f();
    private final Vector3f visualFirstPersonGunLocalPosition = new Vector3f();
    private final Vector3f visualFirstPersonMuzzleLocalPosition = new Vector3f();
    private final Vector3f visualFirstPersonMuzzleLocalDirection = new Vector3f();
    private boolean cameraValid;
    private boolean muzzleFlashPositionValid;
    private boolean muzzleFlashLightingEnabled;
    private float muzzleFlashLightIntensity = 2.5F;
    private float muzzleFlashLightRadius = 4.5F;
    private float muzzleFlashLightDurationSeconds = 0.1F;
    private boolean visualFirstPersonGunPositionValid;
    private boolean visualFirstPersonMuzzlePositionValid;
    private boolean holdingGun;
    private boolean aiming;
    private boolean opticAiming;
    private boolean cantedPoseLifecycle;
    private boolean preservedOpticAdsBase;
    private boolean programmaticOpticAdsDepth;
    private float aimingProgress;
    private float lastAimingProgress;
    private float opticAimProgress;
    private float lastOpticAimProgress;
    private float worldAimProgress;
    private float lastWorldAimProgress;
    private float worldAimStepPerTick = 1.0F;
    private float cameraPositionMax = 16.0F;
    private String identityId;
    private int modifyId;
    private final com.sgr792.gwo.client.runtime.GunStateStructuralGeneration poseStateGeneration =
            new com.sgr792.gwo.client.runtime.GunStateStructuralGeneration();
    private String activeSightId = "none";
    private String activeSightNode = "";
    private float opticDepthOffset;
    private String reticleNode = "";
    private float sightZoom = 1.0F;
    private float scopeRate = 1.0F;
    private boolean hybridSight;
    private boolean thermalSight;

    public boolean thermalSightActive() {
        return hybridSight && thermalSight && isOpticAiming();
    }
    private String hybridSightKey = "";
    private float hybridFovTransitionSeconds = 0.24F;
    private float hybridViewTransitionSeconds = 0.20F;
    private float recoilControl = 1.0F;
    private float impulse = 1.0F;
    private float agility = 1.0F;
    private float stability = 1.0F;
    private float weight = 1.0F;
    private boolean lastRightButtonAiming;
    private float aimingTransitionTo;
    private float aimingStepPerTick = 1.0F;
    private long lastShootMs;
    private long lastJumpMs;
    private boolean lastOnGround = true;
    private int fireDelaySteps = 20;
    private int fireCount;

    private GunWeaponStatus() {
    }

    public void updateCamera(Identifier contentId, String cameraNode, Vector3f localOffset,
                             float aimingProgress, float cameraPositionMax) {
        this.contentId = contentId;
        this.cameraNode = cameraNode;
        this.cameraLocalOffset.set(localOffset);
        this.cameraPositionMax = cameraPositionMax;
        this.cameraValid = true;
    }

    public void tick(LocalPlayer player, ItemStack stack, GunDefinition definition, boolean rightButtonAiming) {
        tick(player, stack, definition, rightButtonAiming, rightButtonAiming);
    }

    public void tick(LocalPlayer player, ItemStack stack, GunDefinition definition,
                     boolean opticAiming, boolean gameplayAiming) {
        tick(player, stack, definition, opticAiming, gameplayAiming, false);
    }

    public void tick(LocalPlayer player, ItemStack stack, GunDefinition definition,
                     boolean opticAiming, boolean gameplayAiming, boolean directCantedHandoff) {
        lastAimingProgress = aimingProgress;
        lastOpticAimProgress = opticAimProgress;
        lastWorldAimProgress = worldAimProgress;
        if (player == null || !(stack.getItem() instanceof ContentWeaponItem) || GunData.contentId(stack) == null || definition == null) {
            clearGunState(player);
            return;
        }
        this.itemStack = stack;
        boolean definitionChanged = this.definition != definition;
        this.definition = definition;
        this.contentId = GunData.contentId(stack);
        this.holdingGun = true;
        if (this.aiming != gameplayAiming) {
            worldAimStepPerTick = aimTransitionStep(definition, gameplayAiming);
        }
        this.aiming = gameplayAiming;
        this.opticAiming = opticAiming;
        if (gameplayAiming && !opticAiming) {
            cantedPoseLifecycle = true;
        }
        this.fireDelaySteps = IGwoFireMode.configuredDelaySteps(definition.rpm(),
                definition.shotCooldownMs(), definition.automaticIntervalMs());
        if (lastOnGround && !player.onGround()) {
            markJump();
        }
        lastOnGround = player.onGround();
        IGunView view = GunViews.view(stack);
        String newIdentity = view == null ? GunData.identityId(stack) : view.getIdentityId(stack);
        boolean identityChanged = !Objects.equals(newIdentity, identityId);
        if (identityChanged || definitionChanged) GunData.repairModuleData(stack);
        int newModify = view == null ? GunData.modifyId(stack) : view.getModifyId(stack);
        boolean dataChanged = identityChanged || newModify != modifyId || definitionChanged;
        if (dataChanged) {
            // Ammo, chamber and fire-mode writes also advance modifyId. They must refresh the
            // cached gun data, but they are not a weapon/attachment ownership change. Clearing
            // the canted-to-optic handoff here made the first shot drop its retained ADS basis
            // for one frame and then restart aim_in. Only a real item identity change owns that
            // lifecycle reset.
            if (identityChanged) {
                preservedOpticAdsBase = false;
                programmaticOpticAdsDepth = false;
            }
            clearVisualFirstPersonMuzzlePosition();
            identityId = newIdentity;
            modifyId = newModify;
            updateProperties(stack, view);
            var modules = ClientModuleTreeCache.get(stack);
            updateSight(stack, view, modules);
            opticDepthOffset = OpticDepthOffset.resolve(activeSightId, modules, definition);
        } else if (hybridSight || ClientModuleTreeCache.activeHybrid(stack, definition) != null) {
            // Keep the selected optical channel current while its independent model motion runs.
            updateSight(stack, view, ClientModuleTreeCache.get(stack));
        }
        poseStateGeneration.observe(stack,
                stack.getOrDefault(net.minecraft.core.component.DataComponents.CUSTOM_DATA,
                        net.minecraft.world.item.component.CustomData.EMPTY));
        if (directCantedHandoff) {
            // Keep the shared ADS lifecycle at full weight while ownership transfers directly.
            // The animation channel releases aim_in on optic -> canted; this flag retains only
            // camera/ADS continuity, not the old authored bone pose or its calibration matrix.
            // Both directions retain the already-resolved ADS base. In particular, side aim ->
            // optic needs this flag together with programmaticOpticAdsDepth so the aim_in tail
            // gains weight while the cant spring returns to zero. Clearing it here leaves the
            // optic aligned but without its authored fore/aft ADS depth.
            preservedOpticAdsBase = true;
            programmaticOpticAdsDepth = opticAiming;
            aimingTransitionTo = 1.0F;
        } else if (preservedOpticAdsBase && !gameplayAiming) {
            // Shift was released without returning to optic ADS: this is a genuine exit from
            // aiming, so release the retained base while the cant spring returns to zero.
            preservedOpticAdsBase = false;
            programmaticOpticAdsDepth = false;
            startAimingTransition(definition, false);
        }
        if (opticAiming != lastRightButtonAiming) {
            if (!directCantedHandoff) {
                programmaticOpticAdsDepth = false;
                startAimingTransition(definition, opticAiming);
            }
            lastRightButtonAiming = opticAiming;
        }
        com.sgr792.gwo.client.animation.RuntimeGunState.setCantedOpticHandoff(
                programmaticOpticAdsDepth, preservedOpticAdsBase);
        aimingProgress = moveToward(aimingProgress, aimingTransitionTo, aimingStepPerTick);
        // World zoom follows the shared aiming lifecycle, independently of pose/optic ownership.
        worldAimProgress = moveToward(worldAimProgress, gameplayAiming ? 1.0F : 0.0F,
                worldAimStepPerTick);
        // Canted aim deliberately retains the shared ADS pose at full weight, but it does not
        // own an optic. Keep optical zoom on an independent continuous weight so an optic-to-
        // canted handoff releases world magnification without disturbing the weapon pose.
        opticAimProgress = moveToward(opticAimProgress, opticAiming ? 1.0F : 0.0F,
                aimingStepPerTick);
        // Side aim has no authored transition. Its calibration lifetime follows the same
        // programmatic spring that drives both ADS placement and cant rotation.
        if (!gameplayAiming
                && !com.sgr792.gwo.client.animation.RuntimeGunState.cantedAimVisible()) {
            cantedPoseLifecycle = false;
        }
        if (gameplayAiming) {
            applyAdsMovementModifier(player);
        } else {
            if (aimingProgress < 0.5F
                    && com.sgr792.gwo.client.animation.RuntimeGunState.cantedAimProgress() < 0.5F) {
                removeAdsMovementModifier(player);
            }
        }
    }

    /** Publishes a locally selected hybrid channel in the same client tick as the key press. */
    public void refreshHybridSight(ItemStack stack) {
        if (!holdingGun || definition == null || stack == null || stack.isEmpty()) return;
        if (!Objects.equals(identityId, GunData.identityId(stack))) return;
        updateSight(stack, GunViews.view(stack), ClientModuleTreeCache.get(stack));
    }

    private void updateProperties(ItemStack stack, IGunView view) {
        if (view != null) {
            impulse = view.getImpulse(stack);
            recoilControl = view.getRecoilControl(stack);
            stability = view.getStability(stack);
            agility = view.getAgility(stack);
            weight = Math.max(0.1F, view.getWeight(stack));
            return;
        }
        CompoundTag properties = GunData.propertiesTag(stack);
        impulse = property(properties, "impulse", 1.0F);
        recoilControl = property(properties, "recoil_control", 1.0F);
        stability = property(properties, "stability", 1.0F);
        agility = property(properties, "agility", 1.0F);
        weight = Math.max(0.1F, property(properties, "weight", 1.0F));
    }

    private void updateSight(ItemStack stack, IGunView view, ClientModuleTreeCache.Snapshot modules) {
        hybridSight = false;
        hybridSightKey = "";
        hybridFovTransitionSeconds = 0.24F;
        hybridViewTransitionSeconds = 0.20F;
        activeSightId = view == null ? GunData.usingSightId(stack) : view.getUsingSightId(stack);
        if (activeSightId == null || activeSightId.isBlank()) activeSightId = "none";
        reticleNode = view == null ? GunData.reticleNode(stack) : view.getReticleNode(stack);
        ModuleTree.Unit unit = modules.sight(activeSightId);
        activeSightNode = unit == null ? "" : unit.nodeId();
        GunDefinition.ModuleDefinition module = unit == null || definition == null ? null
                : definition.moduleTree().modules().get(unit.moduleId());
        sightZoom = resolveSightValue(module, GunData.sightZoom(stack), "sight_zoom");
        float rate = view == null ? GunData.scopeRate(stack) : view.getScopeRate(stack);
        scopeRate = resolveSightValue(module, rate, "scope_rate");
        HybridSightState.ActiveSight hybrid = modules.hybrid(activeSightId, definition);
        if (hybrid != null) {
            hybridSight = true;
            hybridSightKey = GunData.identityId(stack) + "|" + hybrid.unit().nodeId()
                    + "|" + hybrid.module().id();
            hybridFovTransitionSeconds = HybridSightState.fovTransitionSeconds(hybrid.module());
            hybridViewTransitionSeconds = HybridSightState.viewTransitionSeconds(hybrid.module());
            HybridSightAnimator.Sample sample = HybridSightAnimator.sample(stack, hybrid);
            boolean magnified = HybridSightAnimator.opticalReady(hybrid.module(), sample);
            HybridSightState.Channel channel = magnified
                    ? HybridSightState.Channel.SCOPE : HybridSightState.Channel.HOLO;
            thermalSight = Boolean.parseBoolean(HybridSightState.opticalState(hybrid.module(), "thermal", magnified, "false"));
            float modeZoom = HybridSightState.zoom(hybrid.module(), channel);
            boolean magnifiedMode = HybridSightState.opticType(hybrid.module(), channel)
                    == GunDefinition.OpticModeType.MAGNIFIED;
            scopeRate = magnifiedMode ? modeZoom : 1.0F;
            sightZoom = magnifiedMode ? 1.0F : modeZoom;
            reticleNode = HybridSightState.opticalState(hybrid.module(), "reticle_node", magnified,
                    reticleNode);
        }
    }

    private static float resolveSightValue(GunDefinition.ModuleDefinition module, float stored, String key) {
        float value = Math.max(1.0F, stored);
        if (value > 1.0F || module == null) return value;
        String configured = module.states().get(key);
        if (configured == null || configured.isBlank()) return value;
        try {
            float parsed = Float.parseFloat(configured);
            if (Float.isFinite(parsed)) return Math.max(1.0F, parsed);
        } catch (NumberFormatException ignored) {
        }
        return value;
    }


    private static float property(CompoundTag tag, String key, float fallback) {
        return tag.getFloatOr(key, fallback);
    }

    private void startAimingTransition(GunDefinition definition, boolean aiming) {
        if (aiming) {
            GunAnimationHandler.INSTANCE.cancelHipFireSettleForAim(definition);
        }
        aimingTransitionTo = aiming ? 1.0F : 0.0F;
        aimingStepPerTick = aimTransitionStep(definition, aiming);
    }

    private float aimTransitionStep(GunDefinition definition, boolean aiming) {
        GunDefinition.AnimationChannel channel = aimTransitionChannel(definition,
                aiming ? GunAnimationHandler.AIM_IN : GunAnimationHandler.AIM_OUT);
        float duration = channel == null || channel.duration() <= 0.0F ? 0.25F : channel.duration();
        float speed = channel == null ? 1.0F : channel.speed();
        return AimAnimationTimeline.progressPerTick(duration, speed);
    }

    private static float moveToward(float value, float target, float maxDelta) {
        if (value < target) {
            return Math.min(target, value + maxDelta);
        }
        if (value > target) {
            return Math.max(target, value - maxDelta);
        }
        return target;
    }

    private static GunDefinition.AnimationChannel aimTransitionChannel(GunDefinition definition, String stateName) {
        if (definition == null || definition.animationController() == null) {
            return null;
        }
        return definition.animationController().channel(stateName);
    }

    private void applyAdsMovementModifier(LocalPlayer player) {
        AttributeInstance attribute = player.getAttribute(Attributes.MOVEMENT_SPEED);
        if (attribute == null || attribute.getModifier(ADS_SPEED_ID) != null) return;
        double modifier = calcAdsSpeedModifier();
        if (modifier != 0.0D) {
            attribute.addTransientModifier(new AttributeModifier(ADS_SPEED_ID, modifier,
                    AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
        }
    }

    private void removeAdsMovementModifier(LocalPlayer player) {
        AttributeInstance attribute = player.getAttribute(Attributes.MOVEMENT_SPEED);
        if (attribute != null) {
            attribute.removeModifier(ADS_SPEED_ID);
        }
    }

    private double calcAdsSpeedModifier() {
        float score = agility * 2.2F / Math.max(0.1F, weight) * 0.486F;
        score = (float) -Math.exp(-Math.pow(score, 0.66F)) * 0.7F;
        return Math.clamp(score, -0.4F, 0.0F);
    }

    public void updateMuzzle(Vector3f localPosition) {
        this.muzzleLocalPosition.set(localPosition);
    }

    public void updateMuzzleFlashPosition(Vector3f position) {
        this.muzzleFlashPosition.set(position);
        this.muzzleFlashPositionValid = true;
        this.muzzleFlashLightingEnabled = true;
    }

    public void updateMuzzleFlashPosition(Vector3f position, boolean lightingEnabled) {
        if (position != null) {
            this.muzzleFlashPosition.set(position);
            this.muzzleFlashPositionValid = true;
        }
        this.muzzleFlashLightingEnabled = lightingEnabled;
    }

    public void updateMuzzleFlashLighting(boolean lightingEnabled) {
        this.muzzleFlashLightingEnabled = lightingEnabled;
    }

    public void configureMuzzleFlashLighting(GunDefinition.MuzzleFlashLight light) {
        GunDefinition.MuzzleFlashLight safe = light == null
                ? GunDefinition.MuzzleFlashLight.defaults() : light;
        this.muzzleFlashLightIntensity = safe.intensity();
        this.muzzleFlashLightRadius = safe.radius();
        this.muzzleFlashLightDurationSeconds = safe.durationMs() * 0.001F;
    }

    public void clearMuzzleFlashLighting() {
        this.muzzleFlashLightingEnabled = false;
    }

    public Vector3f muzzleFlashPosition() {
        return muzzleFlashPositionValid ? new Vector3f(muzzleFlashPosition) : null;
    }

    public float muzzleFlashIntensity() {
        return MuzzleFlashLightPulse.intensity(muzzleFlashLightingEnabled, secondsFromLastShoot(),
                muzzleFlashLightDurationSeconds, muzzleFlashLightIntensity);
    }

    public float muzzleFlashRadius() {
        return muzzleFlashLightRadius;
    }

    public void updateVisualFirstPersonGunPosition(Vector3f localPosition) {
        this.visualFirstPersonGunLocalPosition.set(localPosition);
        this.visualFirstPersonGunPositionValid = true;
    }

    public void updateVisualFirstPersonMuzzlePose(Vector3f localPosition, Vector3f localDirection) {
        if (localPosition == null || localDirection == null || localDirection.lengthSquared() < 1.0E-8F) return;
        this.visualFirstPersonMuzzleLocalPosition.set(localPosition);
        this.visualFirstPersonMuzzleLocalDirection.set(localDirection).normalize();
        this.visualFirstPersonMuzzlePositionValid = true;
    }

    public boolean hasCamera() {
        return cameraValid;
    }

    public String cameraNode() {
        return cameraNode;
    }

    public Vec3 cameraLocalOffset() {
        if (!cameraValid) return Vec3.ZERO;
        return new Vec3(cameraLocalOffset.x, cameraLocalOffset.y, cameraLocalOffset.z);
    }

    public float cameraPositionMax() {
        return cameraPositionMax;
    }

    public float aimingProgress() {
        return aimingProgress;
    }

    public float aimingProgress(float partialTick) {
        return Mth.lerp(Math.clamp(partialTick, 0.0F, 1.0F), lastAimingProgress, aimingProgress);
    }

    public float opticAimProgress() {
        return opticAimProgress;
    }

    public float worldAimProgress(float partialTick) {
        return net.minecraft.util.Mth.lerp(Math.clamp(partialTick, 0.0F, 1.0F),
                lastWorldAimProgress, worldAimProgress);
    }

    public float opticAimProgress(float partialTick) {
        return Mth.lerp(Math.clamp(partialTick, 0.0F, 1.0F),
                lastOpticAimProgress, opticAimProgress);
    }

    public boolean isCantedPoseLifecycle() {
        return cantedPoseLifecycle;
    }

    public boolean preservesOpticAdsBaseDuringCantedAim() {
        return preservedOpticAdsBase;
    }

    public boolean usesProgrammaticOpticAdsDepth() {
        return programmaticOpticAdsDepth;
    }

    /** Cached gun-state mutation revision; reading it does not copy stack NBT. */
    public long poseStructuralStateGeneration() {
        return poseStateGeneration.generation();
    }

    public boolean isHoldingGun() {
        return holdingGun;
    }

    public boolean isAiming() {
        return aiming;
    }

    public boolean isOpticAiming() {
        return opticAiming;
    }

    public ItemStack itemStack() {
        return itemStack;
    }

    public String identityId() {
        return identityId;
    }

    public GunDefinition definition() {
        return definition;
    }

    public String activeSightId() {
        return activeSightId;
    }

    public String activeSightNode() {
        return activeSightNode;
    }

    public float opticDepthOffset() {
        return opticDepthOffset;
    }

    public String reticleNode() {
        return reticleNode;
    }

    public boolean isUsingScope() {
        return activeSightId != null && !activeSightId.isBlank() && !"none".equalsIgnoreCase(activeSightId)
                && scopeRate > 1.0F;
    }

    public float scopeRate() {
        return scopeRate;
    }

    public float sightZoom() {
        return sightZoom;
    }

    public boolean hasHybridSight() {
        return hybridSight;
    }

    public String hybridSightKey() {
        return hybridSightKey;
    }

    public float hybridFovTransitionSeconds() {
        return hybridFovTransitionSeconds;
    }

    public float hybridViewTransitionSeconds() {
        return hybridViewTransitionSeconds;
    }

    public float recoilControl() {
        return recoilControl;
    }

    public float impulse() {
        return impulse;
    }

    public float stability() {
        return stability;
    }

    public float agility() {
        return agility;
    }

    public float weight() {
        return weight;
    }

    public float fireIntervalSeconds() {
        return definition == null ? 0.1F : Math.max(0.005F, definition.shotCooldownMs() * 0.001F);
    }

    public int fireDelaySteps() {
        return Math.max(1, fireDelaySteps);
    }

    public long fireDelayMs() {
        return fireDelaySteps() * 5L;
    }

    public int fireCount() {
        return fireCount;
    }

    public void incrementFireCount() {
        fireCount++;
    }

    public void stopFire() {
        fireCount = 0;
    }

    public float secondsFromLastShoot() {
        return lastShootMs == 0L ? 999.0F : (System.currentTimeMillis() - lastShootMs) * 0.001F;
    }

    public float secondsFromLastJump() {
        return lastJumpMs == 0L ? 999.0F : (System.currentTimeMillis() - lastJumpMs) * 0.001F;
    }

    public void markShoot() {
        lastShootMs = System.currentTimeMillis();
    }

    public void markJump() {
        lastJumpMs = System.currentTimeMillis();
    }

    public float playerDynamicFactor() {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) return 1.0F;
        float factor = 1.0F;
        if (player.isCrouching()) factor += 0.13F;
        else if (player.isSprinting()) factor -= 0.05F;
        float jumpDist = (System.currentTimeMillis() - lastJumpMs) * 0.001F;
        if (jumpDist < 0.7F) {
            factor = Math.max(factor - (0.7F - jumpDist) * 0.5F, 0.4F);
        }
        return factor;
    }

    public Vector3f muzzleLocalPosition() {
        return new Vector3f(muzzleLocalPosition);
    }

    public Vector3f visualFirstPersonGunLocalPosition() {
        return visualFirstPersonGunPositionValid ? new Vector3f(visualFirstPersonGunLocalPosition) : null;
    }

    public Vector3f visualFirstPersonMuzzleLocalPosition() {
        return visualFirstPersonMuzzlePositionValid
                ? new Vector3f(visualFirstPersonMuzzleLocalPosition) : null;
    }

    public Vector3f visualFirstPersonMuzzleLocalDirection() {
        return visualFirstPersonMuzzlePositionValid
                ? new Vector3f(visualFirstPersonMuzzleLocalDirection) : null;
    }

    public Identifier contentId() {
        return contentId;
    }

    public void clear() {
        LocalPlayer player = Minecraft.getInstance().player;
        clearGunState(player);
        clearCameraSample();
        clearMuzzleFlashLighting();
    }

    public void clearCameraSample() {
        cameraLocalOffset.zero();
        muzzleLocalPosition.zero();
        muzzleFlashPosition.zero();
        visualFirstPersonGunLocalPosition.zero();
        cameraPositionMax = 16.0F;
        cameraValid = false;
        muzzleFlashPositionValid = false;
        visualFirstPersonGunPositionValid = false;
    }

    private void clearGunState(LocalPlayer player) {
        poseStateGeneration.clear();
        if (player != null) removeAdsMovementModifier(player);
        contentId = null;
        itemStack = ItemStack.EMPTY;
        definition = null;
        cameraNode = null;
        holdingGun = false;
        aiming = false;
        opticAiming = false;
        cantedPoseLifecycle = false;
        preservedOpticAdsBase = false;
        programmaticOpticAdsDepth = false;
        aimingProgress = 0.0F;
        lastAimingProgress = 0.0F;
        opticAimProgress = 0.0F;
        lastOpticAimProgress = 0.0F;
        worldAimProgress = lastWorldAimProgress = 0.0F;
        worldAimStepPerTick = 1.0F;
        lastRightButtonAiming = false;
        aimingTransitionTo = 0.0F;
        aimingStepPerTick = 1.0F;
        com.sgr792.gwo.client.animation.RuntimeGunState.setCantedOpticHandoff(false, false);
        fireDelaySteps = 20;
        fireCount = 0;
        identityId = null;
        modifyId = 0;
        clearVisualFirstPersonMuzzlePosition();
        activeSightId = "none";
        activeSightNode = "";
        opticDepthOffset = 0.0F;
        reticleNode = "";
        sightZoom = 1.0F;
        scopeRate = 1.0F;
        hybridSight = false;
        hybridSightKey = "";
        hybridFovTransitionSeconds = 0.24F;
        hybridViewTransitionSeconds = 0.20F;
        lastOnGround = player == null || player.onGround();
    }

    private void clearVisualFirstPersonMuzzlePosition() {
        visualFirstPersonMuzzleLocalPosition.zero();
        visualFirstPersonMuzzleLocalDirection.zero();
        visualFirstPersonMuzzlePositionValid = false;
    }
}
