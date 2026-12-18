package com.sgr792.gwo.client.render.gpu;

import java.io.IOException;
import java.nio.ByteBuffer;
import net.minecraft.client.Minecraft;
import org.joml.Vector4f;
import java.nio.charset.StandardCharsets;

/** One shader implementation shared by vanilla and the Iris injected material pass. */
public final class AnimatedSurfaceShader {
    private AnimatedSurfaceShader() {}
    private static final class Source {
        static final String TEXT = read();
        private static String read() {
            try (var in = AnimatedSurfaceShader.class.getResourceAsStream("/assets/gwo/shaders/include/animated_surface.glsl")) {
                if (in == null) throw new IllegalStateException("Missing animated surface shader");
                return new String(in.readAllBytes(), StandardCharsets.UTF_8);
            } catch (IOException e) { throw new IllegalStateException(e); }
        }
    }
    public static String source() { return Source.TEXT; }

    public static float phase(double seconds, float speed) {
        if (!Double.isFinite(seconds) || !Float.isFinite(speed)) return 0;
        double cycles = seconds * speed;
        return (float)(cycles - Math.floor(cycles));
    }

    static void upload(ByteBuffer b, GltfRenderMaterial material) {
        var effect = material.animatedSurface();
        if (effect == null) return;
        Minecraft mc = Minecraft.getInstance();
        double seconds = mc.level == null ? 0 : (mc.level.getGameTime()
                + (double) mc.getDeltaTracker().getGameTimeDeltaPartialTick(false)) / 20.0;
        var s = effect.screen();
        var e = effect.energy();
        b.putInt(0, effect.mode());
        new Vector4f(phase(seconds, s.flowSpeed()),
                phase(seconds, e.scanSpeed()),
                phase(seconds, e.sparkleSpeed()), effect.parallax()).get(16, b);
        new Vector4f(s.tiling0(), s.tiling1(), s.tiling2(), effect.strength()).get(32, b);
        new Vector4f(e.sparkleTiling(), e.sparkleHeight(), e.sparkleStrength(), e.scanWidth()).get(48, b);
        new Vector4f(e.patternIntensity(), e.lineIntensity(), e.patternPower(), e.linePower()).get(64, b);
        new Vector4f(e.energyWidth(), e.hardness(), 0, 0).get(80, b);
        new Vector4f(e.red(), e.green(), e.blue(), 1).get(96, b);
    }
}
