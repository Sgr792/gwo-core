package com.sgr792.gwo.client.render.fx.muzzleFlash;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.sgr792.gwo.client.render.GwoRenderTypes;
import com.sgr792.gwo.content.GunDefinition;
import net.minecraft.util.LightCoordsUtil;
import com.sgr792.gwo.client.render.GwoGeometryBatch;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** Renders deterministic content-pack atlas animations for muzzle flame and smoke. */
public final class SequencedMuzzleEffectRenderer {
    private static final Vector3f TEMP_TRANSLATION = new Vector3f();

    private SequencedMuzzleEffectRenderer() {
    }

    public static boolean renderFlame(PoseStack.Pose muzzlePose, GwoGeometryBatch buffers,
                                      GunDefinition.MuzzleEffectSettings settings,
                                      long startTime, boolean firstPerson, float alpha) {
        if (muzzlePose == null || buffers == null || settings == null || alpha <= 0.0F) return false;
        GunDefinition.MuzzleVisualSettings visual = settings.visual();
        if (!visual.hasSequencedFlame()) return false;
        long elapsed = Math.max(0L, System.currentTimeMillis() - startTime);
        if (!visual.flameLayers().isEmpty()) {
            renderLayeredFlame(muzzlePose, buffers, settings, visual, startTime,
                    elapsed, firstPerson, alpha);
            return true;
        }
        if (elapsed > visual.flameDurationMs()) return true;
        int frame = frameIndex(elapsed, visual.flameFps(), visual.flameFrames(), false);
        PoseStack.Pose base = muzzlePose.copy();
        float size = settings.scale() * settings.flameScale();
        base.pose().scale(size, size, size);

        if (visual.flameSideTexture() != null) {
            VertexConsumer side = buffers.getBuffer(GwoRenderTypes.getMuzzleFlashAdditive(
                    visual.flameSideTexture()));
            drawSide(base, side, frame, visual.flameColumns(), visual.flameRows(),
                    visual.flameSideScale(), 0.0F, alpha);
            drawSide(base, side, frame, visual.flameColumns(), visual.flameRows(),
                    visual.flameSideScale(), -1.5707963F, alpha);
        }
        if (visual.flameFrontTexture() != null) {
            VertexConsumer front = buffers.getBuffer(GwoRenderTypes.getMuzzleFlashAdditive(
                    visual.flameFrontTexture()));
            PoseStack.Pose frontPose = base.copy();
            float frontScale = visual.flameFrontScale();
            frontPose.pose().scale(frontScale, frontScale, frontScale);
            drawAtlasQuad(frontPose.pose(), front, frame, visual.flameColumns(), visual.flameRows(), alpha);
        }
        return true;
    }

    private static void renderLayeredFlame(PoseStack.Pose muzzlePose, GwoGeometryBatch buffers,
                                           GunDefinition.MuzzleEffectSettings settings,
                                           GunDefinition.MuzzleVisualSettings visual,
                                           long startTime, long elapsed,
                                           boolean firstPerson, float globalAlpha) {
        int detailTier = detailTier(muzzlePose.pose(), visual.flameLod(), firstPerson);
        if (detailTier < 0) return;
        PoseStack.Pose base = muzzlePose.copy();
        float size = settings.scale() * settings.flameScale();
        base.pose().scale(size, size, size);
        long shotSeed = mix64(startTime);
        int layerIndex = 0;
        for (GunDefinition.MuzzleFlashLayer layer : visual.flameLayers()) {
            // Spark clouds are owned by the shot, with a world emission pose and cached particles.
            if (layer.type() == GunDefinition.MuzzleFlashLayerType.SPARKS) { layerIndex++; continue; }
            long layerSeed = mix64(shotSeed ^ (layer.name() == null ? 0L : layer.name().hashCode())
                    ^ 0x9E3779B97F4A7C15L * layerIndex);
            if ((layer.texture() == null && layer.type() != GunDefinition.MuzzleFlashLayerType.ENERGY_PULSE && layer.type() != GunDefinition.MuzzleFlashLayerType.SPARKS) || layer.lodTier() > detailTier
                    || deterministicUnit(layerSeed ^ 0xD1B54A32D192ED03L) >= layer.chance()) {
                layerIndex++;
                continue;
            }
            long layerElapsed = elapsed - layer.startMs();
            if (layerElapsed < 0L || layerElapsed > layer.durationMs()) {
                layerIndex++;
                continue;
            }
            float envelope = flameEnvelope(layerElapsed, layer.durationMs());
            float alpha = globalAlpha * layer.alpha() * envelope;
            if (alpha <= 0.001F) {
                layerIndex++;
                continue;
            }
            if (layer.type() == GunDefinition.MuzzleFlashLayerType.ENERGY_PULSE) {
                drawEnergyPulse(base, buffers.getBuffer(GwoRenderTypes.ENERGY_PULSE), layer, alpha);
                layerIndex++;
                continue;
            }
            FrameSample sample = layer.randomFrame()
                    ? randomFrameSample(layerSeed, layer.frames())
                    : frameSample(layerElapsed, layer.fps(), layer.frames());
            float randomRoll = layer.randomRoll()
                    ? (float) (deterministicUnit(layerSeed ^ 0x94D049BB133111EBL) * Math.PI * 2.0)
                    : 0.0F;
            VertexConsumer consumer = buffers.getBuffer(GwoRenderTypes.getMuzzleFlashAdditive(layer.texture()));
            drawLayerFrame(base, consumer, layer, sample.currentFrame(),
                    alpha * (layer.frameBlend() ? 1.0F - sample.blend() : 1.0F), randomRoll);
            if (layer.frameBlend() && sample.nextFrame() != sample.currentFrame() && sample.blend() > 0.001F) {
                drawLayerFrame(base, consumer, layer, sample.nextFrame(),
                        alpha * sample.blend(), randomRoll);
            }
            layerIndex++;
        }
    }

    private static void drawEnergyPulse(PoseStack.Pose base, VertexConsumer out,
                                        GunDefinition.MuzzleFlashLayer layer, float alpha) {
        float red = ((layer.color() >> 16) & 255) / 255.0F;
        float green = ((layer.color() >> 8) & 255) / 255.0F;
        float blue = (layer.color() & 255) / 255.0F;
        // Three small feathered lobes, 36 quads total; no textures or per-shot particles.
        for (int plane = 0; plane < 3; plane++) {
            Matrix4f matrix = new Matrix4f(base.pose()).translate(0, 0, layer.offset());
            if (plane > 0) matrix.rotateZ((plane - 1) * 1.5707963F).rotateX(1.5707963F);
            float width = layer.width() * 0.5F;
            float length = (plane == 0 ? layer.width() : layer.length()) * 0.5F;
            if (plane > 0) matrix.translate(0, -length * 0.6F, 0);
            for (int i = 0; i < 12; i++) {
                double a = i * Math.PI / 6, b = (i + 1) * Math.PI / 6;
                out.addVertex(matrix, 0, 0, 0).setColor(red,green,blue,alpha);
                out.addVertex(matrix, (float)Math.cos(a)*width,(float)Math.sin(a)*length,0).setColor(red,green,blue,0F);
                out.addVertex(matrix, (float)Math.cos(b)*width,(float)Math.sin(b)*length,0).setColor(red,green,blue,0F);
                out.addVertex(matrix, 0, 0, 0).setColor(red,green,blue,alpha);
            }
        }
    }

    private static void drawLayerFrame(PoseStack.Pose base, VertexConsumer consumer,
                                       GunDefinition.MuzzleFlashLayer layer,
                                       int frame, float alpha, float randomRoll) {
        if (alpha <= 0.001F) return;
        if (layer.type() == GunDefinition.MuzzleFlashLayerType.FRONT) {
            PoseStack.Pose front = base.copy();
            front.pose().translate(0.0F, 0.0F, layer.offset());
            if (randomRoll != 0.0F) {
                front.pose().rotateZ(randomRoll);
            }
            front.pose().scale(layer.width(), layer.length(), 1.0F);
            drawAtlasQuad(front.pose(), consumer, frame, layer.columns(), layer.rows(), alpha);
            return;
        }
        int planes = Math.max(1, layer.planes());
        for (int plane = 0; plane < planes; plane++) {
            float roll = randomRoll + plane * ((float) Math.PI / planes);
            drawAxial(base, consumer, frame, layer.columns(), layer.rows(),
                    layer.width(), layer.length(), layer.offset(), roll, alpha);
        }
    }

    private static void drawAxial(PoseStack.Pose base, VertexConsumer consumer, int frame,
                                  int columns, int rows, float width, float length,
                                  float offset, float roll, float alpha) {
        PoseStack.Pose axial = base.copy();
        axial.pose().translate(0.0F, 0.0F, offset - 0.5F * length);
        axial.pose().rotateXYZ(-1.5707963F, roll, 0.0F);
        axial.pose().scale(width, length, 1.0F);
        drawAtlasQuad(axial.pose(), consumer, frame, columns, rows, alpha);
    }

    static int detailTier(Matrix4f muzzlePose, GunDefinition.MuzzleFlashLod lod, boolean firstPerson) {
        if (firstPerson) return 2;
        GunDefinition.MuzzleFlashLod safe = lod == null
                ? GunDefinition.MuzzleFlashLod.defaults() : lod;
        float distance = muzzlePose == null ? 0.0F
                : muzzlePose.getTranslation(TEMP_TRANSLATION).length();
        if (distance <= safe.fullDistance()) return 2;
        if (distance <= safe.mediumDistance()) return 1;
        if (distance <= safe.maxDistance()) return 0;
        return -1;
    }

    static float flameEnvelope(long elapsedMs, int durationMs) {
        float age = Math.clamp(elapsedMs / (float) Math.max(1, durationMs), 0.0F, 1.0F);
        if (age < 0.12F) {
            return Mth.lerp(age / 0.12F, 0.82F, 1.0F);
        }
        float decay = (age - 0.12F) / 0.88F;
        float smooth = decay * decay * (3.0F - 2.0F * decay);
        return 1.0F - smooth;
    }

    static FrameSample frameSample(long elapsedMs, float fps, int frameCount) {
        int frames = Math.max(1, frameCount);
        float position = Math.max(0.0F, elapsedMs * Math.max(1.0F, fps) / 1000.0F);
        int current = Math.min(frames - 1, (int) Math.floor(position));
        int next = Math.min(frames - 1, current + 1);
        float blend = current == next ? 0.0F : position - (float) Math.floor(position);
        return new FrameSample(current, next, Math.clamp(blend, 0.0F, 1.0F));
    }

    static FrameSample randomFrameSample(long seed, int frameCount) {
        int frames = Math.max(1, frameCount);
        int frame = (int) Math.floor(deterministicUnit(seed ^ 0xBF58476D1CE4E5B9L) * frames);
        frame = Math.clamp(frame, 0, frames - 1);
        return new FrameSample(frame, frame, 0.0F);
    }

    static double deterministicUnit(long seed) {
        return (mix64(seed) >>> 11) * 0x1.0p-53;
    }

    private static long mix64(long value) {
        value = (value ^ (value >>> 30)) * 0xBF58476D1CE4E5B9L;
        value = (value ^ (value >>> 27)) * 0x94D049BB133111EBL;
        return value ^ (value >>> 31);
    }

    public static void renderSmokeParticle(PoseStack.Pose pose, GwoGeometryBatch buffers,
                                           Identifier texture,
                                           int columns, int rows, int frames, float fps,
                                           long animationStart, long now,
                                           float width, float height, float alpha,
                                           boolean loop, float rotationRadians,
                                           float red, float green, float blue, int packedLight) {
        if (pose == null || buffers == null || texture == null || alpha <= 0.0F) return;
        long elapsed = Math.max(0L, now - animationStart);
        int frame = frameIndex(elapsed, fps, frames, loop);
        PoseStack.Pose renderPose = pose.copy();
        renderPose.pose().rotateZ(rotationRadians);
        renderPose.pose().scale(width, height, 1.0F);
        VertexConsumer consumer = buffers.getBuffer(GwoRenderTypes.getMuzzleFlash(texture));
        drawAtlasQuad(renderPose.pose(), consumer, frame, columns, rows,
                red, green, blue, alpha, packedLight);
    }

    public static void renderSmokeParticle(Matrix4f matrix, VertexConsumer consumer,
                                           int columns, int rows, int frames, float fps,
                                           long animationStart, long now,
                                           float alpha, boolean loop,
                                           float red, float green, float blue, int packedLight) {
        if (matrix == null || consumer == null || alpha <= 0.0F) return;
        long elapsed = Math.max(0L, now - animationStart);
        int frame = frameIndex(elapsed, fps, frames, loop);
        drawAtlasQuad(matrix, consumer, frame, columns, rows,
                red, green, blue, alpha, packedLight);
    }

    static int frameIndex(long elapsedMs, float fps, int frameCount, boolean loop) {
        int frames = Math.max(1, frameCount);
        int raw = Math.max(0, (int) Math.floor(elapsedMs * Math.max(1.0F, fps) / 1000.0F));
        return loop ? raw % frames : Math.min(frames - 1, raw);
    }

    private static void drawSide(PoseStack.Pose base, VertexConsumer consumer, int frame,
                                 int columns, int rows, float scale, float roll, float alpha) {
        PoseStack.Pose sidePose = base.copy();
        sidePose.pose().translate(0.0F, 0.0F, -0.5F * scale);
        sidePose.pose().rotateXYZ(1.5707963F, roll, 0.0F);
        sidePose.pose().scale(scale, scale, scale);
        drawAtlasQuad(sidePose.pose(), consumer, frame, columns, rows, alpha);
    }

    private static void drawAtlasQuad(Matrix4f matrix, VertexConsumer consumer, int frame,
                                      int columns, int rows, float alpha) {
        drawAtlasQuad(matrix, consumer, frame, columns, rows,
                1.0F, 1.0F, 1.0F, alpha, LightCoordsUtil.FULL_BRIGHT);
    }

    private static void drawAtlasQuad(Matrix4f matrix, VertexConsumer consumer, int frame,
                                      int columns, int rows,
                                      float red, float green, float blue, float alpha,
                                      int packedLight) {
        int safeColumns = Math.max(1, columns);
        int safeRows = Math.max(1, rows);
        int cell = Math.floorMod(frame, safeColumns * safeRows);
        int column = cell % safeColumns;
        int row = cell / safeColumns;
        float u1 = (float) column / safeColumns;
        float u2 = (float) (column + 1) / safeColumns;
        float v1 = (float) row / safeRows;
        float v2 = (float) (row + 1) / safeRows;
        float a = Math.clamp(alpha, 0.0F, 1.0F);
        float r = Math.clamp(red, 0.0F, 1.0F);
        float g = Math.clamp(green, 0.0F, 1.0F);
        float b = Math.clamp(blue, 0.0F, 1.0F);
        consumer.addVertex(matrix, -0.5F, 0.5F, 0.0F).setColor(r, g, b, a)
                .setUv(u1, v1).setLight(packedLight).setOverlay(OverlayTexture.NO_OVERLAY);
        consumer.addVertex(matrix, 0.5F, 0.5F, 0.0F).setColor(r, g, b, a)
                .setUv(u2, v1).setLight(packedLight).setOverlay(OverlayTexture.NO_OVERLAY);
        consumer.addVertex(matrix, 0.5F, -0.5F, 0.0F).setColor(r, g, b, a)
                .setUv(u2, v2).setLight(packedLight).setOverlay(OverlayTexture.NO_OVERLAY);
        consumer.addVertex(matrix, -0.5F, -0.5F, 0.0F).setColor(r, g, b, a)
                .setUv(u1, v2).setLight(packedLight).setOverlay(OverlayTexture.NO_OVERLAY);
    }

    record FrameSample(int currentFrame, int nextFrame, float blend) {
    }
}
