package com.sgr792.gwo.client.runtime;

import com.sgr792.gwo.client.animation.GunAnimationHandler;
import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.content.WeaponContentRegistry;
import com.sgr792.gwo.item.GunData;
import com.sgr792.gwo.runtime.ActionCatalog;
import net.minecraft.resources.Identifier;

/** Keeps a compatible action sample alive across cancellation without retaining its task. */
final class RuntimeActionTransitions {
    private RuntimeActionTransitions() {}

    static boolean retainBeforeCancel(RuntimeAnimationChannelHandler channels,
                                      RuntimeGunTaskHandler.Task outgoing, String ownerId,
                                      RuntimeGunTaskHandler.Task incoming, float seconds) {
        if (!supports(outgoing, incoming) || channels == null
                || !Float.isFinite(seconds) || seconds <= 0.0F) return false;
        var source = immediateDispatch(outgoing);
        var target = immediateDispatch(incoming);
        Identifier sourceId = contentId(source);
        if (sourceId == null || !sourceId.equals(contentId(target))) return false;
        return retainBeforeCancel(WeaponContentRegistry.get(sourceId), channels,
                outgoing, ownerId, incoming, seconds);
    }

    // The definition overload also lets CPU tests exercise the production admission checks.
    static boolean retainBeforeCancel(GunDefinition definition, RuntimeAnimationChannelHandler channels,
                                      RuntimeGunTaskHandler.Task outgoing, String ownerId,
                                      RuntimeGunTaskHandler.Task incoming, float seconds) {
        if (definition == null || channels == null || !supports(outgoing, incoming)
                || ownerId == null || ownerId.isBlank()
                || !Float.isFinite(seconds) || seconds <= 0.0F) return false;
        var sourceDispatch = immediateDispatch(outgoing);
        var targetDispatch = immediateDispatch(incoming);
        if (sourceDispatch == null || targetDispatch == null) return false;
        String identity = identity(outgoing, sourceDispatch);
        if (identity.isBlank() || !identity.equals(identity(incoming, targetDispatch))) return false;

        Endpoint source = endpoint(definition, sourceDispatch);
        Endpoint target = endpoint(definition, targetDispatch);
        GunDefinition.PoseGraphLayer action = RuntimePoseGraph.actionLayerSettings(definition);
        if (source == null || target == null || !fullActionLayer(definition, action)
                || !contains(action, source.channel()) || !contains(action, target.channel())
                || !fullOverride(definition, action, source.settings())
                || !fullOverride(definition, action, target.settings())
                || source.settings().loop() != target.settings().loop()
                || source.settings().suppressAimAdditive() != target.settings().suppressAimAdditive()
                || source.settings().suppressEmptyAdditive() != target.settings().suppressEmptyAdditive()
                || paired(definition, source.state()) || paired(definition, target.state())) return false;

        var sequence = channels.channel(source.channel());
        if (sequence == null || !sequence.ownedByCurrent(ownerId)
                || sequence.finished() || sequence.hasQueuedSegment()
                || !source.state().equals(sequence.clipName())
                || sequence.transitionPreviousWeight() > 0.0F
                || !fullyWeighted(source.settings(), sequence.timeSeconds())) return false;
        // The paired sampler has one outgoing slot. Never replace another live target or
        // flatten an already mixed pose into one of its component clips.
        if (!source.channel().equals(target.channel()) && channels.channel(target.channel()) != null) return false;
        channels.retainTransition(source.channel(), target.channel(), seconds);
        return true;
    }

    private static boolean supports(RuntimeGunTaskHandler.Task outgoing, RuntimeGunTaskHandler.Task incoming) {
        return outgoing != null && incoming != null
                && ActionCatalog.require(outgoing.id()).family() == ActionCatalog.Family.INSPECT
                && ActionCatalog.require(incoming.id()).family() == ActionCatalog.Family.MELEE;
    }

    private static RuntimeGunTaskHandler.AnimationDispatch immediateDispatch(RuntimeGunTaskHandler.Task task) {
        if (!(task instanceof RuntimeGunTaskHandler.AnimationDispatchTask animationTask)) return null;
        RuntimeGunTaskHandler.AnimationDispatch selected = null;
        for (var dispatch : animationTask.startEvents()) {
            if (dispatch == null || dispatch.timeMs() > 0L || dispatch.eventType() == null
                    || dispatch.stateName() == null || dispatch.stateName().isBlank()) continue;
            if (selected != null || "true".equals(dispatch.params().get("append"))) return null;
            selected = dispatch;
        }
        return selected;
    }

    private static Endpoint endpoint(GunDefinition definition, RuntimeGunTaskHandler.AnimationDispatch dispatch) {
        String state = dispatch.params().get("animation_state");
        if (state == null || state.isBlank()) state = dispatch.stateName();
        var settings = definition.animationController().channel(state);
        if (settings == null) {
            state = dispatch.stateName();
            settings = definition.animationController().channel(state);
        }
        if (settings == null) return null;
        return new Endpoint(state, GunAnimationHandler.resolveActionChannel(dispatch.stateName(), settings, definition),
                settings);
    }

    private static Identifier contentId(RuntimeGunTaskHandler.AnimationDispatch dispatch) {
        if (dispatch == null) return null;
        String configured = dispatch.params().get("content");
        return configured == null ? dispatch.stack().isEmpty() ? null : GunData.contentId(dispatch.stack())
                : Identifier.tryParse(configured);
    }

    private static String identity(RuntimeGunTaskHandler.Task task,
                                   RuntimeGunTaskHandler.AnimationDispatch dispatch) {
        if (task instanceof RuntimeGunTasks.BoundGunTask bound
                && bound.boundIdentityId() != null && !bound.boundIdentityId().isBlank()) return bound.boundIdentityId();
        return dispatch.stack().isEmpty() ? "" : GunData.identityId(dispatch.stack());
    }

    private static boolean contains(GunDefinition.PoseGraphLayer action, String channel) {
        return action.channels().isEmpty() ? channel.equals(action.channel()) : action.channels().contains(channel);
    }

    private static boolean fullActionLayer(GunDefinition definition, GunDefinition.PoseGraphLayer action) {
        if (action == null || !action.enabled() || !action.boneMask().isEmpty()
                || !action.excludeBoneMask().isEmpty() || !action.conditions().isEmpty()) return false;
        String blend = action.blend();
        if (blend == null || blend.isBlank()) blend = definition.poseGraph().defaultBlend();
        if (!"override".equals(blend)) return false;
        int[] weights = action.actionProgressWeight();
        return weights == null || weights.length < 4
                || weights[0] == 0 && weights[1] == 0 && weights[2] == 1000 && weights[3] == 1000;
    }

    private static boolean fullOverride(GunDefinition definition, GunDefinition.PoseGraphLayer action,
                                         GunDefinition.AnimationChannel channel) {
        if (!channel.boneMask().isEmpty() || !channel.stateConditions().isEmpty()
                || !channel.followTargetBones().isEmpty()
                || channel.followSourceBone() != null && !channel.followSourceBone().isBlank()) return false;
        String blend = channel.blend();
        if (blend == null || blend.isBlank()) blend = action.blend();
        if (blend == null || blend.isBlank()) blend = definition.poseGraph().defaultBlend();
        return "override".equals(blend);
    }

    private static boolean fullyWeighted(GunDefinition.AnimationChannel channel, float time) {
        if (!Float.isFinite(time)) return false;
        float localTime = Math.max(0.0F, time - Math.max(0.0F, channel.clipStartTime()));
        if (channel.fadeIn() > 0.0F && localTime < channel.fadeIn()) return false;
        if (!channel.loop() && channel.fadeOut() > 0.0F) {
            // A raw clip cannot represent its partial blend with the base pose. If its
            // authored endpoint is unknown, leave the normal incoming fade in charge.
            float end = channel.duration();
            if (!Float.isFinite(end) || end <= 0.0F) return false;
            if (channel.clipEndTime() >= 0.0F) end = Math.min(end, channel.clipEndTime());
            if (end - time < channel.fadeOut()) return false;
        }
        return true;
    }

    private static boolean paired(GunDefinition definition, String state) {
        return definition.pairedAimActions().containsKey(state) || definition.pairedAimActions().containsValue(state);
    }

    private record Endpoint(String state, String channel, GunDefinition.AnimationChannel settings) {}
}
