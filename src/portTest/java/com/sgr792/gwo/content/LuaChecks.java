package com.sgr792.gwo.content;

import com.google.gson.JsonObject;
import com.sgr792.gwo.animation.lua.LuaAnimationProgram;
import java.util.Map;
import org.luaj.vm2.LuaValue;
import static com.sgr792.gwo.client.render.PortChecks.check;

/** Exercise a pack-local animation script through the same expansion and parser as an external pack. */
public final class LuaChecks {
    private static final Map<String, String> FILES = Map.of(
            "assets/fixture/scripts/aim.lua", "return {enter='ads_up', loop='ads_hold', exit='ads_down'}",
            "assets/fixture/scripts/rifle.lua", """
                local ads = require('fixture:aim')
                return {
                  config = {animation_machine={version=2}, paired_aim_actions={idle=ads.loop}},
                  phase = function(action, phase, fallback)
                    if action=='aim' then return ads[phase] or fallback end
                    return fallback
                  end,
                  select = function(action, fallback, ctx)
                    return {state=ctx.aiming=='true' and 'fire_ads' or fallback}
                  end,
                  plan = function(action, state, ctx, duration)
                    local ms = duration(state)
                    return {duration_ms=ms, steps={{state=state,time_ms=0,duration_ms=ms}}, events={}}
                  end,
                  interrupt = function(ctx) return {decision=ctx.phase=='exit' and 'allow' or 'queue'} end,
                  sample = function(kind, ammo, capacity, length, fps) return length * ammo/capacity end
                }
                """);

    private static JsonObject pack() {
        var json = new JsonObject();
        json.addProperty("state_machine", "fixture:rifle");
        return json;
    }

    public static void run() {
        var json = pack();
        LuaAnimationContent.expand(json, FILES::get);
        check(json.getAsJsonObject("_lua_sources").size() == 2, "pack retains both Lua sources");
        var parsed = GunAnimationMachineParser.parse(json);
        check("ads_hold".equals(parsed.pairedAimActions().get("idle")), "imported Lua configuration");
        var machine = parsed.machine();
        check(machine.phaseState("aim", "enter", "idle").equals("ads_up")
                && machine.phaseState("aim", "exit", "idle").equals("ads_down")
                && machine.phaseState("sprint", "enter", "start").equals("start"), "Lua phase routing");
        var script = machine.script();
        var fire = LuaValue.valueOf("fire");
        var context = LuaAnimationProgram.values(Map.of("aiming", "true", "phase", "exit"));
        var selected = script.call("select", fire, fire, context).get("state");
        check(selected.checkjstring().equals("fire_ads"), "Lua selection observes ADS");
        var plan = script.call("plan", fire, selected, context, new org.luaj.vm2.lib.OneArgFunction() {
            @Override public LuaValue call(LuaValue state) {
                return LuaValue.valueOf(state.checkjstring().equals("fire_ads") ? 75 : 100);
            }
        });
        check(plan.get("duration_ms").checkint() == 75 && plan.get("steps").get(1).get("state").equals(selected),
                "Lua timeline uses selected clip duration");
        check(script.call("interrupt", context).get("decision").checkjstring().equals("allow"), "Lua interrupt policy");
        check(script.call("sample", LuaValue.valueOf("ammo"), LuaValue.valueOf(2), LuaValue.valueOf(8),
                LuaValue.valueOf(1), LuaValue.valueOf(30)).checkdouble() == .25, "Lua ammo clip sample");
        json = pack();
        json.add("animation_machine", new JsonObject());
        try {
            LuaAnimationContent.expand(json, FILES::get);
            throw new AssertionError("Duplicate animation authority accepted");
        } catch (IllegalArgumentException expected) {
            check(expected.getMessage().contains("Duplicate Java/JSON and Lua"), "reject duplicate animation authority");
        }
    }
}
