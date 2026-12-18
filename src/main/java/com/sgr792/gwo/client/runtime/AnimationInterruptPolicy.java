package com.sgr792.gwo.client.runtime;

import com.sgr792.gwo.content.WeaponContentRegistry;
import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.item.GunData;
import com.sgr792.gwo.runtime.RuntimeActionPhase;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

/** Resolves the content-authored action graph. There is intentionally no legacy rule fallback. */
public final class AnimationInterruptPolicy {
    private AnimationInterruptPolicy() {
    }

    public static Resolution resolve(RuntimeGunTaskHandler.Task active,
                                     RuntimeTaskVariables activeVariables,
                                     RuntimeGunTaskHandler.Task incoming,
                                     float activeProgress) {
        GunDefinition definition = definition(incoming);
        if (definition == null) definition = definition(active);
        if (definition == null) {
            return Resolution.DEFAULT;
        }
        return resolve(definition, active, activeVariables, incoming, activeProgress);
    }

    static Resolution resolve(GunDefinition definition,
                              RuntimeGunTaskHandler.Task active,
                              RuntimeTaskVariables activeVariables,
                              RuntimeGunTaskHandler.Task incoming,
                              float activeProgress) {
        if (definition == null || active == null || incoming == null) return Resolution.DEFAULT;
        String activeState = activeVariables == null ? ""
                : activeVariables.getString(RuntimeGunTasks.ACTION_STATE, "");
        if (readyForOperation(definition, active, activeVariables, incoming.id(), activeProgress)) {
            return new Resolution(Decision.INTERRUPT, .06F, 0, "operation_ready");
        }
        String rawPhase = activeVariables == null ? ""
                : activeVariables.getString(RuntimeGunTasks.RELOAD_PHASE, activeState);
        String normalizedPhase = activeVariables == null ? ""
                : activeVariables.getString(RuntimeGunTasks.ACTION_PHASE,
                RuntimeActionPhase.ACTION.id());
        String phase = rawPhase.equals(normalizedPhase) || normalizedPhase.isBlank()
                ? rawPhase : rawPhase + "|" + normalizedPhase;
        if (definition.animationMachine().script() != null) {
            var context = new org.luaj.vm2.LuaTable();
            context.set("active", active.id());
            context.set("incoming", incoming.id());
            context.set("active_state", activeState);
            context.set("incoming_state", stateName(incoming));
            context.set("active_group", active.interruptGroup());
            context.set("incoming_group", incoming.interruptGroup());
            context.set("phase", phase);
            context.set("progress", org.luaj.vm2.LuaValue.valueOf(Math.clamp(activeProgress, 0.0F, 1.0F)));
            context.set("active_family", com.sgr792.gwo.runtime.ActionCatalog.require(active.id()).family().name());
            context.set("incoming_family", com.sgr792.gwo.runtime.ActionCatalog.require(incoming.id()).family().name());
            context.set("incoming_finite", org.luaj.vm2.LuaValue.valueOf(com.sgr792.gwo.runtime.ActionCatalog.require(incoming.id()).finite()));
            context.set("melee_enabled", org.luaj.vm2.LuaValue.valueOf(definition.melee() != null));
            context.set("chain_open_progress", org.luaj.vm2.LuaValue.valueOf(
                    MeleeActionTiming.chainOpenProgress(definition.melee(), active)));
            var result = definition.animationMachine().script().call("interrupt", context);
            Decision decision = Decision.parse(result.get("decision").checkjstring());
            if (decision == Decision.DEFAULT) throw new IllegalArgumentException("Lua interrupt must return an explicit decision");
            return new Resolution(decision, (float) result.get("transition").optdouble(0),
                    result.get("priority").optint(0), "lua:" + result.get("reason").optjstring("policy"));
        }
        Resolution authored = resolve(definition.animationMachine().interrupts(), active, activeState, phase,
                incoming, activeProgress);
        if (authored.decision() != Decision.DEFAULT) return authored;
        Resolution meleeChain = MeleeActionTiming.resolve(
                definition.melee(), active, incoming, activeProgress);
        return meleeChain.decision() == Decision.DEFAULT
                ? RuntimeActionArbitrationMatrix.resolve(active.id(), incoming.id())
                : meleeChain;
    }

    static Resolution resolve(List<GunDefinition.AnimationInterruptRule> rules,
                              RuntimeGunTaskHandler.Task active, String activeState, String phase,
                              RuntimeGunTaskHandler.Task incoming, float activeProgress) {
        if (active == null || incoming == null || rules == null || rules.isEmpty()) {
            return Resolution.DEFAULT;
        }
        List<IndexedRule> ordered = new ArrayList<>(rules.size());
        for (int index = 0; index < rules.size(); index++) {
            ordered.add(new IndexedRule(index, rules.get(index)));
        }
        ordered.sort(Comparator
                .comparingInt((IndexedRule value) -> value.rule().priority()).reversed()
                .thenComparing(Comparator.comparingInt(
                        (IndexedRule value) -> specificity(value.rule())).reversed())
                .thenComparingInt(IndexedRule::index));

        float progress = Math.clamp(activeProgress, 0.0F, 1.0F);
        for (IndexedRule indexed : ordered) {
            GunDefinition.AnimationInterruptRule rule = indexed.rule();
            if (progress < rule.minProgress() || progress > rule.maxProgress()) continue;
            if (!matchesTask(rule.active(), active, activeState)) continue;
            if (!matchesTask(rule.incoming(), incoming, stateName(incoming))) continue;
            if (!matchesPhase(rule.phases(), phase)) continue;
            return new Resolution(Decision.parse(rule.decision()), rule.transition(), rule.priority(),
                    "content_rule:" + indexed.index());
        }
        return Resolution.DEFAULT;
    }

    private static boolean matchesTask(String expression, RuntimeGunTaskHandler.Task task, String state) {
        return matchesExpression(expression, List.of(task.id(), task.interruptGroup(), state == null ? "" : state));
    }

    private static boolean matchesPhase(List<String> phases, String phase) {
        if (phases == null || phases.isEmpty()) return true;
        List<String> actual = phase == null || phase.isBlank()
                ? List.of("") : List.of(phase.split("\\|"));
        for (String expression : phases) {
            if (matchesExpression(expression, actual)) return true;
        }
        return false;
    }

    private static boolean matchesExpression(String expression, List<String> actualValues) {
        String expected = expression == null ? "*" : expression.trim().toLowerCase(Locale.ROOT);
        if (expected.equals("*")) return true;
        for (String alternative : expected.split("\\|")) {
            String candidate = alternative.trim();
            boolean negate = candidate.startsWith("!") && candidate.length() > 1;
            String value = negate ? candidate.substring(1) : candidate;
            boolean matched = actualValues.stream()
                    .filter(actual -> actual != null)
                    .map(actual -> actual.toLowerCase(Locale.ROOT))
                    .anyMatch(actual -> actual.equals(value));
            if ((!negate && matched) || (negate && !matched)) return true;
        }
        return false;
    }

    private static int specificity(GunDefinition.AnimationInterruptRule rule) {
        int score = 0;
        if (!"*".equals(rule.active())) score++;
        if (!"*".equals(rule.incoming())) score++;
        if (!rule.phases().isEmpty()) score++;
        if (rule.minProgress() > 0.0F || rule.maxProgress() < 1.0F) score++;
        return score;
    }

    static boolean readyForOperation(RuntimeGunTaskHandler.Task task, RuntimeTaskVariables variables,
                                     String operation, float progress) {
        return readyForOperation(definition(task), task, variables, operation, progress);
    }

    private static boolean readyForOperation(GunDefinition definition, RuntimeGunTaskHandler.Task task,
                                             RuntimeTaskVariables variables, String operation, float progress) {
        if (definition == null || task == null || !("raise".equals(task.id()) || "reload".equals(task.id()))
                || !("fire".equals(operation) || "aim".equals(operation))) return false;
        String state = variables == null ? task.actionStateName()
                : variables.getString(RuntimeGunTasks.ACTION_STATE, task.actionStateName());
        if (!definition.animationMachine().operationReady().containsKey(state)) return false;
        // Reload must actually publish its ammo transaction before its recovery can be interrupted.
        if (!task.gameplayCommitted()) return false;
        long ready = com.sgr792.gwo.content.OperationReadiness.timeMs(definition, state, operation, task.durationMs());
        return progress * task.durationMs() + .01 >= ready;
    }

    private static GunDefinition definition(RuntimeGunTaskHandler.Task task) {
        ItemStack stack = stack(task);
        Identifier id = stack == null || stack.isEmpty() ? null : GunData.contentId(stack);
        return id == null ? null : WeaponContentRegistry.get(id);
    }

    private static ItemStack stack(RuntimeGunTaskHandler.Task task) {
        if (!(task instanceof RuntimeGunTaskHandler.AnimationDispatchTask animationTask)) {
            return null;
        }
        for (RuntimeGunTaskHandler.AnimationDispatch dispatch : animationTask.startEvents()) {
            if (dispatch != null && dispatch.stack() != null && !dispatch.stack().isEmpty()) {
                return dispatch.stack();
            }
        }
        return null;
    }

    private static String stateName(RuntimeGunTaskHandler.Task task) {
        if (!(task instanceof RuntimeGunTaskHandler.AnimationDispatchTask animationTask)) return task.id();
        List<RuntimeGunTaskHandler.AnimationDispatch> events = animationTask.startEvents();
        return events.isEmpty() ? task.id() : events.getFirst().stateName();
    }

    public enum Decision {
        DEFAULT,
        ALLOW,
        INTERRUPT,
        REJECT,
        QUEUE,
        PAUSE_RESUME;

        static Decision parse(String value) {
            if (value == null) return DEFAULT;
            return switch (value.toLowerCase(Locale.ROOT)) {
                case "allow" -> ALLOW;
                case "interrupt" -> INTERRUPT;
                case "reject" -> REJECT;
                case "queue" -> QUEUE;
                case "pause_resume" -> PAUSE_RESUME;
                default -> DEFAULT;
            };
        }
    }

    public record Resolution(Decision decision, float transitionSeconds, int priority, String reason) {
        public static final Resolution DEFAULT = new Resolution(Decision.DEFAULT, 0.0F, 0, "unresolved");

        public Resolution(Decision decision, float transitionSeconds, int priority) {
            this(decision, transitionSeconds, priority, "runtime_matrix");
        }

        public Resolution {
            decision = decision == null ? Decision.DEFAULT : decision;
            transitionSeconds = Math.clamp(transitionSeconds, 0.0F, 1.0F);
            reason = reason == null ? "" : reason;
        }
    }

    private record IndexedRule(int index, GunDefinition.AnimationInterruptRule rule) {
    }
}
