package com.sgr792.gwo.content;

import static com.sgr792.gwo.client.render.PortChecks.check;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

public final class AimRoutingChecks {
    static JsonObject pack() {
        return JsonParser.parseString("""
                {
                  "aim_reference":{"enabled":false},
                  "animation_controller":{"channels":{
                    "ads_up":{"fade_in":0.045,"fade_out":0.055},
                    "ads_hold":{"loop":true},
                    "ads_down":{"fade_in":0.045,"fade_out":0.055},
                    "reload":{"fade_out":0.12}
                  }},
                  "animation_machine":{"actions":{"aim":{"type":"continuous",
                    "phase_states":{"enter":"ads_up","loop":"ads_hold","exit":"ads_down"}}}},
                  "paired_aim_actions":{"idle":"ads_hold"},
                  "pose_graph":{"layers":{"action":{"priority":100},"sprint":{"priority":80}}}
                }
                """).getAsJsonObject();
    }

    public static void run() {
        var original = pack();
        var parsed = GunAnimationDefinitionParser.parse(original, 30);
        var aim = parsed.poseGraph().layers().get("aim_transition");
        check(aim.enabled() && aim.channels().equals(java.util.List.of("aim_transition")), "ADS route");
        check(aim.priority() > 80 && aim.priority() < 100, "ADS below hand action");
        var up = parsed.controller().channel("ads_up");
        var down = parsed.controller().channel("ads_down");
        check(up.keepLastFrame() && up.fadeOut() == 0 && up.fadeIn() == 0.045F, "ADS keeps raised endpoint");
        check(!down.keepLastFrame() && down.fadeIn() == 0 && down.fadeOut() == 0.055F, "ADS releases to idle");
        check(parsed.controller().channel("reload").fadeOut() == 0.12F, "reload timing preserved");
        check(original.equals(pack()), "source JSON unchanged");

        for (String layer : new String[]{"\"aim_transition\":{\"enabled\":false}",
                "\"custom\":{\"channels\":[\"aim_transition\"]}", "\"custom\":{\"channel\":\"aim_transition\"}"}) {
            var json = pack();
            json.add("pose_graph", JsonParser.parseString("{\"layers\":{" + layer + "}}"));
            var result = GunAnimationDefinitionParser.parse(json, 30);
            check(result.poseGraph().layers().size() == 1 && result.controller().channel("ads_up").fadeOut() == 0.055F,
                    "explicit ADS mapping preserved " + layer);
        }
        for (String key : new String[]{"aim_reference","animation_machine","paired_aim_actions","animation_controller"}) {
            var json = pack();
            json.remove(key);
            check(!GunAnimationDefinitionParser.parse(json, 30).poseGraph().layers().containsKey("aim_transition"),
                    "no inferred ADS without " + key);
        }
        var json = pack();
        json.getAsJsonObject("aim_reference").addProperty("enabled", true);
        check(!GunAnimationDefinitionParser.parse(json, 30).poseGraph().layers().containsKey("aim_transition"),
                "authored marker calibration preserved");
    }
}
