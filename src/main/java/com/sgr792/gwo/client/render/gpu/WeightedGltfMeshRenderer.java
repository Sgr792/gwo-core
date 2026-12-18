package com.sgr792.gwo.client.render.gpu;

import net.minecraft.client.renderer.rendertype.RenderTypes;

import com.mojang.blaze3d.systems.RenderSystem;
import java.util.function.Predicate;
import com.sgr792.gwo.client.GltfModelCache;
import com.sgr792.gwo.client.render.GwoRenderPass;
import com.sgr792.gwo.client.render.context.*;
import com.sgr792.gwo.compat.IrisCompat;
import java.util.*;
import org.joml.Matrix4f;

/** Static geometry/weights shared by every instance; only the used joint palette changes. */
public final class WeightedGltfMeshRenderer {

    private static final Map<GltfModelCache.BakedGltfModel, List<NativeMesh>> CACHE = new IdentityHashMap<>();
    private static final Map<GltfModelCache.BakedGltfModel, Set<String>> DEFORMING = Collections.synchronizedMap(new IdentityHashMap<>());
    private static boolean irisLayout;
    private WeightedGltfMeshRenderer() {}

    static void clearShaderBindings() {
        PreparedWeightedRenderer.clearShaderBindings();
    }

    public static void clear() {
        if (!RenderSystem.isOnRenderThread()) { net.minecraft.client.Minecraft.getInstance().execute(WeightedGltfMeshRenderer::clear); return; }
        CACHE.values().forEach(list -> { if (!list.isEmpty()) list.getFirst().close(); });
        CACHE.clear();
        PreparedWeightedRenderer.clear();
        DEFORMING.clear();
    }

    public static boolean hasOpaque(GunRenderContext context) {
        for (String name : deformingMeshes(context.model())) {
            if (com.sgr792.gwo.client.arm.SkinnedPlayerArmRenderer.isArmMesh(name)) continue;
            if (!context.visualState().transparent(name, name)) return true;
        }
        return false;
    }

    public static boolean renderOpaque(GunRenderContext context, GltfRenderMaterial material,
                                       Predicate<String> hiddenBone) {
        Set<String> names = new HashSet<>(deformingMeshes(context.model()));
        names.removeIf(com.sgr792.gwo.client.arm.SkinnedPlayerArmRenderer::isArmMesh);
        names.removeIf(name -> context.visualState().transparent(name, name));
        if (names.isEmpty()) return true;
        var selection = new GunVisualState.TransparentEntry(List.of(), material,
                material.forShaderPack(false), Set.copyOf(names), true);
        return render(context, selection, hiddenBone);
    }

    public static Set<String> deformingMeshes(GltfModelCache.BakedGltfModel model) {
        if(!model.nativeDeformingMeshes().isEmpty())return model.nativeDeformingMeshes();
        return DEFORMING.computeIfAbsent(model, key -> key.nodeMeshes().stream()
                .filter(WeightedGltfMeshRenderer::deforms)
                .map(GltfModelCache.NodeMesh::nodeName)
                .collect(java.util.stream.Collectors.toUnmodifiableSet()));
    }

    public static boolean render(GunRenderContext context, GunVisualState.TransparentEntry entry,
                                 Predicate<String> hiddenBone) {
        return renderMeshes(context.model(), context, entry.material(true), context.texture(),
                name -> entry.matches(name, name) && !com.sgr792.gwo.client.arm.SkinnedPlayerArmRenderer.isArmMesh(name),
                context.poseSampler()::global, (bone, mesh) -> hiddenBone.test(bone),
                BufferedGltfModelRenderer.renderPass() == GwoRenderPass.MODIFY_SCREEN);
    }

    public static boolean renderMeshes(GltfModelCache.BakedGltfModel model, GunRenderContext context,
                                       GltfRenderMaterial authored, net.minecraft.resources.Identifier texture,
                                       Predicate<String> selected,
                                       java.util.function.Function<String, Matrix4f> globalPose,
                                       java.util.function.BiPredicate<String, String> hiddenBone, boolean modifyScreen) {

            return renderMeshesInternal(model, context, authored, texture, selected, globalPose, hiddenBone, modifyScreen);

    }

    private static boolean renderMeshesInternal(GltfModelCache.BakedGltfModel model, GunRenderContext context,
                                       GltfRenderMaterial authored, net.minecraft.resources.Identifier texture,
                                       Predicate<String> selected,
                                       java.util.function.Function<String, Matrix4f> globalPose,
                                       java.util.function.BiPredicate<String, String> hiddenBone, boolean modifyScreen) {
        if (deformingMeshes(model).stream().noneMatch(selected)) return true;
        boolean iris = IrisCompat.isShaderPackInUse();
        if (irisLayout != iris) { clear(); irisLayout = iris; }
        var pass = modifyScreen ? GwoRenderPass.MODIFY_SCREEN : context.firstPerson() ? GwoRenderPass.FIRST_PERSON
                : context.displayContext() == net.minecraft.world.item.ItemDisplayContext.GUI ? GwoRenderPass.GUI_ITEM : GwoRenderPass.WORLD_ITEM;
        var material = PbrBindingPolicy.route(authored, iris);
        if (model.hasNativeWeightedDrawable()) {
            // RuntimeDrawable owns private geometry and may never enter the CPU fallback.
            var meshes = CACHE.computeIfAbsent(model, WeightedGltfMeshRenderer::uploadNative);
            for (var mesh : meshes) {
                if (!selected.test(mesh.name)) continue;
                byte[] visibility = new byte[mesh.joints.length];
                boolean anyVisible = false;
                for (int j = 0; j < mesh.joints.length; j++) {
                    if (!hiddenBone.test(mesh.skin.joints().get(mesh.joints[j]), mesh.name)) {
                        visibility[j] = 1;
                        anyVisible = true;
                    }
                }
                if (anyVisible) {
                    try { IrisCompat.drawNative(mesh.nativeDrawable, mesh.nativeSegment, visibility); }
                    catch (java.io.IOException failure) { throw new java.io.UncheckedIOException(failure); }
                }
            }
            return true;
        }
        if (!GltfShaderResolver.needsEntityStream(pass, iris)
                && GltfShaderResolver.resolve(material, pass, iris) != null && PreparedWeightedRenderer.render(
                model, context, material, selected, globalPose, hiddenBone)) return true;
        return renderCpu(model, context, material, texture, selected, globalPose, hiddenBone);
    }

    /** Preserve weighted geometry when an optional shader (notably Iris shadows) has no skin inputs. */
    private static boolean renderCpu(GltfModelCache.BakedGltfModel model, GunRenderContext context,
                                     GltfRenderMaterial material, net.minecraft.resources.Identifier texture,
                                     Predicate<String> selected,
                                     java.util.function.Function<String, Matrix4f> globalPose,
                                     java.util.function.BiPredicate<String, String> hiddenBone) {

            return renderCpuInternal(model,context,material,texture,selected,globalPose,hiddenBone);

    }

    private static boolean renderCpuInternal(GltfModelCache.BakedGltfModel model, GunRenderContext context,
                                     GltfRenderMaterial material, net.minecraft.resources.Identifier texture,
                                     Predicate<String> selected,
                                     java.util.function.Function<String, Matrix4f> globalPose,
                                     java.util.function.BiPredicate<String, String> hiddenBone) {
        if(model.hasNativeWeightedDrawable())throw new IllegalStateException("Native weighted shader unavailable; CPU geometry fallback is prohibited");

        var type = material.transparent() ? RenderTypes.entityTranslucent(texture)
                : material.doubleSided() ? RenderTypes.entityCutout(texture) : RenderTypes.entityCutoutCull(texture);
        BufferedGltfModelRenderer.invalidateBatchAdjacency();
        var consumer = context.buffers().getBuffer(type);
        for (var mesh : model.nodeMeshes()) {
            if (!deforms(mesh) || !selected.test(mesh.nodeName())) continue;
            var skin = model.skin(mesh.skinIndex());
            if (skin == null) continue;
            Matrix4f[] matrices = new Matrix4f[skin.joints().size()];
            boolean[] hidden = new boolean[matrices.length];
            for (int i = 0; i < matrices.length; i++) {
                String name = skin.joints().get(i);
                matrices[i] = new Matrix4f(globalPose.apply(name)).mul(skin.inverseBindMatrices().get(i));
                hidden[i] = hiddenBone.test(name, mesh.nodeName());
            }
            Map<GltfModelCache.Vertex, GltfModelCache.Vertex> transformed = new IdentityHashMap<>();
            int alpha = Math.round(material.alpha() * 255);
            for (var triangle : mesh.triangles()) {
                if (hidden(triangle.a(), hidden) || hidden(triangle.b(), hidden) || hidden(triangle.c(), hidden)) continue;
                for (var vertex : List.of(triangle.a(), triangle.b(), triangle.c(), triangle.c())) {
                    var result = transformed.computeIfAbsent(vertex,
                            value -> com.sgr792.gwo.client.DeformableModuleRenderer.skin(value, matrices));
                    GltfCpuTriangleRenderer.emit(consumer, context.poseStack().last(), result,
                            context.packedLight(), context.packedOverlay(), 255, 255, 255, alpha);
                }
            }
        }
        context.buffers().endBatch(type);
        BufferedGltfModelRenderer.invalidateBatchAdjacency();
        return true;
    }

    private static boolean hidden(GltfModelCache.Vertex vertex, boolean[] hidden) {
        for (int i = 0; i < vertex.weights().length; i++) {
            int joint = vertex.joints()[i];
            if (vertex.weights()[i] > 0 && joint >= 0 && joint < hidden.length && hidden[joint]) return true;
        }
        return false;
    }

    public static boolean deforms(GltfModelCache.NodeMesh mesh) {
        if (mesh.skinIndex() < 0) return false;
        for (var triangle : mesh.triangles()) {
            int a = rigidJoint(triangle.a()), b = rigidJoint(triangle.b()), c = rigidJoint(triangle.c());
            if (a == -2 || b == -2 || c == -2 || a != b || b != c) return true;
        }
        return false;
    }

    /** -1 is unweighted, -2 requires blending; dominant-joint metadata is not authoritative. */
    private static int rigidJoint(GltfModelCache.Vertex vertex) {
        int joint = -1;
        for (int i = 0; i < vertex.weights().length; i++) {
            if (vertex.weights()[i] <= 0) continue;
            if (joint >= 0 && joint != vertex.joints()[i]) return -2;
            joint = vertex.joints()[i];
        }
        return joint;
    }

    public static boolean deforms(GltfModelCache.BakedGltfModel model, String meshName) {
        return deformingMeshes(model).contains(meshName);
    }

    private static List<NativeMesh> uploadNative(GltfModelCache.BakedGltfModel model) {
        var drawable=model.openNativeWeightedDrawable();
        try {
            List<NativeMesh> result=new ArrayList<>();Set<String> names=new HashSet<>();
            for(int slot=0;slot<drawable.segments().size();slot++) {
                var segment=drawable.segments().get(slot);var skin=model.skin(segment.boneId());
                if(skin==null||segment.joints().isEmpty()||!deformingMeshes(model).contains(segment.meshName())||!names.add(segment.meshName()))
                    throw new IllegalArgumentException("Native weighted routing mismatch");
                for(int joint:segment.joints())if(joint<0||joint>=skin.joints().size())throw new IllegalArgumentException("Native skin joint mismatch");
                var node=model.nodeMeshes().stream().filter(m->m.nodeName().equals(segment.meshName())).findFirst().orElseThrow();
                if(node.skinIndex()!=segment.boneId())throw new IllegalArgumentException("Native mesh skin mismatch");
                result.add(new NativeMesh(segment.meshName(),skin,segment.joints().stream().mapToInt(Integer::intValue).toArray(),
                        drawable,slot));
            }
            if(!names.equals(deformingMeshes(model)))throw new IllegalArgumentException("Incomplete native weighted meshes");
            return List.copyOf(result);
        } catch(RuntimeException|Error failure) {
            try{drawable.close();}catch(java.io.IOException cleanup){failure.addSuppressed(cleanup);}throw failure;
        }
    }

    private record NativeMesh(String name,GltfModelCache.Skin skin,int[] joints,
                        com.sgr792.gwo.media.RuntimeDrawable nativeDrawable,int nativeSegment) {
        void close() {
            if(nativeDrawable!=null) {try{nativeDrawable.close();}catch(java.io.IOException failure){throw new java.io.UncheckedIOException(failure);}}
        }
    }
}
