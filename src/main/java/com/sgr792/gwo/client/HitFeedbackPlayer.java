package com.sgr792.gwo.client;

import com.sgr792.gwo.GwoMod;
import com.sgr792.gwo.client.hud.HitMarkerHud;
import com.sgr792.gwo.network.ModPayloads;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;

/** Coalesces shotgun pellets and plays one authoritative HUD feedback sound per target and shot. */
public final class HitFeedbackPlayer {
    private static final Map<HitKey, PendingHit> PENDING = new HashMap<>();
    private static final Map<HitKey, Long> RECENT = new HashMap<>();
    private static final long COALESCE_TICKS = 1L;
    private static final long RECENT_TICKS = 8L;
    private static SimpleSoundInstance activeFeedbackSound;

    private HitFeedbackPlayer() {
    }

    public static void accept(ModPayloads.HitFeedbackPayload payload) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || payload == null) return;
        long tick = minecraft.level.getGameTime();
        HitKey key = new HitKey(payload.fireEventId(), payload.targetEntityId());
        if (RECENT.getOrDefault(key, Long.MIN_VALUE) >= tick) return;
        PENDING.merge(key, new PendingHit(payload.feedbackType(), tick + COALESCE_TICKS,
                        payload.hitLocation()), HitFeedbackPlayer::merge);
    }

    public static void tick() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null) {
            clear();
            return;
        }
        long tick = minecraft.level.getGameTime();
        Iterator<Map.Entry<HitKey, PendingHit>> iterator = PENDING.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<HitKey, PendingHit> entry = iterator.next();
            if (entry.getValue().playAtTick() > tick) continue;
            play(entry.getValue().feedbackType(), entry.getValue().hitLocation());
            RECENT.put(entry.getKey(), tick + RECENT_TICKS);
            iterator.remove();
        }
        RECENT.entrySet().removeIf(entry -> entry.getValue() < tick);
    }

    public static void clear() {
        PENDING.clear();
        RECENT.clear();
        stopActiveFeedbackSound();
    }

    private static PendingHit merge(PendingHit current, PendingHit incoming) {
        PendingHit strongest = incoming.feedbackType() >= current.feedbackType() ? incoming : current;
        return new PendingHit(strongest.feedbackType(),
                Math.max(current.playAtTick(), incoming.playAtTick()), strongest.hitLocation());
    }

    private static void play(int feedbackType, Vec3 hitLocation) {
        play(feedbackType, hitLocation, soundEvent(uiSoundPath(feedbackType)),
                soundEvent(impactSoundPath(feedbackType)));
    }

    static void play(int feedbackType, Vec3 hitLocation, SoundEvent feedbackEvent, SoundEvent impactEvent) {
        HitMarkerHud.show(feedbackType);
        stopActiveFeedbackSound();
        Minecraft minecraft = Minecraft.getInstance();
        // Pack sound declarations can be absent; the two audio layers are independent.
        if (feedbackEvent != null) {
            activeFeedbackSound = SimpleSoundInstance.forUI(
                    net.minecraft.core.Holder.direct(feedbackEvent), 1.0F, feedbackVolume(feedbackType));
            minecraft.getSoundManager().play(activeFeedbackSound);
        }

        if (impactEvent != null && minecraft.level != null && hitLocation != null) {
            minecraft.level.playLocalSound(hitLocation.x, hitLocation.y, hitLocation.z,
                    impactEvent, SoundSource.PLAYERS,
                    impactVolume(feedbackType), 1.0F, false);
        }
    }

    static String uiSoundPath(int feedbackType) {
        return switch (feedbackType) {
            case ModPayloads.HitFeedbackPayload.HEADSHOT -> "hit_feedback_headshot";
            case ModPayloads.HitFeedbackPayload.ARMOR_BREAK,
                    ModPayloads.HitFeedbackPayload.HELMET_BREAK,
                    ModPayloads.HitFeedbackPayload.HELMET_HEAVY_BREAK -> "hit_feedback_armor_break";
            case ModPayloads.HitFeedbackPayload.KILL -> "hit_feedback_kill";
            case ModPayloads.HitFeedbackPayload.HEADSHOT_KILL -> "hit_feedback_headshot_kill";
            default -> "hit_feedback_body";
        };
    }

    static String impactSoundPath(int feedbackType) {
        return switch (feedbackType) {
            case ModPayloads.HitFeedbackPayload.ARMOR,
                    ModPayloads.HitFeedbackPayload.HELMET,
                    ModPayloads.HitFeedbackPayload.HELMET_HEAVY -> "hit_impact_armor";
            case ModPayloads.HitFeedbackPayload.ARMOR_BREAK,
                    ModPayloads.HitFeedbackPayload.HELMET_BREAK,
                    ModPayloads.HitFeedbackPayload.HELMET_HEAVY_BREAK -> "hit_impact_armor_break";
            case ModPayloads.HitFeedbackPayload.HEADSHOT_KILL -> "hit_impact_headshot_kill";
            default -> "hit_impact_flesh";
        };
    }

    private static SoundEvent soundEvent(String path) {
        return BuiltInRegistries.SOUND_EVENT.getValue(
                Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, path));
    }

    static float feedbackVolume(int feedbackType) {
        return switch (feedbackType) {
            case ModPayloads.HitFeedbackPayload.BODY,
                    ModPayloads.HitFeedbackPayload.HEADSHOT -> 1.0F;
            case ModPayloads.HitFeedbackPayload.ARMOR,
                    ModPayloads.HitFeedbackPayload.HELMET,
                    ModPayloads.HitFeedbackPayload.HELMET_HEAVY,
                    ModPayloads.HitFeedbackPayload.ARMOR_BREAK,
                    ModPayloads.HitFeedbackPayload.HELMET_BREAK,
                    ModPayloads.HitFeedbackPayload.HELMET_HEAVY_BREAK -> 0.9F;
            default -> 0.72F;
        };
    }

    static float impactVolume(int feedbackType) {
        return switch (feedbackType) {
            case ModPayloads.HitFeedbackPayload.HEADSHOT_KILL -> 0.75F;
            case ModPayloads.HitFeedbackPayload.ARMOR,
                    ModPayloads.HitFeedbackPayload.HELMET,
                    ModPayloads.HitFeedbackPayload.HELMET_HEAVY -> 0.65F;
            case ModPayloads.HitFeedbackPayload.ARMOR_BREAK,
                    ModPayloads.HitFeedbackPayload.HELMET_BREAK,
                    ModPayloads.HitFeedbackPayload.HELMET_HEAVY_BREAK -> 0.75F;
            default -> 0.6F;
        };
    }

    private static void stopActiveFeedbackSound() {
        if (activeFeedbackSound == null) return;
        Minecraft.getInstance().getSoundManager().stop(activeFeedbackSound);
        activeFeedbackSound = null;
    }

    private record HitKey(long fireEventId, int targetEntityId) {
    }

    private record PendingHit(int feedbackType, long playAtTick, Vec3 hitLocation) {
    }
}
