package com.sgr792.gwo.content;

import com.sgr792.gwo.item.GunData;
import com.sgr792.gwo.item.WeaponHand;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

public final class GunCooldowns {
    private static final Map<Key, Long> COOLDOWNS = new HashMap<>();
    private static final Map<Key, Long> FIRE_DEADLINES = new HashMap<>();
    private static final Map<HandKey, Long> HAND_DEADLINES = new HashMap<>();

    private GunCooldowns() {}

    public static void removePlayer(UUID playerId) {
        COOLDOWNS.keySet().removeIf(key -> key.playerId().equals(playerId));
        FIRE_DEADLINES.keySet().removeIf(key -> key.playerId().equals(playerId));
        HAND_DEADLINES.keySet().removeIf(key -> key.playerId().equals(playerId));
    }

    public static void clear() {
        COOLDOWNS.clear();
        FIRE_DEADLINES.clear();
        HAND_DEADLINES.clear();
    }

    public static boolean isOnCooldown(ServerPlayer player, ItemStack stack) {
        return remainingMs(player, stack) > 0;
    }

    public static long remainingMs(ServerPlayer player, ItemStack stack) {
        Identifier contentId = GunData.contentId(stack);
        if (contentId == null) return 0;
        long now = System.currentTimeMillis();
        return remainingMs(player.getUUID(), contentId, now, true);
    }

    public static long remainingMs(ServerPlayer player, ItemStack stack, WeaponHand hand) {
        if (hand == WeaponHand.SINGLE) return remainingMs(player, stack);
        Identifier id = GunData.contentId(stack);
        if (id == null) return 0L;
        long now = System.currentTimeMillis();
        return Math.max(remainingMs(player.getUUID(), id, now, false),
                Math.max(0L, HAND_DEADLINES.getOrDefault(new HandKey(player.getUUID(), id, hand), 0L) - now));
    }

    public static void addHandShotCooldown(ServerPlayer player, ItemStack stack, WeaponHand hand, long ms) {
        HandKey key = new HandKey(player.getUUID(), GunData.contentId(stack), hand);
        HAND_DEADLINES.put(key, FireCadenceClock.nextDeadline(HAND_DEADLINES.getOrDefault(key, 0L),
                System.currentTimeMillis(), ms));
    }

    public static boolean isActionLocked(ServerPlayer player, ItemStack stack) {
        Identifier contentId = GunData.contentId(stack);
        return contentId != null
                && remainingMs(player.getUUID(), contentId, System.currentTimeMillis(), false) > 0;
    }

    static long remainingMs(UUID playerId, Identifier contentId, long now, boolean includeFire) {
        Key key = new Key(playerId, contentId);
        long until = COOLDOWNS.getOrDefault(key, 0L);
        if (includeFire) until = Math.max(until, FIRE_DEADLINES.getOrDefault(key, 0L));
        return Math.max(0L, until - now);
    }

    /** A semi-auto or charged shot has an interval, not an action lock. */
    public static void addShotCooldownMs(ServerPlayer player, ItemStack stack, long ms) {
        Identifier contentId = GunData.contentId(stack);
        if (contentId == null || ms <= 0) return;
        Key key = new Key(player.getUUID(), contentId);
        long now = System.currentTimeMillis();
        FIRE_DEADLINES.put(key, shotDeadline(GunData.mode(stack),
                FIRE_DEADLINES.getOrDefault(key, 0L), now, ms));
    }

    static long shotDeadline(com.sgr792.gwo.item.FireMode mode, long previous, long now, long interval) {
        // Tick-quantized SEMI dispatch must not add its lateness to every later shot.
        // CHARGE still starts a fresh cooldown from its actual release.
        return mode == com.sgr792.gwo.item.FireMode.SEMI
                ? FireCadenceClock.nextDeadline(previous, now, interval) : now + interval;
    }

    public static void addCooldown(ServerPlayer player, ItemStack stack, int ticks) {
        addCooldownMs(player, stack, ticks * 50L);
    }

    public static void addCooldownMs(ServerPlayer player, ItemStack stack, long ms) {
        Identifier contentId = GunData.contentId(stack);
        if (contentId == null || ms <= 0) return;
        Key key = new Key(player.getUUID(), contentId);
        FIRE_DEADLINES.remove(key);
        COOLDOWNS.put(key, System.currentTimeMillis() + ms);
    }

    /** Keeps accepted automatic shots on one fixed cadence without allowing catch-up bursts. */
    public static void addFireCooldownMs(ServerPlayer player, ItemStack stack, long ms) {
        Identifier contentId = GunData.contentId(stack);
        if (contentId == null || ms <= 0) return;
        Key key = new Key(player.getUUID(), contentId);
        long now = System.currentTimeMillis();
        long previousDeadline = FIRE_DEADLINES.getOrDefault(key, 0L);
        long nextDeadline = FireCadenceClock.nextDeadline(previousDeadline, now, ms);
        FIRE_DEADLINES.put(key, nextDeadline);
    }

    private record Key(UUID playerId, Identifier contentId) {}
    private record HandKey(UUID playerId, Identifier contentId, WeaponHand hand) {}
}
