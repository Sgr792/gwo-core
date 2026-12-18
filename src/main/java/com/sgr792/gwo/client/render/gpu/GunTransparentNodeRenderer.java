package com.sgr792.gwo.client.render.gpu;

import net.minecraft.client.renderer.rendertype.RenderTypes;

import com.sgr792.gwo.client.GltfModelCache;
import com.sgr792.gwo.client.render.context.GunRenderContext;
import com.sgr792.gwo.client.render.context.GunVisualState;
import java.util.function.Predicate;
import net.minecraft.client.renderer.rendertype.RenderType;

/** Submits receiver-owned transparent bone meshes through the buffered GPU path. */
public final class GunTransparentNodeRenderer {
    private GunTransparentNodeRenderer() {
    }

    public static void render(GunRenderContext context, boolean shaderPackInUse,
                              Predicate<String> hiddenBone) {
        GltfModelCache.BakedGltfModel model = context.model();
        for (GunVisualState.TransparentEntry entry : context.visualState().transparentEntries()) {
            GltfRenderMaterial material = entry.material(shaderPackInUse);
            if (material == null) continue;
            if (model.hasNativePose()) {
                try (var ignored = BufferedGltfModelRenderer.drawSource("transparent")) {
                    boolean rendered = BufferedGltfModelRenderer.renderNativePose(model, material,
                            context.statusCache().nativePose(), context.poseStack().last().pose(), context.packedLight(),
                            (bone, mesh) -> !hiddenBone.test(bone) && entry.matches(bone, mesh));
                    if (!rendered) throw new IllegalStateException("Protected transparent surface draw unavailable");
                }
                continue;
            }
            boolean weighted = WeightedGltfMeshRenderer.render(context, entry, hiddenBone);
            try (BufferedGltfModelRenderer.DrawSourceScope ignored =
                         BufferedGltfModelRenderer.drawSource("transparent")) {
                BufferedGltfModelRenderer.renderBoneModel(model, material,
                        context.poseStack().last().pose(), context.packedLight(),
                        context.statusCache()::status,
                        (boneName, meshName) -> !hiddenBone.test(boneName)
                                && entry.matches(boneName, meshName)
                                && !(weighted && WeightedGltfMeshRenderer.deforms(model, meshName)),
                        RenderTypes.entityTranslucent(material.diffuse()));
            }
        }
    }
}
