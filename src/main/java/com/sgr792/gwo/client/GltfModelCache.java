package com.sgr792.gwo.client;

import com.sgr792.gwo.client.animation.BoneAnimationBuilder;
import com.sgr792.gwo.client.animation.GunAnimationCache;
import com.sgr792.gwo.client.jme.GwoJmeModelLoader;
import com.sgr792.gwo.client.jme.JmeRuntimeModel;
import com.sgr792.gwo.client.model.MeshNormalResolver;
import com.sgr792.gwo.client.model.bone.BoneGltfModelConverter;
import com.sgr792.gwo.client.model.bone.BoneMeshModel;
import com.sgr792.gwo.client.render.TransparentNodeMatcher;
import com.jme3.anim.Armature;
import com.jme3.anim.AnimClip;
import com.jme3.anim.AnimComposer;
import com.jme3.anim.AnimTrack;
import com.jme3.anim.Joint;
import com.jme3.anim.SkinningControl;
import com.jme3.anim.TransformTrack;
import com.jme3.anim.util.HasLocalTransform;
import com.jme3.math.Quaternion;
import com.jme3.scene.Geometry;
import com.jme3.scene.Mesh;
import com.jme3.scene.Spatial;
import com.jme3.scene.mesh.IndexBuffer;
import com.mojang.logging.LogUtils;
import java.nio.Buffer;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.ShortBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Predicate;
import net.minecraft.resources.Identifier;
import org.joml.Matrix4f;
import org.joml.Vector2f;
import org.joml.Vector3f;
import org.slf4j.Logger;

public final class GltfModelCache {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Map<ModelKey, BakedGltfModel> CACHE = new ConcurrentHashMap<>();
    private static final Map<ModelKey, CompletableFuture<BakedGltfModel>> PREPARES = new ConcurrentHashMap<>();
    private static final Map<ModelKey, Long> FAILED_AT = new ConcurrentHashMap<>();
    private static final Map<ModelKey, String> FAILURE_DETAILS = new ConcurrentHashMap<>();
    private static final AtomicLong CACHE_GENERATION = new AtomicLong();
    private static final ExecutorService MODEL_PRELOADER = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "GWO model preloader");
        thread.setDaemon(true);
        return thread;
    });
    private static final Set<String> EMBEDDED_ARM_NODE_NAMES = Set.of(
            "leftarmmodel",
            "leftarmlayermodel",
            "leftarmslimmodel",
            "leftarmlayerslimmodel",
            "rightarmmodel",
            "rightarmlayermodel",
            "rightarmslimmodel",
            "rightarmlayerslimmodel",
            "leftarm",
            "rightarm",
            "leftarmlayer",
            "rightarmlayer",
            "leftarmouter",
            "rightarmouter",
            "leftarminner",
            "rightarminner",
            "leftarmslim",
            "rightarmslim",
            "leftarmlayerslim",
            "rightarmlayerslim",
            "lmale",
            "rmale",
            "lslim",
            "rslim",
            "lmalelayer",
            "rmalelayer",
            "lslimlayer",
            "rslimlayer",
            "innerl",
            "innerr",
            "leftarmbiped",
            "rightarmbiped");
    private static final BakedGltfModel MISSING = new BakedGltfModel(
            List.of(), List.of(), Map.of(), Map.of(), Map.of(), GunAnimationCache.empty(), null, null);

    private GltfModelCache() {}

    public static BakedGltfModel get(Identifier location) {
        if (location == null) return MISSING;
        return get(new ModelKey(location, false));
    }

    public static BakedGltfModel getGun(Identifier location) {
        if (location == null) return MISSING;
        return get(new ModelKey(location, true));
    }

    public static void prepare(Identifier location) {
        if (location != null) prepare(new ModelKey(location, false));
    }

    public static void prepareGun(Identifier location) {
        if (location != null) prepare(new ModelKey(location, true));
    }

    public static BakedGltfModel getIfReady(Identifier location) {
        return location == null ? null : getIfReady(new ModelKey(location, false));
    }

    public static BakedGltfModel getGunIfReady(Identifier location) {
        return location == null ? null : getIfReady(new ModelKey(location, true));
    }

    /** Observes a failed decode without starting another load or confusing it with pending work. */
    public static String failureReason(Identifier location, boolean gun) {
        if (location == null) return "";
        var key = new ModelKey(location, gun);
        String failure = FAILURE_DETAILS.getOrDefault(key, "");
        var future = PREPARES.get(key);
        return !failure.isBlank() ? failure : future != null && (future.isCompletedExceptionally() || future.isCancelled())
                ? "Model preparation failed or was cancelled: " + location : "";
    }

    /** A manual retry only discards failed entries. Successful/in-use models remain valid. */
    public static void retryFailed() {
        for (ModelKey key : List.copyOf(FAILED_AT.keySet())) {
            CACHE.remove(key, MISSING);
            var future = PREPARES.get(key);
            if (future != null && future.isDone()) PREPARES.remove(key, future);
            FAILED_AT.remove(key);
            FAILURE_DETAILS.remove(key);
        }
        PREPARES.entrySet().removeIf(entry -> entry.getValue().isCompletedExceptionally() || entry.getValue().isCancelled());
    }

    /**
     * Numeric geometry retained by this cache plus one estimated NEW_ENTITY GPU copy per model.
     * This is an admission estimate, not JVM/driver measured allocation. Native-private storage,
     * object headers, animation banks, material variants and driver overhead remain unmeasured.
     */
    public static GeometryMemory geometryMemory() {
        Set<BakedGltfModel> unique = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        unique.addAll(CACHE.values());
        unique.remove(MISSING);
        long cpu = 0, gpu = 0;
        int nativeUnknown = 0;
        for (BakedGltfModel model : unique) {
            cpu += model.geometryNumericBytes;
            gpu += model.gpuGeometryEstimateBytes;
            if (model.hasNativeDrawable() || model.hasNativeWeightedDrawable()) nativeUnknown++;
        }
        return new GeometryMemory(cpu, gpu, unique.size(), nativeUnknown);
    }

    public record GeometryMemory(long cpuNumericBytes, long gpuEstimateBytes, int models, int nativeUnknownModels) {
        public long estimatedBytes() { return cpuNumericBytes + gpuEstimateBytes; }
    }

    public static void clear() {
        com.sgr792.gwo.client.render.gpu.NativeModelDraw.clear();
        CACHE_GENERATION.incrementAndGet();
        PREPARES.values().forEach(future -> future.cancel(true));
        PREPARES.clear();
        CACHE.values().forEach(BakedGltfModel::close);
        CACHE.clear();
        FAILED_AT.clear();
        FAILURE_DETAILS.clear();
        GwoJmeModelLoader.clear();
    }

    private static BakedGltfModel get(ModelKey key) {
        expireFailure(key);
        BakedGltfModel cached = CACHE.get(key);
        if (cached != null) return cached;
        CompletableFuture<BakedGltfModel> prepared = PREPARES.get(key);
        if (prepared != null) {
            BakedGltfModel model = prepared.join();
            BakedGltfModel existing = CACHE.putIfAbsent(key, model);
            return existing == null ? model : existing;
        }
        return CACHE.computeIfAbsent(key, GltfModelCache::load);
    }

    private static void prepare(ModelKey key) {
        expireFailure(key);
        if (CACHE.containsKey(key)) return;
        long generation = CACHE_GENERATION.get();
        CompletableFuture<BakedGltfModel> future = PREPARES.computeIfAbsent(key, ignored -> {
            CompletableFuture<BakedGltfModel> loading = CompletableFuture.supplyAsync(() -> load(key, generation), MODEL_PRELOADER);
            return loading.thenApply(model -> {
                if (CACHE_GENERATION.get() == generation) {
                    CACHE.putIfAbsent(key, model);
                } else if (model != MISSING) {
                    model.close();
                }
                return model;
            });
        });
        // Attach removal after insertion, including when a warmed asset finishes immediately.
        future.whenComplete((model, error) -> PREPARES.remove(key, future));
    }

    private static BakedGltfModel getIfReady(ModelKey key) {
        expireFailure(key);
        BakedGltfModel cached = CACHE.get(key);
        if (cached != null) return cached == MISSING ? null : cached;
        CompletableFuture<BakedGltfModel> future = PREPARES.get(key);
        if (future == null) {
            prepare(key);
            return null;
        }
        if (future == null || !future.isDone() || future.isCompletedExceptionally() || future.isCancelled()) {
            return null;
        }
        BakedGltfModel model = future.join();
        if (model == MISSING) return null;
        BakedGltfModel existing = CACHE.putIfAbsent(key, model);
        return existing == null ? model : existing;
    }

    private static BakedGltfModel load(ModelKey key) {
        return load(key, CACHE_GENERATION.get());
    }

    private static BakedGltfModel load(ModelKey key, long generation) {
        Identifier location = key.location();
        try {
            // GwoJmeAssetLocator resolves ordinary Minecraft resources first and
            // external content packs second.  Restricting this path to pack files
            // made built-in animated block assets impossible to load.
            BakedGltfModel model = bakeWithJme(location, key.filterEmbeddedArms());
            if (CACHE_GENERATION.get() == generation) {
                if (model == MISSING) {
                    FAILED_AT.put(key, System.nanoTime());
                    FAILURE_DETAILS.put(key, "Model could not be decoded: " + location);
                } else {
                    FAILED_AT.remove(key);
                    FAILURE_DETAILS.remove(key);
                }
            }
            return model;
        } catch (Exception exception) {
            LOGGER.error("Failed to load glTF model {}", location, exception);
            if (CACHE_GENERATION.get() == generation) {
                Throwable cause = exception;
                Set<Throwable> visited = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
                while (cause.getCause() != null && visited.add(cause)) cause = cause.getCause();
                String reason = "Model decode failed: " + location + " (" + cause.getClass().getSimpleName()
                        + ": " + String.valueOf(cause.getMessage()) + ")";
                FAILURE_DETAILS.put(key, reason.length() > 400 ? reason.substring(0, 400) : reason);
            }
        }
        LOGGER.warn("Could not find glTF model {} in built-in resources or GWO content packs", location);
        if (CACHE_GENERATION.get() == generation) FAILED_AT.put(key, System.nanoTime());
        return MISSING;
    }

    private static void expireFailure(ModelKey key) {
        Long failed = FAILED_AT.get(key);
        if (failed != null && System.nanoTime() - failed >= 1_000_000_000L
                && FAILED_AT.remove(key, failed)) {
            CACHE.remove(key, MISSING);
            FAILURE_DETAILS.remove(key);
            CompletableFuture<BakedGltfModel> future = PREPARES.get(key);
            if (future != null && future.isDone()) PREPARES.remove(key, future);
        }
    }

    private static BakedGltfModel bakeWithJme(Identifier location, boolean filterEmbeddedArms) {
        try {
            BakedGltfModel model = bakeJme(location, filterEmbeddedArms);
            LOGGER.info("Loaded model {} through the shared scene importer", location);
            return model;
        } catch (Exception exception) {
            LOGGER.error("Failed to load model {} through the shared scene importer", location, exception);
            throw new IllegalStateException("Model import failed for " + location, exception);
        }
    }

    private static BakedGltfModel bakeJme(Identifier location, boolean filterEmbeddedArms) {
        GwoJmeModelLoader.LoadedModel loaded = GwoJmeModelLoader.loadModel(location);
        try {
            var protectedModel = com.sgr792.gwo.client.jme.ProtectedRuntimeModels.find(location);
            boolean nativeOnly = protectedModel != null && protectedModel.description().has("nativeRigid");
            BakedGltfModel baked = nativeOnly ? NativeRigidModelDescription.decode(
                    protectedModel.description().getAsJsonObject("nativeRigid").getAsJsonObject(filterEmbeddedArms?"noArms":"all"), loaded)
                    : bakeLoaded(loaded, location.toString(), filterEmbeddedArms);
            if (nativeOnly && !com.sgr792.gwo.client.jme.ProtectedRuntimeModels.hasDrawable(protectedModel, filterEmbeddedArms))
                throw new IllegalStateException("Native-only model is missing its render payload");
            if (protectedModel != null && com.sgr792.gwo.client.jme.ProtectedRuntimeModels.hasDrawable(protectedModel, filterEmbeddedArms)) {
                baked.nativeDrawable = () -> com.sgr792.gwo.client.jme.ProtectedRuntimeModels.drawable(protectedModel, filterEmbeddedArms);
            }
            if (protectedModel != null && com.sgr792.gwo.client.jme.ProtectedRuntimeModels.hasWeightedDrawable(protectedModel, filterEmbeddedArms)) {
                baked.nativeWeightedDrawable = () -> com.sgr792.gwo.client.jme.ProtectedRuntimeModels.weightedDrawable(protectedModel, filterEmbeddedArms);
            }
            if (nativeOnly) {
                baked.nativeClipCompatibility=clip->com.sgr792.gwo.client.jme.ProtectedRuntimeModels.compatible(protectedModel,filterEmbeddedArms,clip);
                baked.nativeAnimatedPose=animations->com.sgr792.gwo.client.jme.ProtectedRuntimeModels.openPose(protectedModel,filterEmbeddedArms,animations);
                baked.nativeRestPose = () -> {
                    try { return protectedModel.nativeModel().openPose(protectedModel.path(),
                            (filterEmbeddedArms ? "noArms" : "all") + "/embedded"); }
                    catch (java.io.IOException failure) { throw new java.io.UncheckedIOException(failure); }
                };
            }
            if(nativeOnly&&!baked.nativeDeformingMeshes.isEmpty()&&!baked.hasNativeWeightedDrawable())
                throw new java.io.IOException("Missing native weighted render payload");
            return baked;
        } catch (java.io.IOException failure) { throw new java.io.UncheckedIOException(failure); }
    }

    // Shared with the author-side render compiler so rigid assignment, normals and arm
    // filtering cannot drift between protected assets and ordinary development assets.
    private static BakedGltfModel bakeLoaded(GwoJmeModelLoader.LoadedModel loaded,
                                             String location, boolean filterEmbeddedArms) {
        Spatial spatial = loaded.spatial();
        SkinningControl control = loaded.control();
        if (loaded.skinningControlCount() > 1) {
            LOGGER.warn("glTF model {} contains {} armatures; only the first armature is used. "
                    + "Merge armatures before export to keep attachments and animation transforms deterministic.",
                    location, loaded.skinningControlCount());
        }
        GunAnimationCache.AnimationSet embeddedAnimations = loaded.runtimeAnimations()!=null ? loaded.runtimeAnimations() : embeddedAnimations(spatial);
        if (control == null) {
            return bakeStaticJme(spatial, embeddedAnimations, filterEmbeddedArms);
        }

        Armature armature = control.getArmature();
        Map<Integer, JmeBoneData> bones = new HashMap<>();
        Set<String> jointNames = new HashSet<>();
        Set<String> duplicateJointNames = new HashSet<>();
        for (Joint joint : armature.getJointList()) {
            JmeBoneData bone = new JmeBoneData(joint.getId(), joint.getName());
            if (!jointNames.add(bone.name)) duplicateJointNames.add(bone.name);
            bone.localTransform = localTransform(joint);
            Joint parent = joint.getParent();
            bone.parentName = parent == null ? null : parent.getName();
            bones.put(joint.getId(), bone);
        }
        if (!duplicateJointNames.isEmpty()) {
            LOGGER.warn("glTF model {} contains duplicate joint names {}; animation channels and attachment "
                    + "markers require unique joint names", location, duplicateJointNames);
        }
        for (Joint joint : armature.getJointList()) {
            JmeBoneData bone = bones.get(joint.getId());
            if (joint.getParent() != null) {
                JmeBoneData parent = bones.get(joint.getParent().getId());
                if (parent != null) parent.children.add(bone);
            }
        }
        for (JmeBoneData bone : bones.values()) {
            computeGlobalTransform(bone, bones);
        }

        Map<String, Vector3f> anchors = new HashMap<>();
        Map<String, NodeInfo> nodeInfos = new HashMap<>();
        for (JmeBoneData bone : bones.values()) {
            anchors.put(bone.name, bone.globalTransform.getTranslation(new Vector3f()));
            nodeInfos.put(bone.name, new NodeInfo(bone.parentName,
                    new Matrix4f(bone.localTransform), new Matrix4f(bone.globalTransform)));
        }

        List<Triangle> allTriangles = new ArrayList<>();
        List<NodeMesh> nodeMeshes = new ArrayList<>();
        spatial.depthFirstTraversal(child -> {
            if (child instanceof Geometry geometry) {
                if (filterEmbeddedArms && isEmbeddedArmSpatial(geometry)) return;
                Mesh mesh = geometry.getMesh();
                if (mesh != null) {
                    List<Triangle> triangles = loadJmeMesh(mesh, bones);
                    allTriangles.addAll(triangles);
                    String meshName = BoneGltfModelConverter.geometryName(geometry);
                    nodeMeshes.add(new NodeMesh(meshName, new Vector3f(), List.of(meshName),
                            new Matrix4f(), 0, List.copyOf(triangles), sections(triangles)));
                }
            }
        });

        List<String> joints = bones.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .map(entry -> entry.getValue().name)
                .toList();
        List<Matrix4f> inverseBindMatrices = new ArrayList<>();
        for (String joint : joints) {
            JmeBoneData bone = bones.values().stream()
                    .filter(candidate -> candidate.name.equals(joint))
                    .findFirst()
                    .orElse(null);
            inverseBindMatrices.add(bone == null || bone.globalTransform == null
                    ? new Matrix4f()
                    : new Matrix4f(bone.globalTransform).invert());
        }
        Map<Integer, Skin> skins = Map.of(0, new Skin(joints, List.copyOf(inverseBindMatrices)));

        JmeRuntimeModel runtime = new JmeRuntimeModel(spatial, control, runtimeBones(bones));
        Predicate<Geometry> geometryFilter = filterEmbeddedArms ? GltfModelCache::isEmbeddedArmSpatial : geometry -> false;
        BoneMeshModel boneMeshModel = BoneGltfModelConverter.convert(spatial, control, bones, geometryFilter);
        LOGGER.info("Baked jME glTF model with {} triangles and {} bones", allTriangles.size(), bones.size());
        return new BakedGltfModel(List.copyOf(allTriangles), List.copyOf(nodeMeshes), Map.copyOf(anchors),
                Map.copyOf(nodeInfos), skins, embeddedAnimations, runtime, boneMeshModel);
    }

    private static BakedGltfModel bakeStaticJme(Spatial spatial, GunAnimationCache.AnimationSet embeddedAnimations,
                                               boolean filterEmbeddedArms) {
        return RigidModelBaker.bake(spatial, embeddedAnimations,
                child -> filterEmbeddedArms && isEmbeddedArmSpatial(child));
    }

    private static boolean isEmbeddedArmSpatial(Spatial spatial) {
        Spatial current = spatial;
        while (current != null) {
            if (isEmbeddedArmName(current.getName())) return true;
            current = current.getParent();
        }
        return false;
    }

    private static boolean isEmbeddedArmName(String name) {
        if (name == null || name.isBlank()) return false;
        String normalized = name.toLowerCase(Locale.ROOT)
                .replace(" ", "")
                .replace("-", "")
                .replace("_", "");
        return EMBEDDED_ARM_NODE_NAMES.contains(normalized);
    }

    private static List<JmeRuntimeModel.Bone> runtimeBones(Map<Integer, JmeBoneData> bones) {
        return bones.values().stream()
                .sorted((a, b) -> Integer.compare(a.index, b.index))
                .map(bone -> new JmeRuntimeModel.Bone(
                        bone.index,
                        bone.name,
                        bone.parentName,
                        bone.localTransform,
                        bone.globalTransform))
                .toList();
    }

    private static Matrix4f localTransform(Joint joint) {
        com.jme3.math.Vector3f translation = joint.getLocalTranslation();
        Quaternion rotation = joint.getLocalRotation();
        com.jme3.math.Vector3f scale = joint.getLocalScale();
        return new Matrix4f()
                .translation(translation.x, translation.y, translation.z)
                .rotate(new org.joml.Quaternionf(rotation.getX(), rotation.getY(), rotation.getZ(), rotation.getW()).normalize())
                .scale(scale.x, scale.y, scale.z);
    }

    private static Matrix4f computeGlobalTransform(JmeBoneData bone, Map<Integer, JmeBoneData> bones) {
        if (bone.globalTransform != null) return bone.globalTransform;
        if (bone.parentName == null || bone.parentName.isBlank()) {
            bone.globalTransform = new Matrix4f(bone.localTransform);
            return bone.globalTransform;
        }
        JmeBoneData parent = bones.values().stream()
                .filter(candidate -> bone.parentName.equals(candidate.name))
                .findFirst()
                .orElse(null);
        bone.globalTransform = parent == null
                ? new Matrix4f(bone.localTransform)
                : new Matrix4f(computeGlobalTransform(parent, bones)).mul(bone.localTransform);
        return bone.globalTransform;
    }

    private static List<Triangle> loadJmeMesh(Mesh mesh, Map<Integer, JmeBoneData> bones) {
        FloatBuffer positions = mesh.getFloatBuffer(com.jme3.scene.VertexBuffer.Type.Position);
        if (positions == null) return List.of();
        FloatBuffer normals = mesh.getFloatBuffer(com.jme3.scene.VertexBuffer.Type.Normal);
        FloatBuffer uvs = mesh.getFloatBuffer(com.jme3.scene.VertexBuffer.Type.TexCoord);
        IndexBuffer indexBuffer = mesh.getIndexBuffer();
        if (indexBuffer == null) return List.of();
        com.jme3.scene.VertexBuffer boneIndexBuffer = mesh.getBuffer(com.jme3.scene.VertexBuffer.Type.BoneIndex);
        FloatBuffer boneWeights = mesh.getFloatBuffer(com.jme3.scene.VertexBuffer.Type.BoneWeight);
        int boneComponents = boneIndexBuffer == null ? 0 : boneIndexBuffer.getNumComponents();
        Buffer boneIndexData = boneIndexBuffer == null ? null : boneIndexBuffer.getDataReadOnly();
        int[] indices = new int[indexBuffer.size()];
        for (int i = 0; i < indices.length; i++) {
            indices[i] = indexBuffer.get(i);
        }
        List<Triangle> triangles = new ArrayList<>();
        Map<Integer, Vertex> importedVertexCache = new HashMap<>();
        for (int i = 0; i + 2 < indices.length; i += 3) {
            int first = indices[i];
            int second = indices[i + 1];
            int third = indices[i + 2];
            Vector3f face = MeshNormalResolver.faceNormal(positions, first, second, third);
            Vertex a = jmeVertex(positions, normals, uvs, boneIndexData, boneWeights, boneComponents,
                    first, bones, face, importedVertexCache);
            Vertex b = jmeVertex(positions, normals, uvs, boneIndexData, boneWeights, boneComponents,
                    second, bones, face, importedVertexCache);
            Vertex c = jmeVertex(positions, normals, uvs, boneIndexData, boneWeights, boneComponents,
                    third, bones, face, importedVertexCache);
            if (a == null || b == null || c == null) continue;
            int dominantJoint = a.dominantJoint() == b.dominantJoint() && b.dominantJoint() == c.dominantJoint()
                    ? a.dominantJoint()
                    : -1;
            triangles.add(new Triangle(a, b, c, 0, dominantJoint));
        }
        return List.copyOf(triangles);
    }

    private static Vertex jmeVertex(FloatBuffer positions, FloatBuffer normals, FloatBuffer uvs,
                                    Buffer boneIndexData, FloatBuffer boneWeights, int boneComponents,
                                    int vertexIndex, Map<Integer, JmeBoneData> bones, Vector3f faceNormal,
                                    Map<Integer, Vertex> importedVertexCache) {
        boolean importedNormal = MeshNormalResolver.hasUsableImportedNormal(normals, vertexIndex);
        if (importedNormal) {
            Vertex cached = importedVertexCache.get(vertexIndex);
            if (cached != null) return cached;
        }
        int[] joints = new int[] {0, 0, 0, 0};
        float[] weights = new float[] {1.0F, 0.0F, 0.0F, 0.0F};
        int dominant = 0;
        float dominantWeight = boneWeights == null || boneComponents <= 0 ? 1.0F : Float.NEGATIVE_INFINITY;
        if (boneIndexData != null && boneWeights != null && boneComponents > 0) {
            weights = new float[] {0.0F, 0.0F, 0.0F, 0.0F};
        }
        for (int i = 0; i < Math.min(4, boneComponents); i++) {
            float weight = boneWeights == null ? (i == 0 ? 1.0F : 0.0F) : boneWeights.get(vertexIndex * boneComponents + i);
            int joint = boneIndexData == null ? 0 : bufferInt(boneIndexData, vertexIndex * boneComponents + i);
            joints[i] = joint;
            weights[i] = weight;
            if (weight > dominantWeight) {
                dominantWeight = weight;
                dominant = joint;
            }
        }
        JmeBoneData bone = bones.get(dominant);
        if (bone == null) return null;
        Vector3f position = new Vector3f(
                positions.get(vertexIndex * 3),
                positions.get(vertexIndex * 3 + 1),
                positions.get(vertexIndex * 3 + 2));
        Vector3f normal = MeshNormalResolver.importedOrFace(normals, vertexIndex, faceNormal);
        Vector2f uv = uvs == null ? new Vector2f(0.5F, 0.5F) : new Vector2f(
                uvs.get(vertexIndex * 2),
                uvs.get(vertexIndex * 2 + 1));
        Vertex resolved = new Vertex(position, new Vector3f(position), normal, uv, joints, weights, dominant);
        if (importedNormal) importedVertexCache.put(vertexIndex, resolved);
        return resolved;
    }

    public static int bufferInt(Buffer buffer, int index) {
        return switch (buffer) {
            case ByteBuffer bytes -> bytes.get(index) & 0xFF;
            case ShortBuffer shorts -> shorts.get(index) & 0xFFFF;
            case IntBuffer ints -> ints.get(index);
            default -> 0;
        };
    }

    private static List<Section> sections(List<Triangle> triangles) {
        Map<Integer, List<Triangle>> grouped = new HashMap<>();
        for (Triangle triangle : triangles) {
            grouped.computeIfAbsent(triangle.dominantJoint(), ignored -> new ArrayList<>()).add(triangle);
        }
        List<Section> sections = new ArrayList<>();
        grouped.forEach((joint, jointTriangles) -> sections.add(new Section(joint, List.copyOf(jointTriangles))));
        sections.sort((a, b) -> Integer.compare(a.dominantJoint(), b.dominantJoint()));
        return List.copyOf(sections);
    }

    private static GunAnimationCache.AnimationSet embeddedAnimations(Spatial spatial) {
        AnimComposer composer = findComposer(spatial);
        if (composer == null) return GunAnimationCache.empty();
        Map<String, GunAnimationCache.Clip> clips = new HashMap<>();
        int index = 0;
        for (AnimClip animation : composer.getAnimClips()) {
            String name = animation.getName();
            if (name == null || name.isBlank()) name = "animation_" + index;
            GunAnimationCache.Clip clip = embeddedClip(animation);
            if (clip != null) clips.put(name, clip);
            index++;
        }
        if (!clips.isEmpty()) {
            LOGGER.info("Loaded {} embedded glTF animation clips through jMonkeyEngine", clips.size());
        }
        return clips.isEmpty() ? GunAnimationCache.empty() : new GunAnimationCache.AnimationSet(Map.copyOf(clips));
    }

    private static AnimComposer findComposer(Spatial spatial) {
        if (spatial == null) return null;
        AnimComposer direct = spatial.getControl(AnimComposer.class);
        if (direct != null) return direct;
        AnimComposer[] found = new AnimComposer[1];
        spatial.depthFirstTraversal(child -> {
            if (found[0] == null) {
                found[0] = child.getControl(AnimComposer.class);
            }
        });
        return found[0];
    }

    private static GunAnimationCache.Clip embeddedClip(AnimClip animation) {
        Map<String, BoneAnimationBuilder> builders = new HashMap<>();
        float length = (float) Math.max(0.0D, animation.getLength());
        for (AnimTrack<?> rawTrack : animation.getTracks()) {
            if (!(rawTrack instanceof TransformTrack track)) continue;
            String boneName = targetName(track.getTarget());
            if (boneName == null || boneName.isBlank()) continue;
            BoneAnimationBuilder builder = builders.computeIfAbsent(boneName, ignored -> new BoneAnimationBuilder());
            float[] times = track.getTimes();
            if (track.getTranslations() != null) {
                builder.set("translation", vectorTrack(times, track.getTranslations()));
            }
            if (track.getRotations() != null) {
                builder.set("rotation", rotationTrack(times, track.getRotations()));
            }
            if (track.getScales() != null) {
                builder.set("scale", vectorTrack(times, track.getScales()));
            }
        }
        Map<String, GunAnimationCache.BoneAnimation> bones = new HashMap<>();
        builders.forEach((name, builder) -> bones.put(name, builder.build()));
        return bones.isEmpty() ? null : new GunAnimationCache.Clip(length, true, Map.copyOf(bones));
    }

    private static String targetName(HasLocalTransform target) {
        if (target instanceof Joint joint) {
            return joint.getName();
        }
        if (target instanceof Spatial spatial) return spatial.getName();
        return null;
    }

    private static GunAnimationCache.Track vectorTrack(float[] times, com.jme3.math.Vector3f[] values) {
        TreeMap<Float, float[]> keyframes = new TreeMap<>();
        int count = Math.min(times == null ? 0 : times.length, values == null ? 0 : values.length);
        for (int i = 0; i < count; i++) {
            com.jme3.math.Vector3f value = values[i];
            keyframes.put(times[i], new float[] {value.x, value.y, value.z});
        }
        return keyframes.isEmpty() ? null : new GunAnimationCache.Track(keyframes);
    }

    private static GunAnimationCache.Track rotationTrack(float[] times, Quaternion[] values) {
        TreeMap<Float, float[]> keyframes = new TreeMap<>();
        int count = Math.min(times == null ? 0 : times.length, values == null ? 0 : values.length);
        for (int i = 0; i < count; i++) {
            Quaternion value = values[i];
            keyframes.put(times[i], new float[] {value.getX(), value.getY(), value.getZ(), value.getW()});
        }
        return keyframes.isEmpty() ? null : new GunAnimationCache.Track(keyframes);
    }

    public static final class BakedGltfModel implements AutoCloseable {
        com.sgr792.gwo.client.model.bone.ModelBounds nativePreviewBounds;
        /** One author-computed whole-model rest envelope; no per-bone transforms. */
        public com.sgr792.gwo.client.model.bone.ModelBounds nativePreviewBounds() { return nativePreviewBounds; }
        private java.util.function.Predicate<GunAnimationCache.Clip> nativeClipCompatibility;
        private java.util.function.Function<GunAnimationCache.AnimationSet,com.sgr792.gwo.media.RuntimePose> nativeAnimatedPose;
        public boolean acceptsNativeClip(GunAnimationCache.Clip clip) {
            if(nativeClipCompatibility==null)throw new IllegalStateException("Native animation compatibility requires a protected target model");
            return nativeClipCompatibility.test(clip);
        }
        public com.sgr792.gwo.media.RuntimePose openNativePose(GunAnimationCache.AnimationSet animations) {
            if(nativeAnimatedPose==null)throw new IllegalStateException("No native animated model");
            return nativeAnimatedPose.apply(animations);
        }
        private java.util.function.Supplier<com.sgr792.gwo.media.RuntimePose> nativeRestPose;
        public boolean hasNativePose() { return nativeRestPose != null; }
        public com.sgr792.gwo.media.RuntimePose openNativeRestPose() {
            if (nativeRestPose == null) throw new IllegalStateException("No native pose payload");
            return nativeRestPose.get();
        }
        private java.util.function.Supplier<com.sgr792.gwo.media.RuntimeDrawable> nativeDrawable;
        private java.util.function.Supplier<com.sgr792.gwo.media.RuntimeDrawable> nativeWeightedDrawable;
        java.util.Set<String> nativeDeformingMeshes=java.util.Set.of();
        public java.util.Set<String> nativeDeformingMeshes(){return nativeDeformingMeshes;}
        public boolean hasNativeWeightedDrawable() { return nativeWeightedDrawable != null; }
        public com.sgr792.gwo.media.RuntimeDrawable openNativeWeightedDrawable() {
            if(nativeWeightedDrawable==null)throw new IllegalStateException("No native weighted payload");
            return nativeWeightedDrawable.get();
        }
        public boolean hasNativeDrawable() { return nativeDrawable != null; }
        public com.sgr792.gwo.media.RuntimeDrawable openNativeDrawable() {
            if (nativeDrawable == null) throw new IllegalStateException("No native render payload");
            return nativeDrawable.get();
        }
        private final List<Triangle> triangles;
        private final List<NodeMesh> nodeMeshes;
        private final Map<String, Vector3f> anchors;
        private final Map<String, NodeInfo> nodeInfos;
        private final Map<Integer, Skin> skins;
        private final GunAnimationCache.AnimationSet embeddedAnimations;
        private final JmeRuntimeModel jmeRuntime;
        private final BoneMeshModel boneMeshModel;
        private final long geometryNumericBytes;
        private final long gpuGeometryEstimateBytes;
        private final Map<String, NodePathMatch> nodePathMatches = new ConcurrentHashMap<>();

        BakedGltfModel(List<Triangle> triangles, List<NodeMesh> nodeMeshes, Map<String, Vector3f> anchors,
                               Map<String, NodeInfo> nodeInfos,
                               Map<Integer, Skin> skins,
                               GunAnimationCache.AnimationSet embeddedAnimations,
                               JmeRuntimeModel jmeRuntime,
                               BoneMeshModel boneMeshModel) {
            this.triangles = triangles;
            this.nodeMeshes = nodeMeshes;
            this.anchors = anchors;
            this.nodeInfos = java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(nodeInfos));
            this.skins = skins;
            this.embeddedAnimations = embeddedAnimations;
            this.jmeRuntime = jmeRuntime;
            this.boneMeshModel = boneMeshModel;
            this.geometryNumericBytes = estimateNumericGeometry(triangles, boneMeshModel, jmeRuntime);
            long vertices = boneMeshModel == null ? triangles.size() * 3L : boneMeshModel.vertexCount();
            // Reserve a 64-byte extended entity vertex, a 32-bit index, and one bone UBO.
            this.gpuGeometryEstimateBytes = vertices * 68L + (vertices == 0 ? 0 : 32_768L);
        }

        private static long estimateNumericGeometry(List<Triangle> triangles, BoneMeshModel bones,
                                                    JmeRuntimeModel runtime) {
            long bytes = 0;
            Set<Vertex> vertices = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
            for (Triangle triangle : triangles) {
                vertices.add(triangle.a()); vertices.add(triangle.b()); vertices.add(triangle.c());
            }
            for (Vertex vertex : vertices) {
                bytes += 11L * Float.BYTES;
                if (vertex.joints() != null) bytes += (long) vertex.joints().length * Integer.BYTES;
                if (vertex.weights() != null) bytes += (long) vertex.weights().length * Float.BYTES;
            }
            if (bones != null && !bones.nativeOnly()) bytes += bones.vertexCount() * 36L;
            if (runtime != null) {
                Set<Buffer> buffers = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
                runtime.spatial().depthFirstTraversal(spatial -> {
                    if (spatial instanceof Geometry geometry && geometry.getMesh() != null) {
                        for (var buffer : geometry.getMesh().getBufferList()) {
                            if (buffer.getData() != null) buffers.add(buffer.getData());
                        }
                    }
                });
                for (Buffer buffer : buffers) {
                    int width = buffer instanceof ByteBuffer ? 1 : buffer instanceof ShortBuffer ? 2
                            : buffer instanceof java.nio.DoubleBuffer || buffer instanceof java.nio.LongBuffer ? 8 : 4;
                    bytes += (long) buffer.capacity() * width;
                }
            }
            return bytes;
        }

        public List<Triangle> triangles() {
            return triangles;
        }

        public List<NodeMesh> nodeMeshes() {
            return nodeMeshes;
        }

        public boolean isEmpty() {
            return boneMeshModel != null && boneMeshModel.nativeOnly() ? boneMeshModel.isEmpty() : triangles.isEmpty();
        }

        public Vector3f anchor(String name) {
            if (name == null || name.isBlank()) return null;
            Vector3f anchor = anchors.get(name);
            return anchor == null ? null : new Vector3f(anchor);
        }

        public GunAnimationCache.AnimationSet embeddedAnimations() {
            return embeddedAnimations;
        }

        public JmeRuntimeModel jmeRuntime() {
            return jmeRuntime;
        }

        public BoneMeshModel boneMeshModel() {
            return boneMeshModel;
        }

        public Skin skin(int skinIndex) {
            return skins.get(skinIndex);
        }

        public NodeInfo nodeInfo(String nodeName) {
            return nodeInfos.get(nodeName);
        }

        public boolean hasAncestor(String node, String ancestor) {
            if (node == null || node.isBlank() || ancestor == null || ancestor.isBlank()) return false;
            // Malformed packs can contain parent cycles. Bound the walk without a per-query set.
            for (int remaining = nodeCount(); remaining > 0; remaining--) {
                NodeInfo info = nodeInfo(node);
                if (info == null || info.parent() == null || info.parent().isBlank()) return false;
                node = info.parent();
                if (ancestor.equals(node)) return true;
            }
            return false;
        }

        public int nodeCount() {
            return nodeInfos.size();
        }

        public Iterable<String> nodeNames() {
            return nodeInfos.keySet();
        }

        /**
         * Compiles a configured node-path rule once for this immutable model. Render code can then
         * consume exact node/segment lists without scanning names every frame.
         */
        public NodePathMatch nodePathMatch(String nodeName) {
            if (nodeName == null || nodeName.isBlank()) return NodePathMatch.EMPTY;
            return nodePathMatches.computeIfAbsent(nodeName, this::compileNodePathMatch);
        }

        private NodePathMatch compileNodePathMatch(String nodeName) {
            List<NodeMesh> matchedNodes = nodeMeshes.stream()
                    .filter(node -> TransparentNodeMatcher.matchesPathSegment(node.nodeName(), nodeName))
                    .toList();
            List<BoneMeshModel.Segment> matchedSegments = boneMeshModel == null ? List.of()
                    : boneMeshModel.renderableSegments().stream()
                    .filter(segment -> TransparentNodeMatcher.matchesPathSegment(segment.meshName(), nodeName))
                    .toList();
            Set<String> meshNames = new HashSet<>();
            matchedNodes.forEach(node -> meshNames.add(node.nodeName()));
            matchedSegments.forEach(segment -> meshNames.add(segment.meshName()));
            return new NodePathMatch(matchedNodes, matchedSegments, Set.copyOf(meshNames));
        }

        @Override
        public void close() {
            nodePathMatches.clear();
        }
    }

    public record NodePathMatch(List<NodeMesh> nodeMeshes,
                                List<BoneMeshModel.Segment> segments,
                                Set<String> meshNames) {
        private static final NodePathMatch EMPTY = new NodePathMatch(List.of(), List.of(), Set.of());

        public NodePathMatch {
            nodeMeshes = nodeMeshes == null ? List.of() : List.copyOf(nodeMeshes);
            segments = segments == null ? List.of() : List.copyOf(segments);
            meshNames = meshNames == null ? Set.of() : Set.copyOf(meshNames);
        }
    }
    private static final class JmeBoneData implements BoneGltfModelConverter.BindBone {
        private final int index;
        private final String name;
        private final List<JmeBoneData> children = new ArrayList<>();
        private String parentName;
        private Matrix4f localTransform = new Matrix4f();
        private Matrix4f globalTransform;

        private JmeBoneData(int index, String name) {
            this.index = index;
            this.name = name == null || name.isBlank() ? "bone_" + index : name;
        }

        @Override
        public int id() {
            return index;
        }

        @Override
        public String name() {
            return name;
        }

        @Override
        public String parentName() {
            return parentName;
        }

        @Override
        public Matrix4f bindLocal() {
            return new Matrix4f(localTransform);
        }

        @Override
        public Matrix4f bindGlobal() {
            return new Matrix4f(globalTransform);
        }
    }

    public record NodeMesh(String nodeName, Vector3f pivot, List<String> animationPath, Matrix4f globalTransform,
                           int skinIndex, List<Triangle> triangles, List<Section> sections) {}
    public record Section(int dominantJoint, List<Triangle> triangles) {}
    public record Triangle(Vertex a, Vertex b, Vertex c, int skinIndex, int dominantJoint) {}
    public record Vertex(Vector3f position, Vector3f localPosition, Vector3f normal, Vector2f uv, int[] joints, float[] weights,
                         int dominantJoint) {}
    public record Skin(List<String> joints, List<Matrix4f> inverseBindMatrices,boolean nativeOnly) {
        public Skin(List<String> joints,List<Matrix4f> inverse){this(joints,inverse,false);}
        @Override public List<Matrix4f> inverseBindMatrices(){if(nativeOnly)throw new IllegalStateException("Protected skin bind is native-only");return inverseBindMatrices;}
    }
    public record NodeInfo(String parent, Matrix4f localTransform, Matrix4f globalTransform,boolean nativeOnly) {
        public NodeInfo(String parent,Matrix4f local,Matrix4f global){this(parent,local,global,false);}
        @Override public Matrix4f localTransform(){if(nativeOnly)throw new IllegalStateException("Protected local bind is native-only");return localTransform;}
        @Override public Matrix4f globalTransform(){if(nativeOnly)throw new IllegalStateException("Protected global bind is native-only");return globalTransform;}
    }
    private record ModelKey(Identifier location, boolean filterEmbeddedArms) {}
}
