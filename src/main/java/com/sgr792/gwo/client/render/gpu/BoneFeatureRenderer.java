package com.sgr792.gwo.client.render.gpu;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.sgr792.gwo.client.render.GwoGeometryBatch;
import com.sgr792.gwo.client.render.direct.CompiledWeaponScene.RasterStateKey;
import java.util.List;
import net.minecraft.client.renderer.feature.FeatureFrameContext;
import net.minecraft.client.renderer.feature.FeatureRenderer;
import net.minecraft.client.renderer.feature.FeatureRendererType;
import net.minecraft.client.renderer.feature.submit.SubmitNode;
import net.minecraft.client.renderer.oit.OitStage;
import net.neoforged.neoforge.client.event.RegisterFeatureRenderersEvent;

/** Poses belong to a submission. Never overwrite the palette for a second instance of the same mesh. */
public final class BoneFeatureRenderer implements FeatureRenderer<BoneFeatureRenderer.Node> {
    private static final FeatureRendererType<Node> TYPE = FeatureRendererType.create("gwo_glTF");

    public static void register(RegisterFeatureRenderersEvent event) {
        event.register(TYPE, new BoneFeatureRenderer());
    }

    static void submit(GpuBuffer vertices, GpuBuffer skin, float[] pose, int[] ranges,
                       GltfRenderMaterial material, boolean optical) {
        var batch = GwoGeometryBatch.active();
        if (batch == null) throw new IllegalStateException("Missing GWO model extraction scope");
        if (ranges.length == 0) return;
        VertexBufferLayout.validate(vertices, skin, ranges);
        if (pose.length == 0 || pose.length > 256 * 32 || pose.length % 32 != 0)
            throw new IllegalArgumentException("Invalid GWO bone data");
        var node = new Node(vertices, skin, pose, ranges, material, optical, batch.cameraSpace());
        batch.submitSpecial(node, TransparencyPolicy.isTransparent(material));
    }

    static final class Node implements SubmitNode {
        final GpuBuffer vertices, skin;
        final float[] pose;
        final int[] ranges;
        final GltfRenderMaterial material;
        final boolean optical, cameraSpace;
        final com.mojang.renderpearl.api.textures.GpuTextureView lens;
        final int clip;
        BoneDraw.Prepared prepared;

        Node(GpuBuffer vertices, GpuBuffer skin, float[] pose, int[] ranges, GltfRenderMaterial material,
             boolean optical, boolean cameraSpace) {
            this.vertices = vertices;
            this.skin = skin;
            this.pose = pose;
            this.ranges = ranges;
            this.material = material;
            this.optical = optical;
            this.cameraSpace = cameraSpace;
            lens = cameraSpace ? com.sgr792.gwo.client.render.scope.ScopeStencilRenderer.currentMask() : null;
            clip = cameraSpace ? com.sgr792.gwo.client.render.scope.ScopeStencilRenderer.mode() : 0;
        }

        @Override public FeatureRendererType<Node> featureType() { return TYPE; }
    }

    @Override public void prepareGroup(FeatureFrameContext context, List<Node> nodes, boolean ordered) {
        var device = RenderSystem.getDevice();
        var encoder = device.createCommandEncoder();
        var draw = new BoneDraw();
        for (var node : nodes) {
            var palette = BoneUniforms.write(device, encoder, 256 * 128, data -> data.asFloatBuffer().put(node.pose));
            node.prepared = draw.prepare(RasterStateKey.of(node.material), node.vertices, node.skin, palette,
                    null, 0, false, node.material, 1, node.optical, false, node.cameraSpace, context.lightmap(), node.lens, node.clip);
        }
    }

    @Override public void executeGroup(FeatureFrameContext context, OitStage stage, RenderPass pass,
                                       int index, List<Node> nodes, boolean ordered) {
        for (var node : nodes) {
            node.prepared.bind(pass);
            for (int i = 0; i < node.ranges.length; i += 2)
                pass.draw(node.ranges[i + 1], 1, node.ranges[i], 0);
        }
    }
}
