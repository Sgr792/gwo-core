package com.sgr792.gwo.modular;

import com.sgr792.gwo.GwoMod;
import com.sgr792.gwo.api.event.GunShootEvent;
import com.sgr792.gwo.api.event.GunReloadEvent;
import net.neoforged.neoforge.common.NeoForge;
import com.sgr792.gwo.content.GunCooldowns;
import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.content.WeaponContentRegistry;
import com.sgr792.gwo.content.AmmoContentRegistry;
import com.sgr792.gwo.content.AmmoDefinition;
import com.sgr792.gwo.entity.ModEntities;
import com.sgr792.gwo.entity.projectile.BulletEntity;
import com.sgr792.gwo.entity.projectile.ResolvedBallisticProfile;
import com.sgr792.gwo.entity.projectile.TracerCadence;
import com.sgr792.gwo.item.FireMode;
import com.sgr792.gwo.item.GunData;
import com.sgr792.gwo.modular.fire.GwoFireModes;
import com.sgr792.gwo.modular.fire.IGwoFireMode;
import com.sgr792.gwo.modular.fire.ServerGunFireContext;
import com.sgr792.gwo.network.ModPayloads;
import com.sgr792.gwo.sound.GwoSounds;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class ContentGunModule extends Gun {
    private final Map<ShotKey, ShotResult> lastShotResults = new HashMap<>();

    public ContentGunModule() {
        super(Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, "content_gun"));
    }

    @Override
    public void appendHoverText(ItemStack stack, net.minecraft.world.item.Item.TooltipContext context,
                                List<Component> tooltip, TooltipFlag flag) {
        Identifier id = contentId(stack);
        if (id == null) {
            tooltip.add(Component.translatable("tooltip.gwo.unconfigured").withStyle(ChatFormatting.RED));
            return;
        }
        WeaponLore.append(this, stack, id, definition(stack), tooltip, flag);
    }

    @Override
    public void serverInitData(ItemStack stack, Identifier contentId, GunDefinition definition) {
        GunData.initialize(stack, contentId, definition);
    }

    @Override
    public void reload(ItemStack stack, ServerPlayer player) {
        reload(stack, player, 1_500L);
    }

    @Override
    public IAmmoSource.ReloadPlan reloadPlan(ItemStack stack, boolean aiming) {
        int ammo = getAmmoLeft(stack);
        int capacity = getAmmoCapacity(stack);
        GunDefinition definition = definition(stack);
        boolean changingType = GunAmmoResolver.ammoChangePending(stack, definition);
        if (ammo >= capacity && !changingType) {
            return IAmmoSource.ReloadPlan.full(ammo, capacity);
        }
        String state = GunData.reloadState(stack, changingType);
        if (aiming) state = definition.pairedAimActions().getOrDefault(state, state + "_ads");
        return IAmmoSource.ReloadPlan.allowed(state, capacity, ammo, capacity);
    }

    public void reload(ItemStack stack, ServerPlayer player, long actionRemainingMs) {
        Identifier contentId = contentId(stack);
        if (contentId == null || WeaponContentRegistry.firearm(contentId) == null) {
            return;
        }
        IAmmoSource.ReloadPlan plan = reloadPlan(stack, false);
        if (!plan.allowed() && plan.reason() == IAmmoSource.ReloadPlan.Reason.FULL) {
            return;
        }
        GunDefinition definition = definition(stack);
        Identifier reloadAmmoId = GunAmmoResolver.reloadAmmo(stack, definition);
        int reserveAmmo = GunPlayerModePolicy.matchingAmmoCount(player, reloadAmmoId);
        boolean changingType = GunAmmoResolver.ammoChangePending(stack, definition);
        AmmoRefitTransaction.Plan exchangePlan = AmmoRefitTransaction.plan(
                player.isCreative(), changingType, plan.ammoLeft(), plan.capacity(), reserveAmmo);
        if (reloadAmmoId == null || !exchangePlan.accepted()) {
            return;
        }
        plan = IAmmoSource.ReloadPlan.allowed(
                plan.stateName(), exchangePlan.loadedAmmo(), plan.ammoLeft(), plan.capacity());
        int ammoBeforeReload = getAmmoLeft(stack);
        if (NeoForge.EVENT_BUS.post(new GunReloadEvent.Pre(player, stack,
                ammoBeforeReload, reloadAmmoId, false)).isCanceled()) return;
        AmmoRefitTransaction.Result exchange = AmmoRefitTransaction.exchangeForReload(
                player, stack, definition, reloadAmmoId, plan.capacity());
        if (!exchange.accepted()) {
            return;
        }
        commitReload(stack, plan, player);
        if (definition.cycleAction() != null && definition.cycleAction().enabled()) {
            GunData.setChamberState(stack, GunData.ammo(stack) > 0, false);
        }
        GunCooldowns.addCooldownMs(player, stack, Math.clamp(actionRemainingMs, 0L, 10_000L));
        if (ModPayloads.shouldEchoFirstPersonAnimationToShooter(plan.stateName())) {
            PacketDistributor.sendToPlayer(player, new ModPayloads.AnimationTaskPayload(plan.stateName()));
        }
        NeoForge.EVENT_BUS.post(new GunReloadEvent.Post(player, stack,
                ammoBeforeReload, reloadAmmoId, false, getAmmoLeft(stack)));
    }

    @Override
    public boolean serverShoot(ServerPlayer player, ItemStack stack, int chargeTicks) {
        return serverShoot(player, stack, chargeTicks, 0.0F, 0.0F);
    }

    public boolean serverShoot(ServerPlayer player, ItemStack stack, int chargeTicks,
                               float gunKickPitch, float gunKickYaw) {
        return serverShoot(player, stack, chargeTicks, false, gunKickPitch, gunKickYaw);
    }

    public boolean serverShoot(ServerPlayer player, ItemStack stack, int chargeTicks, boolean aiming,
                               float gunKickPitch, float gunKickYaw) {
        return serverShoot(player, stack, chargeTicks, aiming, gunKickPitch, gunKickYaw, null);
    }

    public boolean serverShoot(ServerPlayer player, ItemStack stack, int chargeTicks, boolean aiming,
                               float gunKickPitch, float gunKickYaw, Vec3 aimDirection) {
        return serverShoot(player, stack, chargeTicks, aiming, gunKickPitch, gunKickYaw, aimDirection, 0L);
    }

    public boolean serverShoot(ServerPlayer player, ItemStack stack, int chargeTicks, boolean aiming,
                               float gunKickPitch, float gunKickYaw, Vec3 aimDirection,
                               long fireEventId) {
        return serverShoot(player, stack, chargeTicks, aiming, aiming ? 1.0F : 0.0F,
                gunKickPitch, gunKickYaw, aimDirection, fireEventId);
    }

    public boolean serverShoot(ServerPlayer player, ItemStack stack, int chargeTicks, boolean aiming,
                               float aimingProgress, float gunKickPitch, float gunKickYaw,
                               Vec3 aimDirection, long fireEventId) {
        GunDefinition definition = definition(stack);
        if (definition == null || WeaponContentRegistry.firearm(contentId(stack)) == null
                || com.sgr792.gwo.content.GunTransformation.locked(stack)) {
            return false;
        }
        FireMode mode = getFireMode(stack);
        if (!definition.fireModes().contains(mode)) return false;
        IGwoFireMode fireMode = GwoFireModes.get(mode);
        return fireMode.triggerServerShoot(this, player, stack, definition,
                new ServerGunFireContext(chargeTicks, aiming, aimingProgress, gunKickPitch, gunKickYaw,
                        aimDirection, fireEventId));
    }

    @Override
    public boolean fireSingle(ServerPlayer player, ItemStack stack, GunDefinition definition,
                              float charge, boolean burstContinuation) {
        return fireSingle(player, stack, definition, charge, burstContinuation, 0.0F, 0.0F);
    }

    public boolean fireSingle(ServerPlayer player, ItemStack stack, GunDefinition definition,
                              float charge, boolean burstContinuation,
                              float gunKickPitch, float gunKickYaw) {
        return fireSingle(player, stack, definition, charge, burstContinuation, false,
                gunKickPitch, gunKickYaw);
    }

    public boolean fireSingle(ServerPlayer player, ItemStack stack, GunDefinition definition,
                              float charge, boolean burstContinuation, boolean aiming,
                              float gunKickPitch, float gunKickYaw) {
        return fireSingle(player, stack, definition, charge, burstContinuation, aiming,
                gunKickPitch, gunKickYaw, null);
    }

    public boolean fireSingle(ServerPlayer player, ItemStack stack, GunDefinition definition,
                              float charge, boolean burstContinuation, boolean aiming,
                              float gunKickPitch, float gunKickYaw, Vec3 aimDirection) {
        return fireSingle(player, stack, definition, charge, burstContinuation, aiming,
                gunKickPitch, gunKickYaw, aimDirection, 0L);
    }

    public boolean fireSingle(ServerPlayer player, ItemStack stack, GunDefinition definition,
                              float charge, boolean burstContinuation, boolean aiming,
                              float gunKickPitch, float gunKickYaw, Vec3 aimDirection,
                              long fireEventId) {
        return fireSingle(player, stack, definition, charge, burstContinuation, aiming,
                aiming ? 1.0F : 0.0F, gunKickPitch, gunKickYaw, aimDirection, fireEventId);
    }

    public boolean fireSingle(ServerPlayer player, ItemStack stack, GunDefinition definition,
                              float charge, boolean burstContinuation, boolean aiming,
                              float aimingProgress, float gunKickPitch, float gunKickYaw,
                              Vec3 aimDirection, long fireEventId) {
        return fireSingle(player, stack, definition, charge, burstContinuation, aiming, aimingProgress,
                gunKickPitch, gunKickYaw, aimDirection, fireEventId, com.sgr792.gwo.item.WeaponHand.SINGLE);
    }

    public boolean fireSingle(ServerPlayer player, ItemStack stack, GunDefinition definition,
                              float charge, boolean burstContinuation, boolean aiming,
                              float aimingProgress, float gunKickPitch, float gunKickYaw,
                              Vec3 aimDirection, long fireEventId, com.sgr792.gwo.item.WeaponHand hand) {
        boolean dual = hand != com.sgr792.gwo.item.WeaponHand.SINGLE;
        if (definition == null || definition.dualWield() != dual
                || com.sgr792.gwo.content.GunTransformation.locked(stack)) return false;
        if (!player.isAlive() || player.isSpectator()
                || player instanceof FakePlayer || (!burstContinuation && GunCooldowns.remainingMs(player, stack, hand) > 0)) {
            return false;
        }
        int available = GunData.handAmmo(stack, hand);
        GunCyclePolicy.normalizeAutomaticChamber(stack, definition);
        if (!GunPlayerModePolicy.canFire(available)
                || !GunCyclePolicy.canFire(definition, available,
                        GunData.chamberLoaded(stack), GunData.cycleRequired(stack))) {
            GwoSounds.playThrottled(1.0F, 1.0F, player, dryFireSound(stack, definition, aiming),
                    "dry_fire", 90L);
            if (dual) GunCooldowns.addHandShotCooldown(player, stack, hand, 400L);
            else GunCooldowns.addCooldown(player, stack, 8);
            return false;
        }

        ServerLevel level = player.level();
        int totalBeforeShot = getAmmoLeft(stack);
        Identifier loadedAmmoId = GunData.loadedAmmoType(stack);
        if (NeoForge.EVENT_BUS.post(new GunShootEvent.Pre(player, stack, fireEventId,
                loadedAmmoId, totalBeforeShot, aiming, charge)).isCanceled()) return false;
        AmmoDefinition ammoDefinition = AmmoContentRegistry.get(loadedAmmoId);
        float ammoInaccuracyMultiplier =
                ammoDefinition == null ? 1.0F : ammoDefinition.inaccuracyMultiplier();
        float inaccuracy = GunSpreadSystem.resolve(
                player, stack, definition, ammoInaccuracyMultiplier, aimingProgress);
        // The camera recoil handler has already changed the player's view rotation. Model kick is
        // visual-only; adding it here would apply recoil twice and bias shots below the crosshair.
        Vec3 centerDirection = aimDirection == null ? Vec3.directionFromRotation(player.getXRot(), player.getYRot())
                : aimDirection.normalize();
        Vec3 start = player.getEyePosition();
        ResolvedBallisticProfile ballistics = resolveBallistics(stack, definition, ammoDefinition, charge);
        GunDefinition.TracerEffectSettings gunTracer = definition.tracerEffect();
        AmmoDefinition.TracerSettings ammoTracer = ammoDefinition == null
                ? new AmmoDefinition.TracerSettings(0, 0xFFFFEBA0, 1.0F, 1.0F)
                : ammoDefinition.tracer();
        boolean tracerEnabled = gunTracer == null || gunTracer.enabled();
        boolean tracerVisible = tracerEnabled
                && TracerCadence.visible(fireEventId, ammoTracer.countInterval());
        float lengthMultiplier = ammoTracer.lengthMultiplier()
                * (gunTracer == null ? 1.0F : gunTracer.lengthMultiplier());
        float sizeMultiplier = ammoTracer.sizeMultiplier()
                * (gunTracer == null ? 1.0F : gunTracer.sizeMultiplier());
        int tracerColor = gunTracer != null && gunTracer.colorOverride() != null
                ? gunTracer.colorOverride() : ammoTracer.color();
        int projectileCount = Math.max(1, definition.projectilesPerShot());
        for (int projectileIndex = 0; projectileIndex < projectileCount; projectileIndex++) {
            Vec3 direction = GunSpreadSystem.sample(centerDirection, inaccuracy, player.getRandom());
            BulletEntity bullet = new BulletEntity(ModEntities.BULLET.get(), level);
            bullet.setPos(start);
            // Give every projectile produced by bullet_amount its own tracer state. A shotgun
            // therefore exposes the actual spread pattern instead of collapsing all pellets into the
            // first projectile's single visual trail.
            boolean pelletTracer = tracerVisible;
            bullet.configure(player, ballistics, direction, pelletTracer, fireEventId, loadedAmmoId,
                    lengthMultiplier, sizeMultiplier, tracerColor);
            bullet.setSourceWeaponId(contentId(stack));
            bullet.setEnergyImpactColor(definition.energyEffects().impactColor());
            level.addFreshEntity(bullet);
        }
        lastShotResults.put(shotKey(player, stack), new ShotResult(centerDirection, tracerVisible));

        GunData.setHandAmmo(stack, hand, GunPlayerModePolicy.ammoAfterShot(available,
                dual ? getAmmoCapacity(stack) / 2 : getAmmoCapacity(stack)));
        PerRoundReloadTransaction.afterShot(stack, definition);
        FireMode mode = GunData.mode(stack);
        if (dual) {
            GunCooldowns.addHandShotCooldown(player, stack, hand, definition.shotCooldownMs());
        } else if (mode == FireMode.AUTO || mode == FireMode.BURST) {
            GunCooldowns.addFireCooldownMs(player, stack, definition.shotCooldownMs());
        } else {
            GunCooldowns.addShotCooldownMs(player, stack, definition.shotCooldownMs());
        }
        NeoForge.EVENT_BUS.post(new GunShootEvent.Post(player, stack, fireEventId,
                loadedAmmoId, totalBeforeShot, aiming, charge, getAmmoLeft(stack), projectileCount));
        return true;
    }

    public ResolvedBallisticProfile resolveBallistics(ItemStack stack, GunDefinition definition, float charge) {
        return resolveBallistics(stack, definition,
                AmmoContentRegistry.get(GunData.loadedAmmoType(stack)), charge);
    }

    private ResolvedBallisticProfile resolveBallistics(ItemStack stack, GunDefinition definition,
                                                        AmmoDefinition ammunition, float charge) {
        return ResolvedBallisticProfile.resolve(
                definition, ammunition, charge, (key, fallback) -> property(stack, key, fallback));
    }

    public ShotResult consumeLastShotResult(ServerPlayer player, ItemStack stack) {
        return player == null ? null : lastShotResults.remove(shotKey(player, stack));
    }

    private static ShotKey shotKey(ServerPlayer player, ItemStack stack) {
        String identity = GunData.identityId(stack);
        return new ShotKey(player.getUUID(), identity == null ? "" : identity);
    }

    private record ShotKey(UUID playerId, String gunIdentity) {
    }

    public record ShotResult(Vec3 direction, boolean tracerVisible) {
    }

    @Override
    public FireMode cycleFireMode(ItemStack stack) {
        GunDefinition definition = definition(stack);
        return definition == null ? getFireMode(stack) : GunData.cycleMode(stack, definition);
    }

    public static Identifier fireSound(ItemStack stack, GunDefinition definition,
                                             boolean lastRound, boolean aiming) {
        Identifier override = null;
        FireMode mode = GunData.mode(stack);
        boolean automatic = mode == FireMode.AUTO || mode == FireMode.BURST;
        if (lastRound && aiming) {
            override = soundOverride(stack, definition, "fire_last_ads_sound");
        }
        if (override == null && lastRound) {
            override = soundOverride(stack, definition, "fire_last_sound");
        }
        if (override == null && !lastRound && automatic && aiming) {
            override = soundOverride(stack, definition, "fire_auto_ads_sound");
        }
        if (override == null && !lastRound && automatic) {
            override = soundOverride(stack, definition, "fire_auto_sound");
        }
        if (override == null && !lastRound && aiming) {
            override = soundOverride(stack, definition, "fire_ads_sound");
        }
        // Old modules that only override the normal shot must remain suppressed on the last round.
        if (override == null) {
            override = soundOverride(stack, definition, "fire_sound");
        }
        return override == null ? definition.soundEvents().fire(lastRound, aiming, automatic) : override;
    }

    public static Identifier fireInterruptSound(ItemStack stack, GunDefinition definition) {
        Identifier override = soundOverride(stack, definition, "fire_interrupt_sound");
        return override == null ? definition.soundEvents().fireInterrupt() : override;
    }

    private static Identifier dryFireSound(ItemStack stack, GunDefinition definition, boolean aiming) {
        Identifier override = aiming
                ? soundOverride(stack, definition, "dry_fire_ads_sound")
                : null;
        if (override == null) {
            override = soundOverride(stack, definition, "dry_fire_sound");
        }
        return override == null ? definition.soundEvents().dryFire(aiming) : override;
    }

    private static Identifier soundOverride(ItemStack stack, GunDefinition definition, String key) {
        if (definition == null || key == null) return null;
        for (var unit : ModuleTree.read(GunData.modulesTag(stack))) {
            GunDefinition.ModuleDefinition module = definition.moduleTree().modules().get(unit.moduleId());
            if (module == null) continue;
            String value = module.states().get(key);
            if (value == null || value.isBlank()) continue;
            Identifier sound = Identifier.tryParse(value);
            if (sound != null) return sound;
        }
        return null;
    }

}
