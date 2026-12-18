package com.sgr792.gwo.sound;

import com.mojang.logging.LogUtils;
import com.sgr792.gwo.GwoMod;
import com.sgr792.gwo.content.ExternalContentPacks;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredRegister;
import org.slf4j.Logger;

public final class GwoSounds {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Set<Identifier> REGISTERED = new LinkedHashSet<>();
    private static final Map<Identifier, SoundEvent> SOUND_CACHE = new HashMap<>();
    private static final Map<String, Long> LAST_PLAYED = new HashMap<>();
    private static volatile Method clientManagedPlay;

    public static final DeferredRegister<SoundEvent> SOUNDS =
            DeferredRegister.create(net.minecraft.core.registries.Registries.SOUND_EVENT, GwoMod.MOD_ID);
    public static final net.neoforged.neoforge.registries.DeferredHolder<SoundEvent, SoundEvent> ARMOR_PLATE_OPEN =
            SOUNDS.register("armor_plate_open", () -> SoundEvent.createVariableRangeEvent(id("armor_plate_open")));
    public static final net.neoforged.neoforge.registries.DeferredHolder<SoundEvent, SoundEvent> ARMOR_PLATE_INSERT_RAISE =
            SOUNDS.register("armor_plate_insert_raise", () ->
                    SoundEvent.createVariableRangeEvent(id("armor_plate_insert_raise")));
    public static final net.neoforged.neoforge.registries.DeferredHolder<SoundEvent, SoundEvent> ARMOR_PLATE_INSERT =
            SOUNDS.register("armor_plate_insert", () -> SoundEvent.createVariableRangeEvent(id("armor_plate_insert")));
    public static final net.neoforged.neoforge.registries.DeferredHolder<SoundEvent, SoundEvent> ARMOR_PLATE_CLOSE =
            SOUNDS.register("armor_plate_close", () -> SoundEvent.createVariableRangeEvent(id("armor_plate_close")));

    public static final net.neoforged.neoforge.registries.DeferredHolder<SoundEvent, SoundEvent> TRAINING_TARGET_HIT =
            SOUNDS.register("training_target_hit", () -> SoundEvent.createFixedRangeEvent(id("training_target_hit"), 96.0F));

    public static final net.neoforged.neoforge.registries.DeferredHolder<SoundEvent, SoundEvent> STRAW_TARGET_FALL =
            SOUNDS.register("straw_target_fall", () -> SoundEvent.createFixedRangeEvent(id("straw_target_fall"), 96.0F));

    private GwoSounds() {
    }

    public static Identifier id(String name) {
        return Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, name);
    }

    public static void play(float volume, float pitch, Player player, Identifier soundId) {
        if (player == null || soundId == null) return;
        SoundEvent sound = sound(soundId);
        if (sound == null) return;
        play(volume, pitch, player, sound);
    }

    public static void playThrottled(float volume, float pitch, Player player, Identifier soundId,
                                     String channel, long minIntervalMs) {
        if (player == null || soundId == null) return;
        if (!allow(player, soundId, channel, minIntervalMs)) return;
        SoundEvent sound = sound(soundId);
        if (sound == null) return;
        if (player.level().isClientSide()) {
            playClientManaged(player, sound, volume, pitch, channel);
        } else {
            play(volume, pitch, player, sound);
        }
    }

    public static void play(float volume, float pitch, Player player, SoundEvent sound) {
        if (player == null || sound == null) return;
        player.level().playSeededSound(player, player.getX(), player.getY(), player.getZ(),
                sound, player.getSoundSource(), volume, pitch, 0L);
    }

    public static void play(float volume, float pitch, double x, double y, double z,
                            Player player, Identifier soundId) {
        if (player == null || soundId == null) return;
        SoundEvent sound = sound(soundId);
        if (sound == null) return;
        player.level().playSeededSound(player, x, y, z, sound, player.getSoundSource(), volume, pitch, 0L);
    }

    public static void playThrottled(float volume, float pitch, double x, double y, double z,
                                     Player player, Identifier soundId, String channel,
                                     long minIntervalMs) {
        if (player == null || soundId == null) return;
        if (!allow(player, soundId, channel, minIntervalMs)) return;
        play(volume, pitch, x, y, z, player, soundId);
    }

    private static SoundEvent sound(Identifier soundId) {
        return SOUND_CACHE.computeIfAbsent(soundId, BuiltInRegistries.SOUND_EVENT::getValue);
    }

    private static void playClientManaged(Player player, SoundEvent sound, float volume,
                                          float pitch, String channel) {
        try {
            Method method = clientManagedPlay;
            if (method == null) {
                method = Class.forName("com.sgr792.gwo.client.sound.GwoClientSoundManager")
                        .getMethod("play", Player.class, SoundEvent.class,
                                float.class, float.class, String.class);
                clientManagedPlay = method;
            }
            method.invoke(null, player, sound, volume, pitch, channel);
        } catch (ReflectiveOperationException exception) {
            LOGGER.warn("Failed to play managed client weapon sound", exception);
        }
    }

    private static boolean allow(Player player, Identifier soundId, String channel, long minIntervalMs) {
        if (minIntervalMs <= 0L) return true;
        String key = player.getUUID() + "|" + (channel == null || channel.isBlank() ? soundId.toString() : channel);
        long now = System.currentTimeMillis();
        Long previous = LAST_PLAYED.get(key);
        if (previous != null && now - previous < minIntervalMs) {
            return false;
        }
        LAST_PLAYED.put(key, now);
        if (LAST_PLAYED.size() > 512) {
            LAST_PLAYED.entrySet().removeIf(entry -> now - entry.getValue() > 10_000L);
        }
        return true;
    }

    public static void register(IEventBus modBus) {
        registerContentPackSounds();
        SOUNDS.register(modBus);
    }

    private static void registerContentPackSounds() {
        // Built-in events may also be declared by the pack that carries their audio.
        // Seed from the actual deferred entries before scanning shared declarations.
        SOUNDS.getEntries().forEach(entry -> REGISTERED.add(entry.getId()));
        try {
            ExternalContentPacks.declaredSounds().forEach(GwoSounds::registerDeclaredSound);
        } catch (Exception exception) {
            LOGGER.warn("Failed to scan gwo sound declarations from {}", ExternalContentPacks.folder(), exception);
        }
    }

    private static void registerDeclaredSound(Identifier id) {
        if (!GwoMod.MOD_ID.equals(id.getNamespace())) {
            LOGGER.warn("Skipping sound event {} because gwo can only register {} namespace sound events",
                    id, GwoMod.MOD_ID);
            return;
        }
        if (!REGISTERED.add(id)) {
            return;
        }
        SOUNDS.register(id.getPath(), () -> SoundEvent.createVariableRangeEvent(id));
    }
}
