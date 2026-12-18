package com.sgr792.gwo.client.render.gpu;

import com.sgr792.gwo.client.GltfModelCache;
import com.sgr792.gwo.client.render.context.GunRenderContext;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.function.Predicate;
import org.joml.Matrix4f;

final class PreparedWeightedRenderer {
    private static final Map<GltfModelCache.BakedGltfModel, PreparedWeightedModel> MODELS = new IdentityHashMap<>();
    private static final Set<GltfModelCache.BakedGltfModel> UNSUPPORTED = Collections.newSetFromMap(new IdentityHashMap<>());

    static void clearShaderBindings() { UNSUPPORTED.clear(); }

    static void clear() {
        MODELS.values().forEach(PreparedWeightedModel::close);
        MODELS.clear();
        clearShaderBindings();
    }

    static boolean render(GltfModelCache.BakedGltfModel model, GunRenderContext context,
                          GltfRenderMaterial material, Predicate<String> selected,
                          Function<String, Matrix4f> globalPose, BiPredicate<String, String> hidden) {
        if (UNSUPPORTED.contains(model) || Boolean.getBoolean("gwo.disablePreparedSkinning")) return false;
        PreparedWeightedModel prepared;
        try {
            prepared = MODELS.computeIfAbsent(model, PreparedWeightedModel::new);
        } catch (RuntimeException failure) {
            UNSUPPORTED.add(model);
            com.mojang.logging.LogUtils.getLogger().warn("GWO skin upload failed, using CPU skinning", failure);
            return false;
        }
        if (GltfShaderResolver.warming()) return true;
        for (var palette : prepared.palettes) {
            float[] pose = null;
            for (var mesh : prepared.meshes) {
                if (mesh.palette != palette || !selected.test(mesh.name)) continue;
                int[] ranges = mesh.visibleRanges(hidden);
                if (ranges.length == 0) continue;
                if (pose == null) {
                    palette.update(context.stack(), globalPose, context.poseStack().last().pose());
                    pose = GpuSkinningPass.snapshot(palette.data, context.packedLight());
                }
                BoneFeatureRenderer.submit(mesh.vertices, mesh.skin, pose, ranges, material, material.opticalSurface());
            }
        }
        return true;
    }
}
