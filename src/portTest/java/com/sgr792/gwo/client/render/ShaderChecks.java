package com.sgr792.gwo.client.render;

import com.mojang.blaze3d.pipeline.GlslCompiler;
import com.mojang.blaze3d.pipeline.ShaderSource;
import com.mojang.renderpearl.api.device.*;
import com.mojang.renderpearl.api.pipeline.ShaderType;
import com.mojang.renderpearl.frontend.shaders.PipelineValidator;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.renderer.ShaderDefines;
import net.minecraft.resources.Identifier;
import org.lwjgl.system.MemoryUtil;

/** Offline compiler profiles. This test creates neither a game window nor a GPU device. */
public final class ShaderChecks implements ShaderSource {
    private final Map<Identifier, CachedIncludeSource> includes = new HashMap<>();

    private static String read(Identifier id, String suffix) {
        String path = "/assets/" + id.getNamespace() + "/shaders/" + suffix;
        try (var stream = ShaderChecks.class.getResourceAsStream(path)) {
            if (stream == null) throw new IllegalArgumentException("Missing shader " + path);
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override public String getShader(Identifier id, ShaderType type) {
        return read(id, id.getPath() + type.getExtension());
    }

    @Override public CachedIncludeSource getInclude(Identifier id) {
        return includes.computeIfAbsent(id, key -> CachedIncludeSource.create(key, read(key, "include/" + key.getPath())));
    }

    @Override public void close() {
        includes.values().forEach(CachedIncludeSource::close);
        includes.clear();
    }

    private static DeviceInfo profile(boolean zeroToOne) {
        return new DeviceInfo("offline", "offline", "offline", zeroToOne, "test", 1.0f,
                new DeviceLimits(1, 256, 4096, 1L << 28, 1, 1, 65536),
                new DeviceFeatures(false, false, zeroToOne, false, false, false, false, false, false),
                Set.of(), new HintsAndWorkarounds(false, false, false, false), DeviceType.OTHER);
    }

    private void verify(GlslCompiler compiler, DeviceInfo device, String path, String variant) throws Exception {
        var id = Identifier.fromNamespaceAndPath("gwo", "core/" + path);
        var defines = variant.isEmpty() ? ShaderDefines.EMPTY : new ShaderDefines(Map.of(), Set.of(variant));
        var stages = path.equals("effect_26") || path.equals("thermal_mask_26") || path.equals("optic_26") || path.equals("entity_cutout_bone_ubo_26")
                ? new ShaderType[] {ShaderType.VERTEX, ShaderType.FRAGMENT}
                : new ShaderType[] {ShaderType.FRAGMENT};
        for (var type : stages) {
            var bytecode = compiler.compileToSpv(id.toString(), getShader(id, type), type, defines, this, device);
            try {
                PipelineValidator.validateSPIRV(id.toString(), bytecode, type);
                System.out.printf("PASS %s %s %s zeroToOne=%s %d bytes%n",
                        id, type, variant, device.isZZeroToOne(), bytecode.remaining());
            } finally {
                MemoryUtil.memFree(bytecode);
            }
        }
    }

    public static void main(String[] args) throws Exception {
        try (var source = new ShaderChecks(); var compiler = new GlslCompiler()) {
            for (boolean zeroToOne : new boolean[] {true, false}) {
                var device = profile(zeroToOne);
                for (String variant : new String[] {"COLOR_ONLY", "", "LIGHTMAPPED"})
                    source.verify(compiler, device, "effect_26", variant);
                source.verify(compiler, device, "entity_cutout_bone_ubo_26", "");
                source.verify(compiler, device, "entity_cutout_bone_ubo_26", "WEIGHTED");
                source.verify(compiler, device, "entity_cutout_bone_ubo_26", "GWO_EMISSION_TARGET");
                source.verify(compiler, device, "thermal_mask_26", "");
                source.verify(compiler, device, "thermal_lens_26", "");
                source.verify(compiler, device, "optic_26", "");
                source.verify(compiler, device, "optic_26", "GWO_MASK");
                for (String shader : new String[] {"hud_weapon_silhouette_26", "iris_gun_post_26",
                        "flashlight_26", "muzzle_flash_env_26"}) source.verify(compiler, device, shader, "");
            }
        }
    }
}
