package com.sgr792.gwo.network;

import com.sgr792.gwo.item.FireMode;
import com.sgr792.gwo.item.GunData;
import com.sgr792.gwo.item.ContentWeaponItem;
import com.sgr792.gwo.item.ContentGunItem;
import com.sgr792.gwo.content.WeaponContentRegistry;
import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.modular.ContentGunModule;
import com.sgr792.gwo.sound.GwoSounds;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.PacketDistributor;

import static com.sgr792.gwo.network.ModPayloads.*;
import static com.sgr792.gwo.network.ServerPayloadSupport.*;

/** Server-authoritative shots, aim and charge state; no client rendering dependencies. */
final class ServerFirePayloadHandler {
    private static final CanonicalFireEventIds FIRE_EVENT_IDS = new CanonicalFireEventIds();

    private static final Map<UUID, ServerAimState> AIM_STATES = new HashMap<>();

    private static final Map<UUID, ServerChargeState> CHARGE_STATES = new HashMap<>();

    private static final double MAX_AIM_DIRECTION_DEGREES = 35.0D;

    private static final long AIM_STATE_TIMEOUT_MS = 1_000L;

    private ServerFirePayloadHandler() {}

    static void handleFire(FirePayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) return;
            if (!verified(player)) return;
            if (!acceptServerRequest(player, "fire", payload.identityId(), payload.requestId())) {
                sendActionResult(player, fireResultAction(payload), payload.identityId(), payload.requestId(), false,
                        findGun(player, payload.identityId()));
                return;
            }
            ItemStack gun = mainHandGun(player, payload.identityId());
            if (gun.isEmpty()) {
                sendActionResult(player, fireResultAction(payload), payload.identityId(), payload.requestId(), false,
                        findGun(player, payload.identityId()));
                return;
            }
            var definition = WeaponContentRegistry.get(GunData.contentId(gun));
            if (definition == null || definition.isMeleeWeapon()
                    || definition.dualWield() != (payload.hand() != com.sgr792.gwo.item.WeaponHand.SINGLE)) {
                sendActionResult(player, fireResultAction(payload), payload.identityId(), payload.requestId(), false, gun);
                return;
            }
            if (!player.isAlive() || player.isSpectator()) {
                rejectDeferredFireRequest(player, payload);
                return;
            }
            if (ServerFirePreparation.intercept(player, payload, definition)) return;
            if (ServerAutomaticFireQueue.deferIfRequired(player, payload, gun, definition)) return;
            processAcceptedFireRequest(player, payload);
        });
    }

    static void handleFireLoopRelease(FireLoopReleasePayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (context.player() instanceof ServerPlayer player) {
                // FirePayload is an already presented/committed shot in every mode.
                // Release stops client repetition, not packets waiting for server cadence.
                ServerFirePreparation.release(player, payload.identityId());
            }
        });
    }

    static void processAcceptedFireRequest(ServerPlayer player, FirePayload payload) {
        if (!verified(player)) {
            rejectDeferredFireRequest(player, payload);
            return;
        }
        ItemStack gun = mainHandGun(player, payload.identityId());
        if (!(gun.getItem() instanceof ContentGunItem contentGun)
                || WeaponContentRegistry.firearm(GunData.contentId(gun)) == null) {
            sendActionResult(player, fireResultAction(payload), payload.identityId(), payload.requestId(), false,
                    findGun(player, payload.identityId()));
            return;
        }
        String identityId = GunData.identityId(gun);
        Vec3 aimDirection = validatedAimDirection(player, payload.shotDirection());
        int ammoBeforeShot = GunData.handAmmo(gun, payload.hand());
        var definition = WeaponContentRegistry.get(GunData.contentId(gun));
        if (definition == null || definition.dualWield()
                != (payload.hand() != com.sgr792.gwo.item.WeaponHand.SINGLE)) {
            rejectDeferredFireRequest(player, payload);
            return;
        }
        boolean aiming = !definition.dualWield() && serverAiming(player, identityId);
        float aimingProgress = serverAimProgress(player, identityId, definition);
        int chargeTicks = authoritativeChargeTicks(player, gun, definition);
        long canonicalFireEventId = FIRE_EVENT_IDS.canonicalize(
                player.getUUID().toString(), identityId, payload.fireEventId());
        FireMode mode = GunData.mode(gun);
        boolean accepted = definition.dualWield()
                ? (mode == FireMode.SEMI || mode == FireMode.AUTO) && definition.fireModes().contains(mode)
                    && contentGun.getModule().fireSingle(
                    player, gun, definition, 1.0F, false, false, 0.0F, 0.0F, 0.0F,
                    aimDirection, canonicalFireEventId, payload.hand())
                : chargeTicks >= 0 && contentGun.triggerShot(
                player, gun, chargeTicks, aiming, aimingProgress,
                0.0F, 0.0F, aimDirection, canonicalFireEventId);
        if (accepted) {
            Identifier sound = definition == null ? null : ContentGunModule.fireSound(
                    gun, definition, ammoBeforeShot == 1, aiming);
            float pitch = 1.0F;
            broadcastRemoteFireSound(player, definition == null ? sound
                    : definition.soundEvents().remote(sound), 3.5F, pitch);
            Identifier fireTail = definition == null ? null
                    : ContentGunModule.fireInterruptSound(gun, definition);
            PacketDistributor.sendToPlayersTrackingEntity(player, new RemoteFireTailPayload(
                    player.getId(), fireTail == null ? "" : fireTail.toString(),
                    0.65F, pitch, ammoBeforeShot == 1));
            String fireState = fireAnimationState(ammoBeforeShot, chargeTicks, aiming);
            if (shouldEchoFirstPersonAnimationToShooter(fireState)) {
                PacketDistributor.sendToPlayer(player, new AnimationTaskPayload(fireState));
            }
            ContentGunModule.ShotResult shotResult =
                    contentGun.getModule().consumeLastShotResult(player, gun);
            Vec3 direction = shotResult == null ? null : shotResult.direction();
            if (direction == null) direction = canonicalDirection(player, payload);
            double maxEndpointDistance = definition == null ? 22.0D
                    : Math.min(definition.range(), 22.0D);
            Vec3 endpoint = canonicalEndpoint(player.getEyePosition(), direction,
                    payload.shotEndpoint(), maxEndpointDistance);
            ThirdPersonShotPayload shotPayload = new ThirdPersonShotPayload(player.getId(), identityId,
                    canonicalFireEventId, direction, endpoint,
                    shotResult == null || shotResult.tracerVisible(),
                    MuzzleModifierState.resolve(gun, definition), payload.hand());
            PacketDistributor.sendToPlayersTrackingEntity(player, shotPayload);
            PacketDistributor.sendToPlayer(player, shotPayload);
        }
        sendActionResult(player, fireResultAction(payload), identityId, payload.requestId(), accepted, gun);
    }

    static void rejectDeferredFireRequest(ServerPlayer player, FirePayload payload) {
        if (player == null || payload == null) return;
        sendActionResult(player, fireResultAction(payload), payload.identityId(), payload.requestId(), false,
                findGun(player, payload.identityId()));
    }

    private static String fireResultAction(FirePayload payload) {
        return payload.hand() == com.sgr792.gwo.item.WeaponHand.SINGLE ? "fire" : "fire_" + payload.hand().suffix();
    }

    static void handleChargeState(ChargeStatePayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player) || !verified(player)) return;
            if (!payload.charging()) {
                ServerChargeState current = CHARGE_STATES.get(player.getUUID());
                if (current != null && current.identityId().equals(payload.identityId())) {
                    CHARGE_STATES.remove(player.getUUID());
                }
                return;
            }
            ItemStack gun = mainHandGun(player, payload.identityId());
            var definition = gun.isEmpty() ? null : WeaponContentRegistry.get(GunData.contentId(gun));
            if (definition == null || GunData.mode(gun) != FireMode.CHARGE) return;
            CHARGE_STATES.put(player.getUUID(),
                    new ServerChargeState(payload.identityId(), System.nanoTime()));
        });
    }

    static void broadcastRemoteFireSound(ServerPlayer player, Identifier sound, float volume, float pitch) {
        GwoSounds.playThrottled(volume, pitch, player.getX(), player.getY(), player.getZ(),
                player, sound, "remote_fire:" + player.getId(), 20L);
    }

    static void handleAimState(AimStatePayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) return;
            if (!verified(player)) return;
            ItemStack gun = player.getMainHandItem();
            String identity = "";
            if (gun.getItem() instanceof ContentWeaponItem && GunData.contentId(gun) != null) {
                identity = GunData.identityId(gun);
                if (!payload.identityId().isBlank() && !payload.identityId().equals(identity)) {
                    return;
                }
            } else if (!payload.aiming()) {
                identity = payload.identityId();
            }
            if (identity == null || identity.isBlank()) return;
            if (payload.aiming() && GunData.dualWield(gun)) return;
            if (payload.aiming()) {
                long now = System.currentTimeMillis();
                ServerAimState previous = AIM_STATES.get(player.getUUID());
                long startedAtMs = previous != null && previous.aiming()
                        && identity.equals(previous.identityId())
                        ? previous.startedAtMs() : now;
                AIM_STATES.put(player.getUUID(),
                        new ServerAimState(identity, true, startedAtMs, now));
            } else {
                AIM_STATES.remove(player.getUUID());
            }
            PacketDistributor.sendToPlayersTrackingEntity(player,
                    new ThirdPersonAimPayload(player.getId(), identity, payload.aiming()));
        });
    }

    static void handlePlaySound(PlaySoundPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) return;
            if (!verified(player)) return;
            ItemStack gun = mainHandGun(player, payload.identityId());
            var definition = gun.isEmpty() ? null : WeaponContentRegistry.get(GunData.contentId(gun));
            Identifier sound = Identifier.tryParse(payload.soundName());
            if (definition == null || sound == null || !allowedAnimationSound(definition, sound)) return;
            sound = definition.soundEvents().remote(sound);
            GwoSounds.playThrottled(1.0F, 1.0F, player.getX(), player.getY(), player.getZ(),
                    player, sound, "animation:" + payload.soundName(), 75L);
        });
    }

    static String fireAnimationState(int ammoBeforeShot, int chargeTicks, boolean aiming) {
        boolean lastRound = ammoBeforeShot == 1;
        if (chargeTicks > 0) {
            return lastRound ? "charge_fire_last" : "charge_fire";
        }
        return lastRound ? (aiming ? "fire_last_ads" : "fire_last") : (aiming ? "fire_ads" : "fire");
    }

    static boolean shouldEchoFirstPersonAnimationToShooter(String state) {
        if (state == null || state.isBlank()) return true;
        return switch (state) {
            case "fire", "fire_ads", "fire_last", "fire_last_ads", "charge_fire", "charge_fire_last",
                    "reload", "reload_empty", "reload_ads", "reload_empty_ads",
                    "reload_left", "reload_right", "reload_empty_left", "reload_empty_right",
                    "reload_left_empty", "reload_right_empty" -> false;
            default -> true;
        };
    }

    static boolean allowedAnimationSound(com.sgr792.gwo.content.GunDefinition definition,
                                                 Identifier sound) {
        if (definition == null || sound == null) return false;
        return definition.animationCommands().values().stream()
                .flatMap(java.util.Collection::stream)
                .anyMatch(command -> sound.equals(command.sound()));
    }

    static int authoritativeChargeTicks(ServerPlayer player, ItemStack gun,
                                                com.sgr792.gwo.content.GunDefinition definition) {
        if (definition == null || GunData.mode(gun) != FireMode.CHARGE) return 0;
        ServerChargeState state = CHARGE_STATES.remove(player.getUUID());
        if (state == null || !state.identityId().equals(GunData.identityId(gun))) return -1;
        long elapsedNanos = Math.max(0L, System.nanoTime() - state.startedNanos());
        long elapsedTicks = elapsedNanos / 50_000_000L;
        return (int) Math.clamp(elapsedTicks, 0L, Math.max(1, definition.chargeMaxTicks()));
    }

    static Vec3 canonicalDirection(ServerPlayer player, FirePayload payload) {
        return Vec3.directionFromRotation(player.getXRot(), player.getYRot());
    }

    static Vec3 validatedAimDirection(ServerPlayer player, Vec3 requested) {
        Vec3 serverDirection = Vec3.directionFromRotation(player.getXRot(), player.getYRot()).normalize();
        if (!finite(requested) || requested.lengthSqr() < 1.0E-6D) return serverDirection;
        Vec3 normalized = requested.normalize();
        double dot = Math.clamp(serverDirection.dot(normalized), -1.0D, 1.0D);
        double angleDegrees = Math.toDegrees(Math.acos(dot));
        return angleDegrees <= MAX_AIM_DIRECTION_DEGREES ? normalized : serverDirection;
    }

    static boolean serverAiming(ServerPlayer player, String identityId) {
        return validServerAimState(player, identityId) != null;
    }

    static float serverAimProgress(ServerPlayer player, String identityId,
                                           GunDefinition definition) {
        ServerAimState state = validServerAimState(player, identityId);
        return state == null ? 0.0F
                : aimProgress(state.startedAtMs(), System.currentTimeMillis(), definition);
    }

    static ServerAimState validServerAimState(ServerPlayer player, String identityId) {
        ServerAimState state = AIM_STATES.get(player.getUUID());
        if (state == null || identityId == null || !identityId.equals(state.identityId())) return null;
        if (System.currentTimeMillis() - state.lastSeenAtMs() > AIM_STATE_TIMEOUT_MS) {
            AIM_STATES.remove(player.getUUID());
            return null;
        }
        return state.aiming() ? state : null;
    }

    static float aimProgress(long startedAtMs, long nowMs, GunDefinition definition) {
        long durationMs = aimTransitionDurationMs(definition);
        return Math.clamp((nowMs - startedAtMs) / (float) durationMs, 0.0F, 1.0F);
    }

    static long aimTransitionDurationMs(GunDefinition definition) {
        GunDefinition.AnimationChannel channel = definition == null
                || definition.animationController() == null
                ? null : definition.animationController().channel("ads_up");
        float duration = channel == null || channel.duration() <= 0.0F
                ? 0.25F : channel.duration();
        float speed = channel == null ? 1.0F : Math.max(0.001F, channel.speed());
        return Math.max(1L, Math.round(duration * 1000.0F / speed));
    }

    static Vec3 canonicalEndpoint(Vec3 origin, Vec3 direction, Vec3 requestedEndpoint,
                                  double maxDistance) {
        if (!finite(origin) || !finite(direction) || direction.lengthSqr() < 1.0E-6D
                || !finite(requestedEndpoint) || !Double.isFinite(maxDistance) || maxDistance <= 0.0D) {
            return null;
        }
        Vec3 normalized = direction.normalize();
        double projectedDistance = requestedEndpoint.subtract(origin).dot(normalized);
        if (!Double.isFinite(projectedDistance) || projectedDistance <= 0.0D) return null;
        return origin.add(normalized.scale(Math.min(projectedDistance, maxDistance)));
    }

    private record ServerAimState(String identityId, boolean aiming,
                                  long startedAtMs, long lastSeenAtMs) {}

    private record ServerChargeState(String identityId, long startedNanos) {}

    static void removePlayer(UUID playerId) {
        FIRE_EVENT_IDS.removeShooter(playerId.toString());
        AIM_STATES.remove(playerId);
        CHARGE_STATES.remove(playerId);
    }

    static void clear() {
        FIRE_EVENT_IDS.clear();
        AIM_STATES.clear();
        CHARGE_STATES.clear();
    }
}
