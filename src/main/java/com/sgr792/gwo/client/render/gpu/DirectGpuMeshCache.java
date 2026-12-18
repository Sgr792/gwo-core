package com.sgr792.gwo.client.render.gpu;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.sgr792.gwo.client.GltfModelCache;
import com.sgr792.gwo.client.model.bone.BoneMeshModel;
import com.sgr792.gwo.client.model.bone.BoneVertex;
import com.sgr792.gwo.client.render.direct.CompiledWeaponScene;
import com.sgr792.gwo.client.render.context.ModularRenderModel;
import com.sgr792.gwo.compat.IrisCompat;
import com.sgr792.gwo.media.RuntimeDrawable;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.nio.IntBuffer;
import org.lwjgl.BufferUtils;

/** GPU resources owned exclusively by the direct first-person backend. */
final class DirectGpuMeshCache {
    static final int MAX_BONES = 256;
    static final int UBO_FLOATS_PER_BONE = 32;
    private static final Map<GltfModelCache.BakedGltfModel, GpuMesh> MESHES = new IdentityHashMap<>();
    private static final Map<Object, GpuMesh> SPECIAL_MESHES = new IdentityHashMap<>();
    private static final int MAX_CACHED_SCENES = 64;
    private static final LinkedHashMap<CompiledWeaponScene.GpuLayout, GpuScene> SCENES =
            new LinkedHashMap<>(16, 0.75F, true);
    private static CompiledWeaponScene.GpuLayout lastLayout;
    private static GpuScene lastScene;
    private static boolean layoutInitialized;
    private static boolean irisLayout;

    private DirectGpuMeshCache() {
    }

    static GpuMesh get(CompiledWeaponScene.ModelDescriptor descriptor) {
        if (descriptor == null || descriptor.model() == null) return null;
        ensureLayout();
        return MESHES.computeIfAbsent(descriptor.model(), ignored -> upload(descriptor.modularModel()));
    }

    static GpuMesh get(ModularRenderModel model) {
        if (model == null || model.empty() || model.model() == null) return null;
        ensureLayout();
        return MESHES.computeIfAbsent(model.model(), ignored -> upload(model));
    }

    static GpuMesh get(Object owner, BoneMeshModel model) {
        if (owner == null || model == null || model.isEmpty()) return null;
        ensureLayout();
        return SPECIAL_MESHES.computeIfAbsent(owner, ignored -> upload(model));
    }

    static GpuScene get(CompiledWeaponScene scene) {
        if (scene == null || scene.empty()) return null;
        ensureLayout();
        CompiledWeaponScene.GpuLayout layout = scene.gpuLayout();
        if (lastLayout == layout) return lastScene;
        GpuScene uploaded = SCENES.get(layout);
        if (uploaded == null) {
            uploaded = uploadScene(scene);
            if (uploaded == null) return null;
            SCENES.put(layout, uploaded);
            if (SCENES.size() > MAX_CACHED_SCENES) SCENES.pollFirstEntry().getValue().close();
        }
        lastLayout = layout;
        lastScene = uploaded;
        return uploaded;
    }

    static boolean supported(CompiledWeaponScene scene) {
        return scene != null && scene.supportsSegmentLimit(MAX_BONES);
    }

    static boolean supported(ModularRenderModel model) {
        if (model == null || model.empty() || model.model() == null) return false;
        BoneMeshModel boneMesh = model.model().boneMeshModel();
        return boneMesh != null && !boneMesh.isEmpty()
                && boneMesh.renderableSegments().size() <= MAX_BONES;
    }

    static void clear() {
        lastLayout = null;
        lastScene = null;
        MESHES.values().forEach(GpuMesh::close);
        SPECIAL_MESHES.values().forEach(GpuMesh::close);
        SCENES.values().forEach(GpuScene::close);
        MESHES.clear();
        SPECIAL_MESHES.clear();
        SCENES.clear();
        layoutInitialized = false;
    }

    static void clearOnRenderThread() {
        if (RenderSystem.isOnRenderThread()) clear();
        else net.minecraft.client.Minecraft.getInstance().execute(DirectGpuMeshCache::clear);
    }

    private static void ensureLayout() {
        boolean iris = IrisCompat.isShaderPackInUse();
        if (!layoutInitialized) {
            layoutInitialized = true;
            irisLayout = iris;
        } else if (irisLayout != iris) {
            clear();
            layoutInitialized = true;
            irisLayout = iris;
        }
    }

    private static GpuMesh upload(ModularRenderModel modularModel) {
        if (modularModel.model().hasNativeDrawable()) return uploadNative(modularModel);
        BoneMeshModel model = modularModel.model().boneMeshModel();
        int vertexCount = model.vertexCount();
        int segmentCount = model.renderableSegments().size();
        if (vertexCount <= 0 || segmentCount <= 0 || segmentCount > MAX_BONES) return null;
        int vertexSize = DefaultVertexFormat.ENTITY.getVertexSize();
        try (ByteBufferBuilder bytes = new ByteBufferBuilder(vertexCount * vertexSize)) {
            BufferBuilder builder = BoneMeshUpload.builder(bytes);
            Segment[] segments = new Segment[segmentCount];
            int shaderSlot = 0;
            for (BoneMeshModel.Segment segment : model.renderableSegments()) {
                for (BoneVertex vertex : segment.vertices()) emit(builder, vertex, shaderSlot);
                int localBone = modularModel.boneIndex().indexOf(segment.boneName());
                segments[shaderSlot] = new Segment(shaderSlot, localBone, segment.boneName(),
                        segment.meshName(), segment.vertexStart(), segment.vertexCount());
                shaderSlot++;
            }
            GpuBuffer vertexBuffer = BoneMeshUpload.upload(RenderSystem.getDevice(), builder, vertexCount);
            return new GpuMesh(vertexBuffer, segments, vertexCount);
        }
    }

    private static GpuMesh upload(BoneMeshModel model) {
        if (model.nativeOnly()) throw new IllegalStateException("Native geometry requires its owning drawable");
        int vertexCount = model.vertexCount();
        int segmentCount = model.renderableSegments().size();
        if (vertexCount <= 0 || segmentCount <= 0 || segmentCount > MAX_BONES) return null;
        int vertexSize = DefaultVertexFormat.ENTITY.getVertexSize();
        try (ByteBufferBuilder bytes = new ByteBufferBuilder(vertexCount * vertexSize)) {
            BufferBuilder builder = BoneMeshUpload.builder(bytes);
            Segment[] segments = new Segment[segmentCount];
            int shaderSlot = 0;
            for (BoneMeshModel.Segment segment : model.renderableSegments()) {
                for (BoneVertex vertex : segment.vertices()) emit(builder, vertex, shaderSlot);
                segments[shaderSlot] = new Segment(shaderSlot, shaderSlot, segment.boneName(),
                        segment.meshName(), segment.vertexStart(), segment.vertexCount());
                shaderSlot++;
            }
            GpuBuffer vertexBuffer = BoneMeshUpload.upload(RenderSystem.getDevice(), builder, vertexCount);
            return new GpuMesh(vertexBuffer, segments, vertexCount);
        }
    }

    /** Uploads the complete immutable weapon assembly into one shared triangle stream. */
    private static GpuScene uploadScene(CompiledWeaponScene scene) {
        for (var descriptor : scene.models()) {
            if (descriptor.model() != null && (descriptor.model().hasNativePose() || descriptor.model().hasNativeDrawable()))
                return uploadSeparateScene(scene);
        }
        int vertexCount = 0;
        int segmentCount = 0;
        for (CompiledWeaponScene.ModelDescriptor descriptor : scene.models()) {
            BoneMeshModel model = descriptor.model() == null ? null : descriptor.model().boneMeshModel();
            if (model == null || model.isEmpty()) return null;
            vertexCount += model.vertexCount();
            segmentCount += model.renderableSegments().size();
        }
        if (vertexCount <= 0 || segmentCount <= 0 || segmentCount > MAX_BONES) return null;
        int vertexSize = DefaultVertexFormat.ENTITY.getVertexSize();
        try (ByteBufferBuilder bytes = new ByteBufferBuilder(vertexCount * vertexSize)) {
            BufferBuilder builder = BoneMeshUpload.builder(bytes);
            SceneSegment[] segments = new SceneSegment[segmentCount];
            int[] modelPaletteBases = new int[scene.models().length];
            int segmentIndex = 0;
            int vertexCursor = 0;
            int paletteCursor = 0;
            for (CompiledWeaponScene.ModelDescriptor descriptor : scene.models()) {
                BoneMeshModel model = descriptor.model().boneMeshModel();
                modelPaletteBases[descriptor.index()] = paletteCursor;
                int localShaderSlot = 0;
                for (BoneMeshModel.Segment segment : model.renderableSegments()) {
                    int paletteSlot = paletteCursor + localShaderSlot;
                    for (BoneVertex vertex : segment.vertices()) emit(builder, vertex, paletteSlot);
                    int localBone = descriptor.modularModel().boneIndex().indexOf(segment.boneName());
                    int globalBone = localBone < 0 ? -1 : descriptor.boneBase() + localBone;
                    segments[segmentIndex++] = new SceneSegment(descriptor.index(), paletteSlot,
                            globalBone, segment.boneName(), segment.meshName(), vertexCursor,
                            segment.vertexCount());
                    vertexCursor += segment.vertexCount();
                    localShaderSlot++;
                }
                paletteCursor += model.renderableSegments().size();
            }
            SceneBatch[] opaque = compileSceneBatches(scene, scene.opaqueBatches(), scene.opaqueDraws(), segments);
            SceneBatch[] transparent = compileSceneBatches(scene, scene.transparentBatches(), scene.transparentDraws(), segments);
            int[][] special = compileSpecialSegments(scene, segments);
            GpuBuffer vertexBuffer = BoneMeshUpload.upload(RenderSystem.getDevice(), builder, vertexCount);
            try {
                return new GpuScene(vertexBuffer, segments, modelPaletteBases, paletteCursor,
                        opaque, transparent, special, vertexCount);
            } catch (RuntimeException | Error failure) {
                vertexBuffer.close();
                throw failure;
            }
        }
    }

    private static GpuMesh uploadNative(ModularRenderModel model) {
        if (IrisCompat.isShaderPackInUse())
            throw new IllegalStateException("Native mesh Iris adapter is not implemented");
        RuntimeDrawable drawable = model.model().openNativeDrawable();
        try {
            Segment[] segments = new Segment[drawable.segments().size()];
            int count = 0;
            for (int slot = 0; slot < segments.length; slot++) {
                var source = drawable.segments().get(slot);
                int bone = model.boneIndex().indexOf(source.boneName());
                if (bone < 0) throw new IllegalStateException("Native mesh refers to an unknown bone: " + source.boneName());
                segments[slot] = new Segment(slot, bone,
                        source.boneName(), source.meshName(), source.vertexStart(), source.vertexCount());
                count += source.vertexCount();
            }
            GpuMesh mesh = new GpuMesh(null, segments, count);
            mesh.nativeDrawable = drawable;
            return mesh;
        } catch (RuntimeException | Error failure) {
            try { drawable.close(); } catch (IOException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }

    // Protected models keep their own native buffers; never concatenate their vertices in Java.
    private static GpuScene uploadSeparateScene(CompiledWeaponScene scene) {
        GpuMesh[] meshes = new GpuMesh[scene.models().length];
        int[] bases = new int[meshes.length];
        List<SceneSegment> segments = new ArrayList<>();
        int vertices = 0;
        for (var descriptor : scene.models()) {
            if (descriptor.model().hasNativePose()) { bases[descriptor.index()] = -1; continue; }
            GpuMesh mesh = get(descriptor);
            if (mesh == null || mesh.segments().length == 0) return null;
            meshes[descriptor.index()] = mesh;
            bases[descriptor.index()] = segments.size();
            for (var segment : mesh.segments()) {
                int globalBone = segment.localBone() < 0 ? -1 : descriptor.boneBase() + segment.localBone();
                segments.add(new SceneSegment(descriptor.index(), segments.size(), globalBone,
                        segment.boneName(), segment.meshName(), segment.vertexStart(), segment.vertexCount()));
            }
            vertices += mesh.vertexCount();
        }
        if (segments.size() > MAX_BONES) throw new IllegalStateException("Native scene palette exceeds limit");
        SceneSegment[] table = segments.toArray(SceneSegment[]::new);
        GpuScene result = new GpuScene(null, table, bases, table.length,
                compileSceneBatches(scene, scene.opaqueBatches(), scene.opaqueDraws(), table),
                compileSceneBatches(scene, scene.transparentBatches(), scene.transparentDraws(), table),
                compileSpecialSegments(scene, table), vertices);
        result.separateMeshes = meshes;
        return result;
    }

    private static int[][] compileSpecialSegments(CompiledWeaponScene scene,
                                                   SceneSegment[] segments) {
        CompiledWeaponScene.SpecialKind[] kinds = CompiledWeaponScene.SpecialKind.values();
        int[][] result = new int[scene.models().length * kinds.length][];
        for (int modelIndex = 0; modelIndex < scene.models().length; modelIndex++) {
            for (CompiledWeaponScene.SpecialKind kind : kinds) {
                List<Integer> matched = new ArrayList<>();
                for (int segmentIndex = 0; segmentIndex < segments.length; segmentIndex++) {
                    SceneSegment segment = segments[segmentIndex];
                    if (segment.modelIndex() != modelIndex) continue;
                    for (CompiledWeaponScene.SpecialDrawDescriptor special : scene.specialDraws()) {
                        if (special.kind() != kind || special.modelIndex() != modelIndex) continue;
                        if ((special.boneSlot() >= 0
                                && special.boneSlot() == segment.globalBoneSlot())
                                || special.nodeName().equals(segment.boneName())
                                || special.nodeName().equals(segment.meshName())) {
                            matched.add(segmentIndex);
                            break;
                        }
                    }
                }
                int[] indices = new int[matched.size()];
                for (int i = 0; i < indices.length; i++) indices[i] = matched.get(i);
                result[modelIndex * kinds.length + kind.ordinal()] = indices;
            }
        }
        return result;
    }

    private static SceneBatch[] compileSceneBatches(CompiledWeaponScene scene,
                                                     CompiledWeaponScene.DrawBatchDescriptor[] batches,
                                                     CompiledWeaponScene.DrawDescriptor[] draws,
                                                     SceneSegment[] segments) {
        if (batches == null || batches.length == 0) return new SceneBatch[0];
        SceneBatch[] result = new SceneBatch[batches.length];
        for (int batchIndex = 0; batchIndex < batches.length; batchIndex++) {
            CompiledWeaponScene.DrawBatchDescriptor batch = batches[batchIndex];
            List<Integer> matched = new ArrayList<>();
            List<Integer> nativeDraws = new ArrayList<>();
            int alphaDrawIndex = -1;
            for (int drawIndex : batch.drawIndices()) {
                if (drawIndex < 0 || drawIndex >= draws.length) continue;
                CompiledWeaponScene.DrawDescriptor draw = draws[drawIndex];
                if (alphaDrawIndex < 0) alphaDrawIndex = draw.index();
                if (scene.models()[draw.modelIndex()].model().hasNativePose()) {
                    nativeDraws.add(drawIndex);
                    continue;
                }
                for (int segmentIndex = 0; segmentIndex < segments.length; segmentIndex++) {
                    SceneSegment segment = segments[segmentIndex];
                    if (segment.modelIndex() == draw.modelIndex()
                            && draw.matchedMeshNames().contains(segment.meshName())) {
                        matched.add(segmentIndex);
                    }
                }
            }
            int[] indices = new int[matched.size()];
            for (int i = 0; i < indices.length; i++) indices[i] = matched.get(i);
            result[batchIndex] = new SceneBatch(batch.pass(), batch.materialIndex(),
                    batch.pass() == CompiledWeaponScene.DrawPass.TRANSPARENT ? alphaDrawIndex : -1,
                    indices, nativeDraws.stream().mapToInt(Integer::intValue).toArray());
        }
        return result;
    }

    private static void emit(BufferBuilder builder, BoneVertex vertex, int boneSlot) {
        builder.addVertex(vertex.x(), vertex.y(), vertex.z())
                .setColor(255, 255, 255, 255)
                .setUv(vertex.u(), vertex.v())
                .setUv1(boneSlot, 0)
                .setLight(0x00F000F0)
                .setNormal(vertex.normalX(), vertex.normalY(), vertex.normalZ());
    }

    record Segment(int shaderSlot, int localBone, String boneName, String meshName,
                   int vertexStart, int vertexCount) {
    }

    record SceneSegment(int modelIndex, int paletteSlot, int globalBoneSlot,
                        String boneName, String meshName, int vertexStart, int vertexCount) {
    }

    static final class SceneBatch {
        private final CompiledWeaponScene.DrawPass pass;
        private final int materialIndex;
        private final int alphaDrawIndex;
        private final int[] segmentIndices;
        private final int[] nativeDrawIndices;
        private final IntBuffer counts;
        private final IntBuffer offsets;
        private long visibilityGeneration = Long.MIN_VALUE;
        private Object visibilityOwner;
        private int visibleSegments;

        private SceneBatch(CompiledWeaponScene.DrawPass pass, int materialIndex,
                           int alphaDrawIndex, int[] segmentIndices, int[] nativeDrawIndices) {
            this.pass = pass;
            this.materialIndex = materialIndex;
            this.alphaDrawIndex = alphaDrawIndex;
            this.segmentIndices = segmentIndices;
            this.nativeDrawIndices = nativeDrawIndices;
            int capacity = Math.max(1, segmentIndices.length);
            this.counts = BufferUtils.createIntBuffer(capacity);
            this.offsets = BufferUtils.createIntBuffer(capacity);
        }

        CompiledWeaponScene.DrawPass pass() { return pass; }
        int materialIndex() { return materialIndex; }
        int alphaDrawIndex() { return alphaDrawIndex; }
        int[] segmentIndices() { return segmentIndices; }
        int[] nativeDrawIndices() { return nativeDrawIndices; }
        IntBuffer counts() { return counts; }
        IntBuffer offsets() { return offsets; }
        Object visibilityOwner() { return visibilityOwner; }
        void visibilityOwner(Object value) { visibilityOwner = value; }
        long visibilityGeneration() { return visibilityGeneration; }
        void visibilityGeneration(long value) { visibilityGeneration = value; }
        int visibleSegments() { return visibleSegments; }
        void visibleSegments(int value) { visibleSegments = value; }
    }

    static final class GpuScene {
        private GpuMesh[] separateMeshes;
        boolean separate() { return separateMeshes != null; }
        GpuMesh modelMesh(int index) { return separateMeshes[index]; }
        private final GpuBuffer vertexBuffer;
        private final SceneSegment[] segments;
        private final int[] modelPaletteBases;
        private final int scenePaletteEntryCount;
        private final SceneBatch[] opaqueBatches;
        private final SceneBatch[] transparentBatches;
        private final int[][] specialSegmentIndices;
        private final int vertexCount;

        private GpuScene(GpuBuffer vertexBuffer, SceneSegment[] segments,
                         int[] modelPaletteBases, int scenePaletteEntryCount,
                         SceneBatch[] opaqueBatches, SceneBatch[] transparentBatches,
                         int[][] specialSegmentIndices,
                         int vertexCount) {
            this.vertexBuffer = vertexBuffer;
            this.segments = segments;
            this.modelPaletteBases = modelPaletteBases;
            this.scenePaletteEntryCount = scenePaletteEntryCount;
            this.opaqueBatches = opaqueBatches;
            this.transparentBatches = transparentBatches;
            this.specialSegmentIndices = specialSegmentIndices;
            this.vertexCount = vertexCount;
        }

        GpuBuffer vertexBuffer() {
            return vertexBuffer;
        }

        SceneSegment[] segments() {
            return segments;
        }

        int modelPaletteBase(int modelIndex) {
            return modelIndex >= 0 && modelIndex < modelPaletteBases.length
                    ? modelPaletteBases[modelIndex] : -1;
        }

        int scenePaletteEntryCount() {
            return scenePaletteEntryCount;
        }

        SceneBatch[] opaqueBatches() {
            return opaqueBatches;
        }

        SceneBatch[] transparentBatches() {
            return transparentBatches;
        }

        int[] specialSegmentIndices(int modelIndex, CompiledWeaponScene.SpecialKind kind) {
            if (kind == null || modelIndex < 0 || modelIndex >= modelPaletteBases.length) {
                return new int[0];
            }
            int[] indices = specialSegmentIndices[modelIndex
                    * CompiledWeaponScene.SpecialKind.values().length + kind.ordinal()];
            return indices == null ? new int[0] : indices;
        }

        int vertexCount() {
            return vertexCount;
        }

        private void close() {
            if (vertexBuffer != null) vertexBuffer.close();
        }
    }

    static final class GpuMesh {
        private RuntimeDrawable nativeDrawable;
        boolean nativeBacked() { return nativeDrawable != null; }
        void drawNative(int segment) {
            try { com.sgr792.gwo.compat.IrisCompat.drawNative(nativeDrawable,segment,null); }
            catch (IOException failure) { throw new UncheckedIOException(failure); }
        }
        private final GpuBuffer vertexBuffer;
        private final Segment[] segments;
        private final int vertexCount;

        private GpuMesh(GpuBuffer vertexBuffer, Segment[] segments, int vertexCount) {
            this.vertexBuffer = vertexBuffer;
            this.segments = segments;
            this.vertexCount = vertexCount;
        }

        GpuBuffer vertexBuffer() {
            return vertexBuffer;
        }

        Segment[] segments() {
            return segments;
        }

        int vertexCount() {
            return vertexCount;
        }

        private void close() {
            if (nativeDrawable != null) {
                try { nativeDrawable.close(); }
                catch (IOException failure) { throw new UncheckedIOException(failure); }
            }
            if (vertexBuffer != null) vertexBuffer.close();
        }
    }
}
