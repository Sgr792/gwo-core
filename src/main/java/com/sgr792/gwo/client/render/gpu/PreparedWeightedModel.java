package com.sgr792.gwo.client.render.gpu;

import com.mojang.blaze3d.vertex.*;
import com.sgr792.gwo.client.GltfModelCache;
import java.util.*;
import java.util.function.*;
import org.lwjgl.BufferUtils;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBuffer;

/** Static triangle and weight streams, sharing palettes by skin. */
final class PreparedWeightedModel implements AutoCloseable {
    final List<WeightedPosePalette> palettes = new ArrayList<>();
    final List<Mesh> meshes = new ArrayList<>();

    PreparedWeightedModel(GltfModelCache.BakedGltfModel model) {
        try {
            Map<Integer, LinkedHashSet<Integer>> used = new LinkedHashMap<>();
            for (var mesh : model.nodeMeshes()) if (WeightedGltfMeshRenderer.deforms(mesh)) {
                var joints = used.computeIfAbsent(mesh.skinIndex(), ignored -> new LinkedHashSet<>());
                for (var triangle : mesh.triangles())
                    for (var vertex : List.of(triangle.a(), triangle.b(), triangle.c()))
                        for (int i = 0; i < 4; i++) if (vertex.weights()[i] > 0) joints.add(vertex.joints()[i]);
            }
            Map<Integer, WeightedPosePalette> bySkin = new HashMap<>();
            used.forEach((skinIndex, joints) -> {
                if (joints.size() > 256) throw new IllegalArgumentException("Skin exceeds 256 used joints");
                var palette = new WeightedPosePalette(model.skin(skinIndex), joints.stream().mapToInt(Integer::intValue).toArray());
                palettes.add(palette);
                bySkin.put(skinIndex, palette);
            });
            for (var mesh : model.nodeMeshes()) if (WeightedGltfMeshRenderer.deforms(mesh))
                meshes.add(new Mesh(mesh, bySkin.get(mesh.skinIndex())));
        } catch (RuntimeException | Error failure) { close(); throw failure; }
    }

    @Override public void close() { meshes.forEach(Mesh::close); meshes.clear(); }

    static final class Mesh implements AutoCloseable {
        final String name;
        final WeightedPosePalette palette;
        final GpuBuffer vertices, skin;
        private final List<GltfModelCache.Triangle> triangles;
        private final BitSet hidden = new BitSet();
        private final BitSet nextHidden = new BitSet();
        private int[] ranges;

        Mesh(GltfModelCache.NodeMesh mesh, WeightedPosePalette palette) {
            name = mesh.nodeName();
            this.palette = palette;
            triangles = List.copyOf(mesh.triangles());
            int count = Math.multiplyExact(triangles.size(), 3);
            var slots = new HashMap<Integer, Integer>();
            for (int i = 0; i < palette.joints.length; i++) slots.put(palette.joints[i], i);
            var device = RenderSystem.getDevice();
            try (var bytes = new ByteBufferBuilder(Math.multiplyExact(count, DefaultVertexFormat.ENTITY.getVertexSize()))) {
                var builder = BoneMeshUpload.builder(bytes);
                var weights = BufferUtils.createByteBuffer(Math.multiplyExact(count, 8 * Float.BYTES));
                for (var triangle : triangles) {
                    for (var v : List.of(triangle.a(), triangle.b(), triangle.c())) {
                        builder.addVertex(v.position().x, v.position().y, v.position().z)
                                .setColor(-1).setUv(v.uv().x, v.uv().y).setOverlay(0).setLight(0)
                                .setNormal(v.normal().x, v.normal().y, v.normal().z);
                        for (int i = 0; i < 4; i++) weights.putFloat(slots.getOrDefault(v.joints()[i], 0));
                        for (int i = 0; i < 4; i++) weights.putFloat(v.weights()[i]);
                    }
                }
                vertices = BoneMeshUpload.upload(device, builder, count);
                try {
                    skin = device.createBuffer(() -> "GWO weights " + name, GpuBuffer.USAGE_VERTEX, weights.flip());
                } catch (RuntimeException | Error failure) {
                    vertices.close();
                    throw failure;
                }
            }
        }

        int[] visibleRanges(BiPredicate<String, String> hiddenBone) {
            nextHidden.clear();
            for (int joint : palette.joints)
                if (hiddenBone.test(palette.skin.joints().get(joint), name)) nextHidden.set(joint);
            if (ranges != null && hidden.equals(nextHidden)) return ranges;
            hidden.clear();
            hidden.or(nextHidden);
            ranges = GpuSkinningPass.visibleTriangles(triangles.size(), index -> {
                var t = triangles.get(index);
                return !isHidden(t.a()) && !isHidden(t.b()) && !isHidden(t.c());
            });
            return ranges;
        }

        private boolean isHidden(GltfModelCache.Vertex vertex) {
            for (int i = 0; i < 4; i++)
                if (vertex.weights()[i] > 0 && hidden.get(vertex.joints()[i])) return true;
            return false;
        }

        @Override public void close() {
            skin.close();
            vertices.close();
        }
    }
}
