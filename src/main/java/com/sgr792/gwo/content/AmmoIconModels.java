package com.sgr792.gwo.content;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.util.Map;
import java.util.TreeMap;

/** Combines per-pack item declarations without copying textures between packs. */
final class AmmoIconModels {
    private AmmoIconModels() {}

    static void collect(JsonObject model, Map<Integer, String> icons) throws IOException {
        if (model == null || !model.has("overrides")) return;
        for (var entry : model.getAsJsonArray("overrides")) {
            var override = entry.getAsJsonObject();
            var predicate = override.getAsJsonObject("predicate");
            if (predicate == null || !predicate.has("custom_model_data")) continue;
            int number = predicate.get("custom_model_data").getAsInt();
            String target = override.get("model").getAsString();
            // Legacy catch-all boundaries do not declare an ammunition icon.
            if (number <= 0 || target.equals("gwo:item/ammo_fallback")) continue;
            String previous = icons.putIfAbsent(number, target);
            if (previous != null && !previous.equals(target))
                throw new IOException("Conflicting ammunition icon number " + number + ": " + previous + " / " + target);
        }
    }

    static JsonObject model(Map<Integer, String> icons) {
        JsonObject result = new JsonObject();
        JsonObject selector = new JsonObject();
        selector.addProperty("type", "minecraft:range_dispatch");
        selector.addProperty("property", "minecraft:custom_model_data");
        selector.add("fallback", itemModel("gwo:item/ammo_fallback"));
        result.add("model", selector);
        TreeMap<Integer, String> thresholds = new TreeMap<>();
        icons.forEach((number, model) -> {
            thresholds.put(number, model);
            if (number < Integer.MAX_VALUE && !icons.containsKey(number + 1))
                thresholds.put(number + 1, "gwo:item/ammo_fallback");
        });
        JsonArray entries = new JsonArray();
        thresholds.forEach((number, model) -> {
            JsonObject entry = new JsonObject();
            entry.addProperty("threshold", number);
            entry.add("model", itemModel(model));
            entries.add(entry);
        });
        selector.add("entries", entries);
        return result;
    }

    private static JsonObject itemModel(String id) {
        JsonObject model = new JsonObject();
        model.addProperty("type", "minecraft:model");
        model.addProperty("model", id);
        return model;
    }
}
