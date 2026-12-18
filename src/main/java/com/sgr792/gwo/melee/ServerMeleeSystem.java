package com.sgr792.gwo.melee;

import com.sgr792.gwo.GwoMod;
import com.sgr792.gwo.api.event.MeleeAttackEvent;
import com.sgr792.gwo.api.event.WeaponDamageEvent;
import com.sgr792.gwo.content.WeaponContentRegistry;
import com.sgr792.gwo.content.GunCooldowns;
import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.item.ContentWeaponItem;
import com.sgr792.gwo.item.ContentMeleeItem;
import com.sgr792.gwo.item.GunData;
import com.sgr792.gwo.network.ModPayloads.HitFeedbackPayload;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;

/** Server-authoritative delayed damage for first-person weapon melee. */
@EventBusSubscriber(modid = GwoMod.MOD_ID)
public final class ServerMeleeSystem {
    private static final Map<UUID, PendingMelee> PENDING = new HashMap<>();
    private static final Map<UUID, Integer> COOLDOWN_UNTIL_TICK = new HashMap<>();
    private static final AtomicLong NEXT_FEEDBACK_ID = new AtomicLong(Long.MIN_VALUE);

    private ServerMeleeSystem() {
    }

    public static boolean schedule(ServerPlayer player, ItemStack gun, String identityId,
                                   String actionId, String animationState, long requestId,
                                   GunDefinition definition) {
        if (player == null || gun == null || gun.isEmpty() || definition == null
                || identityId == null || identityId.isBlank()) return false;
        if (!matchesRegisteredWeaponType(gun)) return false;
        GunDefinition.MeleeSettings settings = definition.melee();
        if (settings == null || !settings.enabled() || player.isSpectator() || !player.isAlive()) return false;
        if (GunCooldowns.isActionLocked(player, gun)) return false;
        MinecraftServer server = player.level().getServer();
        if (server == null) return false;
        int nowTick = server.getTickCount();
        if (nowTick < COOLDOWN_UNTIL_TICK.getOrDefault(player.getUUID(), 0)) return false;
        GunDefinition.MeleeAttack attack = settings.attack(actionId, animationState);
        if (definition.isMeleeWeapon() && attack == null) return false;
        if (NeoForge.EVENT_BUS.post(
                new MeleeAttackEvent.Pre(player, gun, actionId, animationState)).isCanceled()) return false;
        float impactTime = attack == null ? settings.impactTime() : attack.impactTime();
        float chainOpenTime = attack == null ? settings.chainOpenTime() : attack.chainOpenTime();
        int dueTick = nowTick + impactTicks(impactTime);
        int cooldownUntil = nowTick + cooldownTicks(chainOpenTime);
        PENDING.put(player.getUUID(), new PendingMelee(identityId,
                actionId + "#" + requestId, actionId, animationState, dueTick, nextFeedbackEventId()));
        COOLDOWN_UNTIL_TICK.put(player.getUUID(), cooldownUntil);
        GunCooldowns.addCooldownMs(player, gun, Math.round(chainOpenTime * 1_000.0F));
        NeoForge.EVENT_BUS.post(new MeleeAttackEvent.Post(player, gun, actionId, animationState));
        return true;
    }

    @SubscribeEvent
    public static void serverTick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        int nowTick = server.getTickCount();
        Iterator<Map.Entry<UUID, PendingMelee>> iterator = PENDING.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<UUID, PendingMelee> entry = iterator.next();
            PendingMelee pending = entry.getValue();
            if (nowTick < pending.dueTick()) continue;
            iterator.remove();
            ServerPlayer player = server.getPlayerList().getPlayer(entry.getKey());
            if (player != null) apply(player, pending);
        }
        COOLDOWN_UNTIL_TICK.entrySet().removeIf(entry -> nowTick >= entry.getValue()
                && !PENDING.containsKey(entry.getKey()));
    }

    private static void apply(ServerPlayer player, PendingMelee pending) {
        ItemStack gun = player.getMainHandItem();
        if (!(gun.getItem() instanceof ContentWeaponItem)
                || !pending.identityId().equals(GunData.identityId(gun))
                || !matchesRegisteredWeaponType(gun)) return;
        GunDefinition definition = WeaponContentRegistry.get(GunData.contentId(gun));
        GunDefinition.MeleeSettings settings = definition == null ? null : definition.melee();
        if (settings == null || !settings.enabled() || !player.isAlive() || player.isSpectator()) return;
        GunDefinition.MeleeAttack attack = settings.attack(pending.actionId(), pending.animationState());
        if (definition.isMeleeWeapon() && attack == null) return;
        float range = settings.range() * (attack == null ? 1.0F : attack.rangeMultiplier());
        float angle = settings.angle() * (attack == null ? 1.0F : attack.angleMultiplier());
        float damage = settings.damage() * (attack == null ? 1.0F : attack.damageMultiplier());
        float knockback = settings.knockback() * (attack == null ? 1.0F : attack.knockbackMultiplier());
        boolean damagedAny = false;
        Consumer<HitFeedbackPayload> feedback = payload -> PacketDistributor.sendToPlayer(player, payload);
        for (var target : MeleeTargeting.findTargets(player, range, angle)) {
            var integrationHit = new WeaponDamageEvent.Pre(
                    WeaponDamageEvent.Kind.MELEE, player, target,
                    GunData.contentId(gun), pending.feedbackEventId(), target.getBoundingBox().getCenter(), false, damage);
            if (NeoForge.EVENT_BUS.post(integrationHit).isCanceled()
                    || integrationHit.getDamage() == 0.0F) continue;
            boolean aliveBefore = target.isAlive();
            boolean damaged = damageAndNotify(target, player.damageSources().playerAttack(player),
                    integrationHit.getDamage(), pending.feedbackEventId(), feedback);
            if (!damaged) continue;
            NeoForge.EVENT_BUS.post(new WeaponDamageEvent.Post(
                            WeaponDamageEvent.Kind.MELEE, player, target,
                            integrationHit.getWeaponId(), pending.feedbackEventId(), integrationHit.getPosition(),
                            false, integrationHit.getDamage(), aliveBefore && (!target.isAlive() || target.isDeadOrDying())));
            target.knockback(knockback,
                    Math.sin(Math.toRadians(player.getYRot())),
                    -Math.cos(Math.toRadians(player.getYRot())), player.damageSources().playerAttack(player), integrationHit.getDamage());
            damagedAny = true;
        }
        if (damagedAny) player.causeFoodExhaustion(0.1F);
    }

    /** Melee uses a separate ID range from positive canonical bullet events. */
    static long nextFeedbackEventId() {
        return NEXT_FEEDBACK_ID.getAndUpdate(id -> id == -1L ? Long.MIN_VALUE : id + 1L);
    }

    /** Match bullet feedback: a server-accepted hit is a hit even if a totem restores health. */
    static boolean damageAndNotify(LivingEntity target, DamageSource source, float damage,
                                   long eventId, Consumer<HitFeedbackPayload> feedback) {
        boolean aliveBefore = target.isAlive();
        boolean damaged = target.hurtOrSimulate(source, damage);
        if (!damaged) return false;
        boolean killed = aliveBefore && (!target.isAlive() || target.isDeadOrDying());
        feedback.accept(new HitFeedbackPayload(eventId, target.getId(),
                killed ? HitFeedbackPayload.KILL : HitFeedbackPayload.BODY,
                target.getBoundingBox().getCenter()));
        return true;
    }

    public static void removePlayer(UUID playerId) {
        if (playerId == null) return;
        PENDING.remove(playerId);
        COOLDOWN_UNTIL_TICK.remove(playerId);
    }

    public static void cancel(UUID playerId, String identityId, String instanceId) {
        if (playerId == null) return;
        PendingMelee pending = PENDING.get(playerId);
        if (pending != null && pending.identityId().equals(identityId)
                && pending.instanceId().equals(instanceId)) {
            PENDING.remove(playerId);
        }
    }

    public static void clear() {
        PENDING.clear();
        COOLDOWN_UNTIL_TICK.clear();
    }

    private static boolean matchesRegisteredWeaponType(ItemStack stack) {
        var id = GunData.contentId(stack);
        if (id == null) return false;
        return stack.getItem() instanceof ContentMeleeItem
                ? WeaponContentRegistry.melee(id) != null
                : WeaponContentRegistry.firearm(id) != null;
    }

    static int impactTicks(float seconds) {
        return Math.max(0, Math.round(Math.max(0.0F, seconds) * 20.0F));
    }

    static int cooldownTicks(float seconds) {
        return Math.max(1, (int) Math.ceil(Math.max(0.0F, seconds) * 20.0F));
    }

    private record PendingMelee(String identityId, String instanceId, String actionId,
                                String animationState, int dueTick, long feedbackEventId) {
    }
}
