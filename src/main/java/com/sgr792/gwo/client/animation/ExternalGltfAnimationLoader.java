package com.sgr792.gwo.client.animation;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import com.sgr792.gwo.content.ExternalContentPacks;
import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;
import org.slf4j.Logger;

/** Reads animation tracks directly from a binary glTF, including animation-only GLBs with no mesh. */
public final class ExternalGltfAnimationLoader {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int GLB_MAGIC = 0x46546C67;
    private static final int JSON_CHUNK = 0x4E4F534A;
    private static final int BIN_CHUNK = 0x004E4942;
    private static final int FLOAT_COMPONENT = 5126;

    private ExternalGltfAnimationLoader() {
    }

    public static GunAnimationCache.AnimationSet load(Identifier location) {
        if (location == null) return GunAnimationCache.empty();
        try {
            var protectedModel=com.sgr792.gwo.client.jme.ProtectedRuntimeModels.find(location);
            if(protectedModel!=null)return com.sgr792.gwo.client.jme.ProtectedRuntimeModels.animations(protectedModel,true);
            byte[] bytes = readResource(location);
            return bytes == null ? GunAnimationCache.empty() : parse(bytes, location.toString());
        } catch (Exception exception) {
            LOGGER.error("Failed to read external glTF animations from {}", location, exception);
            return GunAnimationCache.empty();
        }
    }

    static GunAnimationCache.AnimationSet load(Path path) throws IOException {
        return parse(Files.readAllBytes(path), path.toString());
    }

    static GunAnimationCache.Clip loadFirstFrame(Identifier source, String name) {
        try {
            var protectedModel = com.sgr792.gwo.client.jme.ProtectedRuntimeModels.find(source);
            if (protectedModel != null) {
                return com.sgr792.gwo.client.jme.ProtectedRuntimeModels.animations(protectedModel, true).exactClip(name);
            }
            var manager = Minecraft.getInstance().getResourceManager();
            var resource = manager.getResource(source);
            if (resource.isPresent()) {
                try (var stream = resource.get().open()) {
                    return firstFrame(stream, name);
                }
            }
            byte[] bytes = ExternalContentPacks.readPackFile("assets/" + source.getNamespace() + "/" + source.getPath());
            return bytes == null ? null : firstFrame(new ByteArrayInputStream(bytes), name);
        } catch (IOException | RuntimeException failure) {
            LOGGER.warn("Could not read workbench pose {} from {}", name, source, failure);
            return null;
        }
    }

    // glTF sampler times are nonnegative and ascending. At time zero only the first value
    // of each channel is needed, including the middle element of a cubic spline triple.
    static GunAnimationCache.Clip firstFrame(InputStream stream, String name) throws IOException {
        var input = new DataInputStream(new BufferedInputStream(stream));
        if (littleInt(input) != GLB_MAGIC || littleInt(input) != 2) throw new IOException("Invalid glTF header");
        int total = littleInt(input);
        int jsonLength = littleInt(input);
        if (jsonLength < 0 || jsonLength > total - 20 || littleInt(input) != JSON_CHUNK)
            throw new IOException("Invalid glTF JSON chunk");
        byte[] json = input.readNBytes(jsonLength);
        if (json.length != jsonLength) throw new IOException("Truncated glTF JSON chunk");
        var document = JsonParser.parseString(new String(json, StandardCharsets.UTF_8)).getAsJsonObject();
        var animations = array(document, "animations");
        JsonObject selected = null;
        for (int i = 0; i < animations.size(); i++) {
            var candidate = animations.get(i).getAsJsonObject();
            if (name.equals(string(candidate, "name", "animation_" + i))) selected = candidate;
        }
        if (selected == null) return null;
        int binaryLength = littleInt(input);
        if (binaryLength < 0 || binaryLength > (long) total - jsonLength - 28 || littleInt(input) != BIN_CHUNK)
            throw new IOException("Invalid glTF binary chunk");
        var nodes = array(document, "nodes");
        var accessors = array(document, "accessors");
        var views = array(document, "bufferViews");
        var samplers = array(selected, "samplers");
        record Channel(String bone, String path, int offset, int size) {}
        var channels = new ArrayList<Channel>();
        var words = new TreeMap<Integer, Float>();
        for (var entry : array(selected, "channels")) {
            var channel = entry.getAsJsonObject();
            var target = object(channel, "target");
            String path = string(target, "path", "");
            if (!path.equals("translation") && !path.equals("rotation") && !path.equals("scale")) continue;
            int node = integer(target, "node", -1);
            if (node < 0 || node >= nodes.size()) continue;
            String bone = string(nodes.get(node).getAsJsonObject(), "name", "");
            if (bone.isBlank()) continue;
            var sampler = samplers.get(integer(channel, "sampler", -1)).getAsJsonObject();
            var values = accessors.get(integer(sampler, "output", -1)).getAsJsonObject();
            var view = views.get(integer(values, "bufferView", -1)).getAsJsonObject();
            int size = path.equals("rotation") ? 4 : 3;
            int stride = integer(view, "byteStride", size * Float.BYTES);
            boolean cubic = "CUBICSPLINE".equalsIgnoreCase(string(sampler, "interpolation", "LINEAR"));
            long local = (long) integer(values, "byteOffset", 0) + (cubic ? stride : 0);
            long offset = local + integer(view, "byteOffset", 0);
            if (integer(view, "buffer", 0) != 0 || integer(values, "componentType", -1) != FLOAT_COMPONENT
                    || components(string(values, "type", "")) != size || integer(values, "count", 0) < (cubic ? 3 : 1)
                    || stride < size * Float.BYTES || local < 0 || local + size * Float.BYTES > integer(view, "byteLength", -1)
                    || offset < 0 || offset % Float.BYTES != 0 || offset + size * Float.BYTES > binaryLength)
                throw new IOException("Invalid first-frame accessor for " + bone);
            channels.add(new Channel(bone, path, (int) offset, size));
            for (int i = 0; i < size; i++) words.put((int) offset + i * Float.BYTES, 0f);
        }
        int cursor = 0;
        for (var word : words.entrySet()) {
            input.skipNBytes(word.getKey() - cursor);
            word.setValue(Float.intBitsToFloat(littleInt(input)));
            cursor = word.getKey() + Float.BYTES;
        }
        var bones = new HashMap<String, BoneAnimationBuilder>();
        for (var channel : channels) {
            float[] value = new float[channel.size()];
            for (int i = 0; i < value.length; i++) value[i] = words.get(channel.offset() + i * Float.BYTES);
            var builder = bones.computeIfAbsent(channel.bone(), ignored -> new BoneAnimationBuilder());
            var track = BoneAnimationBuilder.track(value);
            builder.set(channel.path(), track);
        }
        var built = new HashMap<String, GunAnimationCache.BoneAnimation>();
        bones.forEach((bone, builder) -> built.put(bone, builder.build()));
        return built.isEmpty() ? null : new GunAnimationCache.Clip(0f, false, built);
    }

    private static int littleInt(DataInputStream input) throws IOException {
        return Integer.reverseBytes(input.readInt());
    }

    private static byte[] readResource(Identifier location) throws IOException {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft != null && minecraft.getResourceManager() != null) {
            Resource resource = minecraft.getResourceManager().getResource(location).orElse(null);
            if (resource != null) {
                try (InputStream stream = resource.open()) {
                    return stream.readAllBytes();
                }
            }
        }
        String assetPath = "assets/" + location.getNamespace() + "/" + location.getPath();
        byte[] bytes = ExternalContentPacks.readPackFile(assetPath);
        if (bytes != null) return bytes;
        LOGGER.warn("Could not find external glTF animation source {}", location);
        return null;
    }

    private static GunAnimationCache.AnimationSet parse(byte[] bytes, String source) {
        if (source.toLowerCase(java.util.Locale.ROOT).endsWith(".json"))
            throw new IllegalArgumentException("Bedrock JSON animations are not supported; export animation as GLB: " + source);
        Glb glb = decodeGlb(bytes, source);
        JsonObject document = JsonParser.parseString(glb.json()).getAsJsonObject();
        JsonArray nodes = array(document, "nodes");
        JsonArray accessors = array(document, "accessors");
        JsonArray bufferViews = array(document, "bufferViews");
        JsonArray animations = array(document, "animations");
        Map<String, GunAnimationCache.Clip> clips = new HashMap<>();
        for (int animationIndex = 0; animationIndex < animations.size(); animationIndex++) {
            JsonObject animation = animations.get(animationIndex).getAsJsonObject();
            String name = string(animation, "name", "animation_" + animationIndex);
            GunAnimationCache.Clip clip = clip(animation, nodes, accessors, bufferViews, glb.binary(), source);
            if (clip != null) clips.put(name, clip);
        }
        LOGGER.info("Loaded {} external glTF animation clip(s) from {}", clips.size(), source);
        return clips.isEmpty() ? GunAnimationCache.empty()
                : new GunAnimationCache.AnimationSet(Map.copyOf(clips));
    }

    private static GunAnimationCache.Clip clip(JsonObject animation, JsonArray nodes,
                                                JsonArray accessors, JsonArray bufferViews,
                                                byte[] binary, String source) {
        JsonArray samplers = array(animation, "samplers");
        JsonArray channels = array(animation, "channels");
        Map<String, BoneAnimationBuilder> bones = new HashMap<>();
        float length = 0.0F;
        for (int channelIndex = 0; channelIndex < channels.size(); channelIndex++) {
            JsonObject channel = channels.get(channelIndex).getAsJsonObject();
            int samplerIndex = integer(channel, "sampler", -1);
            if (samplerIndex < 0 || samplerIndex >= samplers.size()) continue;
            JsonObject target = object(channel, "target");
            int nodeIndex = integer(target, "node", -1);
            if (nodeIndex < 0 || nodeIndex >= nodes.size()) continue;
            String boneName = string(nodes.get(nodeIndex).getAsJsonObject(), "name", "");
            String path = string(target, "path", "");
            if (boneName.isBlank() || !("translation".equals(path)
                    || "rotation".equals(path) || "scale".equals(path))) continue;

            JsonObject sampler = samplers.get(samplerIndex).getAsJsonObject();
            int inputIndex = integer(sampler, "input", -1);
            int outputIndex = integer(sampler, "output", -1);
            if (inputIndex < 0 || outputIndex < 0
                    || inputIndex >= accessors.size() || outputIndex >= accessors.size()) continue;
            AccessorData input = accessor(accessors.get(inputIndex).getAsJsonObject(), bufferViews, binary, source);
            AccessorData output = accessor(accessors.get(outputIndex).getAsJsonObject(), bufferViews, binary, source);
            if (input.components() != 1) {
                throw new IllegalArgumentException("Animation time accessor must be SCALAR in " + source);
            }
            int expectedComponents = "rotation".equals(path) ? 4 : 3;
            if (output.components() != expectedComponents) {
                throw new IllegalArgumentException("Animation " + path + " accessor has "
                        + output.components() + " components in " + source);
            }
            boolean cubic = "CUBICSPLINE".equalsIgnoreCase(string(sampler, "interpolation", "LINEAR"));
            int valueStride = cubic ? output.components() * 3 : output.components();
            int valueOffset = cubic ? output.components() : 0;
            int keyCount = Math.min(input.count(), output.values().length / valueStride);
            TreeMap<Float, float[]> keyframes = new TreeMap<>();
            for (int key = 0; key < keyCount; key++) {
                float time = input.values()[key];
                float[] value = new float[output.components()];
                System.arraycopy(output.values(), key * valueStride + valueOffset,
                        value, 0, output.components());
                keyframes.put(time, value);
                length = Math.max(length, time);
            }
            if (keyframes.isEmpty()) continue;
            GunAnimationCache.Track track = new GunAnimationCache.Track(keyframes);
            BoneAnimationBuilder builder = bones.computeIfAbsent(boneName, ignored -> new BoneAnimationBuilder());
            builder.set(path, track);
        }
        Map<String, GunAnimationCache.BoneAnimation> built = new HashMap<>();
        bones.forEach((name, builder) -> built.put(name, builder.build()));
        return built.isEmpty() ? null : new GunAnimationCache.Clip(length, true, Map.copyOf(built));
    }

    private static AccessorData accessor(JsonObject accessor, JsonArray bufferViews,
                                         byte[] binary, String source) {
        if (integer(accessor, "componentType", -1) != FLOAT_COMPONENT) {
            throw new IllegalArgumentException("Only FLOAT animation accessors are supported in " + source);
        }
        int viewIndex = integer(accessor, "bufferView", -1);
        if (viewIndex < 0 || viewIndex >= bufferViews.size()) {
            throw new IllegalArgumentException("Animation accessor has no valid bufferView in " + source);
        }
        JsonObject view = bufferViews.get(viewIndex).getAsJsonObject();
        if (integer(view, "buffer", 0) != 0) {
            throw new IllegalArgumentException("Animation-only GLB must use its binary buffer in " + source);
        }
        int components = components(string(accessor, "type", ""));
        int count = integer(accessor, "count", 0);
        int offset = integer(view, "byteOffset", 0) + integer(accessor, "byteOffset", 0);
        int stride = integer(view, "byteStride", components * Float.BYTES);
        if (components <= 0 || count < 0 || stride < components * Float.BYTES) {
            throw new IllegalArgumentException("Invalid animation accessor layout in " + source);
        }
        long end = count == 0 ? offset : (long) offset + (long) (count - 1) * stride
                + (long) components * Float.BYTES;
        if (offset < 0 || end > binary.length) {
            throw new IllegalArgumentException("Animation accessor exceeds the GLB buffer in " + source);
        }
        ByteBuffer buffer = ByteBuffer.wrap(binary).order(ByteOrder.LITTLE_ENDIAN);
        float[] values = new float[count * components];
        for (int element = 0; element < count; element++) {
            int elementOffset = offset + element * stride;
            for (int component = 0; component < components; component++) {
                values[element * components + component] = buffer.getFloat(elementOffset + component * Float.BYTES);
            }
        }
        return new AccessorData(count, components, values);
    }

    private static Glb decodeGlb(byte[] bytes, String source) {
        if (bytes == null || bytes.length < 20) throw new IllegalArgumentException("Invalid GLB " + source);
        ByteBuffer buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        if (buffer.getInt() != GLB_MAGIC || buffer.getInt() != 2) {
            throw new IllegalArgumentException("External animation source is not a glTF 2.0 GLB: " + source);
        }
        int declaredLength = buffer.getInt();
        if (declaredLength > bytes.length) throw new IllegalArgumentException("Truncated GLB " + source);
        String json = null;
        byte[] binary = null;
        while (buffer.remaining() >= 8) {
            int length = buffer.getInt();
            int type = buffer.getInt();
            if (length < 0 || length > buffer.remaining()) throw new IllegalArgumentException("Invalid GLB chunk " + source);
            byte[] chunk = new byte[length];
            buffer.get(chunk);
            if (type == JSON_CHUNK) json = new String(chunk, StandardCharsets.UTF_8).trim();
            if (type == BIN_CHUNK) binary = chunk;
        }
        if (json == null || binary == null) throw new IllegalArgumentException("GLB lacks JSON or BIN chunk " + source);
        return new Glb(json, binary);
    }

    private static int components(String type) {
        return switch (type) {
            case "SCALAR" -> 1;
            case "VEC2" -> 2;
            case "VEC3" -> 3;
            case "VEC4" -> 4;
            case "MAT4" -> 16;
            default -> 0;
        };
    }

    private static JsonArray array(JsonObject object, String key) {
        return object.has(key) && object.get(key).isJsonArray() ? object.getAsJsonArray(key) : new JsonArray();
    }

    private static JsonObject object(JsonObject object, String key) {
        return object.has(key) && object.get(key).isJsonObject() ? object.getAsJsonObject(key) : new JsonObject();
    }

    private static int integer(JsonObject object, String key, int fallback) {
        return object.has(key) ? object.get(key).getAsInt() : fallback;
    }

    private static String string(JsonObject object, String key, String fallback) {
        return object.has(key) ? object.get(key).getAsString() : fallback;
    }

    private record Glb(String json, byte[] binary) {
    }

    private record AccessorData(int count, int components, float[] values) {
    }
}
