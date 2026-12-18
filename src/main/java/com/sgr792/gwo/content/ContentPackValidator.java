package com.sgr792.gwo.content;

import static com.sgr792.gwo.modular.ModuleAttachmentRules.matches;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.minecraft.resources.Identifier;

public final class ContentPackValidator {
    private ContentPackValidator() {
    }

    public static List<Warning> validate(Identifier contentId, GunDefinition definition) {
        return validate(contentId, definition, model -> Optional.empty());
    }

    public static List<Warning> validate(Identifier contentId, GunDefinition definition,
                                         ModelNameResolver modelNameResolver) {
        List<Warning> warnings = new ArrayList<>();
        if (definition == null) {
            return warnings;
        }
        validateTransparentNodes(contentId, "gun " + safe(contentId), definition.gltfModel(),
                definition.transparentNodes(), modelNameResolver, warnings);
        validateGunBones(contentId, definition, modelNameResolver, warnings);
        validateAimReference(contentId, definition, modelNameResolver, warnings);
        validateCantedAim(contentId, definition, modelNameResolver, warnings);
        validateGunBoneSlotRules(contentId, definition, modelNameResolver, warnings);
        validateAnimationMachineReferences(contentId, definition, warnings);
        validateMechanicalTiming(contentId, definition, warnings);
        validateAnimationSounds(contentId, definition, warnings);
        if (definition.moduleTree() == null || !definition.moduleTree().enabled()) {
            return warnings;
        }
        for (GunDefinition.ModuleDefinition module : definition.moduleTree().modules().values()) {
            validateParent(contentId, definition, module, warnings);
            validateAnchor(contentId, module, warnings);
            validateAnchorExists(contentId, definition, module, modelNameResolver, warnings);
            String modelAnchor = module.states().getOrDefault("model_anchor_node", "");
            if (!modelAnchor.isBlank()) validateModelBone(contentId, "model anchor", modelAnchor,
                    "module " + module.id(), module.model(), modelNameResolver, warnings);
            validateAssets(contentId, module, warnings);
            validateTransparentNodes(contentId, "module " + module.id(), module.model(),
                    module.transparentNodes(), modelNameResolver, warnings);
        }
        return warnings;
    }

    private static void validateMechanicalTiming(Identifier contentId, GunDefinition definition,
                                                 List<Warning> warnings) {
        Map<String, Integer> commits = definition.mechanics() == null
                ? Map.of() : definition.mechanics().actionCommitMs();
        GunDefinition.AnimationMachine machine = definition.animationMachine();
        boolean perRound = definition.perRoundReload() != null && definition.perRoundReload().enabled();
        if (!perRound && machine.action("reload") != null) {
            requireMechanicalCommit(contentId, "reload", commits, warnings);
            requireMechanicalCommit(contentId, "reload_empty", commits, warnings);
        }
        if (machine.action("fast_reload") != null) {
            requireMechanicalCommit(contentId, "fast_reload", commits, warnings);
        }
        if (!definition.isMeleeWeapon()
                && (machine.action("melee") != null || machine.action("melee_heavy") != null
                || machine.action("melee_sprint") != null) && !commits.containsKey("melee")) {
            warnings.add(new Warning(safe(contentId), "mechanics.action_commit_ms.melee is required by "
                    + "the declared melee action family in " + safe(contentId)));
        }
        if (definition.moduleTree() == null) return;
        for (GunDefinition.ModuleDefinition module : definition.moduleTree().modules().values()) {
            for (Map.Entry<String, String> state : module.states().entrySet()) {
                if (!state.getKey().startsWith("animation_override.reload")
                        && !state.getKey().startsWith("animation_override.aim_reload")) continue;
                String override = state.getValue();
                String logical = state.getKey().substring("animation_override.".length());
                if (!commits.containsKey(override) && !commits.containsKey(logical)
                        && !commits.containsKey("fast_reload")) {
                    warnings.add(new Warning(module.id(), "module " + module.id()
                            + " overrides reload state " + override
                            + " but no matching mechanics.action_commit_ms entry exists in "
                            + safe(contentId)));
                }
            }
        }
    }

    private static void requireMechanicalCommit(Identifier contentId, String key,
                                                Map<String, Integer> commits, List<Warning> warnings) {
        if (!commits.containsKey(key)) {
            warnings.add(new Warning(safe(contentId), "mechanics.action_commit_ms." + key
                    + " is required by animation_machine.actions.reload in " + safe(contentId)));
        }
    }

    private static void validateAnimationSounds(Identifier contentId, GunDefinition definition,
                                                List<Warning> warnings) {
        definition.animationCommands().forEach((state, commands) -> {
            for (int index = 0; index < commands.size(); index++) {
                GunDefinition.AnimationCommand command = commands.get(index);
                if ("sound".equals(command.type()) && command.sound() == null) {
                    warnings.add(new Warning(safe(contentId), "animation_commands." + state + "["
                            + index + "] is a sound command without a valid sound resource in "
                            + safe(contentId)));
                }
            }
        });
    }

    private static void validateAnimationMachineReferences(Identifier contentId, GunDefinition definition,
                                                            List<Warning> warnings) {
        GunDefinition.AnimationMachine machine = definition.animationMachine();
        if (machine == null || machine.actions().isEmpty()) return;

        Set<String> knownStates = new HashSet<>(definition.animationClips().keySet());
        knownStates.addAll(definition.animationController().channels().keySet());
        for (GunDefinition.AnimationChannel channel : definition.animationController().channels().values()) {
            if (!safe(channel.clip()).isBlank()) knownStates.add(channel.clip());
        }

        machine.actions().forEach((actionId, action) -> {
            if (!action.visual()) {
                validateAnimationEventMarkers(contentId, actionId, action, warnings);
                return;
            }
            validateAnimationStateReference(contentId, knownStates, actionId, "default_state",
                    action.defaultState(), warnings);
            action.phaseStates().forEach((phase, state) -> validateAnimationStateReference(
                    contentId, knownStates, actionId, "phase_states." + phase, state, warnings));
            for (int index = 0; index < action.variants().size(); index++) {
                validateAnimationStateReference(contentId, knownStates, actionId,
                        "variants[" + index + "].state", action.variants().get(index).state(), warnings);
            }
            for (int sequenceIndex = 0; sequenceIndex < action.sequences().size(); sequenceIndex++) {
                List<GunDefinition.AnimationMachineStep> steps = action.sequences().get(sequenceIndex).steps();
                for (int stepIndex = 0; stepIndex < steps.size(); stepIndex++) {
                    validateAnimationStateReference(contentId, knownStates, actionId,
                            "sequences[" + sequenceIndex + "].steps[" + stepIndex + "].state",
                            steps.get(stepIndex).state(), warnings);
                }
            }
            validateAnimationEventMarkers(contentId, actionId, action, warnings);
        });

        if (definition.isMeleeWeapon() && definition.melee() != null) {
            definition.melee().combos().forEach((actionId, combo) -> {
                if (machine.action(actionId) == null) {
                    warnings.add(new Warning(safe(contentId), "melee combo " + actionId
                            + " has no matching animation_machine action in " + safe(contentId)));
                }
                for (int index = 0; index < combo.attacks().size(); index++) {
                    validateAnimationStateReference(contentId, knownStates, actionId,
                            "combo.attacks[" + index + "].animation",
                            combo.attacks().get(index).animation(), warnings);
                    for (var variant : combo.attacks().get(index).variants()) {
                        validateAnimationStateReference(contentId, knownStates, actionId,
                                "combo.attacks[" + index + "].variants.animation", variant.animation(), warnings);
                    }
                }
            });
        }

        definition.animationController().channels().forEach((state, channel) -> {
            if (!safe(channel.nextState()).isBlank() && !knownStates.contains(channel.nextState())) {
                warnings.add(new Warning(safe(contentId), "animation_controller.channels." + state
                        + ".next_state references missing animation state " + channel.nextState()
                        + " in " + safe(contentId)));
            }
        });
    }

    private static void validateAnimationEventMarkers(Identifier contentId, String actionId,
                                                       GunDefinition.AnimationMachineAction action,
                                                       List<Warning> warnings) {
        if (action.events().isEmpty()) return;
        Set<String> markers = new HashSet<>(Set.of("action", "shot"));
        if (action.sequences().isEmpty()) {
            if (!safe(action.defaultState()).isBlank()) markers.add(action.defaultState());
        } else {
            for (GunDefinition.AnimationMachineSequence sequence : action.sequences()) {
                for (GunDefinition.AnimationMachineStep step : sequence.steps()) {
                    markers.add(step.marker());
                    markers.add(step.state());
                }
            }
        }
        for (int index = 0; index < action.events().size(); index++) {
            GunDefinition.AnimationMachineEvent event = action.events().get(index);
            if (!markers.contains(event.marker())) {
                warnings.add(new Warning(safe(contentId), "animation_machine.actions." + actionId
                        + ".events[" + index + "].marker references missing sequence marker "
                        + event.marker() + " in " + safe(contentId)));
            }
        }
    }

    private static void validateAnimationStateReference(Identifier contentId, Set<String> knownStates,
                                                        String actionId, String field, String state,
                                                        List<Warning> warnings) {
        if (safe(state).isBlank() || knownStates.contains(state)) return;
        warnings.add(new Warning(safe(contentId), "animation_machine.actions." + actionId + "." + field
                + " references missing animation state " + state + " in " + safe(contentId)));
    }

    private static void validateParent(Identifier contentId, GunDefinition definition,
                                       GunDefinition.ModuleDefinition module, List<Warning> warnings) {
        if (module.parentSlots().isEmpty() && module.parentTypes().isEmpty()) return;
        if (matches(module.parentTypes(), "gun") || matches(module.parentSlots(), "ROOT")) return;
        boolean hasCompatibleParent = definition.moduleTree().modules().values().stream()
                .anyMatch(parent -> parent != module && canAttachTo(module, parent));
        if (!hasCompatibleParent) {
            warnings.add(new Warning(module.id(), "module " + module.id()
                    + " has no compatible parent in " + safe(contentId)));
            return;
        }
        boolean hasRenderableParent = definition.moduleTree().modules().values().stream()
                .anyMatch(parent -> parent != module && canAttachTo(module, parent)
                        && parent.model() != null);
        if (!hasRenderableParent) {
            warnings.add(new Warning(module.id(), "module " + module.id()
                    + " has compatible parent metadata, but no compatible parent module declares a model in "
                    + safe(contentId) + "; nested anchor " + safe(module.anchorNode())
                    + " cannot be preflighted"));
        }
    }

    private static void validateAnchor(Identifier contentId, GunDefinition.ModuleDefinition module,
                                       List<Warning> warnings) {
        if (module.parentSlots().isEmpty() && module.parentTypes().isEmpty()) {
            return;
        }
        if (matches(module.parentTypes(), "gun") || matches(module.parentSlots(), "ROOT")) {
            if (safe(module.anchorNode()).isBlank()) {
                warnings.add(new Warning(module.id(), "module " + module.id()
                        + " attaches to gun but has no anchor_node in " + safe(contentId)));
            }
            return;
        }
        if (safe(module.anchorNode()).isBlank()) {
            warnings.add(new Warning(module.id(), "module " + module.id()
                    + " is a nested attachment but has no anchor_node in " + safe(contentId)));
        }
    }

    private static void validateAssets(Identifier contentId, GunDefinition.ModuleDefinition module,
                                       List<Warning> warnings) {
        if (module.embedded()) {
            validateEmbeddedAssets(contentId, module, warnings);
            return;
        }
        if (module.model() == null) {
            warnings.add(new Warning(module.id(), "module " + module.id()
                    + " has no model configured in " + safe(contentId)));
        }
        if (module.defaultInstalled()) {
            if (module.texture() == null) {
                warnings.add(new Warning(module.id(), "default module " + module.id()
                        + " has no texture configured in " + safe(contentId)
                        + "; it will fall back to the gun texture"));
            }
            if (safe(module.slot()).isBlank()) {
                warnings.add(new Warning(module.id(), "default module " + module.id()
                        + " has no slot configured in " + safe(contentId)));
            }
        }
    }

    private static void validateEmbeddedAssets(Identifier contentId, GunDefinition.ModuleDefinition module,
                                               List<Warning> warnings) {
        if (module.defaultInstalled() && safe(module.slot()).isBlank()) {
            warnings.add(new Warning(module.id(), "default embedded module " + module.id()
                    + " has no slot configured in " + safe(contentId)));
        }
    }

    private static void validateTransparentNodes(Identifier contentId, String owner, Identifier model,
                                                 Map<String, GunDefinition.TransparentNodeSettings> transparentNodes,
                                                 ModelNameResolver modelNameResolver, List<Warning> warnings) {
        if (model == null || transparentNodes.isEmpty()) return;
        Optional<Set<String>> names = modelNameResolver.names(model);
        if (names.isEmpty()) return;
        for (String nodeName : transparentNodes.keySet()) {
            boolean matched = names.get().stream().anyMatch(modelName -> matchesPathSegment(modelName, nodeName));
            if (!matched) {
                warnings.add(new Warning(safe(contentId), "transparent node " + nodeName
                        + " is configured for " + owner + ", but no matching mesh/node was found in model "
                        + safe(model)));
            }
        }
    }

    private static void validateGunBones(Identifier contentId, GunDefinition definition,
                                         ModelNameResolver modelNameResolver, List<Warning> warnings) {
        if (definition.gltfModel() == null) return;
        Optional<Set<String>> names = modelNameResolver.names(definition.gltfModel());
        if (names.isEmpty()) return;
        validateRequiredBone(contentId, names.get(), "camera", definition.skeleton().cameraBone(),
                "gun " + safe(contentId), definition.gltfModel(), warnings);
        if (!definition.isMeleeWeapon()) {
            validateEffectBones(contentId, definition, names.get(), modelNameResolver, warnings);
        }
        GunDefinition.DisplayTransform firstPerson = definition.firstPersonTransform();
        if (firstPerson != null && firstPerson.useCameraTransform()) {
            validateRequiredBone(contentId, names.get(), "first_person camera_node",
                    firstPerson.cameraNode(), "gun " + safe(contentId), definition.gltfModel(), warnings);
            validateRequiredBone(contentId, names.get(), "first_person anchor_node",
                    firstPerson.anchorNode(), "gun " + safe(contentId), definition.gltfModel(), warnings);
        }
    }

    private static void validateEffectBones(Identifier contentId, GunDefinition definition, Set<String> receiverNames,
                                            ModelNameResolver modelNameResolver, List<Warning> warnings) {
        Set<String> assemblyNames = new HashSet<>(receiverNames);
        var modules = definition.moduleTree().modules();
        var pending = new java.util.ArrayDeque<>(modules.values().stream()
                .filter(GunDefinition.ModuleDefinition::defaultInstalled).toList());
        Set<String> visited = new HashSet<>();
        while (!pending.isEmpty()) {
            var module = pending.removeFirst();
            if (!visited.add(module.id())) continue;
            if (module.model() != null) modelNameResolver.names(module.model()).ifPresent(assemblyNames::addAll);
            module.states().forEach((key, id) -> {
                var child = modules.get(id);
                if (child != null && key.equals("fixed_child." + child.slot())) pending.addLast(child);
            });
        }
        for (String suffix : definition.dualWield() ? List.of("_left", "_right") : List.of("")) {
            validateRequiredBone(contentId, assemblyNames, "muzzle", definition.skeleton().muzzleBone() + suffix,
                    "gun " + safe(contentId), definition.gltfModel(), warnings);
            validateRequiredBone(contentId, assemblyNames, "brass", definition.skeleton().brassBone() + suffix,
                    "gun " + safe(contentId), definition.gltfModel(), warnings);
        }
    }

    private static void validateAimReference(Identifier contentId, GunDefinition definition,
                                             ModelNameResolver modelNameResolver, List<Warning> warnings) {
        GunDefinition.AimReferenceSettings reference = definition.aimReference();
        if (reference == null || !reference.enabled() || definition.gltfModel() == null) return;
        if (safe(reference.alignNode()).isBlank() || safe(reference.focusNode()).isBlank()) {
            if (safe(reference.alignNode()).isBlank()) {
                warnings.add(new Warning(safe(contentId), "gun " + safe(contentId)
                        + " enables aim_reference but align_node is blank"));
            }
            if (safe(reference.focusNode()).isBlank()) {
                warnings.add(new Warning(safe(contentId), "gun " + safe(contentId)
                        + " enables aim_reference but focus_node is blank"));
            }
            return;
        }
        boolean hasAlign = aimReferenceNodeExists(definition, modelNameResolver, reference.alignNode());
        boolean hasFocus = aimReferenceNodeExists(definition, modelNameResolver, reference.focusNode());
        // Standard names are auto-detected. A model with neither marker simply does not opt in;
        // a half-authored pair is unsafe and should be reported.
        if (!hasAlign && !hasFocus) return;
        if (!hasAlign) {
            warnings.add(new Warning(safe(contentId), "gun " + safe(contentId)
                    + " has aim_reference focus_node " + safe(reference.focusNode())
                    + " but align_node " + safe(reference.alignNode()) + " is missing"));
        }
        if (!hasFocus) {
            warnings.add(new Warning(safe(contentId), "gun " + safe(contentId)
                    + " has aim_reference align_node " + safe(reference.alignNode())
                    + " but focus_node " + safe(reference.focusNode()) + " is missing"));
        }
    }

    private static boolean aimReferenceNodeExists(GunDefinition definition,
                                                  ModelNameResolver modelNameResolver, String nodeName) {
        if (modelContainsNode(definition.gltfModel(), nodeName, modelNameResolver)) return true;
        for (GunDefinition.ModuleDefinition module : definition.moduleTree().modules().values()) {
            if (module.model() != null && modelContainsNode(module.model(), nodeName, modelNameResolver)) return true;
        }
        return false;
    }

    private static void validateCantedAim(Identifier contentId, GunDefinition definition,
                                          ModelNameResolver modelNameResolver, List<Warning> warnings) {
        GunDefinition.CantedAimSettings settings = definition.cantedAim();
        if (settings == null || !settings.enabled() || definition.gltfModel() == null) return;
        Optional<Set<String>> names = modelNameResolver.names(definition.gltfModel());
        if (names.isEmpty()) return;
        validateRequiredBone(contentId, names.get(), "canted_aim pose_node", settings.poseNode(),
                "gun " + safe(contentId), definition.gltfModel(), warnings);
        validateRequiredBone(contentId, names.get(), "canted_aim pivot_node", settings.pivotNode(),
                "gun " + safe(contentId), definition.gltfModel(), warnings);
    }

    private static boolean modelContainsNode(Identifier model, String nodeName,
                                             ModelNameResolver modelNameResolver) {
        if (model == null) return false;
        Optional<Set<String>> names = modelNameResolver.names(model);
        return names.isPresent() && names.get().stream()
                .anyMatch(modelName -> matchesPathSegment(modelName, nodeName));
    }

    private static void validateGunBoneSlotRules(Identifier contentId, GunDefinition definition,
                                                 ModelNameResolver modelNameResolver, List<Warning> warnings) {
        if (definition.gltfModel() == null || definition.gunBoneVisibility() == null
                || !definition.gunBoneVisibility().enabled()
                || definition.gunBoneVisibility().slotRules().isEmpty()) {
            return;
        }
        Optional<Set<String>> names = modelNameResolver.names(definition.gltfModel());
        if (names.isEmpty()) return;
        Set<String> assemblyNames = new java.util.HashSet<>(names.get());
        for (var module : definition.moduleTree().modules().values()) {
            if (module.model() != null) modelNameResolver.names(module.model()).ifPresent(assemblyNames::addAll);
        }
        definition.gunBoneVisibility().slotRules().forEach((slot, rule) -> {
            validateSlotRuleList(contentId, assemblyNames, slot, "empty_show", rule.emptyShow(), definition.gltfModel(),
                    warnings);
            validateSlotRuleList(contentId, assemblyNames, slot, "empty_hide", rule.emptyHide(), definition.gltfModel(),
                    warnings);
            validateSlotRuleList(contentId, assemblyNames, slot, "occupied_show", rule.occupiedShow(),
                    definition.gltfModel(), warnings);
            validateSlotRuleList(contentId, assemblyNames, slot, "occupied_hide", rule.occupiedHide(),
                    definition.gltfModel(), warnings);
        });
    }

    private static void validateSlotRuleList(Identifier contentId, Set<String> names, String slot,
                                             String ruleName, List<String> rules, Identifier model,
                                             List<Warning> warnings) {
        for (String boneRule : rules) {
            if (safe(boneRule).isBlank()) continue;
            boolean matched = names.stream().anyMatch(modelName -> matchesPathSegment(modelName, boneRule));
            if (!matched) {
                warnings.add(new Warning(safe(contentId), "slot visibility rule " + safe(slot) + "."
                        + ruleName + " references " + safe(boneRule)
                        + ", but no matching mesh/node was found in model " + safe(model)));
            }
        }
    }

    private static void validateAnchorExists(Identifier contentId, GunDefinition definition,
                                             GunDefinition.ModuleDefinition module,
                                             ModelNameResolver modelNameResolver, List<Warning> warnings) {
        String anchorNode = safe(module.anchorNode());
        if (anchorNode.isBlank()) return;
        if (matches(module.parentTypes(), "gun") || matches(module.parentSlots(), "ROOT")) {
            // The renderer can resolve root attachments through an installed default part.
            if (!modelContainsNode(definition.gltfModel(), anchorNode, modelNameResolver)) {
                for (var provider : definition.moduleTree().modules().values()) {
                    if (provider == module || !provider.defaultInstalled()
                            || !modelContainsNode(provider.model(), anchorNode, modelNameResolver)) continue;
                    for (var replacement : definition.moduleTree().modules().values()) {
                        if (!provider.slot().equals(replacement.slot()) || replacement == module
                                || module.conflictsWith().contains(replacement.id())
                                || replacement.conflictsWith().contains(module.id())) continue;
                        validateModelBone(contentId, "fallback anchor", anchorNode,
                                "module " + module.id() + " on provider " + replacement.id(),
                                replacement.model(), modelNameResolver, warnings);
                    }
                    return;
                }
            }
            validateModelBone(contentId, "anchor", anchorNode, "module " + module.id(),
                    definition.gltfModel(), modelNameResolver, warnings);
            return;
        }
        for (GunDefinition.ModuleDefinition parent : definition.moduleTree().modules().values()) {
            if (parent == module || !canAttachTo(module, parent) || parent.model() == null) continue;
            if (Boolean.parseBoolean(parent.states().getOrDefault("follow_gun_animation", "false"))
                    && modelContainsNode(definition.gltfModel(), anchorNode, modelNameResolver)) continue;
            validateModelBone(contentId, "nested anchor", anchorNode,
                    "module " + module.id() + " on parent " + parent.id(),
                    parent.model(), modelNameResolver, warnings);
        }
    }

    private static void validateModelBone(Identifier contentId, String role, String boneName,
                                          String owner, Identifier model,
                                          ModelNameResolver modelNameResolver, List<Warning> warnings) {
        if (model == null) return;
        Optional<Set<String>> names = modelNameResolver.names(model);
        if (names.isEmpty()) return;
        validateRequiredBone(contentId, names.get(), role, boneName, owner, model, warnings);
    }

    private static void validateRequiredBone(Identifier contentId, Set<String> names, String role,
                                             String boneName, String owner, Identifier model,
                                             List<Warning> warnings) {
        if (safe(boneName).isBlank()) return;
        boolean matched = names.stream().anyMatch(modelName -> matchesPathSegment(modelName, boneName));
        if (!matched) {
            warnings.add(new Warning(safe(contentId), owner + " requires " + role + " bone "
                    + safe(boneName) + ", but no matching mesh/node was found in model " + safe(model)));
        }
    }

    private static boolean canAttachTo(GunDefinition.ModuleDefinition module, GunDefinition.ModuleDefinition parent) {
        boolean typeMatches = module.parentTypes().isEmpty() || matches(module.parentTypes(), parent.type());
        boolean slotMatches = module.parentSlots().isEmpty() || matches(module.parentSlots(), parent.slot());
        return typeMatches && slotMatches
                && !module.conflictsWith().contains(parent.id())
                && !parent.conflictsWith().contains(module.id())
                && com.sgr792.gwo.modular.ModuleAttachmentRules.permitsParent(module, parent.id(), parent);
    }

    private static String safe(Object value) {
        return value == null ? "" : value.toString();
    }

    private static boolean matchesPathSegment(String modelName, String nodeName) {
        if (modelName == null || modelName.isBlank() || nodeName == null || nodeName.isBlank()) return false;
        for (String segment : modelName.split("/")) {
            if (segment.equals(nodeName)) {
                return true;
            }
        }
        return false;
    }

    public interface ModelNameResolver {
        Optional<Set<String>> names(Identifier model);
    }

    public record Warning(String moduleId, String message) {
        public boolean fatal() {
            return message != null && (message.startsWith("animation_machine.")
                    || message.startsWith("animation_controller.")
                    || message.startsWith("mechanics.action_commit_ms."));
        }
    }
}
