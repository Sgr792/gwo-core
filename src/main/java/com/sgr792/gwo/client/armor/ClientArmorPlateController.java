package com.sgr792.gwo.client.armor;

import com.sgr792.gwo.GwoMod;
import com.sgr792.gwo.armor.ArmorPlateSystem;
import com.sgr792.gwo.network.ModPayloads;
import com.sgr792.gwo.client.animation.GunAnimationCache;
import com.sgr792.gwo.client.runtime.RuntimeGunTaskHandler;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.item.ItemStack;

/** Coordinates weapon holstering, armor-plate playback and weapon draw for the plate key. */
public final class ClientArmorPlateController {
    private enum Phase { IDLE, HOLSTER, RAISE, LOOP, DROP, DRAW }

    public enum WeaponHandoff { NONE, HOLSTER, DRAW }

    private static final ArmorPlateAnimationRuntime ANIMATION = new ArmorPlateAnimationRuntime();
    private static Phase phase = Phase.IDLE;
    private static long sequence;
    private static boolean commitSent;
    private static boolean stopSent;
    private static boolean handoffConfirmed;
    private static boolean cancelAfterHolster;
    private static boolean wasDown;
    private static float points;
    private static final RuntimeGunTaskHandler.LifecycleListener WEAPON_LIFECYCLE_LISTENER =
            ClientArmorPlateController::onWeaponTaskLifecycle;

    private ClientArmorPlateController() {
    }

    public static void installWeaponLifecycleListener(RuntimeGunTaskHandler tasks) {
        tasks.addLifecycleListener(WEAPON_LIFECYCLE_LISTENER);
    }

    public static WeaponHandoff tick(Minecraft minecraft, boolean keyDown, boolean shiftDown, boolean blocked,
                                     boolean holdingGwoGun, boolean holsterTaskActive,
                                     boolean drawTaskActive) {
        long nowMs = System.currentTimeMillis();
        if (blocked || minecraft.player == null) keyDown = false;
        if (phase == Phase.IDLE) {
            if (keyDown && !wasDown && shiftDown) {
                removeOne();
            } else if (keyDown && !wasDown && canStartLocally(minecraft)) {
                if (holdingGwoGun) {
                    phase = Phase.HOLSTER;
                    handoffConfirmed = false;
                    cancelAfterHolster = false;
                    wasDown = true;
                    return WeaponHandoff.HOLSTER;
                }
                start();
            }
            wasDown = keyDown;
            return WeaponHandoff.NONE;
        }
        if (phase == Phase.HOLSTER) {
            if (!keyDown) cancelAfterHolster = true;
            if (handoffConfirmed && !holsterTaskActive) {
                if (cancelAfterHolster || !canStartLocally(minecraft)) {
                    return beginDrawOrFinish(holdingGwoGun);
                }
                start();
            }
            wasDown = keyDown;
            return WeaponHandoff.NONE;
        }
        if (phase == Phase.DRAW) {
            if (handoffConfirmed && !drawTaskActive) {
                phase = Phase.IDLE;
                handoffConfirmed = false;
                cancelAfterHolster = false;
            }
            wasDown = keyDown;
            return WeaponHandoff.NONE;
        }
        processAnimationEvents(ANIMATION.pollEvents(), minecraft, keyDown);
        if (!keyDown && phase != Phase.DROP) beginDrop();
        ANIMATION.prepare(nowMs);
        processAnimationEvents(ANIMATION.pollEvents(), minecraft, keyDown);
        ArmorPlateAnimationRuntime.Sample sample = ANIMATION.sample();
        if (sample == null) {
            if (phase == Phase.DROP) {
                commitSent = false;
                stopSent = false;
                wasDown = keyDown;
                return beginDrawOrFinish(holdingGwoGun);
            }
            wasDown = keyDown;
            return WeaponHandoff.NONE;
        }
        syncAnimationPhase(sample);
        wasDown = keyDown;
        return WeaponHandoff.NONE;
    }

    public static void confirmWeaponHandoff(WeaponHandoff handoff, boolean accepted) {
        if (handoff == WeaponHandoff.NONE) return;
        if (!accepted) {
            phase = Phase.IDLE;
            handoffConfirmed = false;
            cancelAfterHolster = false;
            return;
        }
        handoffConfirmed = true;
    }

    public static void accept(ModPayloads.ArmorPlateStatePayload payload) {
        ArmorPlateHud.acceptPoints(payload.points(),
                payload.operation() != ModPayloads.ArmorPlateActionPayload.SYNC);
        points = payload.points();
        if (payload.operation() == ModPayloads.ArmorPlateActionPayload.SYNC) return;
        if (payload.sequence() != sequence) return;
        if (!payload.accepted() && phase != Phase.IDLE) beginDrop();
    }

    public static boolean active() {
        return phase != Phase.IDLE;
    }

    /** True only while the armor model owns first-person hand rendering. */
    public static boolean rendering() {
        return phase == Phase.RAISE || phase == Phase.LOOP || phase == Phase.DROP;
    }

    public static String clipName() {
        return switch (phase) {
            case RAISE -> ArmorPlateAnimationRuntime.RAISE;
            case LOOP -> ArmorPlateAnimationRuntime.IDLE;
            case DROP -> ArmorPlateAnimationRuntime.DROP;
            case IDLE, HOLSTER, DRAW -> ArmorPlateAnimationRuntime.IDLE_NON_LOOP;
        };
    }

    public static float clipTimeSeconds(float partialTick) {
        ArmorPlateAnimationRuntime.Sample sample = ANIMATION.sample();
        return sample == null ? 0.0F : sample.timeSeconds();
    }

    static GunAnimationCache.AnimationSet animationSet() {
        return ANIMATION.animations();
    }

    static com.sgr792.gwo.media.RuntimePose nativePose() { return ANIMATION.nativePose(); }

    public static void reload() {
        ANIMATION.reset();
        phase = Phase.IDLE;
        handoffConfirmed = cancelAfterHolster = wasDown = commitSent = stopSent = false;
        ArmorPlateFirstPersonRenderer.clear();
    }

    public static void onLevelUnload() {
        reload();
        ArmorPlateHud.clear();
    }

    // A dimension change can reuse the same connection without a new points sync.
    public static void clearConnectionState() {
        points = 0.0F;
        sequence = 0L;
    }

    public static float points() {
        return points;
    }

    private static void start() {
        sequence = sequence == Long.MAX_VALUE ? 1L : sequence + 1L;
        phase = Phase.RAISE;
        ANIMATION.startRaise();
        commitSent = false;
        stopSent = false;
        handoffConfirmed = false;
        cancelAfterHolster = false;
        net.neoforged.neoforge.client.network.ClientPacketDistributor.sendToServer(new ModPayloads.ArmorPlateActionPayload(
                sequence, ModPayloads.ArmorPlateActionPayload.START));
    }

    private static void removeOne() {
        sequence = sequence == Long.MAX_VALUE ? 1L : sequence + 1L;
        net.neoforged.neoforge.client.network.ClientPacketDistributor.sendToServer(new ModPayloads.ArmorPlateActionPayload(
                sequence, ModPayloads.ArmorPlateActionPayload.REMOVE));
    }

    private static void beginDrop() {
        if (phase == Phase.DROP || phase == Phase.IDLE || phase == Phase.DRAW) return;
        phase = Phase.DROP;
        ANIMATION.startDrop();
        commitSent = true;
        if (!stopSent) {
            stopSent = true;
            net.neoforged.neoforge.client.network.ClientPacketDistributor.sendToServer(new ModPayloads.ArmorPlateActionPayload(
                    sequence, ModPayloads.ArmorPlateActionPayload.STOP));
        }
    }

    private static WeaponHandoff beginDrawOrFinish(boolean holdingGwoGun) {
        if (!holdingGwoGun) {
            phase = Phase.IDLE;
            handoffConfirmed = false;
            cancelAfterHolster = false;
            return WeaponHandoff.NONE;
        }
        phase = Phase.DRAW;
        ANIMATION.clear();
        handoffConfirmed = false;
        cancelAfterHolster = false;
        return WeaponHandoff.DRAW;
    }

    /**
     * Runtime tasks finish after the ordinary client input tick. Taking ownership here prevents
     * the completed holster from exposing one released idle pose before the plate raise begins.
     */
    private static void onWeaponTaskLifecycle(RuntimeGunTaskHandler.LifecycleSnapshot snapshot) {
        if (phase != Phase.HOLSTER || snapshot == null || !"drop".equals(snapshot.actionId())) return;
        if (snapshot.status() == RuntimeGunTaskHandler.LifecycleStatus.CANCELED) {
            phase = Phase.IDLE;
            handoffConfirmed = false;
            cancelAfterHolster = false;
            return;
        }
        if (snapshot.status() != RuntimeGunTaskHandler.LifecycleStatus.COMPLETED || !handoffConfirmed) return;
        Minecraft minecraft = Minecraft.getInstance();
        if (!cancelAfterHolster && minecraft.player != null && canStartLocally(minecraft)) {
            start();
        }
    }

    private static void syncAnimationPhase(ArmorPlateAnimationRuntime.Sample sample) {
        Phase next = switch (sample.logicalState()) {
            case ArmorPlateAnimationRuntime.RAISE -> Phase.RAISE;
            case ArmorPlateAnimationRuntime.IDLE -> Phase.LOOP;
            case ArmorPlateAnimationRuntime.DROP -> Phase.DROP;
            default -> phase;
        };
        if (next == phase) return;
        phase = next;
    }

    private static void processAnimationEvents(java.util.List<String> events, Minecraft minecraft,
                                               boolean keyDown) {
        for (String event : events) {
            switch (event) {
                case ArmorPlateAnimationRuntime.EVENT_OPEN -> playSound("armor_plate_open");
                case ArmorPlateAnimationRuntime.EVENT_INSERT_RAISE ->
                        playSound("armor_plate_insert_raise");
                case ArmorPlateAnimationRuntime.EVENT_LOOP_BEGIN -> {
                    if (!keyDown || !canStartLocally(minecraft)) {
                        beginDrop();
                    } else {
                        commitSent = false;
                        playSound("armor_plate_insert");
                    }
                }
                case ArmorPlateAnimationRuntime.EVENT_COMMIT -> {
                    if (phase != Phase.DROP && !commitSent) commit();
                }
                case ArmorPlateAnimationRuntime.EVENT_CLOSE -> playSound("armor_plate_close");
                default -> {
                }
            }
        }
    }

    private static void commit() {
        commitSent = true;
        net.neoforged.neoforge.client.network.ClientPacketDistributor.sendToServer(new ModPayloads.ArmorPlateActionPayload(
                sequence, ModPayloads.ArmorPlateActionPayload.COMMIT));
    }

    private static boolean canStartLocally(Minecraft minecraft) {
        if (points >= ArmorPlateSystem.MAX_POINTS - 0.001F) return false;
        if (minecraft.player.getAbilities().instabuild) return true;
        for (int slot = 0; slot < minecraft.player.getInventory().getContainerSize(); slot++) {
            ItemStack stack = minecraft.player.getInventory().getItem(slot);
            if (stack.is(GwoMod.ARMOR_PLATE.get())) return true;
        }
        return false;
    }

    private static void playSound(String path) {
        Minecraft minecraft = Minecraft.getInstance();
        SoundEvent sound = BuiltInRegistries.SOUND_EVENT.getValue(
                Identifier.fromNamespaceAndPath(GwoMod.MOD_ID, path));
        minecraft.getSoundManager().play(SimpleSoundInstance.forUI(net.minecraft.core.Holder.direct(sound), 1.0F, 0.9F));
    }
}
