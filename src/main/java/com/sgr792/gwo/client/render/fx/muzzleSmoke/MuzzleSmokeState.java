package com.sgr792.gwo.client.render.fx.muzzleSmoke;

import com.mojang.blaze3d.vertex.VertexConsumer;
import com.sgr792.gwo.client.render.GwoRenderTypes;
import com.sgr792.gwo.content.GunDefinition;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import com.sgr792.gwo.client.render.GwoGeometryBatch;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Bounded, independent shot particles, detached from the muzzle into world space. */
public final class MuzzleSmokeState {
    private static final float MIN_DIRECTION_SQUARED = 1.0E-8F;
    private static final Identifier FALLBACK_TEXTURE =
            Identifier.fromNamespaceAndPath("gwo", "textures/fx/muzzle_smoke/common_0.png");
    private final Deque<SmokeParticle> particles = new ArrayDeque<>();
    private final Vector3f renderPosition = new Vector3f();
    private final Quaternionf inverseCameraRotation = new Quaternionf();
    private final Matrix4f particleMatrix = new Matrix4f();
    private int shotSequence;

    public void recordShot(long shotTime, Matrix4f muzzlePose,
                           GunDefinition.MuzzleEffectSettings settings) {
        if (muzzlePose == null || settings == null || !settings.enabled()
                || !settings.smokeEnabled() || settings.smokeParticles() <= 0
                || settings.smokeAlpha() <= 0.0F) return;
        var visual = settings.visual();
        int limit = Math.clamp(visual.smokeMaxParticlesFirstPerson(), 1, 32);
        int count = Math.min(limit, settings.smokeParticles());
        EmitterFrame emitter = EmitterFrame.capture(muzzlePose);
        int shotSeed = seed(shotTime, ++shotSequence);
        particles.removeIf(particle -> !particle.alive(shotTime));
        for (int i = 0; i < count; i++) {
            while (particles.size() >= limit) particles.removeFirst();
            particles.addLast(SmokeParticle.create(shotTime, emitter, settings, seed(shotSeed, i)));
        }
    }

    public boolean alive(long now) {
        for (SmokeParticle particle : particles) if (particle.alive(now)) return true;
        return false;
    }

    public void clear() {
        particles.clear();
        shotSequence = 0;
    }

    public void render(GwoGeometryBatch buffers, long now, float alphaMultiplier, int packedLight) {
        if (buffers == null || alphaMultiplier <= 0.0F) return;
        Camera camera = camera();
        for (Iterator<SmokeParticle> iterator = particles.iterator(); iterator.hasNext();) {
            SmokeParticle particle = iterator.next();
            if (!particle.alive(now)) { iterator.remove(); continue; }
            if (now < particle.born) continue;
            float progress = particle.progress(now);
            float alpha = alphaMultiplier * particle.baseAlpha * alphaEnvelope(progress);
            if (alpha <= 0.001F) continue;
            Vector3f position = particle.position(now, renderPosition);
            if (particle.worldSpace && camera != null) {
                Vec3 cameraPosition = camera.position();
                position.sub((float) cameraPosition.x, (float) cameraPosition.y, (float) cameraPosition.z)
                        .rotate(inverseCameraRotation.set(camera.rotation()).conjugate());
            }
            float size = Mth.lerp(progress, particle.startScale, particle.endScale);
            particleMatrix.identity().translation(position)
                    .rotateZ(particle.rotation + particle.rotationSpeed * particle.ageSeconds(now))
                    .scale(size, size, 1.0F);
            VertexConsumer out = buffers.getBuffer(GwoRenderTypes.getMuzzleSmoke(particle.texture));
            // Fit the complete atlas to this particle's life; never restart a looping cloud.
            float frame = progress * Math.max(0, particle.atlas.frames - 1);
            int current = (int) frame;
            int next = Math.min(current + 1, particle.atlas.frames - 1);
            float blend = frame - current;
            draw(out, particle.atlas, current, alpha * (1.0F - blend), packedLight);
            if (next != current && blend > 0.001F)
                draw(out, particle.atlas, next, alpha * blend, packedLight);
        }
    }

    private void draw(VertexConsumer out, Atlas atlas, int frame, float alpha, int light) {
        if (alpha <= 0.001F) return;
        int cell = atlas.startFrame + frame;
        // Inset filtering away from neighbouring atlas tiles.
        float inset = 0.002F;
        float u1 = (cell % atlas.columns + inset) / atlas.columns;
        float u2 = (cell % atlas.columns + 1.0F - inset) / atlas.columns;
        float v1 = (cell / atlas.columns + inset) / atlas.rows;
        float v2 = (cell / atlas.columns + 1.0F - inset) / atlas.rows;
        float a = Math.clamp(alpha, 0, 1);
        out.addVertex(particleMatrix, -.5F, .5F, 0).setColor(.86F, .87F, .88F, a).setUv(u1, v1).setLight(light);
        out.addVertex(particleMatrix, .5F, .5F, 0).setColor(.86F, .87F, .88F, a).setUv(u2, v1).setLight(light);
        out.addVertex(particleMatrix, .5F, -.5F, 0).setColor(.86F, .87F, .88F, a).setUv(u2, v2).setLight(light);
        out.addVertex(particleMatrix, -.5F, -.5F, 0).setColor(.86F, .87F, .88F, a).setUv(u1, v2).setLight(light);
    }

    static float alphaEnvelope(float progress) {
        float p = Math.clamp(progress, 0, 1);
        // Immediate gas impulse, with no wait/fade-in hiding a fast shot.
        return 1.0F - smoothstep(Math.clamp(p / 0.9F, 0, 1));
    }

    static void localEmitterBasis(Matrix4f pose, Vector3f forward, Vector3f right, Vector3f up) {
        // MuzzleEffectResolver has aligned raw model +X with effect -Z.
        pose.transformDirection(forward.set(0, 0, -1));
        pose.transformDirection(right.set(1, 0, 0));
        pose.transformDirection(up.set(0, 1, 0));
        normalize(forward, 0, 0, -1);
        normalize(right, 1, 0, 0);
        normalize(up, 0, 1, 0);
    }

    private static float smoothstep(float value) { return value * value * (3.0F - 2.0F * value); }

    private static Camera camera() {
        Minecraft minecraft = Minecraft.getInstance();
        return minecraft == null || minecraft.gameRenderer == null ? null
                : minecraft.gameRenderer.mainCamera();
    }

    private static void normalize(Vector3f value, float x, float y, float z) {
        if (value.lengthSquared() < MIN_DIRECTION_SQUARED) value.set(x, y, z);
        else value.normalize();
    }

    private record EmitterFrame(Vector3f origin, Vector3f forward, Vector3f right,
                                Vector3f up, boolean worldSpace) {
        private static EmitterFrame capture(Matrix4f pose) {
            Vector3f origin = pose.getTranslation(new Vector3f());
            Vector3f forward = new Vector3f(), right = new Vector3f(), up = new Vector3f();
            localEmitterBasis(pose, forward, right, up);
            Camera camera = camera();
            if (camera == null) return new EmitterFrame(origin, forward, right, up, false);
            Quaternionf rotation = new Quaternionf(camera.rotation());
            origin.rotate(rotation);
            forward.rotate(rotation).normalize();
            right.rotate(rotation).normalize();
            up.rotate(rotation).normalize();
            Vec3 pos = camera.position();
            origin.add((float) pos.x, (float) pos.y, (float) pos.z);
            return new EmitterFrame(origin, forward, right, up, true);
        }
    }

    record Atlas(int columns, int rows, int frames, int startFrame) {
        private static Atlas forShot(GunDefinition.MuzzleVisualSettings visual, int seed) {
            if (visual.smokePuffTexture() == null) return new Atlas(4, 4, 4, (seed & 3) * 4);
            int columns = Math.max(1, visual.smokePuffColumns()), rows = Math.max(1, visual.smokePuffRows());
            return new Atlas(columns, rows, Math.clamp(visual.smokePuffFrames(), 1, columns * rows), 0);
        }
    }

    record SmokeParticle(long born, int lifeMs, Identifier texture, Atlas atlas,
                         Vector3f origin, Vector3f velocity, boolean worldSpace,
                         float drag, float buoyancy, float startScale, float endScale,
                         float baseAlpha, float rotation, float rotationSpeed) {
        private static SmokeParticle create(long born, EmitterFrame emitter,
                                            GunDefinition.MuzzleEffectSettings settings, int seed) {
            var visual = settings.visual();
            float angle = unit(seed, 7) * (float) (2 * Math.PI);
            float radial = (float) Math.sqrt(unit(seed, 11));
            // Emit about the actual bore, not the camera's horizontal axis.
            float spread = Math.min(2.0F, settings.spread() * 50.0F) * radial;
            float x = (float) Math.cos(angle), y = (float) Math.sin(angle);
            float speed = settings.smokeSpeed() * (6.0F / .028F) * (.7F + unit(seed, 13) * .4F);
            Vector3f velocity = new Vector3f(emitter.forward)
                    .fma(x * spread, emitter.right).fma(y * spread, emitter.up)
                    .normalize().mul(speed);
            Vector3f origin = new Vector3f(emitter.origin).fma(.01F, emitter.forward)
                    .fma(x * radial * .012F, emitter.right).fma(y * radial * .012F, emitter.up);
            float scale = settings.smokeScale() * visual.smokeRenderScale()
                    * (.8F + unit(seed, 17) * .4F);
            int life = Math.max(1, Math.round(visual.smokePuffDurationMs()
                    * (.5F + unit(seed, 19) * .5F)));
            Identifier texture = visual.smokePuffTexture() == null
                    ? FALLBACK_TEXTURE : visual.smokePuffTexture();
            return new SmokeParticle(born, life, texture, Atlas.forShot(visual, seed),
                    origin, velocity, emitter.worldSpace, visual.smokeDrag(),
                    visual.smokeBuoyancy(), scale * .10F, scale * .30F,
                    .5F + unit(seed, 23) * .15F,
                    (unit(seed, 29) * 2 - 1) * (float) Math.PI, unit(seed, 31) * 2 - 1);
        }

        boolean alive(long now) { return now < born + lifeMs; }
        float progress(long now) { return Math.clamp((now - born) / (float) lifeMs, 0, 1); }
        float ageSeconds(long now) { return Math.max(0L, now - born) / 1000.0F; }
        Vector3f position(long now, Vector3f result) {
            float seconds = ageSeconds(now);
            float displacement = drag <= .0001F ? seconds : (1.0F - (float) Math.exp(-drag * seconds)) / drag;
            result.set(velocity).mul(displacement).add(origin);
            result.y += .5F * buoyancy * seconds * seconds;
            return result;
        }
    }

    private static int seed(long value, int salt) {
        long mixed = value ^ (value >>> 33) ^ (salt * 0x9E3779B97F4A7C15L);
        mixed *= 0xff51afd7ed558ccdL;
        return (int) (mixed ^ (mixed >>> 33));
    }
    private static float unit(int seed, int salt) {
        int value = seed ^ salt * 0x45d9f3b;
        value ^= value >>> 16;
        value *= 0x45d9f3b;
        value ^= value >>> 16;
        return (value & 0x00FFFFFF) / 16777215.0F;
    }
}
