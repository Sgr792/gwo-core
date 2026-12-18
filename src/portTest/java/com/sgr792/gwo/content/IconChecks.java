package com.sgr792.gwo.content;

import static com.sgr792.gwo.client.render.PortChecks.check;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.List;

public final class IconChecks {
    public static void run() throws IOException {
        var icons = new HashMap<Integer, String>();
        JsonObject upstream = JsonParser.parseString("""
                {"overrides":[
                  {"predicate":{"custom_model_data":7},"model":"a:item/icon"},
                  {"predicate":{"custom_model_data":2},"model":"b:item/icon"},
                  {"predicate":{"custom_model_data":3},"model":"b:item/next"},
                  {"predicate":{"custom_model_data":4},"model":"gwo:item/ammo_fallback"}
                ]}
                """).getAsJsonObject();
        AmmoIconModels.collect(upstream, icons);
        AmmoIconModels.collect(upstream, icons);
        check(icons.size() == 3, "duplicate pack declarations and legacy boundary");
        var dispatch = AmmoIconModels.model(icons).getAsJsonObject("model");
        check(dispatch.get("type").getAsString().equals("minecraft:range_dispatch"), "26.4 item definition");
        check(dispatch.get("property").getAsString().equals("minecraft:custom_model_data"), "custom model data");
        var entries = dispatch.getAsJsonArray("entries");
        var numbers = List.of(2, 3, 4, 7, 8);
        check(entries.size() == numbers.size(), "fallback boundaries");
        for (int i = 0; i < entries.size(); i++) {
            var entry = entries.get(i).getAsJsonObject();
            int number = entry.get("threshold").getAsInt();
            check(number == numbers.get(i) && entry.getAsJsonObject("model").get("model").getAsString()
                    .equals(icons.getOrDefault(number, "gwo:item/ammo_fallback")), "boundary " + number);
        }
        check(AmmoIconModels.model(Map.of()).getAsJsonObject("model").has("fallback"), "empty content pack");
        try {
            AmmoIconModels.collect(upstream, new HashMap<>(Map.of(7, "other:item/duplicate")));
            throw new AssertionError("collision silently accepted");
        } catch (IOException expected) {
            check(expected.getMessage().contains("7"), "conflicting pack id");
        }
    }
}
