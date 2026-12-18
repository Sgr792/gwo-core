package com.sgr792.gwo.content;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.resources.Identifier;

/** Shared JSON accessors for definition parsers that reject out-of-range values. */
final class GunJsonValues {
    private GunJsonValues() {}

    static JsonObject object(JsonObject json, String key) {
        return json.has(key) && json.get(key).isJsonObject() ? json.getAsJsonObject(key) : new JsonObject();
    }

    static Identifier resource(JsonObject json, String key) {
        return json.has(key) ? Identifier.tryParse(json.get(key).getAsString()) : null;
    }

    static List<Identifier> resourceList(JsonObject json, String key) {
        if (!json.has(key) || !json.get(key).isJsonArray()) return List.of();
        List<Identifier> resources = new ArrayList<>();
        json.getAsJsonArray(key).forEach(element -> {
            String value = element.getAsString();
            Identifier resource = Identifier.tryParse(value);
            if (resource == null) {
                throw new IllegalArgumentException(key + " contains invalid resource location " + value);
            }
            if (!resources.contains(resource)) resources.add(resource);
        });
        return List.copyOf(resources);
    }

    static Map<String, String> stringMap(JsonObject json, String key) {
        JsonObject object = object(json, key);
        Map<String, String> values = new HashMap<>();
        object.entrySet().forEach(entry -> {
            if (entry.getValue().isJsonPrimitive()) {
                values.put(entry.getKey(), entry.getValue().getAsString());
            }
        });
        return Map.copyOf(values);
    }

    static Map<String, Float> floatMap(JsonObject json, String key) {
        JsonObject object = object(json, key);
        Map<String, Float> values = new HashMap<>();
        object.entrySet().forEach(entry -> {
            if (entry.getValue().isJsonPrimitive() && entry.getValue().getAsJsonPrimitive().isNumber()) {
                values.put(entry.getKey(), entry.getValue().getAsFloat());
            }
        });
        return Map.copyOf(values);
    }

    static boolean booleanValue(JsonObject json, String key, boolean fallback) {
        return json.has(key) ? json.get(key).getAsBoolean() : fallback;
    }

    static List<String> stringList(JsonObject json, String key, List<String> fallback) {
        if (!json.has(key) || !json.get(key).isJsonArray()) return fallback;
        List<String> values = new ArrayList<>();
        json.getAsJsonArray(key).forEach(element -> {
            String value = element.getAsString();
            if (!value.isBlank()) values.add(value);
        });
        return List.copyOf(values);
    }

    static String string(JsonObject json, String key, String fallback) {
        return json.has(key) ? json.get(key).getAsString() : fallback;
    }

    static String stringOrNull(JsonObject json, String key, String fallback) {
        String value = string(json, key, fallback);
        return value == null || value.isBlank() ? null : value;
    }

    static String requiredString(JsonObject json, String key) {
        if (!json.has(key)) throw new IllegalArgumentException("Missing " + key);
        return json.get(key).getAsString();
    }

    static int integer(JsonObject json, String key, int fallback, int min, int max) {
        int value = json.has(key) ? json.get(key).getAsInt() : fallback;
        if (value < min || value > max) throw new IllegalArgumentException(key + " must be between " + min + " and " + max);
        return value;
    }

    static float decimal(JsonObject json, String key, float fallback, float min, float max) {
        float value = json.has(key) ? json.get(key).getAsFloat() : fallback;
        if (value < min || value > max) throw new IllegalArgumentException(key + " must be between " + min + " and " + max);
        return value;
    }

    static Integer packedColorOrNull(JsonObject json, String key) {
        if (!json.has(key) || !json.get(key).isJsonPrimitive()) return null;
        String value = json.get(key).getAsString().trim();
        if (value.startsWith("#")) value = value.substring(1);
        try {
            if (value.length() == 6) return 0xFF000000 | Integer.parseUnsignedInt(value, 16);
            if (value.length() == 8) return (int) Long.parseLong(value, 16);
        } catch (NumberFormatException ignored) {
        }
        throw new IllegalArgumentException(key + " must be #RRGGBB or #AARRGGBB");
    }

    static float[] vector(JsonObject json, String key, float[] fallback) {
        if (!json.has(key)) return fallback;
        JsonElement element = json.get(key);
        if (element.isJsonArray()) {
            var array = element.getAsJsonArray();
            if (array.size() != 3) throw new IllegalArgumentException(key + " must contain exactly 3 numbers");
            return new float[] {array.get(0).getAsFloat(), array.get(1).getAsFloat(), array.get(2).getAsFloat()};
        }
        if (element.isJsonObject()) {
            JsonObject object = element.getAsJsonObject();
            return new float[] {
                    decimal(object, "x", fallback[0], -Float.MAX_VALUE, Float.MAX_VALUE),
                    decimal(object, "y", fallback[1], -Float.MAX_VALUE, Float.MAX_VALUE),
                    decimal(object, "z", fallback[2], -Float.MAX_VALUE, Float.MAX_VALUE)
            };
        }
        throw new IllegalArgumentException(key + " must be either [x, y, z] or {x, y, z}");
    }

}
