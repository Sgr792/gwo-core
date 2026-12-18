package com.sgr792.gwo.content;

import com.google.gson.JsonObject;
import java.util.List;
import net.minecraft.resources.Identifier;
import static com.sgr792.gwo.content.GunJsonValues.*;

/** Opt-in GPU material effects. The formulas are GWO adaptations, not Unreal material graphs. */
public record AnimatedSurfaceSettings(int mode, Identifier mask, Identifier layer1,
                                      Identifier layer2, float strength, float parallax,
                                      Screen screen, Energy energy) {
    public record Screen(float flowSpeed, float tiling0, float tiling1, float tiling2) {}
    public record Energy(float scanSpeed, float scanWidth, float sparkleSpeed, float sparkleTiling,
                         float sparkleHeight, float sparkleStrength, float patternIntensity,
                         float lineIntensity, float patternPower, float linePower,
                         float energyWidth, float hardness, float red, float green, float blue) {}

    public List<Identifier> textures() { return List.of(mask, layer1, layer2); }

    public static AnimatedSurfaceSettings parse(JsonObject parent) {
        if (!parent.has("animated_surface")) return null;
        JsonObject j = object(parent, "animated_surface");
        String type = requiredString(j, "type");
        int mode = switch (type) {
            case "digital_screen" -> 1;
            case "energy_surface" -> 2;
            case "masked_flow" -> 3;
            case "starfield" -> 4;
            default -> throw new IllegalArgumentException("Unknown animated_surface type: " + type);
        };
        Identifier mask = resource(j, "mask"), layer1 = resource(j, "layer1"), layer2 = resource(j, "layer2");
        if (mask == null || layer1 == null)
            throw new IllegalArgumentException(type + " requires mask and layer1");
        if ((mode == 2 || mode == 4) && layer2 == null)
            throw new IllegalArgumentException(type + " requires layer2");
        if (layer2 == null) layer2 = layer1;
        float[] color = vector(j, "energy_color", new float[]{0.231102F, 0.953548F, 1F});
        for (float c : color) if (!Float.isFinite(c) || c < 0 || c > 16)
            throw new IllegalArgumentException("Invalid animated_surface energy_color");
        return new AnimatedSurfaceSettings(mode, mask, layer1, layer2,
                value(j, "strength", mode == 1 ? 2 : 3, 0, 16),
                value(j, "parallax", 0.015F, 0, 0.05F),
                new Screen(value(j, "flow_speed", -0.5F, -4, 4),
                        value(j, "layer0_tiling", 1, 0.01F, 32),
                        value(j, "layer1_tiling", 0.1F, 0.02F, 32),
                        value(j, "layer2_tiling", 0.2F, 0.02F, 32)),
                new Energy(value(j, "scan_speed", 0.1F, -4, 4), value(j, "scan_width", 0.08F, 0.001F, 1),
                        value(j, "sparkle_speed", 0.05F, -4, 4), value(j, "sparkle_tiling", 1, 0.01F, 32),
                        value(j, "sparkle_height", 3, 0, 8), value(j, "sparkle_strength", 3, 0, 16),
                        value(j, "pattern_intensity", 3, 0, 16), value(j, "line_intensity", 0, 0, 16),
                        value(j, "pattern_power", 4, 0.01F, 16), value(j, "line_power", 6, 0.01F, 16),
                        value(j, "energy_width", 0.01F, 0.001F, 1), value(j, "energy_hardness", 0.001F, 0.0001F, 1),
                        color[0], color[1], color[2]));
    }

    private static float value(JsonObject j, String key, float fallback, float min, float max) {
        float v = decimal(j, key, fallback, min, max);
        if (!Float.isFinite(v)) throw new IllegalArgumentException("Non-finite animated_surface " + key);
        return v;
    }
}
