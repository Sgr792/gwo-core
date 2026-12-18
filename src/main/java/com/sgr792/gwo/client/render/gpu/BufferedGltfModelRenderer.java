package com.sgr792.gwo.client.render.gpu;

import net.minecraft.client.renderer.rendertype.RenderTypes;
import com.sgr792.gwo.media.RuntimeDrawable;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.sgr792.gwo.client.render.GwoGeometryBatch;
import net.minecraft.client.renderer.texture.OverlayTexture;
import org.joml.Vector3f;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.sgr792.gwo.compat.IrisCompat;
import com.sgr792.gwo.client.GltfModelCache;
import com.sgr792.gwo.client.model.bone.BoneMeshModel;
import com.sgr792.gwo.client.model.bone.BoneVertex;
import com.sgr792.gwo.client.render.GwoRenderPass;
import com.sgr792.gwo.client.render.direct.DirectRendererGuard;
import com.sgr792.gwo.client.runtime.RuntimeBoneRenderStatus;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.resources.Identifier;
import org.joml.Matrix3f;
import org.joml.Matrix4f;

public final class BufferedGltfModelRenderer {
    private static final boolean ENABLED = !Boolean.getBoolean("gwo.disableBufferedGpuModel");
    private static final int MAX_BONES = 256;
    private static final int UBO_FLOATS_PER_BONE = 32;
    private static final Map<Object, BufferedModel> BUFFERS = new IdentityHashMap<>();
    private static final UboUploadCache UBO_UPLOAD_CACHE = new UboUploadCache();
    private static String drawSource = "unknown";
    private static GwoRenderPass renderPass = GwoRenderPass.WORLD_ITEM;
    private static final RenderBatchTracker BATCH_TRACKER = new RenderBatchTracker();

    private BufferedGltfModelRenderer() {}

    public static GwoRenderPass renderPass() {
        return renderPass;
    }

    public static void setRenderPass(GwoRenderPass pass) {
        GwoRenderPass next = pass == null ? GwoRenderPass.WORLD_ITEM : pass;
        invalidateBatchAdjacency();
        renderPass = next;
    }

    public static DrawSourceScope drawSource(String source) {
        BATCH_TRACKER.enterSourceScope();
        String previous = drawSource;
        drawSource = source == null || source.isBlank() ? "unknown" : source;
        return new DrawSourceScope(previous);
    }

    /** Static protected models use native bind transforms, including weighted skins. */
    public static boolean renderNativeRest(GltfModelCache.BakedGltfModel model, GltfRenderMaterial material,
                                            Matrix4f root, int packedLight) {
        return renderNativeRest(model,material,root,packedLight,null);
    }
    public static boolean renderNativeRest(GltfModelCache.BakedGltfModel model, GltfRenderMaterial material,
                                            Matrix4f root, int packedLight, String localBone) {
        if (!ENABLED || model == null || !model.hasNativePose()
                || invalidMaterial(material) || root == null) return untrackedFailure();
        DirectRendererGuard.assertLegacySubmissionAllowed(drawSource);
        BonePipeline shader = GltfShaderResolver.resolve(material, renderPass, IrisCompat.isShaderPackInUse());
        if (shader == null) return untrackedFailure();
        NativeModelDraw draw = NativeModelDraw.get(model);
        if (!draw.hasGeometry() || localBone != null && !draw.hasPart(localBone)) return untrackedFailure();
        invalidateBatchAdjacency();
        try {
            if (localBone == null) draw.drawRest(root, packedLight);
            else draw.drawRestPart(root, packedLight, localBone);
            return true;
        } finally { invalidateBatchAdjacency(); }
    }

    /** Animated protected root and transparent surfaces share the normal material/pass setup. */
    public static boolean renderNativePose(GltfModelCache.BakedGltfModel model, GltfRenderMaterial material,
            com.sgr792.gwo.media.RuntimePose pose, Matrix4f root, int packedLight,
            BoneSegmentVisibility visible) {
        return renderNativeSurfaces(model,material,pose,root,packedLight,(bone,mesh)->true,visible);
    }

    public static boolean renderNativeSurfaces(GltfModelCache.BakedGltfModel model,GltfRenderMaterial material,
            com.sgr792.gwo.media.RuntimePose pose,Matrix4f root,int packedLight,
            java.util.function.BiPredicate<String,String> surfaces,BoneSegmentVisibility visible) {
        if (!ENABLED || model == null || !model.hasNativePose()
                || invalidMaterial(material) || root == null || pose == null) return untrackedFailure();
        DirectRendererGuard.assertLegacySubmissionAllowed(drawSource);
        BonePipeline shader = GltfShaderResolver.resolve(material, renderPass, IrisCompat.isShaderPackInUse());
        if (shader == null) return untrackedFailure();
        NativeModelDraw draw = NativeModelDraw.get(model);
        if (!draw.hasGeometry()) return untrackedFailure();
        invalidateBatchAdjacency();
        try {
            draw.drawSurfaces(pose, root, packedLight, surfaces, visible == null ? null : visible::visible);
            return true;
        } finally { invalidateBatchAdjacency(); }
    }

    public static boolean warmup(GltfModelCache.BakedGltfModel model, GltfRenderMaterial material) {
        if (model == null || model.isEmpty() || invalidMaterial(material)) return untrackedFailure();
        try (GltfShaderResolver.WarmupScope scope = GltfShaderResolver.beginWarmup(
                renderPass, IrisCompat.isShaderPackInUse())) {
            if (scope == null) return untrackedFailure();
            return warmupWithShader(model, material);
        }
    }

    private static boolean warmupWithShader(GltfModelCache.BakedGltfModel model, GltfRenderMaterial material) {
        Matrix4f zeroScalePose = new Matrix4f().scaling(0.0F);
        if (model.hasNativePose()) return renderNativeRest(model, material, zeroScalePose, LightCoordsUtil.FULL_BRIGHT);
        RenderType renderType = TransparencyPolicy.isTransparent(material)
                ? RenderTypes.entityTranslucent(material.diffuse())
                : RenderTypes.entityCutout(material.diffuse());
        if (model.boneMeshModel() != null) {
            return renderBoneMatrices(model, material, zeroScalePose, LightCoordsUtil.FULL_BRIGHT,
                    boneName -> {
                        GltfModelCache.NodeInfo info = model.nodeInfo(boneName);
                        return info == null ? new Matrix4f() : info.globalTransform();
                    },
                    (boneName, meshName) -> true,
                    renderType);
        }
        return render(model, material, zeroScalePose, LightCoordsUtil.FULL_BRIGHT,
                (BoneMatrixProvider) bone -> new Matrix4f(),
                (BoneVisibility) bone -> true);
    }

    public static boolean render(GltfModelCache.BakedGltfModel model, Identifier texture,
                                 Matrix4f poseMatrix, int packedLight,
                                 BoneMatrixProvider matrixProvider, BoneVisibility visibility) {
        return render(model, GltfRenderMaterial.of(texture), poseMatrix, packedLight, matrixProvider, visibility);
    }

    public static boolean render(GltfModelCache.BakedGltfModel model, GltfRenderMaterial material,
                                 Matrix4f poseMatrix, int packedLight,
                                 BoneMatrixProvider matrixProvider, BoneVisibility visibility) {
        return renderInternal(model, material, poseMatrix, packedLight, null, matrixProvider, visibility);
    }

    public static boolean render(GltfModelCache.BakedGltfModel model, Identifier texture,
                                 Matrix4f poseMatrix, int packedLight,
                                 RuntimeStatusProvider statusProvider, BoneVisibility visibility) {
        return render(model, GltfRenderMaterial.of(texture), poseMatrix, packedLight, statusProvider, visibility);
    }

    public static boolean render(GltfModelCache.BakedGltfModel model, GltfRenderMaterial material,
                                 Matrix4f poseMatrix, int packedLight,
                                 RuntimeStatusProvider statusProvider, BoneVisibility visibility) {
        return renderInternal(model, material, poseMatrix, packedLight, statusProvider, null, visibility);
    }

    public static boolean renderBoneModel(GltfModelCache.BakedGltfModel model, Identifier texture,
                                          Matrix4f poseMatrix, int packedLight,
                                          BoneNameStatusProvider statusProvider,
                                          BoneNameVisibility visibility) {
        return renderBoneModel(model, GltfRenderMaterial.of(texture), poseMatrix, packedLight, statusProvider, visibility);
    }

    public static boolean renderBoneModel(GltfModelCache.BakedGltfModel model, GltfRenderMaterial material,
                                          Matrix4f poseMatrix, int packedLight,
                                          BoneNameStatusProvider statusProvider,
                                          BoneNameVisibility visibility) {
        return renderBoneInternal(model, material, poseMatrix, packedLight, statusProvider, visibility,
                RenderTypes.entityCutout(material.diffuse()));
    }

    public static boolean renderBoneModel(GltfModelCache.BakedGltfModel model, GltfRenderMaterial material,
                                          Matrix4f poseMatrix, int packedLight,
                                          BoneNameStatusProvider statusProvider,
                                          BoneSegmentVisibility visibility) {
        return renderBoneInternal(model, material, poseMatrix, packedLight, statusProvider, visibility,
                RenderTypes.entityCutout(material.diffuse()));
    }

    public static boolean renderBoneModel(GltfModelCache.BakedGltfModel model, GltfRenderMaterial material,
                                          Matrix4f poseMatrix, int packedLight,
                                          BoneNameStatusProvider statusProvider,
                                          BoneNameVisibility visibility,
                                          RenderType renderType) {
        return renderBoneInternal(model, material, poseMatrix, packedLight, statusProvider, visibility, renderType);
    }

    public static boolean renderBoneModel(GltfModelCache.BakedGltfModel model, GltfRenderMaterial material,
                                          Matrix4f poseMatrix, int packedLight,
                                          BoneNameStatusProvider statusProvider,
                                          BoneSegmentVisibility visibility,
                                          RenderType renderType) {
        return renderBoneInternal(model, material, poseMatrix, packedLight, statusProvider, visibility, renderType);
    }

    public static boolean renderBoneMatrices(GltfModelCache.BakedGltfModel model, Identifier texture,
                                             Matrix4f poseMatrix, int packedLight,
                                             BoneNameMatrixProvider matrixProvider,
                                             BoneNameVisibility visibility) {
        return renderBoneMatrices(model, GltfRenderMaterial.of(texture), poseMatrix, packedLight, matrixProvider, visibility);
    }

    public static boolean renderBoneMatrices(GltfModelCache.BakedGltfModel model, GltfRenderMaterial material,
                                             Matrix4f poseMatrix, int packedLight,
                                             BoneNameMatrixProvider matrixProvider,
                                             BoneNameVisibility visibility) {
        return renderBoneMatrixInternal(model, material, poseMatrix, packedLight, matrixProvider, visibility,
                RenderTypes.entityCutout(material.diffuse()));
    }

    public static boolean renderBoneMatrices(GltfModelCache.BakedGltfModel model, GltfRenderMaterial material,
                                             Matrix4f poseMatrix, int packedLight,
                                             BoneNameMatrixProvider matrixProvider,
                                             BoneSegmentVisibility visibility) {
        return renderBoneMatrixInternal(model, material, poseMatrix, packedLight, matrixProvider, visibility,
                RenderTypes.entityCutout(material.diffuse()));
    }

    public static boolean renderBoneMatrices(GltfModelCache.BakedGltfModel model, GltfRenderMaterial material,
                                             Matrix4f poseMatrix, int packedLight,
                                             BoneNameMatrixProvider matrixProvider,
                                             BoneNameVisibility visibility,
                                             RenderType renderType) {
        return renderBoneMatrixInternal(model, material, poseMatrix, packedLight, matrixProvider, visibility,
                renderType);
    }

    public static boolean renderBoneMatrices(GltfModelCache.BakedGltfModel model, GltfRenderMaterial material,
                                             Matrix4f poseMatrix, int packedLight,
                                             BoneNameMatrixProvider matrixProvider,
                                             BoneSegmentVisibility visibility,
                                             RenderType renderType) {
        return renderBoneMatrixInternal(model, material, poseMatrix, packedLight, matrixProvider, visibility,
                renderType);
    }

    public static boolean renderBoneMeshModel(Object bufferKey, BoneMeshModel model, GltfRenderMaterial material,
                                              Matrix4f poseMatrix, int packedLight,
                                              BoneNameMatrixProvider matrixProvider,
                                              BoneSegmentVisibility visibility,
                                              RenderType renderType) {
        if (bufferKey == null || model == null || model.isEmpty()) return untrackedFailure();
        return renderBoneMeshInternal(bufferKey, model, material, poseMatrix, packedLight, matrixProvider,
                visibility, renderType);
    }

    private static boolean renderInternal(GltfModelCache.BakedGltfModel model, GltfRenderMaterial material,
                                          Matrix4f poseMatrix, int packedLight,
                                          RuntimeStatusProvider statusProvider,
                                          BoneMatrixProvider matrixProvider, BoneVisibility visibility) {
        if (!ENABLED || model.jmeRuntime() == null || invalidMaterial(material)) {
            return untrackedFailure();
        }
        BonePipeline shader = GltfShaderResolver.resolve(
                material, renderPass, IrisCompat.isShaderPackInUse());
        if (shader == null) return untrackedFailure();
        BufferedModel buffer = activeBuffers().computeIfAbsent(model,
                ignored -> upload(model));
        if (buffer == null || buffer.invalid() || buffer.boneCount() == 0
                || buffer.boneCount() > MAX_BONES) {
            return untrackedFailure();
        }
        if (statusProvider != null) {
            buffer.updateStatuses(poseMatrix, packedLight, statusProvider, visibility, true);
        } else {
            buffer.updateStatuses(poseMatrix, packedLight, matrixProvider, visibility, true);
        }
        if (drawEntityStream(buffer, model, model.boneMeshModel(), material)) return true;
        long uboGeneration = uploadStatuses(buffer, false);
        RenderType renderType = RenderTypes.entityCutout(material.diffuse());
        drawBuffered(renderType, material, shader, buffer, false, uboGeneration);
        return true;
    }

    private static boolean renderBoneInternal(GltfModelCache.BakedGltfModel model, GltfRenderMaterial material,
                                              Matrix4f poseMatrix, int packedLight,
                                              BoneNameStatusProvider statusProvider,
                                              BoneNameVisibility visibility,
                                              RenderType renderType) {
        return renderBoneInternal(model, material, poseMatrix, packedLight, statusProvider,
                (boneName, meshName) -> visibility.visible(boneName), renderType);
    }

    private static boolean renderBoneInternal(GltfModelCache.BakedGltfModel model, GltfRenderMaterial material,
                                              Matrix4f poseMatrix, int packedLight,
                                              BoneNameStatusProvider statusProvider,
                                              BoneSegmentVisibility visibility,
                                              RenderType renderType) {
        if (!ENABLED || model.boneMeshModel() == null || invalidMaterial(material)) {
            return untrackedFailure();
        }
        BonePipeline shader = GltfShaderResolver.resolve(
                material, renderPass, IrisCompat.isShaderPackInUse());
        if (shader == null) return untrackedFailure();
        BufferedModel buffer = activeBuffers().computeIfAbsent(model,
                ignored -> upload(model));
        if (buffer == null || buffer.invalid() || buffer.boneCount() == 0
                || buffer.boneCount() > MAX_BONES) {
            return untrackedFailure();
        }
        buffer.updateStatuses(poseMatrix, packedLight, statusProvider, visibility, false);
        if (!buffer.hasVisibleStatus()) return untrackedFailure();
        if (drawEntityStream(buffer, model, model.boneMeshModel(), material)) return true;
        long uboGeneration = uploadStatuses(buffer, true);
        drawBuffered(renderType, material, shader, buffer, true, uboGeneration);
        return true;
    }

    private static boolean renderBoneMatrixInternal(GltfModelCache.BakedGltfModel model, GltfRenderMaterial material,
                                                    Matrix4f poseMatrix, int packedLight,
                                                    BoneNameMatrixProvider matrixProvider,
                                                    BoneNameVisibility visibility,
                                                    RenderType renderType) {
        if (!ENABLED || model.boneMeshModel() == null || invalidMaterial(material)) {
            return untrackedFailure();
        }
        BonePipeline shader = GltfShaderResolver.resolve(
                material, renderPass, IrisCompat.isShaderPackInUse());
        if (shader == null) return untrackedFailure();
        BufferedModel buffer = activeBuffers().computeIfAbsent(model,
                ignored -> upload(model));
        if (buffer == null || buffer.invalid() || buffer.boneCount() == 0
                || buffer.boneCount() > MAX_BONES) {
            return untrackedFailure();
        }
        buffer.updateStatuses(poseMatrix, packedLight, matrixProvider, visibility, true);
        if (!buffer.hasVisibleStatus()) return untrackedFailure();
        if (drawEntityStream(buffer, model, model.boneMeshModel(), material)) return true;
        long uboGeneration = uploadStatuses(buffer, false);
        drawBuffered(renderType, material, shader, buffer, false, uboGeneration);
        return true;
    }

    private static boolean renderBoneMatrixInternal(GltfModelCache.BakedGltfModel model, GltfRenderMaterial material,
                                                    Matrix4f poseMatrix, int packedLight,
                                                    BoneNameMatrixProvider matrixProvider,
                                                    BoneSegmentVisibility visibility,
                                                    RenderType renderType) {
        if (!ENABLED || model.boneMeshModel() == null || invalidMaterial(material)) {
            return untrackedFailure();
        }
        return renderBoneMeshInternal(model, model.boneMeshModel(), material, poseMatrix, packedLight, matrixProvider,
                visibility, renderType);
    }

    private static boolean renderBoneMeshInternal(Object bufferKey, BoneMeshModel boneMeshModel,
                                                  GltfRenderMaterial material,
                                                  Matrix4f poseMatrix, int packedLight,
                                                  BoneNameMatrixProvider matrixProvider,
                                                  BoneSegmentVisibility visibility,
                                                  RenderType renderType) {
        if (!ENABLED || boneMeshModel == null || boneMeshModel.isEmpty()
                || invalidMaterial(material)) return untrackedFailure();
        BonePipeline shader = GltfShaderResolver.resolve(
                material, renderPass, IrisCompat.isShaderPackInUse());
        if (shader == null) return untrackedFailure();
        BufferedModel buffer = activeBuffers().computeIfAbsent(bufferKey,
                ignored -> bufferKey instanceof GltfModelCache.BakedGltfModel baked && baked.hasNativeDrawable()
                        ? uploadNative(baked) : uploadBoneMesh(boneMeshModel));
        if (buffer == null || buffer.invalid() || buffer.boneCount() == 0
                || buffer.boneCount() > MAX_BONES) {
            return untrackedFailure();
        }
        buffer.updateStatuses(poseMatrix, packedLight, matrixProvider, visibility, false);
        if (!buffer.hasVisibleStatus()) return untrackedFailure();
        if (drawEntityStream(buffer, null, boneMeshModel, material)) return true;
        long uboGeneration = uploadStatuses(buffer, true);
        drawBuffered(renderType, material, shader, buffer, true, uboGeneration);
        return true;
    }

    public static void clear() {
        closeBuffers();
        UBO_UPLOAD_CACHE.clear();
        clearShaderBindings();
    }

    public static void clearShaderBindings() {
        GwoFirstPersonDirectRenderer.clearShaderBindings();
        WeightedGltfMeshRenderer.clearShaderBindings();
        UBO_UPLOAD_CACHE.clear();
        invalidateBatchAdjacency();
    }

    private static Map<Object, BufferedModel> activeBuffers() {
        return BUFFERS;
    }

    private static void closeBuffers() {
        BUFFERS.values().forEach(BufferedModel::close);
        BUFFERS.clear();
    }

    public static void clearOnRenderThread() {
        if (RenderSystem.isOnRenderThread()) clear();
        else net.minecraft.client.Minecraft.getInstance().execute(BufferedGltfModelRenderer::clear);
    }

    public static void invalidateBatchAdjacency() {
        BATCH_TRACKER.invalidate();
    }

    private static boolean untrackedFailure() {
        invalidateBatchAdjacency();
        return false;
    }

    private static BufferedModel upload(GltfModelCache.BakedGltfModel model) {
        if (model.hasNativeDrawable()) return uploadNative(model);
        if (model.boneMeshModel() != null && !model.boneMeshModel().isEmpty()) {
            return uploadBoneMesh(model.boneMeshModel());
        }
        ArrayList<Integer> bones = new ArrayList<>();
        int vertexCount = 0;
        for (GltfModelCache.NodeMesh nodeMesh : model.nodeMeshes()) {
            for (GltfModelCache.Section section : nodeMesh.sections()) {
                if (section.dominantJoint() < 0 || section.triangles().isEmpty()) continue;
                bones.add(section.dominantJoint());
                vertexCount += section.triangles().size() * 3;
            }
        }
        if (vertexCount == 0 || bones.size() > MAX_BONES) return null;
        int vertexSize = DefaultVertexFormat.ENTITY.getVertexSize();
        try (ByteBufferBuilder byteBuffer = new ByteBufferBuilder(vertexCount * vertexSize)) {
            BufferBuilder builder = BoneMeshUpload.builder(byteBuffer);
            int boneSlot = 0;
        for (GltfModelCache.NodeMesh nodeMesh : model.nodeMeshes()) {
            for (GltfModelCache.Section section : nodeMesh.sections()) {
                if (section.dominantJoint() < 0 || section.triangles().isEmpty()) continue;
                    for (GltfModelCache.Triangle triangle : section.triangles()) {
                        emit(builder, triangle.a(), boneSlot);
                        emit(builder, triangle.b(), boneSlot);
                        emit(builder, triangle.c(), boneSlot);
                    }
                    boneSlot++;
                }
            }
            GpuBuffer vertexBuffer = BoneMeshUpload.upload(RenderSystem.getDevice(), builder, vertexCount);
            int[] boneArray = new int[bones.size()];
            for (int i = 0; i < bones.size(); i++) {
                boneArray[i] = bones.get(i);
            }
            return new BufferedModel(vertexBuffer, boneArray, vertexCount);
        }
    }

    private static BufferedModel uploadBoneMesh(BoneMeshModel model) {
        if (model.nativeOnly()) throw new IllegalStateException("Native geometry requires its owning drawable");
        int vertexCount = model.vertexCount();
        if (vertexCount == 0 || model.renderableSegments().size() > MAX_BONES) return null;
        int vertexSize = DefaultVertexFormat.ENTITY.getVertexSize();
        try (ByteBufferBuilder byteBuffer = new ByteBufferBuilder(vertexCount * vertexSize)) {
            BufferBuilder builder = BoneMeshUpload.builder(byteBuffer);
            ArrayList<String> boneNames = new ArrayList<>();
            ArrayList<String> meshNames = new ArrayList<>();
            ArrayList<Integer> vertexStarts = new ArrayList<>();
            ArrayList<Integer> vertexCounts = new ArrayList<>();
            int boneSlot = 0;
            for (BoneMeshModel.Segment segment : model.renderableSegments()) {
                vertexStarts.add(segment.vertexStart());
                vertexCounts.add(segment.vertexCount());
                for (BoneVertex vertex : segment.vertices()) {
                    emit(builder, vertex, boneSlot);
                }
                boneNames.add(segment.boneName());
                meshNames.add(segment.meshName());
                boneSlot++;
            }
            GpuBuffer vertexBuffer = BoneMeshUpload.upload(RenderSystem.getDevice(), builder, vertexCount);
            return new BufferedModel(vertexBuffer, boneNames.toArray(String[]::new),
                    meshNames.toArray(String[]::new), toIntArray(vertexStarts), toIntArray(vertexCounts),
                    vertexCount);
        }
    }

    private static BufferedModel uploadNative(GltfModelCache.BakedGltfModel model) {
        if (IrisCompat.isShaderPackInUse()) throw new IllegalStateException("Native mesh Iris adapter is not implemented");
        RuntimeDrawable drawable = model.openNativeDrawable();
        var segments = drawable.segments();
        BufferedModel buffer = new BufferedModel(null,
                segments.stream().map(RuntimeDrawable.Segment::boneName).toArray(String[]::new),
                segments.stream().map(RuntimeDrawable.Segment::meshName).toArray(String[]::new),
                segments.stream().mapToInt(RuntimeDrawable.Segment::vertexStart).toArray(),
                segments.stream().mapToInt(RuntimeDrawable.Segment::vertexCount).toArray(),
                segments.stream().mapToInt(RuntimeDrawable.Segment::vertexCount).sum());
        buffer.nativeDrawable = drawable;
        return buffer;
    }

    private static int[] toIntArray(List<Integer> values) {
        int[] result = new int[values.size()];
        for (int i = 0; i < values.size(); i++) {
            result[i] = values.get(i);
        }
        return result;
    }

    private static void emit(BufferBuilder builder, GltfModelCache.Vertex vertex, int boneSlot) {
        builder.addVertex(vertex.localPosition().x, vertex.localPosition().y, vertex.localPosition().z)
                .setColor(255, 255, 255, 255)
                .setUv(vertex.uv().x, vertex.uv().y)
                .setUv1(boneSlot, 0)
                .setLight(0x00F000F0)
                .setNormal(vertex.normal().x, vertex.normal().y, vertex.normal().z);
    }

    private static void emit(BufferBuilder builder, BoneVertex vertex, int boneSlot) {
        builder.addVertex(vertex.x(), vertex.y(), vertex.z())
                .setColor(255, 255, 255, 255)
                .setUv(vertex.u(), vertex.v())
                .setUv1(boneSlot, 0)
                .setLight(0x00F000F0)
                .setNormal(vertex.normalX(), vertex.normalY(), vertex.normalZ());
    }

    private static boolean invalidMaterial(GltfRenderMaterial material) {
        return material == null || material.diffuse() == null;
    }

    // Same segment/section order as uploadBoneMesh and upload. Use the already
    // evaluated bone matrices, including attachment visibility and animated normals.
    private static boolean drawEntityStream(BufferedModel buffer, GltfModelCache.BakedGltfModel model,
                                            BoneMeshModel mesh, GltfRenderMaterial material) {
        if (buffer.nativeDrawable != null || !GltfShaderResolver.needsEntityStream(renderPass,
                IrisCompat.isShaderPackInUse())) return false;
        var type = TransparencyPolicy.isTransparent(material) ? RenderTypes.entityTranslucent(material.diffuse())
                : material.doubleSided() ? RenderTypes.entityCutout(material.diffuse())
                : RenderTypes.entityCutoutCull(material.diffuse());
        var stream = new EntityStream(GwoGeometryBatch.active().getBuffer(type), Math.round(material.alpha() * 255));
        int slot = 0;
        if (mesh != null && !mesh.isEmpty()) {
            for (var segment : mesh.renderableSegments()) {
                var status = buffer.statuses[slot++];
                if (!status.visible) continue;
                var vertices = segment.vertices();
                for (int i = 0; i < vertices.size(); i += 3) {
                    stream.emit(status, vertices.get(i));
                    stream.emit(status, vertices.get(i + 1));
                    stream.emit(status, vertices.get(i + 2));
                    stream.emit(status, vertices.get(i + 2)); // ENTITY consumes quads.
                }
            }
        } else {
            for (var node : model.nodeMeshes()) {
                for (var section : node.sections()) {
                    if (section.dominantJoint() < 0 || section.triangles().isEmpty()) continue;
                    var status = buffer.statuses[slot++];
                    if (!status.visible) continue;
                    for (var triangle : section.triangles()) {
                        stream.emit(status, triangle.a());
                        stream.emit(status, triangle.b());
                        stream.emit(status, triangle.c());
                        stream.emit(status, triangle.c());
                    }
                }
            }
        }
        return true;
    }

    private static final class EntityStream {
        private final VertexConsumer consumer;
        private final int alpha;
        private final Vector3f normal = new Vector3f();

        EntityStream(VertexConsumer consumer, int alpha) {
            this.consumer = consumer;
            this.alpha = alpha;
        }

        void emit(BoneRenderStatus bone, BoneVertex v) {
            normal.set(v.normalX(), v.normalY(), v.normalZ());
            emit(bone, v.x(), v.y(), v.z(), v.u(), v.v());
        }

        void emit(BoneRenderStatus bone, GltfModelCache.Vertex v) {
            normal.set(v.normal());
            var p = v.localPosition();
            emit(bone, p.x, p.y, p.z, v.uv().x, v.uv().y);
        }

        private void emit(BoneRenderStatus bone, float x, float y, float z, float u, float v) {
            normal.mul(bone.normal);
            if (normal.lengthSquared() > 0 && normal.isFinite()) normal.normalize();
            else normal.set(0, 1, 0);
            consumer.addVertex(bone.transform, x, y, z).setColor(255, 255, 255, alpha)
                    .setUv(u, v).setOverlay(OverlayTexture.NO_OVERLAY).setLight(bone.packedLight)
                    .setNormal(normal.x, normal.y, normal.z);
        }
    }

    private static void drawBuffered(RenderType renderType, GltfRenderMaterial material, BonePipeline shader,
                                     BufferedModel buffer, boolean drawVisibleRanges, long uboGeneration) {
        DirectRendererGuard.assertLegacySubmissionAllowed(drawSource);
        if (GltfShaderResolver.warming()) return; // Geometry was uploaded and the pipelines are precompiled.
        if (buffer.nativeDrawable != null) {
            buffer.drawNative(drawVisibleRanges);
            return;
        }
        var routed = PbrBindingPolicy.route(material, IrisCompat.isShaderPackInUse());
        var state = new RenderBatchKey.DrawState(PrimitiveTopology.TRIANGLES, "nonindexed",
                buffer.vertexCount, drawRangeSignature(buffer, drawVisibleRanges));
        BATCH_TRACKER.record(RenderBatchKey.of(renderPass, renderType, shader.ordinal() + 1, buffer, state,
                routed, TransparencyPolicy.isTransparent(routed), drawSource, IrisCompat.isRenderingShadowPass(),
                buffer, uboGeneration));
        int[] ranges = drawVisibleRanges && buffer.hasSegmentRanges()
                ? visibleSegments(buffer) : new int[] {0, buffer.vertexCount};
        BoneFeatureRenderer.submit(buffer.vertexBuffer, null, buffer.palette, ranges, routed, material.opticalSurface());
    }

    private static int[] visibleSegments(BufferedModel buffer) {
        var ranges = new int[buffer.statuses.length * 2];
        int count = 0;
        for (var status : buffer.statuses) {
            if (!status.visible || status.vertexStart < 0 || status.vertexCount <= 0) continue;
            if (count > 0 && ranges[count - 2] + ranges[count - 1] == status.vertexStart)
                ranges[count - 1] += status.vertexCount;
            else {
                ranges[count++] = status.vertexStart;
                ranges[count++] = status.vertexCount;
            }
        }
        return java.util.Arrays.copyOf(ranges, count);
    }

    private static long drawRangeSignature(BufferedModel buffer, boolean drawVisibleRanges) {
        long hash = 1125899906842597L;
        if (!drawVisibleRanges || !buffer.hasSegmentRanges()) {
            return hash * 31 + buffer.vertexCount();
        }
        for (BoneRenderStatus status : buffer.statuses()) {
            if (!status.visible || status.vertexStart < 0 || status.vertexCount <= 0) continue;
            hash = hash * 31 + status.vertexStart;
            hash = hash * 31 + status.vertexCount;
        }
        return hash;
    }

    private static long uploadStatuses(BufferedModel buffer, boolean drawVisibleRanges) {
        boolean segmented = buffer.hasSegmentRanges();
        long hash = statusHash(buffer.statuses, drawVisibleRanges, segmented);
        if (UBO_UPLOAD_CACHE.isReusable(buffer, hash) && buffer.palette != null) return hash;
        // Snapshot before deferring the draw. Several players can share the same geometry.
        var data = FloatBuffer.allocate(buffer.statuses.length * UBO_FLOATS_PER_BONE);
        for (var status : buffer.statuses) {
            BonePaletteWriter.putMatrix(data, status.transform);
            Matrix3f n = status.normal;
            data.put(n.m00()).put(n.m01()).put(n.m02()).put(0);
            data.put(n.m10()).put(n.m11()).put(n.m12()).put(0);
            data.put(n.m20()).put(n.m21()).put(n.m22()).put(0);
            data.put(status.packedLight & 0xffff).put(status.packedLight >>> 16);
            data.put(UboUploadPolicy.visibleUniform(drawVisibleRanges, segmented, status.visible)).put(0);
        }
        buffer.palette = data.array();
        UBO_UPLOAD_CACHE.markUploaded(buffer, hash);
        return hash;
    }

    private static long statusHash(BoneRenderStatus[] statuses, boolean drawVisibleRanges, boolean hasSegmentRanges) {
        long hash = 1125899906842597L;
        boolean hashVisibility = UboUploadPolicy.hashVisibility(drawVisibleRanges, hasSegmentRanges);
        for (BoneRenderStatus status : statuses) {
            hash = hash * 31 + status.packedLight;
            if (hashVisibility) {
                hash = hash * 31 + (status.visible ? 1 : 0);
            }
            hash = hashMatrix(hash, status.transform);
        }
        return hash;
    }

    private static long hashMatrix(long hash, Matrix4f matrix) {
        hash = hash * 31 + Float.floatToIntBits(matrix.m00());
        hash = hash * 31 + Float.floatToIntBits(matrix.m01());
        hash = hash * 31 + Float.floatToIntBits(matrix.m02());
        hash = hash * 31 + Float.floatToIntBits(matrix.m03());
        hash = hash * 31 + Float.floatToIntBits(matrix.m10());
        hash = hash * 31 + Float.floatToIntBits(matrix.m11());
        hash = hash * 31 + Float.floatToIntBits(matrix.m12());
        hash = hash * 31 + Float.floatToIntBits(matrix.m13());
        hash = hash * 31 + Float.floatToIntBits(matrix.m20());
        hash = hash * 31 + Float.floatToIntBits(matrix.m21());
        hash = hash * 31 + Float.floatToIntBits(matrix.m22());
        hash = hash * 31 + Float.floatToIntBits(matrix.m23());
        hash = hash * 31 + Float.floatToIntBits(matrix.m30());
        hash = hash * 31 + Float.floatToIntBits(matrix.m31());
        hash = hash * 31 + Float.floatToIntBits(matrix.m32());
        hash = hash * 31 + Float.floatToIntBits(matrix.m33());
        return hash;
    }

    @FunctionalInterface
    public interface BoneMatrixProvider {
        Matrix4f matrix(int bone);
    }

    @FunctionalInterface
    public interface BoneVisibility {
        boolean visible(int bone);
    }

    @FunctionalInterface
    public interface RuntimeStatusProvider {
        RuntimeBoneRenderStatus status(int bone);
    }

    @FunctionalInterface
    public interface BoneNameStatusProvider {
        RuntimeBoneRenderStatus status(String boneName);
    }

    @FunctionalInterface
    public interface BoneNameMatrixProvider {
        Matrix4f matrix(String boneName);
    }

    @FunctionalInterface
    public interface BoneNameVisibility {
        boolean visible(String boneName);
    }

    @FunctionalInterface
    public interface BoneSegmentVisibility {
        boolean visible(String boneName, String meshName);
    }

    @FunctionalInterface
    public interface JointMatrixProvider {
        Matrix4f matrix(String jointName);
    }

    public static final class DrawSourceScope implements AutoCloseable {
        private final String previous;
        private boolean closed;

        private DrawSourceScope(String previous) {
            this.previous = previous;
        }

        @Override
        public void close() {
            if (closed) return;
            closed = true;
            drawSource = previous;
            BATCH_TRACKER.exitSourceScope();
        }
    }

    private static final class BufferedModel {
        private final GpuBuffer vertexBuffer;
        private com.sgr792.gwo.media.RuntimeDrawable nativeDrawable;
        private boolean invalid() { return nativeDrawable == null && (vertexBuffer == null || vertexBuffer.isClosed()); }
        private void drawNative(boolean visibleOnly) {
            try {
                for (int i=0;i<statuses.length;i++) if (!visibleOnly || statuses[i].visible) com.sgr792.gwo.compat.IrisCompat.drawNative(nativeDrawable,i,null);
            } catch (java.io.IOException failure) { throw new java.io.UncheckedIOException(failure); }
        }
        private final BoneRenderStatus[] statuses;
        private final int vertexCount;
        private float[] palette;

        private BufferedModel(GpuBuffer vertexBuffer, int[] bones, int vertexCount) {
            this.vertexBuffer = vertexBuffer;
            this.statuses = new BoneRenderStatus[bones.length];
            this.vertexCount = vertexCount;
            for (int i = 0; i < bones.length; i++) {
                this.statuses[i] = new BoneRenderStatus(bones[i]);
            }
        }

        private BufferedModel(GpuBuffer vertexBuffer, String[] boneNames, String[] meshNames,
                              int[] vertexStarts, int[] vertexCounts, int vertexCount) {
            this.vertexBuffer = vertexBuffer;
            this.statuses = new BoneRenderStatus[boneNames.length];
            this.vertexCount = vertexCount;
            for (int i = 0; i < boneNames.length; i++) {
                String meshName = i >= meshNames.length ? "" : meshNames[i];
                int vertexStart = vertexStarts == null || i >= vertexStarts.length ? -1 : vertexStarts[i];
                int segmentVertexCount = vertexCounts == null || i >= vertexCounts.length ? -1 : vertexCounts[i];
                this.statuses[i] = new BoneRenderStatus(i, boneNames[i], meshName,
                        vertexStart, segmentVertexCount);
            }
        }

        private GpuBuffer vertexBuffer() {
            return vertexBuffer;
        }

        private int boneCount() {
            return statuses.length;
        }

        private int vertexCount() {
            return vertexCount;
        }

        private BoneRenderStatus[] statuses() {
            return statuses;
        }

        private void close() {
            if (vertexBuffer != null) vertexBuffer.close();
            if (nativeDrawable != null) {
                var drawable = nativeDrawable;
                Runnable release = () -> {
                    try { drawable.close(); } catch (java.io.IOException failure) { throw new java.io.UncheckedIOException(failure); }
                };
                if (RenderSystem.isOnRenderThread()) release.run(); else net.minecraft.client.Minecraft.getInstance().execute(release::run);
                nativeDrawable = null;
            }
            palette = null;
        }

        private boolean hasSegmentRanges() {
            for (BoneRenderStatus status : statuses) {
                if (status.vertexStart >= 0 && status.vertexCount > 0) return true;
            }
            return false;
        }

        private void updateStatuses(Matrix4f poseMatrix, int packedLight,
                                    BoneMatrixProvider matrixProvider, BoneVisibility visibility,
                                    boolean hideInvisibleInUbo) {
            for (BoneRenderStatus status : statuses) {
                status.update(poseMatrix, packedLight, matrixProvider, visibility, hideInvisibleInUbo);
            }
        }

        private void updateStatuses(Matrix4f poseMatrix, int packedLight,
                                    RuntimeStatusProvider statusProvider, BoneVisibility visibility,
                                    boolean hideInvisibleInUbo) {
            for (BoneRenderStatus status : statuses) {
                status.update(poseMatrix, packedLight, statusProvider, visibility, hideInvisibleInUbo);
            }
        }

        private void updateStatuses(Matrix4f poseMatrix, int packedLight,
                                    BoneNameStatusProvider statusProvider, BoneSegmentVisibility visibility,
                                    boolean hideInvisibleInUbo) {
            for (BoneRenderStatus status : statuses) {
                status.update(poseMatrix, packedLight, statusProvider, visibility, hideInvisibleInUbo);
            }
        }

        private void updateStatuses(Matrix4f poseMatrix, int packedLight,
                                    BoneNameMatrixProvider matrixProvider, BoneNameVisibility visibility,
                                    boolean hideInvisibleInUbo) {
            for (BoneRenderStatus status : statuses) {
                status.update(poseMatrix, packedLight, matrixProvider, visibility, hideInvisibleInUbo);
            }
        }

        private void updateStatuses(Matrix4f poseMatrix, int packedLight,
                                    BoneNameMatrixProvider matrixProvider, BoneSegmentVisibility visibility,
                                    boolean hideInvisibleInUbo) {
            for (BoneRenderStatus status : statuses) {
                status.update(poseMatrix, packedLight, matrixProvider, visibility, hideInvisibleInUbo);
            }
        }

        private boolean hasVisibleStatus() {
            for (BoneRenderStatus status : statuses) {
                if (status.visible) return true;
            }
            return false;
        }

    }

    private static final class BoneRenderStatus {
        private final int bone;
        private final String boneName;
        private final String meshName;
        private final int vertexStart;
        private final int vertexCount;
        private final Matrix4f transform = new Matrix4f();
        private final Matrix3f normal = new Matrix3f();
        private int packedLight;
        private boolean visible;

        private BoneRenderStatus(int bone) {
            this(bone, null, "", -1, -1);
        }

        private BoneRenderStatus(int bone, String boneName, String meshName, int vertexStart, int vertexCount) {
            this.bone = bone;
            this.boneName = boneName;
            this.meshName = meshName == null ? "" : meshName;
            this.vertexStart = vertexStart;
            this.vertexCount = vertexCount;
        }

        private void update(Matrix4f poseMatrix, int packedLight,
                            BoneMatrixProvider matrixProvider, BoneVisibility visibility,
                            boolean hideInvisibleInUbo) {
            updateTransform(poseMatrix, matrixProvider.matrix(bone));
            finishUpdate(packedLight, visibility.visible(bone), hideInvisibleInUbo);
        }

        private void update(Matrix4f poseMatrix, int packedLight,
                            RuntimeStatusProvider statusProvider, BoneVisibility visibility,
                            boolean hideInvisibleInUbo) {
            RuntimeBoneRenderStatus runtime = statusProvider.status(bone);
            updateTransform(poseMatrix, runtime == null ? null : runtime.global());
            finishUpdate(packedLight, runtime != null && runtime.visible() && visibility.visible(bone),
                    hideInvisibleInUbo);
        }

        private void update(Matrix4f poseMatrix, int packedLight,
                            BoneNameStatusProvider statusProvider, BoneSegmentVisibility visibility,
                            boolean hideInvisibleInUbo) {
            RuntimeBoneRenderStatus runtime = statusProvider.status(boneName);
            updateTransform(poseMatrix, runtime == null ? null : runtime.global());
            finishUpdate(packedLight, runtime != null && runtime.visible() && visibility.visible(boneName, meshName),
                    hideInvisibleInUbo);
        }

        private void update(Matrix4f poseMatrix, int packedLight,
                            BoneNameMatrixProvider matrixProvider, BoneNameVisibility visibility,
                            boolean hideInvisibleInUbo) {
            updateTransform(poseMatrix, matrixProvider.matrix(boneName));
            finishUpdate(packedLight, visibility.visible(boneName), hideInvisibleInUbo);
        }

        private void update(Matrix4f poseMatrix, int packedLight,
                            BoneNameMatrixProvider matrixProvider, BoneSegmentVisibility visibility,
                            boolean hideInvisibleInUbo) {
            updateTransform(poseMatrix, matrixProvider.matrix(boneName));
            finishUpdate(packedLight, visibility.visible(boneName, meshName), hideInvisibleInUbo);
        }

        private void updateTransform(Matrix4f poseMatrix, Matrix4f boneMatrix) {
            transform.set(poseMatrix);
            if (boneMatrix != null) transform.mul(boneMatrix);
            normal.set(transform).normal();
        }

        private void finishUpdate(int packedLight, boolean visible, boolean hideInvisibleInUbo) {
            this.packedLight = packedLight;
            this.visible = visible;
            hideTransformIfInvisible(hideInvisibleInUbo);
        }

        private void hideTransformIfInvisible(boolean hideInvisibleInUbo) {
            if (!hideInvisibleInUbo || visible) return;
            transform.zero();
            transform.m30(0.0F);
            transform.m31(-100000.0F);
            transform.m32(0.0F);
            transform.m33(1.0F);
            normal.zero();
        }
    }

}
