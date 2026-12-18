package com.sgr792.gwo.client.render.context;

import com.sgr792.gwo.client.GltfModelCache;
import com.sgr792.gwo.client.animation.AnimationPose;
import com.sgr792.gwo.client.animation.GunAnimationCache;
import com.sgr792.gwo.client.jme.JmeBonePoseSampler;
import com.sgr792.gwo.client.runtime.ClientModuleTreeCache;
import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.modular.ModuleTree;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix4f;

/**
 * One render-frame view of a gun and all data needed to draw it.
 *
 * <p>This is intentionally a thin boundary first: it centralizes the current
 * renderer inputs without changing pose math, material state, or FX timing.
 */
public record GunRenderSession(
        ItemStack stack,
        GunDefinition definition,
        Identifier texture,
        GltfModelCache.BakedGltfModel model,
        GunAnimationCache.AnimationSet animationSet,
        FirstPersonRenderContext firstPersonContext,
        PoseFrameView.Lease poseViewLease,
        AnimationPose animation,
        JmeBonePoseSampler poseSampler,
        GunRenderStatusCache statusCache,
        ClientModuleTreeCache.Snapshot moduleSnapshot,
        ModuleRenderPlan moduleRenderPlan,
        FirstPersonGunRenderContext graphContext,
        GunRenderContext renderContext) {

    public static GunRenderSession of(ItemStack stack,
                                      GunDefinition definition,
                                      Identifier texture,
                                      GltfModelCache.BakedGltfModel model,
                                      GunAnimationCache.AnimationSet animationSet,
                                      FirstPersonRenderContext firstPersonContext,
                                      PoseFrameView.Lease poseViewLease,
                                      AnimationPose animation,
                                      JmeBonePoseSampler poseSampler,
                                      GunRenderStatusCache statusCache,
                                      ClientModuleTreeCache.Snapshot moduleSnapshot,
                                      ModuleRenderPlan moduleRenderPlan,
                                      FirstPersonGunRenderContext graphContext,
                                      GunRenderContext renderContext) {
        return new GunRenderSession(stack, definition, texture, model, animationSet, firstPersonContext, poseViewLease,
                animation, poseSampler, statusCache, moduleSnapshot, moduleRenderPlan, graphContext, renderContext);
    }

    public static GunRenderSession empty() {
        return new GunRenderSession(null, null, null, null, GunAnimationCache.empty(),
                null, null, null, null, null, ClientModuleTreeCache.Snapshot.of("", java.util.List.of()),
                ModuleRenderPlan.EMPTY, null, null);
    }

    public boolean valid() {
        return definition != null && model != null && !model.isEmpty() && renderContext != null;
    }

    public boolean firstPerson() {
        return firstPersonContext != null;
    }

    public ModuleRenderPlan.ResolvedMarker resolveMarker(String boneName,
                                                         String preferredNodeId,
                                                         boolean markerSpace) {
        return resolveMarker(boneName, preferredNodeId, markerSpace, false);
    }

    public ModuleRenderPlan.ResolvedMarker resolveModuleFirstMarker(String boneName,
                                                                    String preferredNodeId,
                                                                    boolean markerSpace) {
        return resolveMarker(boneName, preferredNodeId, markerSpace, true);
    }

    public RenderGraphMarkerResolver.ResolvedMarker resolveIndexedMarker(String boneName,
                                                                         String preferredNodeId,
                                                                         boolean markerSpace) {
        return resolveIndexedMarker(boneName, preferredNodeId, markerSpace, false);
    }

    public RenderGraphMarkerResolver.ResolvedMarker resolveIndexedModuleFirstMarker(String boneName,
                                                                                   String preferredNodeId,
                                                                                   boolean markerSpace) {
        return resolveIndexedMarker(boneName, preferredNodeId, markerSpace, true);
    }

    private ModuleRenderPlan.ResolvedMarker resolveMarker(String boneName,
                                                          String preferredNodeId,
                                                          boolean markerSpace,
                                                          boolean moduleFirst) {
        if (boneName == null || boneName.isBlank()) return null;
        return moduleFirst
                ? RenderGraphMarkerResolver.resolveModuleFirst(graphContext, poseSampler, boneName, preferredNodeId, markerSpace)
                : RenderGraphMarkerResolver.resolve(graphContext, poseSampler, boneName, preferredNodeId, markerSpace);
    }

    private RenderGraphMarkerResolver.ResolvedMarker resolveIndexedMarker(String boneName,
                                                                          String preferredNodeId,
                                                                          boolean markerSpace,
                                                                          boolean moduleFirst) {
        if (boneName == null || boneName.isBlank()) return null;
        return moduleFirst
                ? RenderGraphMarkerResolver.resolveIndexedModuleFirst(graphContext, poseSampler, boneName,
                preferredNodeId, markerSpace)
                : RenderGraphMarkerResolver.resolveIndexed(graphContext, poseSampler, boneName, preferredNodeId,
                markerSpace);
    }

    public Matrix4f resolveMarkerMatrix(String boneName,
                                        String preferredNodeId,
                                        boolean markerSpace,
                                        ModuleTree.Unit unit) {
        var marker = resolveMarker(boneName, preferredNodeId, markerSpace);
        return marker == null ? null : new Matrix4f(marker.matrix());
    }

}
