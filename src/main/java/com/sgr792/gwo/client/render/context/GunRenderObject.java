package com.sgr792.gwo.client.render.context;

import com.sgr792.gwo.client.GltfModelCache;
import com.sgr792.gwo.client.render.gpu.GltfRenderMaterial;
import com.sgr792.gwo.client.render.direct.CompiledWeaponScene;
import com.sgr792.gwo.client.render.direct.DirectFramePlan;
import com.sgr792.gwo.client.runtime.ClientModuleTreeCache;
import com.sgr792.gwo.content.GunDefinition;
import net.minecraft.resources.Identifier;

/**
 * Stable render object for one gun/module/arm resource identity.
 * Runtime pose and buffers still live per frame; model, module graph and material state do not.
 */
public final class GunRenderObject {
    private static final ClientModuleTreeCache.Snapshot EMPTY_SNAPSHOT =
            ClientModuleTreeCache.Snapshot.of("", java.util.List.of());
    public static final RenderObjectIdentity EMPTY_IDENTITY =
            new RenderObjectIdentity("", "", "", 0L, "", "");
    private static final GunRenderObject EMPTY = new GunRenderObject(null, null, null, EMPTY_IDENTITY,
            ModularRenderModel.EMPTY, ModuleRenderPlan.EMPTY, EMPTY_SNAPSHOT,
            null, GunVisualState.EMPTY, GunSlotVisibilityState.EMPTY);

    private final GunDefinition definition;
    private final AmmoSlotSettings ammoSlotSettings;
    private final GltfModelCache.BakedGltfModel model;
    private final Identifier fallbackTexture;
    private final RenderObjectIdentity identity;
    private final ModularRenderModel modularModel;
    private final CompiledGltfRenderModel gunModel;
    private final ModuleRenderPlan moduleRenderPlan;
    private final ClientModuleTreeCache.Snapshot moduleSnapshot;
    private final GltfRenderMaterial material;
    private final GunVisualState visualState;
    private final GunSlotVisibilityState slotVisibilityState;
    private final FirstPersonGunRenderContext firstPersonGunContext;
    private final CompiledWeaponScene compiledWeaponScene;
    private final DirectFramePlan directFramePlan;
    private final MagazineVisibilityFrameCache magazineVisibility = new MagazineVisibilityFrameCache();

    MagazineVisibilityFrameCache magazineVisibility() { return magazineVisibility; }

    private GunRenderObject(GunDefinition definition,
                            GltfModelCache.BakedGltfModel model,
                            Identifier fallbackTexture,
                            RenderObjectIdentity identity,
                            ModularRenderModel modularModel,
                            ModuleRenderPlan moduleRenderPlan,
                            ClientModuleTreeCache.Snapshot moduleSnapshot,
                            GltfRenderMaterial material,
                            GunVisualState visualState,
                            GunSlotVisibilityState slotVisibilityState) {
        this.definition = definition;
        this.ammoSlotSettings = definition == null ? AmmoSlotSettings.DEFAULT
                : AmmoSlotSettings.fromStates(definition.ammoSlotStates());
        this.model = model;
        this.fallbackTexture = fallbackTexture;
        this.identity = identity == null ? EMPTY_IDENTITY : identity;
        this.modularModel = modularModel == null ? ModularRenderModel.EMPTY : modularModel;
        this.gunModel = this.modularModel.compiledModel();
        this.moduleRenderPlan = moduleRenderPlan == null ? ModuleRenderPlan.EMPTY : moduleRenderPlan;
        this.moduleSnapshot = moduleSnapshot == null ? EMPTY_SNAPSHOT : moduleSnapshot;
        this.material = material;
        this.visualState = visualState == null ? GunVisualState.EMPTY : visualState;
        this.slotVisibilityState = slotVisibilityState == null ? GunSlotVisibilityState.EMPTY : slotVisibilityState;
        this.firstPersonGunContext = new FirstPersonGunRenderContext(this.modularModel, this.moduleRenderPlan,
                this.moduleSnapshot, this.visualState, this.slotVisibilityState, this.identity);
        this.compiledWeaponScene = CompiledWeaponScene.compile(this.identity, this.modularModel,
                this.moduleRenderPlan.renderNodes());
        this.directFramePlan = DirectFramePlan.compile(this.compiledWeaponScene,
                this.moduleRenderPlan, this.moduleSnapshot.occupiedSlots());
    }

    static GunRenderObject empty() {
        return EMPTY;
    }

    static GunRenderObject build(GunDefinition definition,
                                 ClientModuleTreeCache.Snapshot moduleSnapshot,
                                 GltfModelCache.BakedGltfModel model,
                                 Identifier fallbackTexture,
                                 String armProfileKey) {
        ClientModuleTreeCache.Snapshot snapshot = moduleSnapshot == null ? EMPTY_SNAPSHOT : moduleSnapshot;
        return build(definition, snapshot, model, fallbackTexture, armProfileKey,
                new RenderObjectIdentity(gunId(definition, snapshot), snapshot.signature(), "",
                        0L, armProfileKey, ""));
    }

    static GunRenderObject build(GunDefinition definition,
                                 ClientModuleTreeCache.Snapshot moduleSnapshot,
                                 GltfModelCache.BakedGltfModel model,
                                 Identifier fallbackTexture,
                                 String armProfileKey,
                                 RenderObjectIdentity identity) {
        if (definition == null || model == null) {
            return EMPTY;
        }
        ClientModuleTreeCache.Snapshot snapshot = moduleSnapshot == null ? EMPTY_SNAPSHOT : moduleSnapshot;
        GltfRenderMaterial material = GunRenderMaterialResolver.fromDefinition(definition, fallbackTexture);
        ModuleRenderPlan moduleRenderPlan = ModuleRenderPlanCache.get(definition, snapshot, fallbackTexture);
        GunVisualState visualState = GunVisualState.of(definition, material, model);
        GunSlotVisibilityState slotVisibilityState = GunSlotVisibilityState.of(definition.gunBoneVisibility(),
                snapshot.visibilitySelectors());
        ModularRenderModel modularModel = ModularRenderModel.ofGun(model, material, visualState, slotVisibilityState);
        return new GunRenderObject(definition, model, fallbackTexture, identity,
                modularModel, moduleRenderPlan, snapshot, material,
                visualState, slotVisibilityState);
    }

    public GunDefinition definition() {
        return definition;
    }

    public GltfModelCache.BakedGltfModel model() {
        return model;
    }

    public Identifier fallbackTexture() {
        return fallbackTexture;
    }

    public String armProfileKey() {
        return identity.armProfileKey();
    }

    public RenderObjectIdentity identity() {
        return identity;
    }

    public AmmoSlotSettings ammoSlotSettings() {
        return ammoSlotSettings;
    }

    public CompiledGltfRenderModel gunModel() {
        return gunModel;
    }

    public ModularRenderModel modularModel() {
        return modularModel;
    }

    public ModuleRenderPlan moduleRenderPlan() {
        return moduleRenderPlan;
    }

    public ModuleRenderGraph moduleRenderGraph() {
        return moduleRenderPlan.graph();
    }

    public ClientModuleTreeCache.Snapshot moduleSnapshot() {
        return moduleSnapshot;
    }

    public GltfRenderMaterial material() {
        return material;
    }

    public GunVisualState visualState() {
        return visualState;
    }

    public GunSlotVisibilityState slotVisibilityState() {
        return slotVisibilityState;
    }

    public FirstPersonGunRenderContext firstPersonGunContext() {
        return firstPersonGunContext;
    }

    public CompiledWeaponScene compiledWeaponScene() {
        return compiledWeaponScene;
    }

    public DirectFramePlan directFramePlan() {
        return directFramePlan;
    }

    static String gunId(GunDefinition definition, ClientModuleTreeCache.Snapshot snapshot) {
        if (snapshot != null && snapshot.rootNodeId() != null && !snapshot.rootNodeId().isBlank()) {
            for (com.sgr792.gwo.modular.ModuleTree.Unit unit : snapshot.units()) {
                if (unit != null && snapshot.rootNodeId().equals(unit.nodeId())
                        && unit.moduleId() != null && !unit.moduleId().isBlank()) {
                    return unit.moduleId();
                }
            }
        }
        if (definition != null && definition.gltfModel() != null) {
            return definition.gltfModel().toString();
        }
        return "";
    }

    public record RenderObjectIdentity(String gunId,
                                       String moduleSignature,
                                       String itemIdentity,
                                       long resourceReloadVersion,
                                       String armProfileKey,
                                       String shaderPackState) {
        public RenderObjectIdentity {
            gunId = gunId == null ? "" : gunId;
            moduleSignature = moduleSignature == null ? "" : moduleSignature;
            itemIdentity = itemIdentity == null ? "" : itemIdentity;
            armProfileKey = armProfileKey == null ? "" : armProfileKey;
            shaderPackState = shaderPackState == null ? "" : shaderPackState;
        }
    }
}
