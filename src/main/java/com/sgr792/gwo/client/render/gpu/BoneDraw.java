package com.sgr792.gwo.client.render.gpu;

import com.mojang.blaze3d.systems.RenderSystem;
import com.sgr792.gwo.client.render.scope.ScopeStencilRenderer;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.sgr792.gwo.client.camera.GunWeaponStatus;
import com.sgr792.gwo.client.render.direct.CompiledWeaponScene.RasterStateKey;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderPassLayouts;
import net.minecraft.client.renderer.texture.TextureHandle;
import net.minecraft.resources.Identifier;
import org.joml.Matrix4fc;
import com.mojang.blaze3d.pipeline.RenderPipeline;

/** Prepare resources before entering a render pass. TextureManager may issue uploads on first use. */
final class BoneDraw {
    private static final Identifier WHITE = Identifier.withDefaultNamespace("textures/misc/white.png");
    private static final String[] SAMPLERS = {"Sampler0", "Sampler1", "Sampler2", "Sampler3",
            "Sampler4", "Sampler5", "Sampler6", "GwoSurfaceMask", "GwoSurfaceLayer1", "GwoSurfaceLayer2"};
    private TextureHandle[] textures;
    private GltfRenderMaterial material;
    private GpuBufferSlice surface;

    private void resolve(GltfRenderMaterial next) {
        if (material == next) return;
        var manager = Minecraft.getInstance().getTextureManager();
        textures = new TextureHandle[SAMPLERS.length];
        var effect = next.animatedSurface();
        for (int i = 0; i < SAMPLERS.length; i++) {
            if (i == 2) continue;
            Identifier id = switch (i) {
                case 7 -> effect == null ? WHITE : effect.mask();
                case 8 -> effect == null ? WHITE : effect.layer1();
                case 9 -> effect == null ? WHITE : effect.layer2();
                default -> next.textureOrDefault(i, WHITE);
            };
            textures[i] = i == 0 && com.sgr792.gwo.compat.IrisCompat.isShaderPackInUse()
                    ? PbrTextureBinder.bindTrackedMaterial(next, WHITE) : manager.getTexture(id);
        }
        surface = null;
        material = next;
    }

    record Prepared(RenderPipeline pipeline, GpuBufferSlice transforms, GpuBufferSlice draw,
                    GpuBufferSlice params, GpuBufferSlice surface, GpuBufferSlice palette,
                    TextureHandle[] textures, GpuTextureView lens, GpuTextureView light, GpuBuffer vertices, GpuBuffer skin) {
        void bind(RenderPass pass) {
            pass.setPipeline(RenderSystem.getCompiledPipeline(pipeline, pass.activeSubpass()));
            RenderSystem.bindDefaultUniforms(pass);
            pass.setUniform("DynamicTransforms", transforms);
            pass.setUniform("GwoDraw", draw);
            pass.setUniform("GwoMaterial", params);
            pass.setUniform("GwoSurface", surface);
            // Only these pipelines declare the palette. Iris world and ordinary hand draws
            // share their programs across entities and cannot supply a GWO skeleton.
            pass.setUniform("GwoBoneUBO", palette);
            for (int i = 0; i < textures.length; i++) {
                if (i != 2) pass.setUniform(SAMPLERS[i], textures[i].textureView(), textures[i].sampler());
            }
            pass.setUniform("GwoLens", lens == null ? textures[0].textureView() : lens,
                    RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
            pass.setUniform("Sampler2", light, RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
            pass.setVertexBuffer(0, vertices.slice());
            if (skin != null) pass.setVertexBuffer(1, skin.slice());
        }
    }

    Prepared prepare(RasterStateKey raster, GpuBuffer vertices, GpuBuffer skin, GpuBufferSlice palette,
                     Matrix4fc root, int base, boolean instances, GltfRenderMaterial next, float alpha,
                     boolean optical, boolean environmentOnly, boolean cameraSpace, GpuTextureView light, GpuTextureView lens, int clip) {
        return prepare(raster, vertices, skin, palette, root, base, instances, next, alpha, optical,
                environmentOnly, cameraSpace, light, lens, clip, false);
    }

    private Prepared prepare(RasterStateKey raster, GpuBuffer vertices, GpuBuffer skin, GpuBufferSlice palette,
                     Matrix4fc root, int base, boolean instances, GltfRenderMaterial next, float alpha,
                     boolean optical, boolean environmentOnly, boolean cameraSpace, GpuTextureView light, GpuTextureView lens, int clip, boolean emission) {
        resolve(next);
        var mode = skin == null
                ? (raster.transparent() ? BonePipeline.RIGID_GLASS : BonePipeline.RIGID)
                : (raster.transparent() ? BonePipeline.WEIGHTED_GLASS : BonePipeline.WEIGHTED);
        var pipeline = mode.select(raster.depthWrite(), raster.depthTest(), raster.doubleSided(), emission);
        var device = RenderSystem.getDevice();
        var encoder = device.createCommandEncoder();
        var transforms = RenderSystem.getDynamicUniforms().writeTransform(
                cameraSpace ? new org.joml.Matrix4f() : RenderSystem.getModelViewMatrixCopy());
        var draw = BoneUniforms.write(device, encoder, BoneUniforms.DRAW_BYTES, b -> {
            var status = GunWeaponStatus.INSTANCE;
            var pos = status.muzzleFlashPosition();
            BoneUniforms.draw(b, root, base, instances, mode.weighted,
                    pos == null ? 0 : pos.x, pos == null ? 0 : pos.y, pos == null ? 0 : pos.z,
                    pos == null ? 0 : status.muzzleFlashIntensity(), status.muzzleFlashRadius());
        });
        var params = BoneUniforms.write(device, encoder, BoneUniforms.MATERIAL_BYTES, b -> {
            GltfMaterialUniformUploader.upload(b, next, alpha, optical, environmentOnly);
            b.putInt(56, clip);
        });
        if (surface == null) surface = BoneUniforms.write(device, encoder, BoneUniforms.SURFACE_BYTES,
                b -> AnimatedSurfaceShader.upload(b, next));
        return new Prepared(pipeline, transforms, draw, params, surface, palette, textures, lens, light, vertices, skin);
    }

    RenderPass begin(GpuTextureView color, GpuTextureView depth, RasterStateKey raster,
                     GpuBuffer vertices, GpuBuffer skin, GpuBuffer palette, Matrix4fc root,
                     int base, boolean instances, GltfRenderMaterial next, float alpha,
                     boolean optical, boolean environmentOnly) {
        boolean emission = com.sgr792.gwo.compat.IrisCompat.isShaderPackInUse()
                && !com.sgr792.gwo.compat.IrisCompat.isRenderingShadowPass();
        var prepared = prepare(raster, vertices, skin, palette.slice(), root, base, instances, next, alpha,
                optical, environmentOnly, true, Minecraft.getInstance().gameRenderer.lightmap(),
                ScopeStencilRenderer.currentMask(), ScopeStencilRenderer.mode(), emission);
        var encoder = RenderSystem.getDevice().createCommandEncoder();
        var pass = emission
                ? encoder.createRenderPass(() -> "GWO mesh + emission", BonePipeline.EMISSION, color,
                        com.sgr792.gwo.client.render.IrisExtendRT.acquire(), depth)
                : encoder.createRenderPass(() -> "GWO mesh", RenderPassLayouts.COLOR_DEPTH, color, depth);
        try {
            prepared.bind(pass);
            return pass;
        } catch (RuntimeException | Error failure) {
            pass.close();
            throw failure;
        }
    }
}
