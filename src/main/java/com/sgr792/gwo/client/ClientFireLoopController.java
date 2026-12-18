package com.sgr792.gwo.client;

import com.sgr792.gwo.client.camera.GunWeaponStatus;
import com.sgr792.gwo.content.FireCadenceClock;
import com.sgr792.gwo.network.ModPayloads.FireLoopReleasePayload;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.IntSupplier;
import net.minecraft.client.Minecraft;

/** Owns the client trigger loop clock and its cross-thread cancellation state. */
final class ClientFireLoopController {
    private static final FireTriggerState trigger = new FireTriggerState();
    private static final SemiShotBuffer semiBuffer = new SemiShotBuffer();
    private static volatile long nextFireMs;
    private static volatile long generation;
    private static volatile String identity = "";
    private static volatile IntSupplier shotDispatcher = () -> 0;
    private static Runnable cancelPreFire = () -> {};
    private static final AtomicBoolean queued = new AtomicBoolean(false);
    private static final ScheduledExecutorService SCHEDULER = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread thread = new Thread(r, "gwo Weapon Looper");
        thread.setDaemon(true);
        return thread;
    });

    static {
        SCHEDULER.scheduleAtFixedRate(ClientFireLoopController::tick, 0L, 5L, TimeUnit.MILLISECONDS);
    }

    private ClientFireLoopController() {
    }

    static void initialize(IntSupplier dispatcher, Runnable cancelPending) {
        shotDispatcher = Objects.requireNonNull(dispatcher, "dispatcher");
        cancelPreFire = Objects.requireNonNull(cancelPending, "cancelPending");
    }

    static boolean active() {
        return trigger.active();
    }

    static boolean burstLatched() {
        return trigger.burstLatched();
    }

    static void latchFirstShot() { trigger.latchFirstShot(); }
    static boolean firstShotPending() { return trigger.firstShotPending(); }
    static void completeFirstShot() { trigger.completeFirstShot(); }

    /** Physical release stops repetition, but does not cancel an already-started first shot. */
    static void releaseTrigger() {
        if (semiBuffer.pending()) return;
        if (trigger.firstShotPending()) {
            trigger.release();
            return;
        }
        stop();
    }

    static void bindIdentity(String identityId) {
        identity = identityId == null ? "" : identityId;
    }

    static boolean matchesIdentity(String identityId) {
        return FireLoopDispatchGate.matchesIdentity(identity, identityId);
    }

    static boolean bufferSemiShot(String identityId, long remainingMs) {
        return semiBuffer.offer(identityId, remainingMs);
    }

    static boolean bufferedSemiShot() { return semiBuffer.pending(); }
    static boolean bufferedSemiShotMatches(String identityId) { return semiBuffer.matches(identityId); }
    static void consumeBufferedSemiShot() { semiBuffer.clear(); }

    static void start() {
        start(false);
    }

    static void startBurst() {
        start(true);
    }

    private static void start(boolean latchBurst) {
        if (!active()) {
            generation++;
            nextFireMs = 0L;
            identity = "";
        }
        trigger.start(latchBurst);
    }

    static void stop() {
        semiBuffer.clear();
        cancelPreFire.run();
        boolean wasActive = active();
        String releasedIdentity = identity;
        if (wasActive) {
            generation++;
        }
        trigger.stop();
        nextFireMs = 0L;
        identity = "";
        if (releasedIdentity != null && !releasedIdentity.isBlank()) {
            net.neoforged.neoforge.client.network.ClientPacketDistributor.sendToServer(new FireLoopReleasePayload(releasedIdentity));
        }
        GunWeaponStatus.INSTANCE.stopFire();
    }

    private static void tick() {
        if (!active()) {
            nextFireMs = 0L;
            return;
        }
        long now = System.currentTimeMillis();
        if (nextFireMs > now || !queued.compareAndSet(false, true)) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null) {
            queued.set(false);
            return;
        }
        long queuedGeneration = generation;
        minecraft.execute(() -> {
            try {
                if (!FireLoopDispatchGate.stillValid(active(), queuedGeneration, generation)) {
                    nextFireMs = 0L;
                    return;
                }
                int delaySteps = shotDispatcher.getAsInt();
                if (delaySteps > 0 && active()) {
                    long dispatchedAtMs = System.currentTimeMillis();
                    nextFireMs = FireCadenceClock.nextDeadline(
                            nextFireMs, dispatchedAtMs, delaySteps * 5L);
                } else {
                    nextFireMs = 0L;
                }
            } finally {
                queued.set(false);
            }
        });
    }
}
