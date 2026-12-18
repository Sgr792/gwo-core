package com.sgr792.gwo.client.render;

import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline;
import com.mojang.renderpearl.api.textures.AddressMode;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTexture;
import java.util.Optional;
import java.util.OptionalDouble;
import net.minecraft.client.renderer.RenderPassLayouts;
import org.joml.Vector4f;
import org.lwjgl.system.MemoryStack;

/** Read the real thermal composite for five independent pixels, including reversed depth. */
final class ThermalProbe {
    private static final int WIDTH = 5;

    private static GpuTexture input(GpuDevice device) {
        return device.createTexture("GWO thermal input", GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_COPY_DST,
                GpuFormat.RGBA8_UNORM, WIDTH, 1, 1, 1);
    }

    static void verify(GpuDevice device, CompiledRenderPipeline pipeline) {
        try (var stack = MemoryStack.stackPush();
             var scene = input(device); var sceneView = device.createTextureView(scene);
             var worldDepth = input(device); var depthView = device.createTextureView(worldDepth);
             var body = input(device); var bodyView = device.createTextureView(body);
             var heatDepth = input(device); var heatView = device.createTextureView(heatDepth);
             var hand = input(device); var handView = device.createTextureView(hand);
             var lens = input(device); var lensView = device.createTextureView(lens);
             var target = device.createTexture("GWO thermal probe",
                     GpuTexture.USAGE_RENDER_ATTACHMENT | GpuTexture.USAGE_COPY_SRC, GpuFormat.RGBA8_UNORM, WIDTH, 1, 1, 1);
             var output = device.createTextureView(target);
             var sampler = device.createSampler(AddressMode.CLAMP_TO_EDGE, AddressMode.CLAMP_TO_EDGE,
                     FilterMode.NEAREST, FilterMode.NEAREST, 1, OptionalDouble.empty());
             var params = SkinProbe.upload(device, GpuBuffer.USAGE_UNIFORM, 32, b -> {
                 new Vector4f(WIDTH, 1, 0, 0).get(0, b);
                 new Vector4f(1).get(16, b);
             });
             var result = device.createBuffer(() -> "GWO thermal output",
                     GpuBuffer.USAGE_COPY_DST | GpuBuffer.USAGE_MAP_READ, WIDTH * 4)) {
            var commands = device.createCommandEncoder();
            // Black world, coincident depths, opaque white heat. Vary one condition per column.
            var black = stack.calloc(WIDTH * 4);
            var depth = stack.calloc(WIDTH * 4);
            var heat = stack.calloc(WIDTH * 4);
            var behind = stack.calloc(WIDTH * 4);
            var after = stack.calloc(WIDTH * 4);
            var aperture = stack.calloc(WIDTH * 4);
            for (int i = 0; i < WIDTH; i++) {
                depth.put(4 * i, (byte) 128);
                heat.putInt(4 * i, -1);
                behind.put(4 * i, (byte) 128);
                aperture.put(4 * i, (byte) 255);
            }
            behind.put(4, (byte) 96);       // Column 1 behind an opaque wall.
            heat.put(2 * 4 + 3, (byte) 0);   // Column 2 has no entity.
            after.put(3 * 4, (byte) 64);     // Column 3 occluded by the weapon.
            aperture.put(4 * 4, (byte) 0);   // Column 4 outside the lens.
            commands.writeToTexture(scene, black, 0, 0, 0, 0, WIDTH, 1);
            commands.writeToTexture(worldDepth, depth, 0, 0, 0, 0, WIDTH, 1);
            commands.writeToTexture(body, heat, 0, 0, 0, 0, WIDTH, 1);
            commands.writeToTexture(heatDepth, behind, 0, 0, 0, 0, WIDTH, 1);
            commands.writeToTexture(hand, after, 0, 0, 0, 0, WIDTH, 1);
            commands.writeToTexture(lens, aperture, 0, 0, 0, 0, WIDTH, 1);
            try (var pass = commands.createRenderPass(() -> "GWO thermal", RenderPassLayouts.COLOR_ONLY,
                    output, Optional.of(new Vector4f(0.0F)))) {
                pass.setPipeline(pipeline);
                pass.setUniform("GwoThermal", params);
                pass.setUniform("Sampler0", sceneView, sampler);
                pass.setUniform("Sampler1", depthView, sampler);
                pass.setUniform("Sampler2", bodyView, sampler);
                pass.setUniform("Sampler3", heatView, sampler);
                pass.setUniform("Sampler4", sceneView, sampler);
                pass.setUniform("Sampler5", handView, sampler);
                pass.setUniform("GwoLens", lensView, sampler);
                pass.draw(3, 1, 0, 0);
            }
            commands.copyTextureToBuffer(target, result, 0, 0);
            try (var fence = commands.createFence()) {
                commands.submit();
                if (!fence.awaitCompletion(10_000_000_000L)) throw new AssertionError("Thermal timeout");
            }
            try (var pixels = result.map(true, false)) {
                int[] expected = {255, 26, 26, 0, 0};
                for (int i = 0; i < WIDTH; i++) {
                    int value = pixels.data().get(4 * i) & 255;
                    if (Math.abs(value - expected[i]) > 1)
                        throw new AssertionError("Thermal column " + i + " expected " + expected[i] + " got " + value);
                }
            }
            System.out.println("PASS thermal visible, wall, empty, weapon, outside");
        }
    }
}
