package com.sgr792.gwo.client.runtime;

import com.sgr792.gwo.network.ModPayloads.ActionStatePayload;
import com.sgr792.gwo.network.ModPayloads.ActionStateSnapshotPayload;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;

/** Synchronizes action instance, phase and normalized progress without granting client authority. */
public final class RuntimeActionSync implements RuntimeGunTaskHandler.LifecycleListener {
    public static final RuntimeActionSync INSTANCE = new RuntimeActionSync();
    private static final long UPDATE_INTERVAL_MS = 100L;

    private final Map<String, Long> lastUpdateMs = new HashMap<>();
    private final Map<String, ActionStateSnapshotPayload> remote = new HashMap<>();
    private long sequence;

    private RuntimeActionSync() {}

    @Override
    public void onLifecycle(RuntimeGunTaskHandler.LifecycleSnapshot snapshot) {
        if (snapshot == null || snapshot.identityId().isBlank() || snapshot.instanceId().isBlank()) return;
        // Draw and holster are local first-person handoff presentations. During a weapon switch,
        // the selected main-hand stack can already be the destination item while the outgoing gun
        // is still playing holster. Sending that old identity to the server makes normal main-hand
        // validation reject the presentation and cancel its animation a few milliseconds later.
        // Gameplay-bearing actions remain server synchronized.
        if (!shouldSynchronize(snapshot.actionId())) return;
        if (Minecraft.getInstance().getConnection() == null) return;
        long now = System.currentTimeMillis();
        if (snapshot.status() == RuntimeGunTaskHandler.LifecycleStatus.UPDATED
                && now - lastUpdateMs.getOrDefault(snapshot.instanceId(), 0L) < UPDATE_INTERVAL_MS) return;
        lastUpdateMs.put(snapshot.instanceId(), now);
        int status = switch (snapshot.status()) {
            case STARTED -> ActionStatePayload.STARTED;
            case UPDATED, MARKER -> ActionStatePayload.UPDATED;
            case PAUSED -> ActionStatePayload.PAUSED;
            case RESUMED -> ActionStatePayload.RESUMED;
            case COMPLETED -> ActionStatePayload.COMPLETED;
            case CANCELED -> ActionStatePayload.CANCELED;
        };
        net.neoforged.neoforge.client.network.ClientPacketDistributor.sendToServer(new ActionStatePayload(snapshot.identityId(), snapshot.instanceId(),
                nextSequence(), snapshot.actionId(), snapshot.state(), snapshot.phase(), snapshot.progress(), status));
        if (status == ActionStatePayload.COMPLETED || status == ActionStatePayload.CANCELED) {
            lastUpdateMs.remove(snapshot.instanceId());
        }
    }

    static boolean shouldSynchronize(String actionId) {
        return !"raise".equals(actionId) && !"drop".equals(actionId) && !"drop_cancel".equals(actionId);
    }

    public void accept(ActionStateSnapshotPayload snapshot) {
        if (snapshot == null) return;
        var player = Minecraft.getInstance().player;
        if (player != null && snapshot.entityId() == player.getId()) {
            if (!snapshot.accepted()) {
                RuntimeGunClient.INSTANCE.tasks().cancelInstance(snapshot.instanceId());
            }
            return;
        }
        if (snapshot.status() == ActionStatePayload.COMPLETED
                || snapshot.status() == ActionStatePayload.CANCELED) {
            remote.remove(remoteKey(snapshot.entityId(), snapshot.actionId()));
        } else if (snapshot.accepted()) {
            remote.put(remoteKey(snapshot.entityId(), snapshot.actionId()), snapshot);
        }
    }

    public ActionStateSnapshotPayload remoteState(int entityId, String actionId) {
        return remote.get(remoteKey(entityId, actionId));
    }

    private static String remoteKey(int entityId, String actionId) {
        return entityId + "|" + (actionId == null ? "" : actionId);
    }

    long nextSequence() {
        return ++sequence;
    }

    public void clear() {
        lastUpdateMs.clear();
        remote.clear();
        // Presentation resets do not reset the server's replay gate. In particular, a
        // dropped gun is no longer in main hand, so its terminal action can be rejected
        // while the server retains the previous sequence. Keep new actions monotonic.
    }
}
