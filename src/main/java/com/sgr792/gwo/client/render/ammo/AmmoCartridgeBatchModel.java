package com.sgr792.gwo.client.render.ammo;

import net.minecraft.client.renderer.rendertype.RenderTypes;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.sgr792.gwo.client.GltfModelCache;
import com.sgr792.gwo.client.model.bone.BoneMeshModel;
import com.sgr792.gwo.client.model.bone.BoneModelData;
import com.sgr792.gwo.client.model.bone.BoneVertex;
import com.sgr792.gwo.client.render.gpu.BufferedGltfModelRenderer;
import com.sgr792.gwo.client.render.gpu.GltfRenderMaterial;
import com.sgr792.gwo.content.AmmoDefinition;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import com.sgr792.gwo.client.render.GwoGeometryBatch;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * A fixed-capacity cartridge batch. Geometry is uploaded once with one virtual bone per
 * cartridge; each frame only the final animated slot matrices are uploaded to the existing
 * GWO bone UBO. This keeps a 30/60-round magazine to one opaque material draw.
 */
public final class AmmoCartridgeBatchModel {
    private static final int MAX_INSTANCES = 256;
    private static final Map<Key, AmmoCartridgeBatchModel> CACHE = new HashMap<>();

    private final AmmoDefinition.ModelSettings settings;
    private final GltfModelCache.BakedGltfModel source;
    private final List<BoneVertex> sourceVertices;
    private final BoneMeshModel batch;
    private final BoneMeshModel directInstance;
    private final List<String> instanceBones;

    private AmmoCartridgeBatchModel(AmmoDefinition.ModelSettings settings, int instanceCapacity) {
        this.settings = settings;
        this.source = settings == null || settings.model() == null ? null : GltfModelCache.get(settings.model());
        this.sourceVertices = nativeBacked() ? List.of() : bindPoseVertices(source == null ? null : source.boneMeshModel());
        int capacity = Math.clamp(instanceCapacity, 1, MAX_INSTANCES);
        this.instanceBones = instanceBoneNames(capacity);
        this.batch = bakeBatch(sourceVertices, instanceBones);
        this.directInstance = bakeBatch(sourceVertices, instanceBoneNames(1));
    }

    public static AmmoCartridgeBatchModel get(AmmoDefinition.ModelSettings settings, int instanceCapacity) {
        if (settings == null || !settings.renderable() || instanceCapacity <= 0 || instanceCapacity > MAX_INSTANCES) {
            return null;
        }
        Key key = new Key(settings, instanceCapacity);
        return CACHE.computeIfAbsent(key, ignored -> new AmmoCartridgeBatchModel(settings, instanceCapacity));
    }

    public static void clear() {
        CACHE.clear();
    }

    public boolean valid() {
        return source != null && !source.isEmpty() && (nativeBacked()
                || !sourceVertices.isEmpty() && batch != null && !batch.isEmpty());
    }

    public boolean nativeBacked() { return source != null && source.hasNativePose(); }
    public GltfModelCache.BakedGltfModel nativeModel() {
        if (!nativeBacked()) throw new IllegalStateException("No native cartridge model");
        return source;
    }
    public Vector3f nativePreviewCenter() {
        var bounds = com.sgr792.gwo.client.ModelPreviewBounds.measure(nativeModel());
        return bounds == null ? new Vector3f() : new Vector3f(
                (bounds.minX()+bounds.maxX())*.5f, (bounds.minY()+bounds.maxY())*.5f, (bounds.minZ()+bounds.maxZ())*.5f);
    }

    public int capacity() {
        return instanceBones.size();
    }

    /** Immutable geometry used by the mutually exclusive first-person DIRECT backend. */
    public BoneMeshModel directBoneMesh() {
        return directInstance;
    }

    /** Shared material for buffered cartridge batches and direct cartridge draws. */
    public GltfRenderMaterial directMaterial() {
        return material(settings);
    }

    /** Copies a marker transform and applies the content-authored cartridge scale. */
    public void copyDirectTransform(Matrix4f source, Matrix4f destination) {
        if (destination == null) return;
        if (source == null) destination.identity();
        else destination.set(source);
        float scale = settings == null ? 1.0F : settings.scale();
        if (Float.isFinite(scale) && Math.abs(scale - 1.0F) > 1.0E-6F) destination.scale(scale);
    }

    /** Renders packed visible matrices; unused virtual bones remain outside the draw range. */
    public boolean render(List<Matrix4f> matrices, PoseStack.Pose gunPose,
                          GwoGeometryBatch buffers, int packedLight, int packedOverlay) {
        if (!valid() || matrices == null || matrices.isEmpty() || gunPose == null || buffers == null) return false;
        int visible = Math.min(matrices.size(), instanceBones.size());
        if (visible <= 0) return false;
        GltfRenderMaterial material = material(settings);
        if (nativeBacked()) {
            boolean rendered = false;
            Matrix4f root = new Matrix4f();
            try (BufferedGltfModelRenderer.DrawSourceScope ignored = BufferedGltfModelRenderer.drawSource("ammo_cartridge")) {
                for (int i=0;i<visible;i++) {
                    Matrix4f matrix = matrices.get(i);
                    if (matrix == null) continue;
                    root.set(gunPose.pose()).mul(scaled(matrix,settings.scale()));
                    if (!BufferedGltfModelRenderer.renderNativeRest(source,material,root,packedLight)) return false;
                    rendered = true;
                }
            }
            return rendered;
        }
        Map<String, Matrix4f> transforms = new HashMap<>(visible);
        for (int i = 0; i < visible; i++) {
            Matrix4f matrix = matrices.get(i);
            if (matrix != null) transforms.put(instanceBones.get(i), scaled(matrix, settings.scale()));
        }
        if (transforms.isEmpty()) return false;
        try (BufferedGltfModelRenderer.DrawSourceScope ignored =
                     BufferedGltfModelRenderer.drawSource("ammo_cartridge")) {
            boolean rendered = BufferedGltfModelRenderer.renderBoneMeshModel(
                    this, batch, material, gunPose.pose(), packedLight,
                    boneName -> transforms.getOrDefault(boneName, new Matrix4f()),
                    (boneName, meshName) -> transforms.containsKey(boneName),
                    RenderTypes.entityCutout(material.diffuse()));
            if (rendered) return true;
        }
        renderCpu(transforms, gunPose, buffers, packedLight, packedOverlay, material);
        return true;
    }

    private void renderCpu(Map<String, Matrix4f> transforms, PoseStack.Pose gunPose,
                           GwoGeometryBatch buffers, int packedLight, int packedOverlay,
                           GltfRenderMaterial material) {
        VertexConsumer consumer = buffers.getBuffer(RenderTypes.entityCutout(material.diffuse()));
        PoseStack poseStack = new PoseStack();
        for (String boneName : instanceBones) {
            Matrix4f transform = transforms.get(boneName);
            if (transform == null) continue;
            poseStack.last().pose().set(gunPose.pose()).mul(transform);
            PoseStack.Pose pose = poseStack.last();
            int corner = 0;
            for (BoneVertex vertex : sourceVertices) {
                emit(consumer, pose, vertex, packedLight, packedOverlay);
                if (++corner % 3 == 0) emit(consumer, pose, vertex, packedLight, packedOverlay);
            }
        }
    }

    private static void emit(VertexConsumer consumer, PoseStack.Pose pose,
                             BoneVertex vertex, int packedLight, int packedOverlay) {
        consumer.addVertex(pose, vertex.x(), vertex.y(), vertex.z())
                .setColor(255, 255, 255, 255)
                .setUv(vertex.u(), vertex.v())
                .setOverlay(packedOverlay == 0 ? OverlayTexture.NO_OVERLAY : packedOverlay)
                .setLight(packedLight)
                .setNormal(pose, vertex.normalX(), vertex.normalY(), vertex.normalZ());
    }

    private static Matrix4f scaled(Matrix4f matrix, float scale) {
        Matrix4f result = new Matrix4f(matrix);
        if (Float.isFinite(scale) && Math.abs(scale - 1.0F) > 1.0E-6F) result.scale(scale);
        return result;
    }

    private static GltfRenderMaterial material(AmmoDefinition.ModelSettings value) {
        return new GltfRenderMaterial(value.texture(), value.normal(), value.specular(),
                value.roughness(), value.metallic(), value.emissive(),
                value.specularStrength(), value.roughnessValue(),
                value.metallicValue(), value.emissiveStrength());
    }

    private static BoneMeshModel bakeBatch(List<BoneVertex> sourceVertices, List<String> boneNames) {
        if (sourceVertices == null || sourceVertices.isEmpty() || boneNames.isEmpty()) return null;
        List<BoneModelData> bones = new ArrayList<>(boneNames.size());
        int sourceIndex = 0;
        for (int i = 0; i < boneNames.size(); i++) {
            BoneModelData bone = new BoneModelData(i, boneNames.get(i), null, new Matrix4f(), new Matrix4f());
            for (BoneVertex vertex : sourceVertices) {
                sourceIndex = push(bone, vertex, sourceIndex);
            }
            bones.add(bone);
        }
        return new BoneMeshModel(bones.getFirst(), bones);
    }

    private static int push(BoneModelData bone, BoneVertex vertex, int sourceIndex) {
        bone.pushVertex(vertex.x(), vertex.y(), vertex.z(), vertex.u(), vertex.v(),
                vertex.normalX(), vertex.normalY(), vertex.normalZ(),
                sourceIndex, "cartridge");
        return sourceIndex + 1;
    }

    /**
     * Reconstructs model-space bind-pose geometry from the bone mesh while preserving the
     * imported per-vertex normals. GltfModelCache.triangles() intentionally substitutes face
     * normals, which is useful for its legacy triangle path but makes round cartridges faceted.
     */
    static List<BoneVertex> bindPoseVertices(BoneMeshModel model) {
        if (model == null || model.isEmpty()) return List.of();
        List<BoneVertex> result = new ArrayList<>(model.vertexCount());
        for (BoneMeshModel.Segment segment : model.renderableSegments()) {
            BoneModelData sourceBone = model.bone(segment.boneId());
            if (sourceBone == null) continue;
            Matrix4f bind = sourceBone.bindGlobal();
            Matrix3f bindNormal = new Matrix3f();
            bind.normal(bindNormal);
            for (BoneVertex vertex : segment.vertices()) {
                Vector3f position = bind.transformPosition(new Vector3f(vertex.x(), vertex.y(), vertex.z()));
                Vector3f normal = bindNormal.transform(
                        new Vector3f(vertex.normalX(), vertex.normalY(), vertex.normalZ()));
                if (normal.lengthSquared() > 1.0E-12F) normal.normalize();
                result.add(new BoneVertex(position.x, position.y, position.z, vertex.u(), vertex.v(),
                        normal.x, normal.y, normal.z, vertex.sourceIndex(), vertex.meshName()));
            }
        }
        return List.copyOf(result);
    }

    private static List<String> instanceBoneNames(int capacity) {
        List<String> names = new ArrayList<>(capacity);
        for (int i = 0; i < capacity; i++) names.add(String.format("ammo_instance_%03d", i));
        return List.copyOf(names);
    }

    private record Key(AmmoDefinition.ModelSettings settings, int capacity) {}
}
