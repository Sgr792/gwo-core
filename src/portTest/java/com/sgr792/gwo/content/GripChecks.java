package com.sgr792.gwo.content;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import static com.sgr792.gwo.client.render.PortChecks.check;

public final class GripChecks {
    private static JsonObject rig() {
        return JsonParser.parseString("""
                {
                  "coordinate_system":"blender_gun",
                  "skeleton":{"root_bone":"tag_thirdperson_anchor"},
                  "first_person":{"use_camera_transform":true},
                  "third_person_pose":{"enabled":true,"shoot_hold_ticks":29}
                }
                """).getAsJsonObject();
    }

    private static GunDefinition.ThirdPersonPoseSettings parse(JsonObject pack) {
        return GunDisplayDefinitionParser.parse(pack, GunVisualDefinitionParser.skeletonSettings(pack)).thirdPerson();
    }

    public static void run() {
        var json = rig();
        var pose = parse(json);
        check(pose.enabled() && pose.shootHoldTicks() == 29 && json.equals(rig()), "grip keeps authored timing and input");
        check(pose.rightArm().raisedRotation()[0] == -90 && pose.leftArm().raisedRotation()[1] > 0,
                "anchor grip raises both arms");
        check(pose.gun().raised().rotation()[1] == -90 && Math.abs(pose.gun().lowered().scale() * 0.45F - 1) < 1e-6F,
                "grip preserves authored model scale and facing");
        for (var key : new String[]{"right_arm", "left_arm", "gun"}) {
            json = rig();
            json.getAsJsonObject("third_person_pose").add(key, new JsonObject());
            check(parse(json).gun().raised().scale() == 1, "retain partial pose " + key);
        }
        json = rig();
        json.getAsJsonObject("third_person_pose").add("gun", JsonParser.parseString("""
                {"raised":{"rotation":[5,10,0],"scale":1.3}}
                """));
        check(parse(json).gun().raised().rotation()[1] == 10 && parse(json).gun().raised().scale() == 1.3F,
                "authored rotation and scale retained");
        json = rig();
        json.getAsJsonObject("third_person_pose").addProperty("enabled", false);
        check(!parse(json).enabled() && parse(json).gun().raised().scale() == 1, "disabled grip retained");
        for (var key : new String[]{"skeleton", "third_person_pose", "first_person"}) {
            json = rig();
            json.remove(key);
            check(parse(json).gun().raised().scale() == 1, "no implicit pose without " + key);
        }
        json = rig();
        json.addProperty("weapon_type", "melee");
        check(parse(json).gun().raised().scale() == 1, "melee unchanged");
        json = rig();
        json.addProperty("coordinate_system", "blender");
        check(parse(json).gun().raised().scale() == 1, "generic Blender coordinates unchanged");
    }
}
