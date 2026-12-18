package com.sgr792.gwo.client;

import com.sgr792.gwo.client.camera.GunWeaponStatus;
import com.sgr792.gwo.client.render.scope.OpticPipeline;
import com.sgr792.gwo.client.render.scope.ScopeStencilRenderer;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.sgr792.gwo.client.render.fx.LaserReticle;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

/** Stable screen-space reflex reticle constrained by the projected sight lens. */
public final class ProjectedReticleFrame {
    private static volatile Snapshot snapshot;
    private static float filteredReticleX;
    private static float filteredReticleY;
    private static long filteredNanos;
    private static float filteredVisibility;
    private static long visibilityNanos;
    private static Identifier filteredTexture;
    private static boolean hiddenForAdsEntry;

    private ProjectedReticleFrame() {}

    public static void clear() {
        snapshot = null;
        pending = false;
        filteredTexture = null;
        filteredNanos = 0L;
        visibilityNanos = 0L;
        hiddenForAdsEntry = false;
    }

    public static void capture(Matrix4f modelView, List<Vector3f> lensVertices,
                               List<Vector3f> rearLensVertices,
                               Matrix4f reticleTransform, Matrix4f depthTransform, Identifier texture,
                               float scale, float virtualDepth, float parallaxStrength,
                               float stabilization, float response,
                               float adsAnimationProgress,
                               int textureWidth, int textureHeight,
                               int cropU, int cropV, int cropWidth, int cropHeight,
                               float edgeFade, float adsThreshold,
                               float emissiveStrength,
                               float glowStrength, float glowScale,NativeLens nativeLens) {
        if (modelView == null || nativeLens==null&&(lensVertices == null || lensVertices.size() < 3)
                || reticleTransform == null || texture == null) {
            return;
        }
        Matrix4f projection = com.sgr792.gwo.client.render.HandProjection.matrix();
        float minX = Float.POSITIVE_INFINITY, minY = Float.POSITIVE_INFINITY;
        float maxX = Float.NEGATIVE_INFINITY, maxY = Float.NEGATIVE_INFINITY;
        java.util.ArrayList<Float> projectedLens = projectLens(lensVertices, modelView, projection);
        java.util.ArrayList<Float> projectedRearLens = projectLens(rearLensVertices, modelView, projection);
        for (int i = 0; i + 1 < projectedLens.size(); i += 2) {
            float x = projectedLens.get(i), y = projectedLens.get(i + 1);
            minX = Math.min(minX, x); maxX = Math.max(maxX, x);
            minY = Math.min(minY, y); maxY = Math.max(maxY, y);
        }
        if(nativeLens!=null){
            float[] stats=nativeLens.stats(0,0);
            if(stats[0]==0)return;
            minX=stats[1]-stats[3];maxX=stats[1]+stats[3];minY=stats[2]-stats[4];maxY=stats[2]+stats[4];
        }
        Vector4f marker = MagnifiedScopeOptics.project(reticleTransform.getTranslation(new Vector3f()), modelView, projection);
        Vector4f collimated = projectedReticle(reticleTransform, depthTransform, modelView, projection, virtualDepth);
        Vector4f reticle = collimated == null ? marker : collimated;
        if (!Float.isFinite(minX)) {
            if (reticle == null) {
                return;
            }
            // The reticle marker is authoritative for GWO optical assets. If a loader does
            // not expose the stencil mesh triangles, retain a small dynamic aperture
            // around the animated marker instead of falling back to screen center.
            minX = reticle.x - 0.05F;
            maxX = reticle.x + 0.05F;
            minY = reticle.y - 0.05F;
            maxY = reticle.y + 0.05F;
        }
        float cx = (minX + maxX) * 0.5F, cy = (minY + maxY) * 0.5F;
        float opticalWeight = Math.clamp(stabilization, 0.0F, 1.0F);
        float opticalX = reticle == null ? cx
                : marker == null ? reticle.x : Mth.lerp(opticalWeight, marker.x, reticle.x);
        float opticalY = reticle == null ? cy
                : marker == null ? reticle.y : Mth.lerp(opticalWeight, marker.y, reticle.y);
        float strength = Math.clamp(parallaxStrength, 0.0F, 2.0F);
        float rx = Mth.lerp(strength, cx, opticalX);
        float ry = Mth.lerp(strength, cy, opticalY);
        float radiusX = Math.max(0.005F, (maxX - minX) * 0.5F);
        float radiusY = Math.max(0.005F, (maxY - minY) * 0.5F);
        // Keep sampling the real animated optical axis during ADS entry, but do not carry
        // interpolation history from that hidden motion into the first visible reticle frame.
        // Once visible, this projection continues to include WeaponSway and lens parallax.
        long now = System.nanoTime();
        boolean enteringAds = adsAnimationProgress < adsThreshold;
        float dt = filteredNanos == 0L ? 0.0F : Math.min(0.1F, (now - filteredNanos) * 1.0E-9F);
        // With direct response the point and the aperture must use the same pose, even on reversal.
        if (response <= 0.0F || enteringAds || hiddenForAdsEntry || filteredNanos == 0L
                || now - filteredNanos > 250_000_000L || !texture.equals(filteredTexture)) {
            filteredReticleX = rx;
            filteredReticleY = ry;
        } else {
            float blend = 1.0F - (float) Math.exp(-Math.max(1.0F, response) * dt);
            filteredReticleX = Mth.lerp(blend, filteredReticleX, rx);
            filteredReticleY = Mth.lerp(blend, filteredReticleY, ry);
        }
        hiddenForAdsEntry = enteringAds;
        filteredNanos = now;
        filteredTexture = texture;
        rx = filteredReticleX;
        ry = filteredReticleY;
        if (!Float.isFinite(rx) || !Float.isFinite(ry)) {
            rx = cx;
            ry = cy;
        }
        float[] lensTriangles = new float[projectedLens.size()];
        for (int i = 0; i < projectedLens.size(); i++) lensTriangles[i] = projectedLens.get(i);
        float[] rearLensTriangles = new float[projectedRearLens.size()];
        for (int i = 0; i < projectedRearLens.size(); i++) rearLensTriangles[i] = projectedRearLens.get(i);
        LaserReticle.capture(rx, ry);
        snapshot = new Snapshot(cx, cy, radiusX, radiusY, rx, ry, texture, lensTriangles, rearLensTriangles,
                Math.clamp(scale, 0.05F, 8.0F), Math.max(1, textureWidth),
                Math.max(1, textureHeight), Math.max(0, cropU), Math.max(0, cropV),
                Math.max(1, cropWidth), Math.max(1, cropHeight),
                Math.clamp(edgeFade, 0.01F, 1.0F), Math.clamp(adsThreshold, 0.0F, 1.0F),
                Math.clamp(emissiveStrength, 0.0F, 16.0F),
                Math.clamp(glowStrength, 0.0F, 4.0F), Math.clamp(glowScale, 1.0F, 4.0F),
                now,nativeLens,nativeLens!=null&&nativeLens.covered(rx,ry));
    }

    public static void render(GuiGraphicsExtractor graphics, Minecraft minecraft, float partialTick) {
        pending = true;
        tick = partialTick;
        guiWidth = graphics.guiWidth();
        guiHeight = graphics.guiHeight();
    }

    private static boolean pending;
    private static float tick;
    private static int guiWidth, guiHeight;

    // HUD extraction runs before the hand model supplies its lens positions.
    public static void drawBeforeGui() {
        if (!pending) return;
        pending = false;
        Minecraft minecraft = Minecraft.getInstance();
        float partialTick = tick;
        Snapshot value = snapshot;
        if (minecraft == null || minecraft.player == null || minecraft.gui.screen() != null
                || minecraft.gui.hud.isHidden() || !minecraft.options.getCameraType().isFirstPerson()
                || GunWeaponStatus.INSTANCE.isUsingScope()) return;
        float progress = GunWeaponStatus.INSTANCE.aimingProgress(partialTick);
        if (value == null || System.nanoTime() - value.capturedNanos > 150_000_000L) return;
        float dx = (value.reticleX - value.centerX) / value.radiusX;
        float dy = (value.reticleY - value.centerY) / value.radiusY;
        float radial = (float) Math.sqrt(dx * dx + dy * dy);
        // Hide the authored aim_in travel. At the threshold the reticle appears at the current
        // optical-axis position, then keeps following WeaponSway and physical lens parallax.
        float adsFade = adsFade(progress, value.adsThreshold);
        float adsBrightness = adsFade;
        float edgeStart = Math.max(0.0F, 1.0F - value.edgeFade);
        float edgeFade = radial <= edgeStart ? 1.0F
                : 1.0F - Math.clamp((radial - edgeStart)
                / Math.max(0.001F, 1.0F - edgeStart), 0.0F, 1.0F);
        edgeFade = edgeFade * edgeFade * (3.0F - 2.0F * edgeFade);
        float alpha = adsBrightness * edgeFade;
        int width = guiWidth, height = guiHeight;
        float x = (value.reticleX * 0.5F + 0.5F) * width;
        float y = (0.5F - value.reticleY * 0.5F) * height;
        float framebufferHeight = Math.max(1, minecraft.getWindow().getHeight());
        float size = MagnifiedScopeOptics.fixedReticleDiameterPixels(framebufferHeight, value.scale)
                * height / framebufferHeight;
        float coverage = (value.nativeLens!=null?value.nativeCoverage:insideTriangles(value.reticleX, value.reticleY, value.lensTriangles)
                && insideTriangles(value.reticleX, value.reticleY, value.rearLensTriangles)) ? 1.0F : 0.0F;
        long now = System.nanoTime();
        float visibilityDt = visibilityNanos == 0L ? 0.0F
                : Math.min(0.1F, (now - visibilityNanos) * 1.0E-9F);
        if (visibilityNanos == 0L || now - visibilityNanos > 250_000_000L) {
            filteredVisibility = coverage;
        } else {
            float visibilityBlend = 1.0F - (float) Math.exp(-28.0F * visibilityDt);
            filteredVisibility = Mth.lerp(visibilityBlend, filteredVisibility, coverage);
        }
        visibilityNanos = now;
        alpha *= filteredVisibility;
        if (alpha <= 0.01F) return;
        renderDynamicReticle(value, x, y, size, alpha);
    }

    static float adsFade(float progress, float threshold) {
        float safeThreshold = Math.clamp(threshold, 0.0F, 1.0F);
        float start = Math.min(safeThreshold, 0.999F);
        float end = Math.min(1.0F, Math.max(start + 0.001F, safeThreshold + 0.06F));
        float value = Math.clamp((progress - start) / Math.max(0.001F, end - start), 0.0F, 1.0F);
        return value * value * (3.0F - 2.0F * value);
    }

    private static void renderDynamicReticle(Snapshot value, float x, float y, float size, float alpha) {
        GpuTextureView coverage = value.nativeLens == null && value.lensTriangles.length >= 6
                && value.rearLensTriangles.length >= 6
                ? ScopeStencilRenderer.overlap(value.lensTriangles, value.rearLensTriangles) : null;
        if (value.glowStrength > 0.001F) {
            drawReticleQuad(value, x, y, size * value.glowScale, alpha * value.glowStrength * 0.35F, true, coverage);
        }
        drawReticleQuad(value, x, y, size, alpha, false, coverage);
    }

    private static void drawReticleQuad(Snapshot value, float centerX, float centerY,
                                         float size, float alpha, boolean additive, GpuTextureView coverage) {
        Minecraft minecraft = Minecraft.getInstance();
        float width = Math.max(1.0F, minecraft.getWindow().getGuiScaledWidth());
        float height = Math.max(1.0F, minecraft.getWindow().getGuiScaledHeight());
        float halfX = size / width;
        float halfY = size / height;
        float centerNdcX = centerX / width * 2.0F - 1.0F;
        float centerNdcY = 1.0F - centerY / height * 2.0F;
        float u0 = value.cropU / (float) value.textureWidth;
        float v0 = value.cropV / (float) value.textureHeight;
        float u1 = (value.cropU + value.cropWidth) / (float) value.textureWidth;
        float v1 = (value.cropV + value.cropHeight) / (float) value.textureHeight;
        float energy = (1.0F - (float) Math.exp(-value.emissiveStrength))
                / (1.0F - (float) Math.exp(-1.5F));
        var pipeline = additive ? OpticPipeline.GLOW : OpticPipeline.OVER;
        pipeline.overlay(OpticPipeline.quad(centerNdcX - halfX, centerNdcY - halfY,
                centerNdcX + halfX, centerNdcY + halfY, u0, v0, u1, v1), value.texture,
                1, 1, 1, Math.clamp(alpha * energy, 0, 1), coverage, null);
    }

    private static Vector4f projectedReticle(Matrix4f farTransform, Matrix4f depthTransform,
                                              Matrix4f modelView, Matrix4f projection,
                                              float virtualDepth) {
        Matrix4f optical = new Matrix4f(modelView)
                .mul(depthTransform == null ? farTransform : depthTransform);
        Vector3f axis = optical.transformDirection(new Vector3f(1.0F, 0.0F, 0.0F));
        if (axis.lengthSquared() < 1.0E-8F) return null;
        axis.normalize();
        // At large virtual depth translation becomes negligible (collimation at infinity).
        // Keeping the optical origin in the equation makes finite-depth content settings
        // meaningful and produces the small, physically expected parallax near the lens.
        float distance = Math.max(64.0F, virtualDepth * 1024.0F);
        Vector3f virtualPoint = optical.getTranslation(new Vector3f())
                .add(axis.mul(distance, new Vector3f()));
        return projectView(virtualPoint, projection);
    }

    private static java.util.ArrayList<Float> projectLens(List<Vector3f> vertices,
                                                           Matrix4f modelView, Matrix4f projection) {
        java.util.ArrayList<Float> result = new java.util.ArrayList<>();
        if (vertices == null) return result;
        for (int i = 0; i + 2 < vertices.size(); i += 3) {
            Vector4f a = MagnifiedScopeOptics.project(vertices.get(i), modelView, projection);
            Vector4f b = MagnifiedScopeOptics.project(vertices.get(i + 1), modelView, projection);
            Vector4f c = MagnifiedScopeOptics.project(vertices.get(i + 2), modelView, projection);
            if (a == null || b == null || c == null) continue;
            result.add(a.x); result.add(a.y);
            result.add(b.x); result.add(b.y);
            result.add(c.x); result.add(c.y);
        }
        return result;
    }

    private static boolean insideTriangles(float x, float y, float[] triangles) {
        if (triangles == null || triangles.length < 6) return false;
        for (int i = 0; i + 5 < triangles.length; i += 6) {
            float ax = triangles[i], ay = triangles[i + 1];
            float bx = triangles[i + 2], by = triangles[i + 3];
            float cx = triangles[i + 4], cy = triangles[i + 5];
            float d1 = cross(x, y, ax, ay, bx, by);
            float d2 = cross(x, y, bx, by, cx, cy);
            float d3 = cross(x, y, cx, cy, ax, ay);
            if (!((d1 < 0 || d2 < 0 || d3 < 0) && (d1 > 0 || d2 > 0 || d3 > 0))) return true;
        }
        return false;
    }

    private static float cross(float px, float py, float ax, float ay, float bx, float by) {
        return (px - bx) * (ay - by) - (ax - bx) * (py - by);
    }

    private static Vector4f projectView(Vector3f position, Matrix4f projection) {
        Vector4f clip = new Vector4f(position, 1.0F).mul(projection);
        if (!Float.isFinite(clip.w) || Math.abs(clip.w) < 1.0E-6F) return null;
        clip.div(clip.w);
        return Float.isFinite(clip.x) && Float.isFinite(clip.y) ? clip : null;
    }

    public record NativeLens(GltfModelCache.BakedGltfModel model,String front,String rear,Matrix4f view,Matrix4f projection){
        public NativeLens{view=new Matrix4f(view);projection=new Matrix4f(projection);}
        float[] stats(float x,float y){return com.sgr792.gwo.client.render.gpu.NativeModelDraw.get(model).opticalStats(front,rear,view,projection,1,x,y);}
        boolean covered(float x,float y){float[] stats=stats(x,y);return stats[13]!=0&&stats[14]!=0;}
        void draw(boolean back){com.sgr792.gwo.client.render.scope.NativeScopeMask.draw(model,back?rear:front,view,projection);}
    }
    private record Snapshot(float centerX, float centerY, float radiusX, float radiusY,
                            float reticleX, float reticleY, Identifier texture, float[] lensTriangles,
                            float[] rearLensTriangles,
                            float scale, int textureWidth, int textureHeight,
                            int cropU, int cropV, int cropWidth, int cropHeight,
                            float edgeFade, float adsThreshold,
                            float emissiveStrength,
                            float glowStrength, float glowScale, long capturedNanos,NativeLens nativeLens,boolean nativeCoverage) {}
}
