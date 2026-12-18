package com.sgr792.gwo.client.render.context;

import com.sgr792.gwo.client.GltfModelCache;
import com.sgr792.gwo.client.render.TransparentNodeMatcher;
import com.sgr792.gwo.client.render.gpu.GltfRenderMaterial;
import com.sgr792.gwo.content.GunDefinition;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.resources.Identifier;

public final class ModuleVisualState {
    public static final ModuleVisualState EMPTY = new ModuleVisualState(
            List.of(), "", "", "", null, 1.0F, "", List.of());

    private final List<TransparentEntry> transparentEntries;
    private List<TransparentEntry> invisibleEntries = List.of();
    private GltfModelCache.BakedGltfModel opticalModel;
    private Set<String> reticleBones = Set.of();
    private Set<String> opticalBones = Set.of();
    private final String reticleMeshPrefix;
    private final String lensNode;
    private final String lensHideNode;
    private final GltfRenderMaterial reticleMaterial;
    private final float reticleScale;
    private final String scopeOpticalMeshPrefix;
    private final List<String> scopeOpticalNodes;

    private ModuleVisualState(List<TransparentEntry> transparentEntries,
                              String reticleMeshPrefix,
                              String lensNode,
                              String lensHideNode,
                              GltfRenderMaterial reticleMaterial,
                              float reticleScale,
                              String scopeOpticalMeshPrefix,
                              List<String> scopeOpticalNodes) {
        this.transparentEntries = transparentEntries;
        this.reticleMeshPrefix = reticleMeshPrefix == null ? "" : reticleMeshPrefix;
        this.lensNode = lensNode == null ? "" : lensNode;
        this.lensHideNode = lensHideNode == null ? "" : lensHideNode;
        this.reticleMaterial = reticleMaterial;
        this.reticleScale = reticleScale;
        this.scopeOpticalMeshPrefix = scopeOpticalMeshPrefix == null ? "" : scopeOpticalMeshPrefix;
        this.scopeOpticalNodes = scopeOpticalNodes == null ? List.of() : List.copyOf(scopeOpticalNodes);
    }

    public static ModuleVisualState of(GunDefinition.ModuleDefinition module,
                                       GltfRenderMaterial baseMaterial) {
        return of(module, baseMaterial, null);
    }

    public static ModuleVisualState of(GunDefinition.ModuleDefinition module,
                                       GltfRenderMaterial baseMaterial,
                                       GltfModelCache.BakedGltfModel model) {
        if (module == null) return EMPTY;
        Map<String, String> visualStates = combinedOpticalStates(module);
        List<TransparentEntry> transparentEntries = transparentEntries(module.transparentNodes(), baseMaterial,
                visualStates, model);
        String reticlePrefix = visualStates.getOrDefault("reticle_mesh_prefix", "reticle_");
        String lens = visualStates.getOrDefault("lens_node", "");
        String lensHide = visualStates.getOrDefault("lens_hide_node", "tag_lense_hide");
        Identifier reticleTexture = reticleTexture(module);
        GltfRenderMaterial reticleMaterial = reticleTexture == null ? baseMaterial : GltfRenderMaterial.of(reticleTexture);
        if (reticleMaterial != null) {
            reticleMaterial = reticleMaterial.withEmissiveStrength(reticleEmissiveStrength(module));
        }
        ModuleVisualState state = new ModuleVisualState(transparentEntries, reticlePrefix, lens, lensHide,
                reticleMaterial, reticleScale(module),
                magnifiedOpticalState(module, "scope_optical_mesh_prefix",
                        visualStates.getOrDefault("scope_optical_mesh_prefix", "")),
                scopeOpticalNodes(module, visualStates));
        // Alpha-zero nodes must remain excluded from the opaque pass, without any draw call.
        state.invisibleEntries = module.transparentNodes().entrySet().stream()
                .filter(entry -> entry.getKey() != null && !entry.getKey().isBlank()
                        && entry.getValue() != null && entry.getValue().alpha() <= 0.0F)
                .map(entry -> TransparentEntry.compiled(List.of(entry.getKey()), baseMaterial, model, false))
                .toList();
        state.primeOpticalNodePlans(visualStates, model);
        if (model != null) {
            state.opticalModel = model;
            state.reticleBones = matchingBones(model, state.reticleMeshPrefix);
            state.opticalBones = matchingBones(model, state.scopeOpticalMeshPrefix);
        }
        return state;
    }

    public boolean hasTransparentNodes() {
        return !transparentEntries.isEmpty();
    }

    public List<TransparentEntry> transparentEntries() {
        return transparentEntries;
    }

    public boolean transparent(String boneName, String meshName) {
        for (TransparentEntry entry : invisibleEntries) {
            if (entry.matches(boneName, meshName)) return true;
        }
        for (TransparentEntry entry : transparentEntries) {
            if (entry.matches(boneName, meshName)) {
                return true;
            }
        }
        return false;
    }

    public boolean reticleMeshBone(String boneName, GltfModelCache.BakedGltfModel model) {
        return matchesPrefix(reticleMeshPrefix, reticleBones, boneName, model);
    }

    private boolean matchesPrefix(String prefix, Set<String> bones, String name, GltfModelCache.BakedGltfModel model) {
        if (prefix.isBlank() || name == null || name.isBlank()) return false;
        if (name.startsWith(prefix)) return true;
        return model == opticalModel ? bones.contains(name) : meshPrefixBone(prefix, name, model);
    }

    private static Set<String> matchingBones(GltfModelCache.BakedGltfModel model, String prefix) {
        if (prefix.isBlank()) return Set.of();
        var matches = new java.util.HashSet<String>();
        for (String name : model.nodeNames()) {
            if (meshPrefixBone(prefix, name, model)) matches.add(name);
        }
        return Set.copyOf(matches);
    }

    public boolean hasReticleMeshConfig() {
        return !reticleMeshPrefix.isBlank();
    }

    public GltfRenderMaterial reticleMaterial() {
        return reticleMaterial;
    }

    public float reticleScale() {
        return reticleScale;
    }

    public boolean sightOverlayMeshBone(String boneName, GltfModelCache.BakedGltfModel model) {
        return reticleMeshBone(boneName, model)
                || matchesPrefix(scopeOpticalMeshPrefix, opticalBones, boneName, model);
    }

    /** True only for non-visible optical helper geometry, never for physical glass lenses. */
    public boolean scopeOpticalEntry(TransparentEntry entry) {
        if (entry == null || entry.nodeNames().isEmpty()) return false;
        return entry.nodeNames().stream().allMatch(this::scopeOpticalNode);
    }

    private boolean scopeOpticalNode(String name) {
        if (name == null || name.isBlank()) return false;
        if (!scopeOpticalMeshPrefix.isBlank() && name.startsWith(scopeOpticalMeshPrefix)) return true;
        return scopeOpticalNodes.stream().anyMatch(node -> name.equals(node) || name.startsWith(node + "/"));
    }

    private static List<String> scopeOpticalNodes(GunDefinition.ModuleDefinition module,
                                                  Map<String, String> states) {
        if (states == null || states.isEmpty()) return List.of();
        List<String> result = new ArrayList<>();
        // Front/rear lenses are real transparent surfaces and must remain visible outside ADS.
        // Only stencil, relief and reflection helper geometry belongs to the optical-only pass.
        for (String key : List.of("scope_stencil_node", "scope_relief_node", "scope_reflection_node")) {
            String value = magnifiedOpticalState(module, key, states.get(key));
            if (value != null && !value.isBlank() && !result.contains(value)) result.add(value);
        }
        return List.copyOf(result);
    }

    private static String magnifiedOpticalState(GunDefinition.ModuleDefinition module,
                                                 String key, String fallback) {
        if (module != null && module.opticModes() != null) {
            GunDefinition.OpticModeDefinition scope = module.opticModes().scope();
            String value = scope.states().get(key);
            if (value != null && !value.isBlank()) return value;
        }
        return fallback;
    }

    public boolean sightLensBone(String boneName) {
        if (boneName == null || boneName.isBlank()) return false;
        return matchesNodeOrChild(boneName, lensNode) || matchesNodeOrChild(boneName, lensHideNode);
    }

    /** Helper geometry may define the eye-box boundary but must never be rendered as glass. */
    public boolean sightLensHideBone(String boneName) {
        return boneName != null && !boneName.isBlank() && matchesNodeOrChild(boneName, lensHideNode);
    }

    private static boolean matchesNodeOrChild(String boneName, String nodeName) {
        return nodeName != null && !nodeName.isBlank()
                && (boneName.equals(nodeName) || boneName.startsWith(nodeName + "/"));
    }

    private static List<TransparentEntry> transparentEntries(Map<String, GunDefinition.TransparentNodeSettings> nodes,
                                                            GltfRenderMaterial baseMaterial,
                                                            Map<String, String> states,
                                                            GltfModelCache.BakedGltfModel model) {
        if (nodes == null || nodes.isEmpty()) return List.of();
        Map<GltfRenderMaterial, List<String>> grouped = new LinkedHashMap<>();
        for (Map.Entry<String, GunDefinition.TransparentNodeSettings> entry : nodes.entrySet()) {
            if (entry.getKey() == null || entry.getKey().isBlank()) continue;
            GunDefinition.TransparentNodeSettings settings = entry.getValue();
            if (settings == null || settings.alpha() <= 0.0F) continue;
            GltfRenderMaterial material = baseMaterial.forTransparentNode(settings);
            boolean opticalSurface = opticalLensNode(states, entry.getKey());
            if (opticalSurface) {
                material = material.withOpticalSurface(
                        boundedFloat(states == null ? null : states.get("lens_specular_strength"), 0.85F),
                        boundedFloat(states == null ? null : states.get("lens_roughness"), 0.12F));
            }
            grouped.computeIfAbsent(material, ignored -> new ArrayList<>()).add(entry.getKey());
        }
        if (grouped.isEmpty()) return List.of();
        // Keep each configured node in its own entry. Visibility and lens-variant rules are
        // node-specific; merging equal materials could let a hidden rear lens suppress the
        // front glass that happened to share the same material.
        List<TransparentEntry> result = new ArrayList<>();
        for (Map.Entry<GltfRenderMaterial, List<String>> entry : grouped.entrySet()) {
            for (String nodeName : entry.getValue()) {
                result.add(TransparentEntry.compiled(List.of(nodeName), entry.getKey(), model,
                        opticalLensNode(states, nodeName)));
            }
        }
        return List.copyOf(result);
    }

    private static boolean opticalLensNode(Map<String, String> states, String nodeName) {
        if (nodeName == null || nodeName.isBlank()) return false;
        if (states == null || states.isEmpty()) return false;
        for (var entry : states.entrySet()) {
            String key = entry.getKey();
            if (!reflectiveLensStateKey(key)) continue;
            String configured = entry.getValue();
            if (configured != null && (nodeName.equals(configured)
                    || nodeName.startsWith(configured + "/"))) return true;
        }
        return false;
    }

    /**
     * Only physical/hip/far glass receives the Iris high-reflection bridge. The dedicated ADS
     * lens is deliberately excluded so red-dot and holographic sights remain clear while aimed.
     */
    private static boolean reflectiveLensStateKey(String key) {
        if (key == null || key.isBlank()) return false;
        return key.endsWith("scope_front_lens_node")
                || key.endsWith("scope_rear_lens_node")
                || key.endsWith("lens_normal_node")
                || key.endsWith("lens_far_node");
    }

    public boolean opticalSurfaceEntry(TransparentEntry entry) {
        return entry != null && entry.opticalSurface();
    }

    private void primeOpticalNodePlans(Map<String, String> states,
                                       GltfModelCache.BakedGltfModel model) {
        if (states == null || states.isEmpty() || model == null) return;
        for (String key : List.of(
                "lens_node", "lens_normal_node", "lens_ads_node", "lens_far_node",
                "rear_lens_node", "scope_front_lens_node", "scope_rear_lens_node",
                "scope_stencil_node", "scope_relief_node", "scope_reflection_node")) {
            String value = states.get(key);
            if (value != null && !value.isBlank()) model.nodePathMatch(value);
        }
        for (var entry : states.entrySet()) {
            if (!entry.getKey().startsWith("optic_")
                    || (!entry.getKey().endsWith("_node") && !entry.getKey().endsWith("_prefix"))) continue;
            String value = entry.getValue();
            if (value != null && !value.isBlank()) model.nodePathMatch(value);
        }
    }

    private static Identifier reticleTexture(GunDefinition.ModuleDefinition module) {
        String value = defaultOpticalState(module, "reticle_texture");
        return value == null || value.isBlank() ? null : Identifier.tryParse(value);
    }

    private static float reticleEmissiveStrength(GunDefinition.ModuleDefinition module) {
        String value = defaultOpticalState(module, "reticle_emissive_strength");
        if (value == null || value.isBlank()) return 1.5F;
        try {
            float parsed = Float.parseFloat(value);
            return Float.isFinite(parsed) ? Math.max(0.0F, parsed) : 1.5F;
        } catch (NumberFormatException ignored) {
            return 1.5F;
        }
    }

    private static float reticleScale(GunDefinition.ModuleDefinition module) {
        String value = defaultOpticalState(module, "reticle_scale");
        if (value == null || value.isBlank()) return 1.0F;
        try {
            float parsed = Float.parseFloat(value);
            return Float.isFinite(parsed) ? Math.max(0.05F, Math.min(8.0F, parsed)) : 1.0F;
        } catch (NumberFormatException ignored) {
            return 1.0F;
        }
    }

    private static String defaultOpticalState(GunDefinition.ModuleDefinition module, String key) {
        if (module == null) return null;
        if (module.opticModes() != null) {
            return module.opticModes().mode(module.opticModes().defaultMode()).states().get(key);
        }
        return module.states().get(key);
    }

    private static Map<String, String> combinedOpticalStates(GunDefinition.ModuleDefinition module) {
        Map<String, String> result = new LinkedHashMap<>(module.states());
        if (module.opticModes() == null) return Map.copyOf(result);
        // Prime and classify every node used by either optical mode. The default mode wins for
        // shared material values, while node names from the alternate mode remain discoverable.
        GunDefinition.OpticModeDefinition defaultMode =
                module.opticModes().mode(module.opticModes().defaultMode());
        for (var entry : defaultMode.states().entrySet()) result.put(entry.getKey(), entry.getValue());
        for (GunDefinition.OpticModeDefinition mode :
                List.of(module.opticModes().holo(), module.opticModes().scope())) {
            for (var entry : mode.states().entrySet()) {
                String key = entry.getKey();
                String value = entry.getValue();
                if (value == null || value.isBlank()) continue;
                result.putIfAbsent(key, value);
                if (key.endsWith("_node") || key.endsWith("_prefix")) {
                    result.put("optic_" + mode.id() + "_" + key, value);
                }
            }
        }
        return Map.copyOf(result);
    }

    private static float boundedFloat(String value, float fallback) {
        if (value == null || value.isBlank()) return fallback;
        try {
            float parsed = Float.parseFloat(value);
            return Float.isFinite(parsed) ? Math.max(0.05F, Math.min(8.0F, parsed)) : fallback;
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private static boolean meshPrefixBone(String prefix, String boneName,
                                          GltfModelCache.BakedGltfModel model) {
        if (prefix == null || prefix.isBlank() || boneName == null || boneName.isBlank()) return false;
        if (boneName.startsWith(prefix)) return true;
        String current = boneName;
        for (int left = model == null ? 0 : model.nodeCount(); left > 0; left--) {
            GltfModelCache.NodeInfo info = model.nodeInfo(current);
            if (info == null || info.parent() == null || info.parent().isBlank()) return false;
            if (info.parent().startsWith(prefix)) return true;
            current = info.parent();
        }
        return false;
    }

    public record TransparentEntry(List<String> nodeNames, GltfRenderMaterial material,
                                   GltfRenderMaterial vanillaMaterial,
                                   Set<String> matchedMeshNames,
                                   boolean compiled,
                                   boolean opticalSurface) {
        public TransparentEntry(List<String> nodeNames, GltfRenderMaterial material) {
            this(nodeNames, material, material == null ? null : material.forShaderPack(false),
                    Set.of(), false, false);
        }

        private static TransparentEntry compiled(List<String> nodeNames, GltfRenderMaterial material,
                                                 GltfModelCache.BakedGltfModel model,
                                                 boolean opticalSurface) {
            if (model == null) {
                return new TransparentEntry(nodeNames, material,
                        material == null ? null : material.forShaderPack(false),
                        Set.of(), false, opticalSurface);
            }
            java.util.LinkedHashSet<String> matched = new java.util.LinkedHashSet<>();
            for (String nodeName : nodeNames) {
                matched.addAll(model.nodePathMatch(nodeName).meshNames());
            }
            return new TransparentEntry(nodeNames, material,
                    material == null ? null : material.forShaderPack(false), Set.copyOf(matched), true,
                    opticalSurface);
        }

        public GltfRenderMaterial material(boolean shaderPackInUse) {
            return shaderPackInUse ? material : vanillaMaterial;
        }

        public boolean matches(String boneName, String meshName) {
            return TransparentNodeMatcher.matches(boneName, meshName, nodeNames, matchedMeshNames, compiled);
        }
    }

}
