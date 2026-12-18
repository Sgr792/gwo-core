package com.sgr792.gwo.client.render.context;

import com.sgr792.gwo.client.GltfModelCache;
import com.sgr792.gwo.client.render.gpu.GltfRenderMaterial;
import com.sgr792.gwo.client.runtime.ClientModuleTreeCache;
import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.modular.ModuleTree;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Collections;
import java.util.ArrayList;
import java.util.function.Function;
import net.minecraft.resources.Identifier;
import org.joml.Matrix4f;
import org.joml.Quaternionf;

public final class ModuleRenderPlan {
    public static final ModuleRenderPlan EMPTY = new ModuleRenderPlan(null, null, "", Map.of(),
            ModuleRenderGraph.EMPTY, Map.of());

    private final GunDefinition definition;
    private final Identifier fallbackTexture;
    private final String rootNodeId;
    private final Map<String, ModuleRenderInstance> instancesByNode;
    private final List<ModuleRenderInstance> instances;
    private final Map<String, Integer> instanceIndices;
    private final int[] parentInstanceIndices;
    private final Matrix4f[] moduleTransforms;
    private final Matrix4f[] modelAnchorInverses;
    private final ModuleRenderGraph graph;
    private final Map<String, List<String>> markerNodesByName;
    // Bind-space transforms belong to this immutable plan. Animated poses always belong to the frame.
    // Bound the lazy index even when a script requests arbitrary marker names.
    private static final int MAX_CACHED_MARKER_NAMES = 32;
    private final Map<String, MarkerBinding[]> markerBindings = new HashMap<>();
    private transient GraphFrameCache graphFrameCache;

    private ModuleRenderPlan(GunDefinition definition, Identifier fallbackTexture,
                             String rootNodeId,
                             Map<String, ModuleRenderInstance> instancesByNode,
                             ModuleRenderGraph graph,
                             Map<String, List<String>> markerNodesByName) {
        this.definition = definition;
        this.fallbackTexture = fallbackTexture;
        this.rootNodeId = rootNodeId == null ? "" : rootNodeId;
        this.instancesByNode = instancesByNode;
        this.instances = List.copyOf(instancesByNode.values());
        LinkedHashMap<String, Integer> indices = new LinkedHashMap<>();
        for (int index = 0; index < this.instances.size(); index++) {
            indices.put(this.instances.get(index).unit().nodeId(), index);
        }
        this.instanceIndices = Collections.unmodifiableMap(indices);
        this.parentInstanceIndices = new int[this.instances.size()];
        this.moduleTransforms = new Matrix4f[this.instances.size()];
        this.modelAnchorInverses = new Matrix4f[this.instances.size()];
        java.util.Arrays.fill(this.parentInstanceIndices, -1);
        for (int index = 0; index < this.instances.size(); index++) {
            ModuleRenderInstance instance = this.instances.get(index);
            this.parentInstanceIndices[index] = indices.getOrDefault(instance.unit().parentId(), -1);
            this.moduleTransforms[index] = moduleTransformMatrix(instance.module());
            String anchor = instance.module().states().getOrDefault("model_anchor_node", "");
            Matrix4f raw = anchor.isBlank() ? null : instance.modularModel().compiledModel().nodeGlobal(anchor);
            this.modelAnchorInverses[index] = raw != null && Math.abs(raw.determinant()) > 1.0E-8F
                    ? new Matrix4f(raw).invert() : null;
        }
        this.graph = graph == null ? ModuleRenderGraph.EMPTY : graph;
        this.markerNodesByName = markerNodesByName == null ? Map.of() : markerNodesByName;
    }

    public static ModuleRenderPlan build(GunDefinition definition,
                                         ClientModuleTreeCache.Snapshot snapshot,
                                         Identifier fallbackTexture) {
        return build(definition, snapshot, fallbackTexture, GltfModelCache::get);
    }

    static ModuleRenderPlan build(GunDefinition definition,
                                  ClientModuleTreeCache.Snapshot snapshot,
                                  Identifier fallbackTexture,
                                  Function<Identifier, GltfModelCache.BakedGltfModel> modelResolver) {
        if (definition == null || snapshot == null || !definition.moduleTree().enabled()) {

            return EMPTY;
        }
        GltfRenderMaterial gunMaterial = GunRenderMaterialResolver.fromDefinition(definition, fallbackTexture);
        Map<String, ModuleRenderInstance> instances = new LinkedHashMap<>();
        for (ModuleTree.Unit unit : snapshot.units()) {
            if (unit == null || unit.nodeId() == null || unit.nodeId().isBlank()) continue;
            GunDefinition.ModuleDefinition module = definition.moduleTree().modules().get(unit.moduleId());
            if (module == null || module.model() == null) continue;
            GltfModelCache.BakedGltfModel model = modelResolver.apply(module.model());
            if (model == null || model.isEmpty()) continue;
            GltfRenderMaterial material = moduleMaterial(module, gunMaterial);
            Identifier texture = material.diffuse();
            ModuleVisualState visualState = ModuleVisualState.of(module, material, model);
            ModularRenderModel modularModel = ModularRenderModel.ofModule(model, material, visualState);
            instances.put(unit.nodeId(), new ModuleRenderInstance(unit, module, model,
                    modularModel.compiledModel(), modularModel, texture, material, visualState));
        }
        // A hidden marker is also a hidden attachment socket. Filtering only the parent's
        // skinned vertices is insufficient because authored marker bones commonly have no
        // vertices of their own; the child module would otherwise still be rendered at that
        // marker. Remove the complete child subtree from the immutable render plan.
        java.util.HashSet<String> hiddenNodes = new java.util.HashSet<>();
        for (Map.Entry<String, ModuleRenderInstance> entry : instances.entrySet()) {
            if (hiddenByParentSocket(entry.getValue(), instances)) hiddenNodes.add(entry.getKey());
        }
        instances.keySet().removeAll(hiddenNodes);

        Map<String, ModuleRenderInstance> immutableInstances =
                Collections.unmodifiableMap(new LinkedHashMap<>(instances));
        ModuleRenderGraph graph = buildGraph(snapshot, immutableInstances);
        Map<String, List<String>> markerNodes = buildMarkerNodeIndex(immutableInstances);
        return new ModuleRenderPlan(definition, fallbackTexture, snapshot.rootNodeId(), immutableInstances,
                graph, markerNodes);
    }

    private static boolean hiddenByParentSocket(ModuleRenderInstance instance,
                                                 Map<String, ModuleRenderInstance> instances) {
        if (instance == null || instance.unit() == null || instances == null || instances.isEmpty()) {
            return false;
        }
        ModuleRenderInstance current = instance;
        java.util.HashSet<String> visited = new java.util.HashSet<>();
        while (current != null && current.unit() != null) {
            String parentId = current.unit().parentId();
            if (parentId == null || parentId.isBlank() || !visited.add(parentId)) return false;
            ModuleRenderInstance parent = instances.get(parentId);
            if (parent == null) return false;
            String anchor = current.unit().anchorNode();
            if ((anchor == null || anchor.isBlank()) && current.module() != null) {
                anchor = current.module().anchorNode();
            }
            if (matchesHiddenSocket(parent, anchor)) return true;
            current = parent;
        }
        return false;
    }

    private static boolean matchesHiddenSocket(ModuleRenderInstance parent, String anchor) {
        if (parent == null || parent.module() == null || anchor == null || anchor.isBlank()) return false;
        String configured = parent.module().states().getOrDefault("hide_bones", "");
        if (configured.isBlank()) return false;
        for (String rule : configured.split("[,;\\s]+")) {
            if (!rule.isBlank() && GunSlotVisibilityState.boneMatchesRule(anchor, rule, parent.model())) return true;
        }
        return false;
    }

    private static GltfRenderMaterial moduleMaterial(GunDefinition.ModuleDefinition module,
                                                       GltfRenderMaterial gunMaterial) {
        boolean sharedGunAtlas = module.texture() == null
                || Objects.equals(module.texture(), gunMaterial.diffuse());
        Identifier diffuse = module.texture() == null ? gunMaterial.diffuse() : module.texture();
        Identifier normal = module.normal() != null
                ? module.normal() : sharedGunAtlas ? gunMaterial.normal() : null;
        Identifier specular = module.specular() != null
                ? module.specular() : sharedGunAtlas ? gunMaterial.specular() : null;
        Identifier roughness = sharedGunAtlas ? gunMaterial.roughness() : null;
        Identifier metallic = sharedGunAtlas ? gunMaterial.metallic() : null;
        Identifier emissive = module.emissive() != null
                ? module.emissive() : sharedGunAtlas ? gunMaterial.emissive() : null;
        float specularStrength = sharedGunAtlas ? gunMaterial.specularStrength() : 0.35F;
        float roughnessValue = sharedGunAtlas ? gunMaterial.roughnessValue() : 0.55F;
        float metallicValue = sharedGunAtlas ? gunMaterial.metallicValue() : 0.0F;
        float emissiveStrength = module.emissive() != null
                ? module.emissiveStrength()
                : sharedGunAtlas ? gunMaterial.emissiveStrength() : module.emissiveStrength();
        return new GltfRenderMaterial(diffuse, normal, specular, roughness, metallic, emissive,
                specularStrength, roughnessValue, metallicValue, emissiveStrength);
    }

    private static Map<String, List<String>> buildMarkerNodeIndex(Map<String, ModuleRenderInstance> instances) {
        if (instances == null || instances.isEmpty()) return Map.of();
        Map<String, List<String>> mutable = new LinkedHashMap<>();
        for (ModuleRenderInstance instance : instances.values()) {
            if (instance == null || instance.unit() == null || instance.modularModel() == null) continue;
            String nodeId = instance.unit().nodeId();
            if (nodeId == null || nodeId.isBlank()) continue;
            for (String marker : instance.modularModel().markerIndex().markers().keySet()) {
                if (instance.includesModelPart(marker)) addMarkerOwner(mutable, marker, nodeId);
            }
            for (String marker : instance.modularModel().compiledModel().nodeNames()) {
                if (instance.includesModelPart(marker)) addMarkerOwner(mutable, marker, nodeId);
            }
            instance.module().states().forEach((key, local) -> {
                if (key.startsWith("socket_alias.") && instance.includesModelPart(local)
                        && instance.modularModel().compiledModel().hasMarker(local)) {
                    addMarkerOwner(mutable, key.substring("socket_alias.".length()), nodeId);
                }
            });
        }
        Map<String, List<String>> immutable = new LinkedHashMap<>();
        for (Map.Entry<String, List<String>> entry : mutable.entrySet()) {
            immutable.put(entry.getKey(), List.copyOf(entry.getValue()));
        }
        return Collections.unmodifiableMap(immutable);
    }

    private static void addMarkerOwner(Map<String, List<String>> mutable, String marker, String nodeId) {
        if (marker == null || marker.isBlank() || nodeId == null || nodeId.isBlank()) return;
        List<String> nodeIds = mutable.computeIfAbsent(marker, ignored -> new ArrayList<>());
        if (!nodeIds.contains(nodeId)) {
            nodeIds.add(nodeId);
        }
    }

    private static ModuleRenderGraph buildGraph(ClientModuleTreeCache.Snapshot snapshot,
                                                Map<String, ModuleRenderInstance> instances) {
        if (snapshot == null || instances.isEmpty()) {
            return ModuleRenderGraph.EMPTY;
        }
        Map<String, ModuleRenderNode> nodes = new LinkedHashMap<>();
        Map<String, List<ModuleRenderNode>> mutableChildren = new LinkedHashMap<>();
        List<ModuleRenderNode> roots = new ArrayList<>();
        for (ModuleTree.Unit child : snapshot.children(snapshot.rootNodeId())) {
            ModuleRenderNode root = buildNode(child.nodeId(), snapshot, instances, nodes, mutableChildren);
            if (root != null) {
                roots.add(root);
            }
        }
        for (ModuleRenderInstance instance : instances.values()) {
            buildNode(instance.unit().nodeId(), snapshot, instances, nodes, mutableChildren);
        }
        List<ModuleRenderNode> renderNodes = new ArrayList<>();
        java.util.LinkedHashSet<String> visited = new java.util.LinkedHashSet<>();
        for (ModuleRenderNode root : roots) {
            root.dfsTravel(node -> {
                if (visited.add(node.nodeId())) {
                    renderNodes.add(node);
                }
            });
        }
        for (ModuleRenderInstance instance : instances.values()) {
            ModuleRenderNode node = nodes.get(instance.unit().nodeId());
            if (node != null && visited.add(node.nodeId())) {
                renderNodes.add(node);
            }
        }
        return new ModuleRenderGraph(roots, renderNodes,
                Collections.unmodifiableMap(new LinkedHashMap<>(mutableChildren)));
    }

    private static ModuleRenderNode buildNode(String nodeId,
                                              ClientModuleTreeCache.Snapshot snapshot,
                                              Map<String, ModuleRenderInstance> instances,
                                              Map<String, ModuleRenderNode> nodes,
                                              Map<String, List<ModuleRenderNode>> childrenByNode) {
        if (nodeId == null || nodeId.isBlank()) return null;
        ModuleRenderNode cached = nodes.get(nodeId);
        if (cached != null) return cached;
        ModuleRenderInstance instance = instances.get(nodeId);
        if (instance == null) return null;
        List<ModuleRenderNode> children = new ArrayList<>();
        for (ModuleTree.Unit child : snapshot.children(nodeId)) {
            ModuleRenderNode childNode = buildNode(child.nodeId(), snapshot, instances, nodes, childrenByNode);
            if (childNode != null) {
                children.add(childNode);
            }
        }
        List<ModuleRenderNode> immutableChildren = List.copyOf(children);
        String parentNodeId = instance.unit().parentId() == null ? "" : instance.unit().parentId();
        int parentBoneIndex = parentBoneIndex(instance, instances);
        ModuleRenderNode node = new ModuleRenderNode(instance, parentNodeId, parentBoneIndex,
                moduleTransformMatrix(instance.module()), immutableChildren);
        nodes.put(nodeId, node);
        childrenByNode.put(nodeId, immutableChildren);
        return node;
    }

    private static int parentBoneIndex(ModuleRenderInstance instance, Map<String, ModuleRenderInstance> instances) {
        if (instance == null || instance.unit() == null) return -1;
        String parentId = instance.unit().parentId();
        if (parentId == null || parentId.isBlank()) return -1;
        ModuleRenderInstance parent = instances.get(parentId);
        if (parent == null || parent.modularModel() == null) return -1;
        String anchor = instance.unit().anchorNode();
        if (anchor == null || anchor.isBlank()) {
            anchor = instance.module() == null ? "" : instance.module().anchorNode();
        }
        if (anchor == null || anchor.isBlank()) return -1;
        anchor = parent.modelMarker(anchor);
        if (!parent.includesModelPart(anchor)) return -1;
        int index = parent.modularModel().markerIndex().indexOf(anchor);
        if (index >= 0) return index;
        return parent.modularModel().boneIndex().indexOf(anchor);
    }

    public boolean matches(GunDefinition nextDefinition, Identifier nextFallbackTexture) {
        return definition == nextDefinition && Objects.equals(fallbackTexture, nextFallbackTexture);
    }

    public ModuleRenderInstance instance(ModuleTree.Unit unit) {
        if (unit == null || unit.nodeId() == null || unit.nodeId().isBlank()) return null;
        return instancesByNode.get(unit.nodeId());
    }

    public ModuleRenderInstance instance(String nodeId) {
        if (nodeId == null || nodeId.isBlank()) return null;
        return instancesByNode.get(nodeId);
    }

    public ModuleRenderInstance instance(int index) {
        return index < 0 || index >= instances.size() ? null : instances.get(index);
    }

    public int instanceIndex(String nodeId) {
        if (nodeId == null || nodeId.isBlank()) return -1;
        return instanceIndices.getOrDefault(nodeId, -1);
    }

    public List<ModuleRenderInstance> instances() {
        return instances;
    }

    public List<ModuleRenderNode> roots() {
        return graph.roots();
    }

    public List<ModuleRenderNode> renderNodes() {
        return graph.renderNodes();
    }

    public List<ModuleRenderNode> opaqueRenderNodes() {
        return graph.opaqueNodes();
    }

    public List<ModuleRenderNode> transparentRenderNodes() {
        return graph.transparentNodes();
    }

    public ModuleRenderGraph graph() {
        return graph;
    }

    public String preferredMarkerNode(String boneName, String... preferredSlotsOrTypes) {
        if (boneName == null || boneName.isBlank()) return null;
        List<String> owners = markerNodesByName.getOrDefault(boneName, List.of());
        if (owners.isEmpty()) return null;
        if (preferredSlotsOrTypes != null) {
            for (String preferred : preferredSlotsOrTypes) {
                if (preferred == null || preferred.isBlank()) continue;
                for (String nodeId : owners) {
                    ModuleRenderInstance instance = instancesByNode.get(nodeId);
                    if (instance == null || instance.unit() == null) continue;
                    if (preferred.equalsIgnoreCase(instance.unit().slotName())
                            || preferred.equalsIgnoreCase(instance.unit().type())) {
                        return nodeId;
                    }
                }
            }
        }
        return owners.getFirst();
    }

    public List<ModuleRenderNode> children(String nodeId) {
        if (nodeId == null || nodeId.isBlank()) return List.of();
        return graph.children(nodeId);
    }

    public ResolvedMarker resolveMarker(String boneName, String preferredNodeId, boolean markerSpace,
                                        Function<String, Matrix4f> rootMarkerResolver) {
        if (boneName == null || boneName.isBlank()) return null;
        if (rootMarkerResolver != null) {
            Matrix4f rootMarker = rootMarkerResolver.apply(boneName);
            if (rootMarker != null) {
                return new ResolvedMarker(boneName, null, null, new Matrix4f(rootMarker), true, -1);
            }
        }
        return resolveModuleMarkerOnly(boneName, preferredNodeId, markerSpace, rootMarkerResolver);
    }

    public ResolvedMarker resolveMarkerModuleFirst(String boneName, String preferredNodeId, boolean markerSpace,
                                                   Function<String, Matrix4f> rootMarkerResolver) {
        if (boneName == null || boneName.isBlank()) return null;
        ResolvedMarker marker = resolveModuleMarkerOnly(boneName, preferredNodeId, markerSpace, rootMarkerResolver);
        if (marker != null || rootMarkerResolver == null) return marker;
        Matrix4f root = rootMarkerResolver.apply(boneName);
        return root == null ? null : new ResolvedMarker(boneName, null, null, new Matrix4f(root), true, -1);
    }

    public ResolvedMarker resolveModuleMarkerOnly(String boneName, String preferredNodeId, boolean markerSpace,
                                                  Function<String, Matrix4f> rootMarkerResolver) {
        if (boneName == null || boneName.isBlank() || instances.isEmpty()) return null;
        MarkerBinding[] bindings = bindingsFor(boneName);
        int preferred = instanceIndex(preferredNodeId);
        if (preferred >= 0) {
            ResolvedMarker marker = resolveModuleMarker(bindings, preferred, boneName, markerSpace, rootMarkerResolver);
            if (marker != null) return marker;
        }
        for (int index = 0; index < instances.size(); index++) {
            if (index == preferred) continue;
            ResolvedMarker marker = resolveModuleMarker(bindings, index, boneName, markerSpace, rootMarkerResolver);
            if (marker != null) return marker;
        }
        return null;
    }

    public ResolvedNodePose resolveNodePose(String nodeId, Function<String, Matrix4f> rootMarkerResolver) {
        if (nodeId == null || nodeId.isBlank()) return null;
        int index = instanceIndex(nodeId);
        ModuleRenderInstance instance = instance(index);
        if (instance == null) return null;
        Matrix4f pose = resolveNodePoseMatrix(index, rootMarkerResolver);
        return pose == null ? null : new ResolvedNodePose(instance.unit(), instance.module(), new Matrix4f(pose));
    }

    /** Allocation-free direct-render lookup. The returned matrix is frame-owned and read-only. */
    public Matrix4f resolveNodePoseMatrix(int instanceIndex,
                                          Function<String, Matrix4f> rootMarkerResolver) {
        if (instanceIndex < 0 || instanceIndex >= instances.size()) return null;
        return modulePose(graphFrameCache(rootMarkerResolver), instanceIndex);
    }

    // Keep frame-owned markers (including nested receiver lookups) out of the shared plan.
    static final class FrameResolver implements Function<String, Matrix4f> {
        private final Function<String, Matrix4f> resolve;
        private ModuleRenderPlan owner;
        private GraphFrameCache cache;

        FrameResolver(Function<String, Matrix4f> resolve) {
            this.resolve = resolve;
        }

        @Override
        public Matrix4f apply(String name) {
            return resolve.apply(name);
        }

        GraphFrameCache cacheFor(ModuleRenderPlan plan) {
            if (owner != plan) {
                owner = plan;
                cache = new GraphFrameCache(this, plan.instances.size());
            }
            return cache;
        }
    }

    private GraphFrameCache graphFrameCache(Function<String, Matrix4f> rootMarkerResolver) {
        if (rootMarkerResolver instanceof FrameResolver frame) return frame.cacheFor(this);
        if (graphFrameCache != null && graphFrameCache.rootMarkerResolver == rootMarkerResolver) {
            return graphFrameCache;
        }
        graphFrameCache = new GraphFrameCache(rootMarkerResolver, instances.size());
        return graphFrameCache;
    }

    private MarkerBinding[] bindingsFor(String name) {
        MarkerBinding[] bindings = markerBindings.get(name);
        if (bindings == null) {
            bindings = new MarkerBinding[instances.size()];
            if (markerBindings.size() == MAX_CACHED_MARKER_NAMES) markerBindings.clear();
            markerBindings.put(name, bindings);
        }
        return bindings;
    }

    private ResolvedMarker resolveModuleMarker(MarkerBinding[] bindings, int index, String name,
                                                boolean markerSpace, Function<String, Matrix4f> rootMarkerResolver) {
        ModuleRenderInstance instance = instances.get(index);
        MarkerBinding binding = bindings[index];
        if (binding == null) {
            binding = MarkerBinding.find(instance, name);
            // Protected models must continue resolving through their signed capabilities.
            if (instance.model() == null || !instance.model().hasNativePose()) bindings[index] = binding;
        }
        if (binding == MarkerBinding.MISSING) return null;
        Matrix4f pose = modulePose(graphFrameCache(rootMarkerResolver), index);
        if (pose == null) return null;
        Matrix4f matrix = new Matrix4f(pose).mul(markerSpace ? binding.corrected : binding.raw);
        return new ResolvedMarker(name, instance.unit(), instance.module(), matrix, false, binding.boneIndex);
    }

    private record MarkerBinding(Matrix4f raw, Matrix4f corrected, int boneIndex) {
        private static final MarkerBinding MISSING = new MarkerBinding(null, null, -1);

        static MarkerBinding find(ModuleRenderInstance instance, String name) {
            ModularRenderModel model = instance.modularModel();
            if (model == null || model.empty()) return MISSING;
            String local = instance.modelMarker(name);
            if (!instance.includesModelPart(local)) return MISSING;
            Matrix4f raw = model.compiledModel().nodeGlobal(local);
            if (raw == null) return MISSING;
            int index = model.markerIndex().indexOf(local);
            if (index < 0) index = model.boneIndex().indexOf(local);
            return new MarkerBinding(raw, com.sgr792.gwo.client.jme.JmeBonePoseSampler.correctMarkerMatrix(raw), index);
        }
    }

    private Matrix4f modulePose(GraphFrameCache cache, int instanceIndex) {
        if (instanceIndex < 0 || instanceIndex >= instances.size()) return null;
        if (cache.modulePoses[instanceIndex] != null) return cache.modulePoses[instanceIndex];
        if (cache.modulePoseMissing[instanceIndex]) return null;
        ModuleRenderInstance instance = instances.get(instanceIndex);
        // Socket lookup can visit another instance backed by the same model and return here.
        cache.modulePoseMissing[instanceIndex] = true;
        Matrix4f parentPose = parentPose(cache, instanceIndex, instance);
        if (parentPose == null) return null;
        Matrix4f result = new Matrix4f(parentPose).mul(moduleTransforms[instanceIndex]);
        cache.modulePoses[instanceIndex] = result;
        Matrix4f modelAnchorInverse = modelAnchorInverses[instanceIndex];
        if (modelAnchorInverse != null) result.mul(modelAnchorInverse);
        cache.modulePoseMissing[instanceIndex] = false;
        return result;
    }

    private Matrix4f parentPose(GraphFrameCache cache, int instanceIndex,
                                ModuleRenderInstance instance) {
        ModuleTree.Unit unit = instance.unit();
        String anchor = unit.anchorNode().isBlank() ? instance.module().anchorNode() : unit.anchorNode();
        String parentId = unit.parentId();
        if (parentId == null || parentId.isBlank() || parentId.equals(rootNodeId)) {
            Matrix4f rootAnchor = cache.rootMarkerResolver == null ? null : cache.rootMarkerResolver.apply(anchor);
            if (rootAnchor != null) return rootAnchor;
            return installedModuleAnchor(cache, instance, anchor);
        }
        int parentIndex = parentInstanceIndices[instanceIndex];
        ModuleRenderInstance parent = instance(parentIndex);
        if (parent == null) return null;
        if (followsGunAnimation(parent.module()) && cache.rootMarkerResolver != null) {
            // A separated animated part can own sockets used by one of its child modules. The
            // full weapon pose already publishes those sockets in gun space for the current
            // frame. Prefer that live pose here; composing the parent's static GLB marker would
            // leave the child behind when the parent bone moves (for example a pistol optic on
            // an animated barrel/slide).
            Matrix4f animatedAnchor = cache.rootMarkerResolver.apply(anchor);
            if (animatedAnchor != null) return animatedAnchor;
        }
        String localName = parent.modelMarker(anchor);
        if (!parent.includesModelPart(localName) || (parent.module().states().containsKey("animation_bone_suffix")
                && !parent.compiledModel().hasMarker(localName))) return installedModuleAnchor(cache, instance, anchor);
        Matrix4f parentPose = modulePose(cache, parentIndex);
        if (parentPose == null) return null;
        Matrix4f parentAnchor = parent.modularModel().compiledModel().markerGlobal(localName);
        return parentAnchor == null ? null : new Matrix4f(parentPose).mul(parentAnchor);
    }

    private static boolean followsGunAnimation(GunDefinition.ModuleDefinition module) {
        return module != null && Boolean.parseBoolean(
                module.states().getOrDefault("follow_gun_animation", "false"));
    }

    /**
     * Some modular weapons keep sockets on a replaceable default part instead of duplicating
     * them on the receiver. For example, the Staccato charm socket is a child of the animated
     * slide in its barrel module. A root-level attachment may use that socket when the receiver
     * itself does not expose it. The current module is excluded because charm models commonly
     * contain a same-named model root and must never resolve their own parent pose recursively.
     */
    private Matrix4f installedModuleAnchor(GraphFrameCache cache, ModuleRenderInstance current,
                                           String anchor) {
        if (anchor == null || anchor.isBlank()) return null;
        for (String nodeId : markerNodesByName.getOrDefault(anchor, List.of())) {
            if (nodeId.equals(current.unit().nodeId())) continue;
            int index = instanceIndex(nodeId);
            if (index < 0) continue;
            ResolvedMarker marker = resolveModuleMarker(bindingsFor(anchor), index, anchor, true, cache.rootMarkerResolver);
            if (marker != null) return marker.matrix();
        }
        return null;
    }

    public int entryCount() {
        return instancesByNode.size();
    }

    public boolean empty() {
        return instancesByNode.isEmpty();
    }

    public void close() {
        graphFrameCache = null;
        markerBindings.clear();
    }

    public record ResolvedMarker(String boneName, ModuleTree.Unit unit, GunDefinition.ModuleDefinition module,
                                 Matrix4f matrix, boolean mainGun, int boneIndex) {
    }

    public record ResolvedNodePose(ModuleTree.Unit unit, GunDefinition.ModuleDefinition module, Matrix4f matrix) {}

    private static final class GraphFrameCache {
        private final Function<String, Matrix4f> rootMarkerResolver;
        private final Matrix4f[] modulePoses;
        private final boolean[] modulePoseMissing;

        private GraphFrameCache(Function<String, Matrix4f> rootMarkerResolver, int instanceCount) {
            this.rootMarkerResolver = rootMarkerResolver;
            this.modulePoses = new Matrix4f[Math.max(0, instanceCount)];
            this.modulePoseMissing = new boolean[modulePoses.length];
        }
    }

    private static Matrix4f moduleTransformMatrix(GunDefinition.ModuleDefinition module) {
        GunDefinition.ModuleTransform transform = module == null ? null : module.transform();
        if (transform == null) {
            return new Matrix4f();
        }
        float[] translation = transform.translation();
        float[] rotation = transform.rotation();
        float scale = transform.scale();
        return new Matrix4f()
                .translate(translation[0], translation[1], translation[2])
                .rotate(new Quaternionf().rotationXYZ(
                        (float) Math.toRadians(rotation[0]),
                        (float) Math.toRadians(rotation[1]),
                        (float) Math.toRadians(rotation[2])))
                .scale(scale);
    }
}
