package com.sgr792.gwo.client.render.scope;
import com.sgr792.gwo.content.ModuleStateValues;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.sgr792.gwo.client.GltfModelCache;
import com.sgr792.gwo.client.MagnifiedScopeOptics;
import com.sgr792.gwo.client.render.fx.IrisScopeShadowShader;
import com.sgr792.gwo.compat.IrisCompat;
import com.sgr792.gwo.content.GunDefinition;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

/** Owns cached scope geometry and the deferred optical decoration pass. */
public final class MagnifiedScopePostRenderer {
    private static final Matrix4f IDENTITY_MATRIX = new Matrix4f();
    private static final Map<GltfModelCache.BakedGltfModel, Map<String, Geometry>> GEOMETRY_CACHE =
            new IdentityHashMap<>();
    private static Frame queuedFrame;

    private MagnifiedScopePostRenderer() {}

    public static Geometry geometry(GltfModelCache.BakedGltfModel model, String nodeName) {
        if (model == null || nodeName == null || nodeName.isBlank()) return Geometry.EMPTY;
        if(model.hasNativePose())return NativeScopeMask.hasSurface(model,nodeName)
                ?new Geometry(List.of(),List.of(),model,nodeName):Geometry.EMPTY;
        Map<String, Geometry> modelCache = GEOMETRY_CACHE.computeIfAbsent(model, ignored -> new HashMap<>());
        Geometry cached = modelCache.get(nodeName);
        if (cached != null) return cached;
        ArrayList<Vertex> result = new ArrayList<>();
        GltfModelCache.NodePathMatch matched = model.nodePathMatch(nodeName);
        for (GltfModelCache.NodeMesh node : matched.nodeMeshes()) {
            for (GltfModelCache.Triangle triangle : node.triangles()) {
                appendVertex(result, triangle.a());
                appendVertex(result, triangle.b());
                appendVertex(result, triangle.c());
            }
        }
        if (result.isEmpty() && model.boneMeshModel() != null) {
            for (com.sgr792.gwo.client.model.bone.BoneMeshModel.Segment segment : matched.segments()) {
                com.sgr792.gwo.client.model.bone.BoneModelData bone =
                        model.boneMeshModel().bone(segment.boneId());
                Matrix4f bindGlobal = bone == null ? IDENTITY_MATRIX : bone.bindGlobal();
                for (com.sgr792.gwo.client.model.bone.BoneVertex vertex : segment.vertices()) {
                    Vector3f position = bindGlobal.transformPosition(
                            new Vector3f(vertex.x(), vertex.y(), vertex.z()));
                    Vector3f normal = bindGlobal.transformDirection(
                            new Vector3f(vertex.normalX(), vertex.normalY(), vertex.normalZ()));
                    if (normal.lengthSquared() > 1.0E-8F) normal.normalize();
                    result.add(new Vertex(position.x, position.y, position.z, vertex.u(), vertex.v(),
                            normal.x, normal.y, normal.z));
                }
            }
        }
        if (result.isEmpty()) {
            modelCache.put(nodeName, Geometry.EMPTY);
            return Geometry.EMPTY;
        }
        List<Vertex> vertices = List.copyOf(result);
        ArrayList<Vector3f> positions = new ArrayList<>(vertices.size());
        for (Vertex vertex : vertices) positions.add(new Vector3f(vertex.x(), vertex.y(), vertex.z()));
        Geometry geometry = new Geometry(vertices, List.copyOf(positions));
        modelCache.put(nodeName, geometry);
        return geometry;
    }

    public static void queue(Frame frame) {
        queuedFrame = frame;
    }

    public static void clearGeometryCache() {
        GEOMETRY_CACHE.clear();
        queuedFrame=null;
        Runnable clear = () -> { NativeScopeOverlay.clear(); RangefinderReticleTexture.clear(); RangefinderImpactTexture.clear(); RangefinderClient.clear(); };
        if(RenderSystem.isOnRenderThread())clear.run();else net.minecraft.client.Minecraft.getInstance().execute(clear::run);
    }

    /** Draws queued optical decorations over the already-magnified single world view. */
    public static void render() {

        Frame frame = queuedFrame;
        queuedFrame = null;
        if (frame == null || IrisCompat.isRenderingShadowPass()) return;
        RenderTarget main = Minecraft.getInstance().gameRenderer.mainRenderTarget();
        if (main == null || main.width <= 0 || main.height <= 0) return;
        if(frame.nativeClip()!=null){NativeScopeOverlay.render(frame);return;}
        renderScopeShadow(frame.aperture(), frame.eyeBox(), frame.clipVertices(),
                frame.modelView(), frame.projection());
        renderReflection(frame.reflectionTexture(), frame.reflectionAlpha(),
                frame.reflectionGrazingStrength(), frame.aperture(), frame.opticalBlend(), frame.eyeBox(),
                frame.clipVertices(), frame.modelView(), frame.projection());
        GunDefinition.ModuleDefinition module = frame.module();
        renderReticle(frame.reticlePoint(), frame.aperture(), frame.reticleTexture(),
                frame.reticleScale(), frame.fixedScreenReticle(), frame.reticleAlpha(), frame.reticleRoll(),
                intState(module, "reticle_preview_texture_width", 256),
                intState(module, "reticle_preview_texture_height", 256),
                intState(module, "reticle_preview_u", 0),
                intState(module, "reticle_preview_v", 0),
                intState(module, "reticle_preview_width", 256),
                intState(module, "reticle_preview_height", 256), frame.clipVertices(),
                frame.modelView(), frame.projection());
        if (!frame.rangefinderText().isBlank()) {
            var aperture = frame.aperture();
            var point = new MagnifiedScopeOptics.Point(aperture.centerX() - aperture.radiusX() * 0.40F,
                    aperture.centerY() + aperture.radiusY() * 0.48F);
            renderReticle(point, aperture, RangefinderReticleTexture.update(frame.rangefinderText()),
                    0.55F, false, Math.min(1.0F, frame.reticleAlpha()), 0,
                    256, 256, 0, 0, 256, 256, frame.clipVertices(), frame.modelView(), frame.projection());
        }
        if (frame.impact() != null) renderReticle(frame.impact().point(), frame.aperture(),
                RangefinderImpactTexture.get(), 1.2F, true, frame.impact().alpha() * Math.min(1, frame.reticleAlpha()), 0,
                32, 32, 0, 0, 32, 32, frame.clipVertices(), frame.modelView(), frame.projection());
    }

    private static void appendVertex(List<Vertex> result, GltfModelCache.Vertex vertex) {
        result.add(new Vertex(vertex.position().x, vertex.position().y, vertex.position().z,
                vertex.uv().x, vertex.uv().y, vertex.normal().x, vertex.normal().y, vertex.normal().z));
    }

    private static void renderReflection(Identifier texture, float configuredAlpha,
                                         float grazingStrength, MagnifiedScopeOptics.Aperture aperture,
                                         float opticalBlend, MagnifiedScopeOptics.EyeBox eyeBox,
                                         List<Vertex> clipVertices, Matrix4f modelView, Matrix4f projection) {
        float alpha = MagnifiedScopeOptics.reflectionAlpha(configuredAlpha, opticalBlend, eyeBox, grazingStrength);
        if (texture == null || aperture == null || alpha <= 0.001F) return;
        if (clipVertices == null || clipVertices.isEmpty()) {
            renderOverlay(aperture, texture, 1.0F, 1.0F, 1.0F, alpha);
        } else {
            renderOverlayGeometry(aperture, clipVertices, modelView, projection,
                    texture, 1.0F, 1.0F, 1.0F, alpha);
        }
    }

    private static void renderOverlay(MagnifiedScopeOptics.Aperture aperture, Identifier texture,
                                      float red, float green, float blue, float alpha) {
        if (aperture == null || texture == null || alpha <= 0.001F) return;
        float left = aperture.centerX() - aperture.radiusX();
        float right = aperture.centerX() + aperture.radiusX();
        float bottom = aperture.centerY() - aperture.radiusY();
        float top = aperture.centerY() + aperture.radiusY();
        OpticPipeline.OVER.overlay(OpticPipeline.quad(left, bottom, right, top, 0, 0, 1, 1),
                texture, red, green, blue, alpha, null, null);
    }

    private static void renderOverlayGeometry(MagnifiedScopeOptics.Aperture aperture, List<Vertex> vertices,
                                              Matrix4f modelView, Matrix4f projection,
                                              Identifier texture, float red, float green,
                                              float blue, float alpha) {
        if (aperture == null || vertices == null || vertices.isEmpty()
                || texture == null || alpha <= 0.001F) return;
        float[] packed = new float[vertices.size() * 5];
        int offset = 0;
        float left = aperture.centerX() - aperture.radiusX();
        float bottom = aperture.centerY() - aperture.radiusY();
        float inverseWidth = 1.0F / Math.max(0.001F, aperture.radiusX() * 2.0F);
        float inverseHeight = 1.0F / Math.max(0.001F, aperture.radiusY() * 2.0F);
        for (Vertex vertex : vertices) {
            Vector4f clip = new Vector4f(vertex.x(), vertex.y(), vertex.z(), 1.0F)
                    .mul(modelView).mul(projection);
            if (!Float.isFinite(clip.w) || Math.abs(clip.w) < 1.0E-6F) return;
            MagnifiedScopeOptics.Point fitted = fitProjectedPoint(
                    clip.x / clip.w, clip.y / clip.w, aperture, aperture);
            float u = Math.clamp((fitted.x() - left) * inverseWidth, 0.0F, 1.0F);
            float v = 1.0F - Math.clamp((fitted.y() - bottom) * inverseHeight, 0.0F, 1.0F);
            packed[offset++] = fitted.x();
            packed[offset++] = fitted.y();
            packed[offset++] = 0;
            packed[offset++] = u;
            packed[offset++] = v;
        }
        OpticPipeline.OVER.overlay(packed, texture, red, green, blue, alpha, null, null);
    }

    private static void renderReticle(MagnifiedScopeOptics.Point point, MagnifiedScopeOptics.Aperture aperture,
                                      Identifier texture, float scale, boolean fixedScreenSize,
                                      float alpha, float rotation, int textureWidth, int textureHeight,
                                      int cropU, int cropV, int cropWidth, int cropHeight,
                                      List<Vertex> vertices, Matrix4f modelView, Matrix4f projection) {
        if (point == null || aperture == null || texture == null || vertices == null || vertices.isEmpty()
                || alpha <= 0.001F) return;
        Minecraft minecraft = Minecraft.getInstance();
        float width = Math.max(1.0F, minecraft.getWindow().getWidth());
        float height = Math.max(1.0F, minecraft.getWindow().getHeight());
        float halfPixels = MagnifiedScopeOptics.reticleHalfPixels(
                aperture, width, height, scale, fixedScreenSize, (float) minecraft.getWindow().getGuiScale());
        float cosine = (float) Math.cos(rotation);
        float sine = (float) Math.sin(rotation);
        float[] packed = new float[vertices.size() * 5];
        int offset = 0;
        for (Vertex vertex : vertices) {
            Vector4f clip = new Vector4f(vertex.x(), vertex.y(), vertex.z(), 1.0F)
                    .mul(modelView).mul(projection);
            if (!Float.isFinite(clip.w) || Math.abs(clip.w) < 1.0E-6F) return;
            MagnifiedScopeOptics.Point fitted = fitProjectedPoint(
                    clip.x / clip.w, clip.y / clip.w, aperture, aperture);
            float pixelX = (fitted.x() - point.x()) * width * 0.5F;
            float pixelY = (fitted.y() - point.y()) * height * 0.5F;
            float localX = pixelX * cosine + pixelY * sine;
            float localY = -pixelX * sine + pixelY * cosine;
            float localU = 0.5F + localX / (2.0F * halfPixels);
            float localV = 0.5F - localY / (2.0F * halfPixels);
            float u = MagnifiedScopeOptics.reticleTextureCoordinate(
                    localU, textureWidth, cropU, cropWidth, fixedScreenSize);
            float v = MagnifiedScopeOptics.reticleTextureCoordinate(
                    localV, textureHeight, cropV, cropHeight, fixedScreenSize);
            packed[offset++] = fitted.x();
            packed[offset++] = fitted.y();
            packed[offset++] = 0;
            packed[offset++] = u;
            packed[offset++] = v;
        }
        OpticPipeline.OVER.overlay(packed, texture, 1, 1, 1, alpha, null, null);
    }

    private static void renderScopeShadow(MagnifiedScopeOptics.Aperture aperture,
                                          MagnifiedScopeOptics.EyeBox eyeBox, List<Vertex> vertices,
                                          Matrix4f modelView, Matrix4f projection) {
        if (aperture == null || eyeBox == null || eyeBox.exitPupil() == null
                || vertices == null || vertices.isEmpty()) return;
        float[] packed = new float[vertices.size() * 5];
        int offset = 0;
        for (Vertex vertex : vertices) {
            Vector4f clip = new Vector4f(vertex.x(), vertex.y(), vertex.z(), 1.0F)
                    .mul(modelView).mul(projection);
            if (!Float.isFinite(clip.w) || Math.abs(clip.w) < 1.0E-6F) return;
            MagnifiedScopeOptics.Point fitted = fitProjectedPoint(
                    clip.x / clip.w, clip.y / clip.w, aperture, aperture);
            packed[offset++] = fitted.x();
            packed[offset++] = fitted.y();
            packed[offset++] = 0.0F;
            packed[offset++] = fitted.x() * 0.5F + 0.5F;
            packed[offset++] = fitted.y() * 0.5F + 0.5F;
        }
        if (offset < 15) return;
        if (offset != packed.length) packed = Arrays.copyOf(packed, offset);
        MagnifiedScopeOptics.Aperture pupil = eyeBox.exitPupil();
        IrisScopeShadowShader.render(packed, new IrisScopeShadowShader.Params(
                pupil.centerX() * 0.5F + 0.5F, pupil.centerY() * 0.5F + 0.5F,
                pupil.radiusX() * 0.5F, pupil.radiusY() * 0.5F, eyeBox.blackoutAlpha()));
    }

    private static MagnifiedScopeOptics.Point fitProjectedPoint(
            float x, float y, MagnifiedScopeOptics.Aperture source, MagnifiedScopeOptics.Aperture target) {
        if (source == null || target == null) return new MagnifiedScopeOptics.Point(x, y);
        float scaleX = target.radiusX() / Math.max(0.001F, source.radiusX());
        float scaleY = target.radiusY() / Math.max(0.001F, source.radiusY());
        return new MagnifiedScopeOptics.Point(
                target.centerX() + (x - source.centerX()) * scaleX,
                target.centerY() + (y - source.centerY()) * scaleY);
    }

    private static int intState(GunDefinition.ModuleDefinition module, String key, int fallback) {
        if (module == null) return fallback;
        return ModuleStateValues.integer(module.states().getOrDefault(key, Integer.toString(fallback)),
                key, fallback, 1);
    }

    public record Vertex(float x, float y, float z, float u, float v,
                         float normalX, float normalY, float normalZ) {}

    public record Geometry(List<Vertex> vertices, List<Vector3f> positions,GltfModelCache.BakedGltfModel nativeModel,String nativeNode) {
        public Geometry(List<Vertex> vertices,List<Vector3f> positions){this(vertices,positions,null,null);}
        private static final Geometry EMPTY = new Geometry(List.of(), List.of());
        public boolean isEmpty(){return nativeModel==null&&vertices.isEmpty();}
        public MagnifiedScopeOptics.Aperture project(Matrix4f view,Matrix4f projection){
            if(nativeModel==null)return MagnifiedScopeOptics.projectVertices(view,projection,positions);
            float[] stats=com.sgr792.gwo.client.render.gpu.NativeModelDraw.get(nativeModel).opticalStats(nativeNode,null,view,projection,1,0,0);
            return stats[0]==0?null:new MagnifiedScopeOptics.Aperture(stats[1],stats[2],stats[3],stats[4]);
        }
        public MagnifiedScopeOptics.EyeBox eyeBox(Geometry rear,MagnifiedScopeOptics.Aperture aperture,MagnifiedScopeOptics.Aperture pupil,
                Matrix4f view,Matrix4f projection,float scale,float start,float strength,float blend){
            if(nativeModel==null&&rear.nativeModel==null)return MagnifiedScopeOptics.physicalEyeBox(aperture,pupil,view,positions,rear.positions,scale,start,strength,blend);
            GltfModelCache.BakedGltfModel owner=nativeModel!=null?nativeModel:rear.nativeModel;
            if(nativeModel!=null&&rear.nativeModel!=null&&nativeModel!=rear.nativeModel)throw new IllegalArgumentException("Optical lenses belong to different models");
            float[] stats=com.sgr792.gwo.client.render.gpu.NativeModelDraw.get(owner).opticalStats(nativeNode,rear.nativeNode,view,projection,scale,0,0);
            return MagnifiedScopeOptics.physicalEyeBox(aperture,pupil,stats[10],stats[11],stats[12],start,strength,blend);
        }
    }

    public record Frame(GunDefinition.ModuleDefinition module,
                        MagnifiedScopeOptics.Aperture aperture,
                        MagnifiedScopeOptics.EyeBox eyeBox,
                        List<Vertex> clipVertices,
                        Matrix4f modelView,
                        Matrix4f projection,
                        MagnifiedScopeOptics.Aperture reflectionAperture,
                        float opticalBlend,
                        MagnifiedScopeOptics.Point reticlePoint,
                        Identifier reticleTexture,
                        float reticleScale,
                        boolean fixedScreenReticle,
                        float reticleAlpha,
                        float reticleRoll,
                        Identifier reflectionTexture,
                        float reflectionAlpha,
                        float reflectionGrazingStrength,
                        String rangefinderText,RangefinderImpactClient.Marker impact,Geometry nativeClip) {}
}
