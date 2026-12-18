package com.sgr792.gwo.client.render;

import com.mojang.blaze3d.pipeline.PipelineBuilder;
import com.mojang.renderpearl.api.device.GpuDebugOptions;
import com.mojang.renderpearl.backend.vulkan.VulkanBackend;
import com.sgr792.gwo.client.render.fx.PostPipeline;
import net.minecraft.client.renderer.RenderPassLayouts;
import org.lwjgl.sdl.SDLError;
import org.lwjgl.sdl.SDLInit;

/** Explicit opt-in native device check. No game or mod classes are bootstrapped. */
public final class VulkanChecks {
    public static void main(String[] args) throws Exception {
        if (!SDLInit.SDL_Init(SDLInit.SDL_INIT_VIDEO)) throw new IllegalStateException(SDLError.SDL_GetError());
        com.mojang.renderpearl.api.device.GpuBackend backend = args.length == 1 && args[0].equals("opengl")
                ? new com.mojang.renderpearl.backend.opengl.GlBackend() : new VulkanBackend();
        try {
            backend.loadLibrary();
            var device = backend.createDevice("GWO port pipeline checks", 1,
                    new GpuDebugOptions(0, false, false, false, false, true));
            try (var source = new ShaderChecks(); var builder = new PipelineBuilder(device)) {
                System.out.println("RenderPearl " + device.getDeviceInfo().backendName()
                        + " " + device.getDeviceInfo().name());
                for (var pass : EffectPass.values()) {
                    var compiled = builder.compilePipeline(pass.pipeline, RenderPassLayouts.COLOR_DEPTH.subpass(0),
                            source).finishCompile();
                    if (compiled == null) throw new AssertionError("Pipeline failed " + pass);
                    compiled.close();
                    System.out.println("PASS " + backend.getName() + " pipeline " + pass);
                }
                for (var optic : com.sgr792.gwo.client.render.scope.OpticPipeline.values()) {
                    try (var compiled = builder.compilePipeline(optic.pipeline, RenderPassLayouts.COLOR_ONLY.subpass(0),
                            source).finishCompile()) {
                        if (compiled == null) throw new AssertionError("Optic pipeline failed " + optic);
                        System.out.println("PASS " + backend.getName() + " pipeline " + optic.pipeline.getLocation());
                    }
                }
                OpticProbe.verify(device, builder, source);
                for (var post : PostPipeline.values()) {
                    try (var compiled = builder.compilePipeline(post.pipeline, RenderPassLayouts.COLOR_ONLY.subpass(0),
                            source).finishCompile()) {
                        if (compiled == null) throw new AssertionError("Post pipeline failed " + post);
                        if (post == PostPipeline.THERMAL) ThermalProbe.verify(device, compiled);
                        System.out.println("PASS " + backend.getName() + " pipeline " + post.pipeline.getLocation());
                    }
                }
                for (var pass : com.sgr792.gwo.client.render.gpu.BonePipeline.values()) {
                    for (int mask = 0; mask < 16; ++mask) {
                        var variant = pass.select((mask & 1) != 0, (mask & 2) != 0, (mask & 4) != 0, (mask & 8) != 0);
                        try (var compiled = builder.compilePipeline(variant,
                                (mask < 8 ? RenderPassLayouts.COLOR_DEPTH :
                                        com.sgr792.gwo.client.render.gpu.BonePipeline.EMISSION).subpass(0), source).finishCompile()) {
                            if (compiled == null) throw new AssertionError("Pipeline failed " + variant.getLocation());
                            System.out.println("PASS " + backend.getName() + " pipeline " + variant.getLocation());
                            if (variant == pass.pipeline) SkinProbe.verify(device, compiled, pass);
                        }
                    }
                }
            } finally {
                device.close();
            }
        } finally {
            backend.unloadLibrary();
            SDLInit.SDL_Quit();
        }
    }
}
