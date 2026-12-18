package com.sgr792.gwo.content;

import static com.sgr792.gwo.content.GunJsonValues.*;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.sgr792.gwo.animation.FireAnimationStates;
import com.sgr792.gwo.client.runtime.PoseReferenceSpace;
import com.sgr792.gwo.client.runtime.PoseWeightCurve;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Parses animation channels, commands, pose layers, and staged fire timing. */
final class GunAnimationDefinitionParser {
    private GunAnimationDefinitionParser() {
    }

    static Settings parse(JsonObject json, float animationFps) {
        var graph = poseGraphSettings(json);
        boolean legacyAim = needsAimTransition(json, graph);
        return new Settings(
                animationController(json, animationFps, legacyAim),
                legacyAim ? withAimTransition(graph) : graph,
                animationCommands(json, animationFps),
                fireAnimationSettings(json, animationFps));
    }

    static Map<String, List<GunDefinition.AnimationCommand>> parseEventActions(
            JsonObject json,
            float animationFps) {
        JsonObject object = object(json, "event_actions");
        Map<String, List<GunDefinition.AnimationCommand>> commands = new HashMap<>();
        object.entrySet().forEach(entry -> {
            List<GunDefinition.AnimationCommand> values = parseAnimationCommandList(
                    entry.getValue(), animationFps);
            if (!values.isEmpty()) {
                commands.put(entry.getKey(), values);
            }
        });
        return Map.copyOf(commands);
    }

    // Some camera-anchored packs declare a continuous ADS action without routing
    // its transitions to the pose graph. Respect explicit routing, including opt-outs.
    private static boolean needsAimTransition(JsonObject json, GunDefinition.PoseGraphSettings graph) {
        if (booleanValue(object(json, "aim_reference"), "enabled", true)) return false;
        var action = object(object(object(json, "animation_machine"), "actions"), "aim");
        if (!"continuous".equals(string(action, "type", "")) || !booleanValue(action, "visual", true)) return false;
        var phases = object(action, "phase_states");
        var channels = object(object(json, "animation_controller"), "channels");
        if (!"ads_up".equals(string(phases, "enter", "")) || !"ads_down".equals(string(phases, "exit", ""))
                || !"ads_hold".equals(string(phases, "loop", ""))
                || !"ads_hold".equals(string(object(json, "paired_aim_actions"), "idle", ""))
                || !channels.has("ads_up") || !channels.has("ads_down") || !channels.has("ads_hold")
                || channels.has("ads_up_additive")) return false;
        if (graph.layers().containsKey("aim_transition")) return false;
        return graph.layers().values().stream().noneMatch(layer ->
                "aim_transition".equals(layer.channel()) || layer.channels().contains("aim_transition"));
    }

    private static GunDefinition.PoseGraphSettings withAimTransition(GunDefinition.PoseGraphSettings graph) {
        var layers = new HashMap<>(graph.layers());
        // Above locomotion and sprint, below full-pose actions, reload and recoil.
        layers.put("aim_transition", new GunDefinition.PoseGraphLayer(
                "aim_transition", List.of("aim_transition"), "override", 85, true,
                List.of(), List.of(), Map.of(), new int[] {0, 0, 1000, 1000}));
        return new GunDefinition.PoseGraphSettings(graph.baseClip(), graph.defaultBlend(),
                Map.copyOf(layers), graph.persistentLoops());
    }

    private static GunDefinition.AnimationController animationController(JsonObject json, float animationFps,
                                                                         boolean legacyAim) {
        JsonObject object = object(json, "animation_controller");
        JsonObject channelsObject = object(object, "channels");
        Map<String, GunDefinition.AnimationChannel> channels = new HashMap<>();
        channelsObject.entrySet().forEach(entry -> {
            if (!entry.getValue().isJsonObject()) return;
            JsonObject channel = entry.getValue().getAsJsonObject();
            String name = entry.getKey();
            if (channel.has("send_packet_frame") || channel.has("send_packet_time")
                    || channel.has("send_packet_progress")) {
                throw new IllegalArgumentException("animation_controller.channels." + name
                        + " uses removed send_packet_* timing; move mechanical commit timing to "
                        + "mechanics.action_commit_ms." + name);
            }
            String channelBlend = string(channel, "blend", "");
            if (!channelBlend.isBlank()) {
                PoseReferenceSpace.require(channelBlend, "animation_controller channel " + name);
            }
            // GWO samples ads_up by ADS progress and holds its endpoint until ads_down.
            // A finite fade here would return the gun to idle while aim is still held.
            boolean entering = legacyAim && "ads_up".equals(name);
            boolean leaving = legacyAim && "ads_down".equals(name);
            float fadeIn = decimal(channel, "fade_in", 0.0F, 0.0F, 30.0F);
            float fadeOut = decimal(channel, "fade_out", 0.0F, 0.0F, 30.0F);
            boolean hold = booleanValue(channel, "keep_last_frame", false);
            channels.put(name, new GunDefinition.AnimationChannel(
                    string(channel, "clip", name),
                    string(channel, "layer", "action"),
                    leaving ? 0.0F : fadeIn,
                    entering ? 0.0F : fadeOut,
                    booleanValue(channel, "loop", false),
                    stringList(channel, "bone_mask", List.of()),
                    booleanValue(channel, "lock_fire", false),
                    durationSeconds(channel, animationFps),
                    decimal(channel, "speed", 1.0F, 0.001F, 100.0F),
                    entering || hold,
                    channel.has("sample_frame")
                            ? frameToSeconds(integer(channel, "sample_frame", 0, 0, 100000), animationFps)
                            : decimal(channel, "sample_time", 0.0F, 0.0F, 3600.0F),
                    stringMap(channel, "state_conditions"),
                    booleanValue(channel, "suppress_aim_additive", false),
                    booleanValue(channel, "suppress_empty_additive", false),
                    decimal(channel, "clip_start_time", 0.0F, 0.0F, 3600.0F),
                    decimal(channel, "clip_end_time", -1.0F, -1.0F, 3600.0F),
                    string(channel, "next_state", ""),
                    channelBlend,
                    string(channel, "follow_source_bone", ""),
                    stringList(channel, "follow_target_bones", List.of()),
                    booleanValue(channel, "preserve_ammo_pose", false), string(channel, "recoil_arm_mode", "auto")));
        });
        return new GunDefinition.AnimationController(Map.copyOf(channels));
    }

    private static float durationSeconds(JsonObject channel, float animationFps) {
        if (channel.has("duration_frame")) {
            return integer(channel, "duration_frame", 0, 0, 100000) / Math.max(1.0F, animationFps);
        }
        return decimal(channel, "duration", 0.0F, 0.0F, 3600.0F);
    }

    private static Map<String, List<GunDefinition.AnimationCommand>> animationCommands(
            JsonObject json,
            float animationFps) {
        JsonObject object = object(json, "animation_commands");
        Map<String, List<GunDefinition.AnimationCommand>> commands = new HashMap<>();
        object.entrySet().forEach(entry -> {
            if (!entry.getValue().isJsonArray()) return;
            commands.put(entry.getKey(), parseAnimationCommandList(entry.getValue(), animationFps));
        });
        return Map.copyOf(commands);
    }

    private static List<GunDefinition.AnimationCommand> parseAnimationCommandList(
            JsonElement element,
            float animationFps) {
        List<GunDefinition.AnimationCommand> values = new ArrayList<>();
        if (element == null || element.isJsonNull()) {
            return List.of();
        }
        if (element.isJsonArray()) {
            element.getAsJsonArray().forEach(value -> {
                GunDefinition.AnimationCommand command = parseAnimationCommand(value, animationFps);
                if (command != null) values.add(command);
            });
            return List.copyOf(values);
        }
        GunDefinition.AnimationCommand command = parseAnimationCommand(element, animationFps);
        return command == null ? List.of() : List.of(command);
    }

    private static GunDefinition.AnimationCommand parseAnimationCommand(
            JsonElement element,
            float animationFps) {
        if (element == null || element.isJsonNull()) return null;
        if (element.isJsonPrimitive()) {
            return parseCommandString(0.0F, element.getAsString());
        }
        if (!element.isJsonObject()) return null;
        JsonObject command = element.getAsJsonObject();
        float time = command.has("frame")
                ? frameToSeconds(integer(command, "frame", 0, 0, 100000), animationFps)
                : decimal(command, "time", 0.0F, 0.0F, 3600.0F);
        String raw = stringOrNull(command, "command", null);
        if (raw != null) return parseCommandString(time, raw);
        return new GunDefinition.AnimationCommand(
                time,
                string(command, "type", "none"),
                stringList(command, "args", List.of()),
                stringOrNull(command, "bone", null),
                resource(command, "sound"),
                stringOrNull(command, "left_holder_bone", null),
                stringOrNull(command, "right_holder_bone", null),
                decimal(command, "blend_ticks", 4.0F, 0.0F, 200.0F),
                decimal(command, "duration", 0.0F, 0.0F, 3600.0F),
                raw);
    }

    private static GunDefinition.PoseGraphSettings poseGraphSettings(JsonObject json) {
        JsonObject object = object(json, "pose_graph");
        JsonObject profilesObject = object(object, "layer_profiles");
        JsonObject layersObject = object(object, "layers");
        Map<String, GunDefinition.PoseGraphLayer> parsedLayers = new HashMap<>();
        layersObject.entrySet().forEach(entry -> {
            if (!entry.getValue().isJsonObject()) return;
            JsonObject authoredLayer = entry.getValue().getAsJsonObject();
            String name = entry.getKey();
            JsonObject layer = authoredLayer.deepCopy();
            String profileName = string(authoredLayer, "profile", "");
            if (!profileName.isBlank()) {
                if (!profilesObject.has(profileName) || !profilesObject.get(profileName).isJsonObject()) {
                    throw new IllegalArgumentException("pose_graph.layers." + name
                            + ".profile references unknown layer_profiles entry '" + profileName + "'");
                }
                layer = profilesObject.getAsJsonObject(profileName).deepCopy();
                for (Map.Entry<String, JsonElement> value : authoredLayer.entrySet()) {
                    if (!"profile".equals(value.getKey())) {
                        layer.add(value.getKey(), value.getValue().deepCopy());
                    }
                }
            }
            String blend = string(layer, "blend", "override");
            PoseReferenceSpace.require(blend, "pose_graph layer " + name);
            String weightCurve = string(layer, "weight_curve", "smoothstep");
            PoseWeightCurve.require(weightCurve, "pose_graph layer " + name);
            parsedLayers.put(name, new GunDefinition.PoseGraphLayer(
                    string(layer, "channel", name),
                    stringList(layer, "channels", List.of()),
                    blend,
                    integer(layer, "priority", 0, -10000, 10000),
                    booleanValue(layer, "enabled", true),
                    stringList(layer, "bone_mask", List.of()),
                    stringList(layer, "exclude_bone_mask", List.of()),
                    stringMap(layer, "conditions"),
                    intVector(layer, "action_progress_weight", new int[] {0, 0, 1000, 1000}, 4),
                    weightCurve));
        });
        Map<String, GunDefinition.PoseGraphLayer> layers = Map.copyOf(parsedLayers);
        if (layers.isEmpty()) {
            layers = Map.of(
                    "action", new GunDefinition.PoseGraphLayer(
                            "action", List.of("reload", "hand_action", "action", "inspect"),
                            "override", 100, true, List.of(), List.of(), Map.of(),
                            new int[] {0, 0, 1000, 1000}),
                    "recoil", new GunDefinition.PoseGraphLayer(
                            "recoil", List.of("recoil"), "additive", 200, true,
                            List.of(), List.of(), Map.of(), new int[] {0, 0, 1000, 1000}));
        }
        String defaultBlend = string(object, "default_blend", "override");
        PoseReferenceSpace.require(defaultBlend, "pose_graph.default_blend");
        return new GunDefinition.PoseGraphSettings(
                string(object, "base_clip", "idle"),
                defaultBlend,
                layers, AnimationLoopSettings.parse(object(object, "persistent_loops")));
    }

    private static GunDefinition.FireAnimationSettings fireAnimationSettings(
            JsonObject json,
            float animationFps) {
        JsonObject object = object(json, "fire_animation");
        String mode = string(object, "mode", "single_clip_staged");
        float fps = decimal(object, "fps", animationFps, 1.0F, 240.0F);
        int[] preFrames = frameVector(object, "pre_frames", new int[] {0, 1}, 2);
        int[] fireFrames = frameVector(object, "fire_frames", new int[] {1, 4}, 2);
        int[] postFrames = frameVector(object, "post_frames", new int[] {4, 7}, 2);
        int fireFrame = integer(object, "fire_frame", fireFrames[0], 0, 100000);
        return new GunDefinition.FireAnimationSettings(
                mode,
                string(object, "clip", FireAnimationStates.FIRE),
                fps,
                preFrames[0],
                preFrames[1],
                fireFrames[0],
                fireFrames[1],
                postFrames[0],
                postFrames[1],
                fireFrame,
                frameToSeconds(preFrames[1], fps),
                frameToSeconds(fireFrame, fps),
                frameToSeconds(postFrames[0], fps));
    }

    private static GunDefinition.AnimationCommand parseCommandString(float time, String raw) {
        String command = raw == null ? "" : raw.replace(";", "").trim();
        List<String> args = List.of();
        int left = command.indexOf('(');
        int right = command.lastIndexOf(')');
        String type = command;
        if (left >= 0 && right > left) {
            type = command.substring(0, left).trim();
            String inside = command.substring(left + 1, right).trim();
            if (!inside.isBlank()) {
                List<String> parsed = new ArrayList<>();
                for (String value : inside.split(",")) {
                    String trimmed = value.trim();
                    if (!trimmed.isBlank()) parsed.add(trimmed);
                }
                args = List.copyOf(parsed);
            }
        }
        return new GunDefinition.AnimationCommand(
                time, type, args, null, null, null, null, 4.0F, 0.0F, raw);
    }


    private static int[] intVector(JsonObject json, String key, int[] fallback, int expectedSize) {
        if (!json.has(key) || !json.get(key).isJsonArray()) return fallback;
        var array = json.getAsJsonArray(key);
        if (array.size() < expectedSize) return fallback;
        int[] result = new int[expectedSize];
        for (int i = 0; i < expectedSize; i++) result[i] = array.get(i).getAsInt();
        return result;
    }

    private static int[] frameVector(JsonObject json, String key, int[] fallback, int expectedSize) {
        int[] result = intVector(json, key, fallback, expectedSize);
        for (int i = 0; i < result.length; i++) {
            if (result[i] < 0 || result[i] > 100000) {
                throw new IllegalArgumentException(key + " frame positions must be between 0 and 100000");
            }
            if (i > 0 && result[i] < result[i - 1]) {
                throw new IllegalArgumentException(key + " frame positions must be ordered");
            }
        }
        return result;
    }

    private static float frameToSeconds(int frame, float fps) {
        return Math.max(0, frame) / Math.max(1.0F, fps);
    }

    record Settings(
            GunDefinition.AnimationController controller,
            GunDefinition.PoseGraphSettings poseGraph,
            Map<String, List<GunDefinition.AnimationCommand>> commands,
            GunDefinition.FireAnimationSettings fireAnimation) {
    }
}
