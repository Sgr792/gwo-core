package com.sgr792.gwo.client.runtime;

import com.sgr792.gwo.content.WeaponContentRegistry;
import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.item.GunData;
import com.sgr792.gwo.runtime.ActionCatalog;
import com.sgr792.gwo.runtime.RuntimeActionPhase;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

/** Shared client timing contract for melee impact, chain-open and visual recovery. */
public final class MeleeActionTiming {
    private static final float CHAIN_TRANSITION_SECONDS = 0.035F;

    private MeleeActionTiming() {
    }

    public static AnimationInterruptPolicy.Resolution resolve(
            GunDefinition.MeleeSettings settings,
            RuntimeGunTaskHandler.Task active,
            RuntimeGunTaskHandler.Task incoming,
            float activeProgress) {
        if (settings == null || !isMelee(active) || !isMelee(incoming)) {
            return AnimationInterruptPolicy.Resolution.DEFAULT;
        }
        Timing timing = timing(settings, active);
        if (Math.clamp(activeProgress, 0.0F, 1.0F) + 1.0E-5F < chainOpenProgress(timing)) {
            return new AnimationInterruptPolicy.Resolution(
                    AnimationInterruptPolicy.Decision.QUEUE, CHAIN_TRANSITION_SECONDS, 0,
                    "melee_recovery_buffer");
        }
        return new AnimationInterruptPolicy.Resolution(
                AnimationInterruptPolicy.Decision.INTERRUPT, CHAIN_TRANSITION_SECONDS, 0,
                "melee_chain_open");
    }

    public static RuntimeActionPhase phase(RuntimeGunTaskHandler.Task task, int normalizedProgress,
                                           RuntimeActionPhase fallback) {
        if (!isMelee(task)) return fallback == null ? RuntimeActionPhase.ACTION : fallback;
        GunDefinition.MeleeSettings settings = settings(task);
        if (settings == null) return fallback == null ? RuntimeActionPhase.ACTION : fallback;
        return phase(timing(settings, task), normalizedProgress);
    }

    static RuntimeActionPhase phase(GunDefinition.MeleeSettings settings, int normalizedProgress) {
        return settings == null ? RuntimeActionPhase.ACTION
                : phase(new Timing(settings.impactTime(), settings.chainOpenTime(), settings.duration()),
                normalizedProgress);
    }

    private static RuntimeActionPhase phase(Timing timing, int normalizedProgress) {
        float progress = Math.clamp(normalizedProgress / 1000.0F, 0.0F, 1.0F);
        if (progress < impactProgress(timing)) return RuntimeActionPhase.ENTER;
        if (progress < chainOpenProgress(timing)) return RuntimeActionPhase.ACTION;
        return RuntimeActionPhase.EXIT;
    }

    public static long inputBufferWindowMs(GunDefinition.MeleeSettings settings) {
        if (settings == null) return 250L;
        float duration = settings.duration();
        boolean waitForFinish = false;
        for (var combo : settings.combos().values()) {
            if (!combo.resetOnFinish()) continue;
            waitForFinish = true;
            for (var attack : combo.attacks()) {
                duration = Math.max(duration, attack.duration());
                for (var variant : attack.variants()) duration = Math.max(duration, variant.duration());
            }
        }
        return Math.clamp(Math.round(duration * 1_000.0F) + 100L, 250L,
                waitForFinish ? 60_000L : 2_000L);
    }

    static float impactProgress(GunDefinition.MeleeSettings settings) {
        return settings == null ? 0.0F
                : impactProgress(new Timing(settings.impactTime(), settings.chainOpenTime(), settings.duration()));
    }

    static float chainOpenProgress(GunDefinition.MeleeSettings settings) {
        return settings == null ? 1.0F
                : chainOpenProgress(new Timing(settings.impactTime(), settings.chainOpenTime(), settings.duration()));
    }

    static float chainOpenProgress(GunDefinition.MeleeSettings settings, RuntimeGunTaskHandler.Task task) {
        return chainOpenProgress(timing(settings, task));
    }

    private static float impactProgress(Timing timing) {
        if (timing.duration() <= 0.0F) return 0.0F;
        return Math.clamp(timing.impactTime() / timing.duration(), 0.0F, 1.0F);
    }

    private static float chainOpenProgress(Timing timing) {
        if (timing.duration() <= 0.0F) return 1.0F;
        return Math.clamp(timing.chainOpenTime() / timing.duration(), 0.0F, 1.0F);
    }

    private static boolean isMelee(RuntimeGunTaskHandler.Task task) {
        if (task == null) return false;
        ActionCatalog action = ActionCatalog.find(task.id());
        return action != null && action.family() == ActionCatalog.Family.MELEE;
    }

    private static GunDefinition.MeleeSettings settings(RuntimeGunTaskHandler.Task task) {
        if (!(task instanceof RuntimeGunTaskHandler.AnimationDispatchTask animationTask)) return null;
        for (RuntimeGunTaskHandler.AnimationDispatch dispatch : animationTask.startEvents()) {
            ItemStack stack = dispatch == null ? ItemStack.EMPTY : dispatch.stack();
            Identifier id = stack == null || stack.isEmpty() ? null : GunData.contentId(stack);
            GunDefinition definition = id == null ? null : WeaponContentRegistry.get(id);
            if (definition != null) return definition.melee();
        }
        return null;
    }

    private static Timing timing(GunDefinition.MeleeSettings settings, RuntimeGunTaskHandler.Task task) {
        if (settings != null && task instanceof RuntimeGunTaskHandler.AnimationDispatchTask animationTask) {
            for (RuntimeGunTaskHandler.AnimationDispatch dispatch : animationTask.startEvents()) {
                GunDefinition.MeleeAttack attack = settings.attack(task.id(), dispatch.stateName());
                if (attack != null) {
                    return new Timing(attack.impactTime(), attack.chainOpenTime(), attack.duration());
                }
            }
        }
        return settings == null ? new Timing(0.0F, 1.0F, 1.0F)
                : new Timing(settings.impactTime(), settings.chainOpenTime(), settings.duration());
    }

    private record Timing(float impactTime, float chainOpenTime, float duration) {
    }
}
