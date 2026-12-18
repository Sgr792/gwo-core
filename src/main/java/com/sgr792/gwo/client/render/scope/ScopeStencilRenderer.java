package com.sgr792.gwo.client.render.scope;

import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.sgr792.gwo.client.GltfModelCache;
import com.sgr792.gwo.client.render.GwoGeometryBatch;
import com.sgr792.gwo.client.render.context.GunRenderContext;
import com.sgr792.gwo.compat.IrisCompat;
import java.util.Arrays;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.ExternalTextureProvider;
import net.minecraft.client.renderer.texture.TextureResources;
import net.minecraft.resources.Identifier;
import org.joml.Matrix4f;
import org.joml.Vector4f;

/** Coverage texture replaces implicit GL stencil bits on RenderPearl D32 targets. */
public final class ScopeStencilRenderer {
    private static final Matrix4f IDENTITY_MATRIX = new Matrix4f();
    public static final Identifier LENS = Identifier.fromNamespaceAndPath("gwo", "dynamic/ocular");
    private static TextureTarget ocular, reflex, thermal;
    private static Pass current;
    private static int mode;

    private ScopeStencilRenderer() {}

    private static TextureTarget target(TextureTarget value, String name, boolean publish) {
        var mc = Minecraft.getInstance();
        var main = mc.gameRenderer.mainRenderTarget();
        if (value == null || value.width != main.width || value.height != main.height) {
            if (value != null) {
                if (publish) mc.getTextureManager().release(LENS);
                value.destroyBuffers();
            }
            value = new TextureTarget(name, main.width, main.height, GpuFormat.RGBA8_UNORM, null);
            if (publish) {
                var resource = new TextureResources(value.getColorTexture(), value.getColorTextureView(),
                        RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
                mc.getTextureManager().registerProvider(LENS, new ExternalTextureProvider(resource));
            }
        }
        RenderSystem.getDevice().createCommandEncoder().clearColorTexture(value.getColorTexture(), new Vector4f());
        return value;
    }

    public static GpuTextureView overlap(float[] front, float[] rear) {
        reflex = target(reflex, "GWO reflex overlap", false);
        var mask = reflex.getColorTextureView();
        OpticPipeline.FRONT.mask(mask, front, 2);
        OpticPipeline.REAR.mask(mask, rear, 2);
        return mask;
    }

    public static GpuTextureView currentMask() { return current == null ? null : current.mask(); }
    public static int mode() { return mode; }

    public static float[] projectVertices(GltfModelCache.BakedGltfModel model, String nodeName,
                                          Matrix4f modelView, Matrix4f projection) {
        if (model != null && model.hasNativePose())
            throw new IllegalArgumentException("Protected ocular requires native stencil submission");
        if (model == null || model.boneMeshModel() == null || nodeName == null || nodeName.isBlank()) {
            return new float[0];
        }
        GltfModelCache.NodePathMatch match = model.nodePathMatch(nodeName);
        int vertexCount = 0;
        for (com.sgr792.gwo.client.model.bone.BoneMeshModel.Segment segment : match.segments()) {
            vertexCount += segment.vertices().size();
        }
        if (vertexCount < 3) return new float[0];

        float[] projected = new float[vertexCount * 3];
        int offset = 0;
        Vector4f clip = new Vector4f();
        for (com.sgr792.gwo.client.model.bone.BoneMeshModel.Segment segment : match.segments()) {
            com.sgr792.gwo.client.model.bone.BoneModelData bone = model.boneMeshModel().bone(segment.boneId());
            Matrix4f boneMatrix = bone == null ? IDENTITY_MATRIX : bone.bindGlobal();
            for (com.sgr792.gwo.client.model.bone.BoneVertex vertex : segment.vertices()) {
                clip.set(vertex.x(), vertex.y(), vertex.z(), 1.0F)
                        .mul(boneMatrix).mul(modelView).mul(projection);
                if (!Float.isFinite(clip.w) || Math.abs(clip.w) < 1.0E-6F) return new float[0];
                projected[offset++] = clip.x / clip.w;
                projected[offset++] = clip.y / clip.w;
                projected[offset++] = clip.z / clip.w;
            }
        }
        if (offset < 9) return new float[0];
        return offset == projected.length ? projected : Arrays.copyOf(projected, offset);
    }

    public static boolean intersectsViewport(float[] projectedVertices) {
        if (projectedVertices == null || projectedVertices.length < 9) return false;
        float minX = Float.POSITIVE_INFINITY;
        float minY = Float.POSITIVE_INFINITY;
        float maxX = Float.NEGATIVE_INFINITY;
        float maxY = Float.NEGATIVE_INFINITY;
        for (int offset = 0; offset + 2 < projectedVertices.length; offset += 3) {
            float x = projectedVertices[offset];
            float y = projectedVertices[offset + 1];
            if (!Float.isFinite(x) || !Float.isFinite(y)) continue;
            minX = Math.min(minX, x);
            minY = Math.min(minY, y);
            maxX = Math.max(maxX, x);
            maxY = Math.max(maxY, y);
        }
        float margin = 0.05F;
        return minX <= 1.0F + margin && maxX >= -1.0F - margin
                && minY <= 1.0F + margin && maxY >= -1.0F - margin;
    }

    public static Target nativeTarget(GltfModelCache.BakedGltfModel model, String node,
                                      Matrix4f modelView, Matrix4f projection, boolean hybrid) {
        if (model == null || !model.hasNativePose() || node == null || node.isBlank()) return null;
        if (!NativeScopeMask.hasSurface(model, node)) return null;
        Matrix4f viewCopy = new Matrix4f(modelView), projectionCopy = new Matrix4f(projection);
        return new Target(null, hybrid, () -> NativeScopeMask.draw(model, node, viewCopy, projectionCopy));
    }

    public static Pass begin(Target target, GunRenderContext context, boolean insideOcular) {
        return begin(target, insideOcular, context.buffers());
    }

    static Pass begin(Target target, boolean insideOcular) {
        return begin(target, insideOcular, null);
    }

    private static Pass begin(Target target, boolean insideOcular, GwoGeometryBatch buffers) {
        if (target == null) return null;
        if (target.nativeMask() != null) {
            throw new IllegalStateException("An external native ocular requires a RenderPearl mask provider");
        }
        if (!intersectsViewport(target.projectedVertices())) return null;
        IrisCompat.flush(buffers);
        GpuTextureView mask;
        if (buffers != null) {
            ocular = target(ocular, "GWO hand ocular", true);
            mask = ocular.getColorTextureView();
        } else {
            thermal = target(thermal, "GWO thermal ocular", false);
            mask = thermal.getColorTextureView();
        }
        OpticPipeline.FRONT.mask(mask, target.projectedVertices(), 3);
        current = new Pass(mask, current, mode);
        applyMode(insideOcular);
        return current;
    }

    public static void hold(Pass pass, GunRenderContext context, boolean insideOcular) {
        if (current != pass) return;
        IrisCompat.flush(context.buffers());
        applyMode(insideOcular);
    }

    public static void suspend(Pass pass, GunRenderContext context) {
        if (current != pass) return;
        IrisCompat.flush(context.buffers());
        mode = 0;
    }

    public static boolean resume(Pass pass, GunRenderContext context, boolean insideOcular) {
        if (pass == null || pass != current || pass.mask().isClosed()) return false;
        hold(pass, context, insideOcular);
        return true;
    }

    public static void applyMode(boolean insideOcular) {
        if (current != null) mode = insideOcular ? 1 : -1;
    }

    public static void end(Pass pass, GunRenderContext context) {
        if (pass == null) return;
        try { IrisCompat.flush(context.buffers()); }
        finally { end(pass); }
    }

    static void end(Pass pass) {
        if (pass == null) return;
        if (current != pass) throw new IllegalStateException("Lens masks closed out of order");
        current = pass.previous();
        mode = pass.previousMode();
    }

    public static void clearAttachmentsOnRenderThread() {
        if (!RenderSystem.isOnRenderThread()) {
            Minecraft.getInstance().execute(ScopeStencilRenderer::clearAttachmentsOnRenderThread);
            return;
        }
        if (ocular != null) {
            Minecraft.getInstance().getTextureManager().release(LENS);
            ocular.destroyBuffers();
        }
        if (reflex != null) reflex.destroyBuffers();
        if (thermal != null) thermal.destroyBuffers();
        current = null;
        ocular = reflex = thermal = null;
        mode = 0;
        NativeScopeMask.clear();
    }

    public record Target(float[] projectedVertices, boolean hybrid, Runnable nativeMask) {
        public Target(float[] projectedVertices, boolean hybrid) { this(projectedVertices, hybrid, null); }
    }
    public record Pass(GpuTextureView mask, Pass previous, int previousMode) {}
}
