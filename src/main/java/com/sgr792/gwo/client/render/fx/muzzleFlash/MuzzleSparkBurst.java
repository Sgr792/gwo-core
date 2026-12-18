package com.sgr792.gwo.client.render.fx.muzzleFlash;

import com.mojang.blaze3d.vertex.VertexConsumer;
import com.sgr792.gwo.client.render.GwoRenderTypes;
import com.sgr792.gwo.content.GunDefinition;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import com.sgr792.gwo.client.render.GwoGeometryBatch;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** A bounded, shot-owned spark cloud. Random parameters are computed once, never per frame. */
final class MuzzleSparkBurst {
    private static final MuzzleSparkBurst[] EMPTY = new MuzzleSparkBurst[0];
    private final Matrix4f basis;
    private final double worldX, worldY, worldZ;
    private final boolean firstPerson, worldSpace;
    private final GunDefinition.MuzzleFlashLayer layer;
    private final GunDefinition.MuzzleFlashLod lod;
    private final long startTime;
    private final int count;
    private final float[] vx = new float[18], vy = new float[18], vz = new float[18];
    private final float[] birth = new float[18], life = new float[18], radius = new float[18];
    private final Matrix4f relative = new Matrix4f(), view = new Matrix4f();
    private final Quaternionf inverseCamera = new Quaternionf();
    private final Vector3f point = new Vector3f(), right = new Vector3f(), up = new Vector3f(), scale = new Vector3f();

    static MuzzleSparkBurst[] capture(Matrix4f pose, GunDefinition.MuzzleEffectSettings settings,
                                      long started, boolean firstPerson) {
        if (pose == null || settings == null) return EMPTY;
        var layers = settings.visual().flameLayers();
        int n = 0;
        for (var layer : layers) if (layer.type() == GunDefinition.MuzzleFlashLayerType.SPARKS) n++;
        if (n == 0) return EMPTY;
        Camera camera = camera();
        var result = new MuzzleSparkBurst[n];
        int index = 0;
        for (var layer : layers) {
            if (layer.type() != GunDefinition.MuzzleFlashLayerType.SPARKS) continue;
            result[index++] = new MuzzleSparkBurst(pose, settings.scale() * settings.flameScale(),
                    layer, settings.visual().flameLod(), started, firstPerson,
                    camera == null ? null : camera.position(), camera == null ? null : camera.rotation());
        }
        return result;
    }

    MuzzleSparkBurst(Matrix4f pose, float effectScale, GunDefinition.MuzzleFlashLayer layer,
                    GunDefinition.MuzzleFlashLod lod, long started, boolean firstPerson,
                    Vec3 cameraPosition, Quaternionf cameraRotation) {
        this.layer = layer; this.lod = lod; this.startTime = started; this.firstPerson = firstPerson;
        worldSpace = cameraPosition != null && cameraRotation != null;
        basis = new Matrix4f();
        if (worldSpace && firstPerson) basis.rotate(cameraRotation);
        basis.mul(pose).scale(effectScale);
        worldX = (worldSpace ? cameraPosition.x : 0) + basis.m30();
        worldY = (worldSpace ? cameraPosition.y : 0) + basis.m31();
        worldZ = (worldSpace ? cameraPosition.z : 0) + basis.m32();
        basis.setTranslation(0, 0, 0);
        long seed = mix(started ^ layer.name().hashCode());
        count = unit(seed ^ 19L) >= layer.chance() ? 0
                : Math.max(1, Math.min(18, layer.planes() * 3) - (int)(unit(seed ^ 101L) * 4));
        for (int i = 0; i < count; i++) {
            long particle = mix(seed + i * 0x9E3779B97F4A7C15L);
            double angle = unit(particle) * Math.PI * 2;
            float spread = .3F + .7F * unit(particle ^ 31L);
            vx[i] = (float)Math.cos(angle) * layer.width() * spread;
            vy[i] = (float)Math.sin(angle) * layer.width() * spread;
            vz[i] = -layer.length() * (.55F + .45F * unit(particle ^ 67L));
            birth[i] = unit(particle ^ 173L) * .08F;
            life[i] = .65F + .35F * unit(particle ^ 113L);
            radius[i] = .010F + .008F * unit(particle ^ 137L);
        }
    }

    private static Camera camera() {
        Minecraft mc = Minecraft.getInstance();
        return mc == null || mc.gameRenderer == null ? null : mc.gameRenderer.mainCamera();
    }

    /** Convert the original world emission back into this frame's render coordinates. */
    Matrix4f poseAt(Vec3 cameraPosition, Quaternionf cameraRotation) {
        double x = worldX, y = worldY, z = worldZ;
        if (worldSpace && cameraPosition != null) {
            x -= cameraPosition.x; y -= cameraPosition.y; z -= cameraPosition.z;
        }
        relative.set(basis).setTranslation((float)x, (float)y, (float)z);
        if (worldSpace && firstPerson && cameraRotation != null) {
            return view.rotation(inverseCamera.set(cameraRotation).conjugate()).mul(relative);
        }
        return relative;
    }

    Vector3f position(int i, float age, Vector3f destination) {
        float t = Math.clamp((age - birth[i]) / Math.max(.001F, 1 - birth[i]), 0F, 1F);
        float travel = t * (1 - .3F * t);
        // Every trajectory starts at the muzzle; randomize velocity and timing, never origin.
        return destination.set(vx[i]*travel, vy[i]*travel, vz[i]*travel);
    }

    float brightness(int i, float age) {
        if (age < birth[i]) return 0;
        float t = (age - birth[i]) / Math.max(.001F, life[i] - birth[i]);
        float fade = Math.clamp((t - .30F) / .70F, 0F, 1F);
        // A brief fade-in keeps simultaneous full-bright points from forming a solid flash.
        return Math.clamp(t / .08F, 0F, 1F) * (1 - fade*fade*(3-2*fade));
    }

    int particleCount() { return count; }
    float birth(int index) { return birth[index]; }

    void render(GwoGeometryBatch buffers, long now, float alpha) {
        if (buffers == null || alpha <= 0 || count == 0
                || com.sgr792.gwo.compat.IrisCompat.isRenderingShadowPass()) return;
        long elapsed = now - startTime - layer.startMs();
        if (elapsed < 0 || elapsed >= layer.durationMs()) return;
        Camera camera = camera();
        Matrix4f matrix = poseAt(camera == null ? null : camera.position(), camera == null ? null : camera.rotation());
        int tier = SequencedMuzzleEffectRenderer.detailTier(matrix, lod, firstPerson);
        if (tier < 0 || layer.lodTier() > tier) return;
        int limit = Math.min(count, tier == 0 ? 5 : tier == 1 ? 10 : 18);
        float age = elapsed / (float) layer.durationMs();
        right.set(1,0,0); up.set(0,1,0);
        if (!firstPerson && camera != null) { right.rotate(camera.rotation()); up.rotate(camera.rotation()); }
        matrix.getScale(scale);
        float size = Math.max(scale.x, Math.max(scale.y, scale.z));
        float red = ((layer.color() >> 16) & 255) / 255F;
        float green = ((layer.color() >> 8) & 255) / 255F;
        float blue = (layer.color() & 255) / 255F;
        VertexConsumer out = buffers.getBuffer(GwoRenderTypes.ENERGY_PULSE);
        for (int i = 0; i < limit; i++) {
            float fade = brightness(i, age);
            float intensity = alpha * layer.alpha() * fade;
            if (intensity <= .001F) continue;
            matrix.transformPosition(position(i, age, point));
            float r = radius[i] * (.75F + .25F*fade) * size;
            emitFleck(out, point, right, up, r, red, green, blue, intensity);
        }
    }

    static void emitFleck(VertexConsumer out, Vector3f point, Vector3f right, Vector3f up,
                          float r, float red, float green, float blue, float intensity) {
        // One camera-facing diamond, four triangles: bright center, transparent perimeter.
        for (int edge = 0; edge < 4; edge++) {
                float ax = edge == 0 ? r : edge == 2 ? -r : 0;
                float ay = edge == 1 ? r : edge == 3 ? -r : 0;
                int next = (edge+1)&3;
                float bx = next == 0 ? r : next == 2 ? -r : 0;
                float by = next == 1 ? r : next == 3 ? -r : 0;
                out.addVertex(point.x,point.y,point.z).setColor(red,green,blue,intensity);
                out.addVertex(point.x+right.x*ax+up.x*ay,point.y+right.y*ax+up.y*ay,point.z+right.z*ax+up.z*ay).setColor(red,green,blue,0F);
                out.addVertex(point.x+right.x*bx+up.x*by,point.y+right.y*bx+up.y*by,point.z+right.z*bx+up.z*by).setColor(red,green,blue,0F);
                out.addVertex(point.x,point.y,point.z).setColor(red,green,blue,intensity);
            }
    }

    private static long mix(long value) {
        value = (value ^ (value >>> 30)) * 0xBF58476D1CE4E5B9L;
        value = (value ^ (value >>> 27)) * 0x94D049BB133111EBL;
        return value ^ (value >>> 31);
    }
    private static float unit(long value) { return (mix(value) >>> 40) / 16777216F; }
}
