package com.sgr792.gwo.client.render.gpu;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.sgr792.gwo.client.render.HandProjection;
import java.nio.ByteBuffer;
import com.sgr792.gwo.client.camera.GunWeaponStatus;
import com.sgr792.gwo.client.model.bone.BoneMeshModel;
import com.sgr792.gwo.client.render.direct.CompiledWeaponScene;
import com.sgr792.gwo.client.render.direct.DirectRendererGuard;
import com.sgr792.gwo.client.render.direct.FirstPersonFrameData;
import com.sgr792.gwo.compat.IrisCompat;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.function.Function;
import net.minecraft.client.Minecraft;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.lwjgl.BufferUtils;

/**
 * Direct first-person compatibility submitter. It never creates a RenderCommandQueue and never
 * enters BufferedGltfModelRenderer. State is captured once for the entire weapon pass and changed
 * only when a compiled pipeline/material key changes.
 */
public final class GwoFirstPersonDirectRenderer {
    private static final ByteBuffer PALETTE_BYTES = BufferUtils.createByteBuffer(
            DirectGpuMeshCache.MAX_BONES * DirectGpuMeshCache.UBO_FLOATS_PER_BONE * Float.BYTES);
    private static final FloatBuffer BONE_BUFFER = PALETTE_BYTES.asFloatBuffer();
    private static final IntBuffer ARM_COUNTS = BufferUtils.createIntBuffer(DirectGpuMeshCache.MAX_BONES);
    private static final IntBuffer ARM_OFFSETS = BufferUtils.createIntBuffer(DirectGpuMeshCache.MAX_BONES);
    private static final Matrix4f TRANSFORM = new Matrix4f();
    private static final Matrix4f IDENTITY = new Matrix4f();
    private static final Matrix3f LOCAL_NORMAL = new Matrix3f();
    private static final Matrix3f NORMAL = new Matrix3f();
    private static GpuBuffer paletteUbo;
    private static boolean warnedShaderPack;
    private static final PaletteUploadDiff PALETTE_DIFF = new PaletteUploadDiff(
            DirectGpuMeshCache.MAX_BONES * DirectGpuMeshCache.UBO_FLOATS_PER_BONE);
    private static Object uploadedFrame;
    private static long uploadedFrameSerial = Long.MIN_VALUE;

    private GwoFirstPersonDirectRenderer() {
    }

    public static boolean supportsScene(CompiledWeaponScene scene) {
        return DirectGpuMeshCache.supported(scene);
    }

    public static boolean available(CompiledWeaponScene scene) {
        return BonePipeline.ready() && supportsScene(scene);
    }

    public static boolean available(FirstPersonFrameData frame) {
        if (frame == null || !available(frame.scene())) return false;
        FirstPersonFrameData.ArmFrameData arms = frame.arms();
        if (arms.present() && arms.nativeOwner() == null && !DirectGpuMeshCache.supported(arms.modularModel())) return false;
        int segments = frame.scene().javaSegments();
        if (arms.present() && arms.nativeOwner() == null) segments += arms.model().boneMeshModel().renderableSegments().size();
        for (FirstPersonFrameData.CartridgeFrameData cartridge : frame.cartridges()) {
            if (cartridge.present() && !cartridge.batch().nativeBacked()) segments += cartridge.count();
        }
        return segments <= DirectGpuMeshCache.MAX_BONES;
    }

    public static DirectFrameScope beginFrame(FirstPersonFrameData frame) {
        if (!available(frame) || !ensureUnifiedPalette(frame)) return null;
        DirectGpuMeshCache.GpuScene scene = DirectGpuMeshCache.get(frame.scene());
        return scene == null ? null : new DirectFrameScope(frame, scene);
    }

    /** One state capture shared by every uninterrupted DIRECT interval in a weapon frame. */
    public static final class DirectFrameScope implements AutoCloseable {
        private final FirstPersonFrameData frame;
        private final DirectGpuMeshCache.GpuScene scene;
        private DirectRendererGuard.PassScope guard;
        private PassState pass;
        private boolean closed;

        private DirectFrameScope(FirstPersonFrameData frame, DirectGpuMeshCache.GpuScene scene) {
            this.frame = frame;
            this.scene = scene;
        }

        public boolean renderOpaque() {
            PassState state = state();
            if (state == null) return false;
            drawSceneBatches(frame, scene, scene.opaqueBatches(), state);
            drawArms(frame, state);
            drawCartridges(frame, state);
            return true;
        }

        public boolean renderTransparent() {

            if (scene.transparentBatches().length == 0) return !closed;
            PassState state = state();
            if (state == null) return false;
            drawSceneBatches(frame, scene, scene.transparentBatches(), state);
            return true;
        }

        public boolean renderSpecial(CompiledWeaponScene.SpecialKind kind,
                                     int modelIndex,
                                     GltfRenderMaterial material) {
            if (kind == null || material == null || modelIndex < 0
                    || modelIndex >= frame.scene().models().length) return false;
            boolean nativeModel = frame.scene().models()[modelIndex].model().hasNativePose();
            material = PbrBindingPolicy.route(material, IrisCompat.isShaderPackInUse());
            PassState state = state();
            if (state == null) return false;
            state.applyPipeline(CompiledWeaponScene.RasterStateKey.of(material));
            state.applyShader(nativeModel ? null : scene.vertexBuffer(), frame.weaponRootMatrix());
            state.applyMaterial(material, 1.0F, false);
            state.applyBoneBase(0);
            if (nativeModel) {
                var pose = frame.nativePose(modelIndex);
                NativeModelDraw.get(frame.scene().models()[modelIndex].model()).drawSurfaces(
                        pose.pose().get(), frame.modelRootMatrix(modelIndex), frame.packedLight(),
                        (bone, mesh) -> frame.scene().matchesSpecialSurface(kind, modelIndex, bone, mesh),
                        pose.visible());
                return true;
            }
            if (scene.separate()) drawSeparateSegments(frame, scene,
                    scene.specialSegmentIndices(modelIndex, kind), state);
            else drawSceneSpecialRanges(frame, scene, modelIndex, kind, state);
            return true;
        }

        /** End the current interval before an Iris/FBO/stencil/external-render ownership change. */
        public void barrier() {
            if (closed || pass == null) return;
            closeInterval();
        }

        private PassState state() {
            if (closed) return null;
            if (pass == null) {
                guard = DirectRendererGuard.beginPass();
                pass = PassState.begin();
            }
            return pass;
        }

        private void closeInterval() {

            if (pass != null) {
                pass.close();
                pass = null;
            }
            if (guard != null) {
                guard.close();
                guard = null;
            }

        }

        @Override
        public void close() {
            if (closed) return;
            closeInterval();
            closed = true;
        }
    }

    private static void drawSceneSpecialRanges(FirstPersonFrameData frame,
                                               DirectGpuMeshCache.GpuScene scene,
                                               int modelIndex,
                                               CompiledWeaponScene.SpecialKind kind, PassState pass) {
        int rangeStart = -1;
        int rangeCount = 0;
        for (int segmentIndex : scene.specialSegmentIndices(modelIndex, kind)) {
            DirectGpuMeshCache.SceneSegment segment = scene.segments()[segmentIndex];
            boolean visible = frame.visible(segment.globalBoneSlot());
            if (!visible) {
                if (rangeStart >= 0) pass.draw(rangeCount, rangeStart, 1);
                rangeStart = -1;
                rangeCount = 0;
            } else if (rangeStart >= 0 && segment.vertexStart() == rangeStart + rangeCount) {
                rangeCount += segment.vertexCount();
            } else {
                if (rangeStart >= 0) pass.draw(rangeCount, rangeStart, 1);
                rangeStart = segment.vertexStart();
                rangeCount = segment.vertexCount();
            }
        }
        if (rangeStart >= 0) pass.draw(rangeCount, rangeStart, 1);
    }

    /** Protected FX bind poses stay in native memory; this remains inside the DIRECT backend. */
    public static boolean renderDetachedNativeModel(com.sgr792.gwo.client.GltfModelCache.BakedGltfModel model,
            GltfRenderMaterial material, Matrix4f root, int packedLight) {
        return renderDetachedNativeModel(model,material,root,packedLight,null);
    }
    public static boolean renderDetachedNativeModel(com.sgr792.gwo.client.GltfModelCache.BakedGltfModel model,
            GltfRenderMaterial material, Matrix4f root, int packedLight, String localBone) {
        if (model == null || !model.hasNativePose() || material == null || material.diffuse() == null
                || root == null || !BonePipeline.ready()) return false;
        material = PbrBindingPolicy.route(material, IrisCompat.isShaderPackInUse());
        NativeModelDraw draw = NativeModelDraw.get(model);
        if (!draw.hasGeometry() || localBone != null && !draw.hasPart(localBone)) return false;
        try (DirectRendererGuard.PassScope ignored = DirectRendererGuard.beginPass();
             PassState pass = PassState.begin()) {
            pass.applyPipeline(CompiledWeaponScene.RasterStateKey.of(material));
            // The native palette includes the supplied root exactly once.
            pass.applyShader(null, new Matrix4f());
            pass.applyMaterial(material, 1, false);
            pass.environmentOnly = true;
            pass.applyBoneBase(0);
            if(localBone==null)draw.drawRest(root,packedLight);else draw.drawRestPart(root,packedLight,localBone);
            return true;
        } finally {
            uploadedFrame = null;
            uploadedFrameSerial = Long.MIN_VALUE;
        }
    }

    /** Draws detached first-person FX geometry without re-entering the legacy GLB submitter. */
    public static boolean renderDetachedModel(Object owner,
                                              BoneMeshModel model,
                                              GltfRenderMaterial material,
                                              Matrix4f root,
                                              Function<String, Matrix4f> matrixProvider,
                                              int packedLight) {
        return drawDetached(owner, model, material, root, null, 1, matrixProvider, packedLight);
    }

    /** Draw identical FX models in order, keeping their shader, palette, material and lightmap bound. */
    public static boolean renderDetachedModels(Object owner, BoneMeshModel model, GltfRenderMaterial material,
                                               Matrix4f[] roots, int count, Function<String, Matrix4f> matrixProvider,
                                               int packedLight) {
        if (roots == null || count < 1 || count > roots.length) return false;
        return drawDetached(owner, model, material, roots[0], roots, count, matrixProvider, packedLight);
    }

    private static boolean drawDetached(Object owner, BoneMeshModel model, GltfRenderMaterial material,
                                        Matrix4f root, Matrix4f[] roots, int count,
                                        Function<String, Matrix4f> matrixProvider, int packedLight) {
        if (owner == null || model == null || model.isEmpty() || material == null
                || !BonePipeline.ready() || model.renderableSegments().size() > DirectGpuMeshCache.MAX_BONES) {
            return false;
        }
        material = PbrBindingPolicy.route(material, IrisCompat.isShaderPackInUse());
        DirectGpuMeshCache.GpuMesh mesh = DirectGpuMeshCache.get(owner, model);
        if (mesh == null || mesh.segments().length == 0) return false;

        boolean instanced = count > 1 && count <= DirectGpuMeshCache.MAX_BONES && mesh.segments().length == 1
                && !IrisCompat.isShaderPackInUse();
        BONE_BUFFER.clear();
        if (instanced) {
            Matrix4f local = matrixProvider == null ? null : matrixProvider.apply(mesh.segments()[0].boneName());
            if (local == null) local = IDENTITY;
            LOCAL_NORMAL.set(local).normal();
            for (int i = 0; i < count; i++) {
                roots[i].mul(local, TRANSFORM);
                // The original shader applies the root's linear part after the local normal matrix.
                NORMAL.set(roots[i]).mul(LOCAL_NORMAL);
                putPaletteEntry(TRANSFORM, NORMAL, true, packedLight);
            }
        } else {
            for (DirectGpuMeshCache.Segment segment : mesh.segments()) {
                Matrix4f local = matrixProvider == null ? null : matrixProvider.apply(segment.boneName());
                TRANSFORM.identity();
                if (local != null) TRANSFORM.set(local);
                putPaletteEntry(TRANSFORM, true, packedLight);
            }
        }
        BONE_BUFFER.flip();
        uploadPaletteBuffer(instanced ? count : mesh.segments().length);
        // This palette is FX-owned; never allow the next weapon pass to reuse it as frame data.
        uploadedFrame = null;
        uploadedFrameSerial = Long.MIN_VALUE;

        try (DirectRendererGuard.PassScope ignored = DirectRendererGuard.beginPass();
             PassState pass = PassState.begin()) {
            pass.applyPipeline(CompiledWeaponScene.RasterStateKey.of(material));
            pass.applyShader(mesh.vertexBuffer(), instanced || root == null ? IDENTITY : root);
            pass.applyMaterial(material, 1.0F, false);
            pass.environmentOnly = true;
            pass.applyBoneBase(0);
            if (instanced) {
                pass.applyInstanceBoneSlot(true);
                pass.draw(mesh.segments()[0].vertexCount(), mesh.segments()[0].vertexStart(), count);
                return true;
            }
            pass.draw(mesh.vertexCount(), 0, 1);
            for (int i = 1; i < count; i++) {
                pass.root = roots[i];
                pass.draw(mesh.vertexCount(), 0, 1);
            }
            return true;
        }
    }

    private static void drawArms(FirstPersonFrameData frame, PassState pass) {
        FirstPersonFrameData.ArmFrameData arms = frame.arms();
        if (!arms.present()) return;
        if (arms.nativeOwner() != null) {
            GltfRenderMaterial material = PbrBindingPolicy.route(arms.material(), IrisCompat.isShaderPackInUse());
            pass.applyPipeline(CompiledWeaponScene.RasterStateKey.of(material));
            pass.applyShader(null, frame.weaponRootMatrix());
            pass.applyMaterial(material, 1.0F, false);
            NativeModelDraw.get(arms.model()).drawArms(arms.nativeOwner(), new Matrix4f(), frame.packedLight(), arms.slim());
            return;
        }
        DirectGpuMeshCache.GpuMesh mesh = DirectGpuMeshCache.get(arms.modularModel());
        if (mesh == null) return;
        GltfRenderMaterial material = PbrBindingPolicy.route(
                arms.material(), IrisCompat.isShaderPackInUse());
        pass.applyPipeline(CompiledWeaponScene.RasterStateKey.of(material));
        pass.applyShader(mesh.vertexBuffer(), frame.weaponRootMatrix());
        pass.applyMaterial(material, 1.0F, false);
        pass.applyBoneBase(arms.paletteBase());
        drawArmRanges(arms, mesh, pass);

    }

    private static void drawArmRanges(FirstPersonFrameData.ArmFrameData arms,
                                      DirectGpuMeshCache.GpuMesh mesh, PassState pass) {
        if (mesh.nativeBacked()) {
            for (var segment : mesh.segments()) {
                if (arms.visible(segment.localBone())) mesh.drawNative(segment.shaderSlot());
            }
            return;
        }
        ARM_COUNTS.clear();
        ARM_OFFSETS.clear();
        int rangeStart = -1;
        int rangeCount = 0;
        for (DirectGpuMeshCache.Segment segment : mesh.segments()) {
            if (!arms.visible(segment.localBone())) {
                appendMultiRange(ARM_COUNTS, ARM_OFFSETS, rangeStart, rangeCount);
                rangeStart = -1;
                rangeCount = 0;
                continue;
            }
            if (rangeStart >= 0 && segment.vertexStart() == rangeStart + rangeCount) {
                rangeCount += segment.vertexCount();
            } else {
                appendMultiRange(ARM_COUNTS, ARM_OFFSETS, rangeStart, rangeCount);
                rangeStart = segment.vertexStart();
                rangeCount = segment.vertexCount();
            }
        }
        appendMultiRange(ARM_COUNTS, ARM_OFFSETS, rangeStart, rangeCount);
        ARM_COUNTS.flip();
        ARM_OFFSETS.flip();
        pass.drawRanges(ARM_COUNTS, ARM_OFFSETS);
    }

    private static void drawCartridges(FirstPersonFrameData frame, PassState pass) {
        for (FirstPersonFrameData.CartridgeFrameData cartridge : frame.cartridges()) {
            if (!cartridge.present()) continue;
            if (cartridge.batch().nativeBacked()) {
                GltfRenderMaterial material = PbrBindingPolicy.route(cartridge.batch().directMaterial(), IrisCompat.isShaderPackInUse());
                NativeModelDraw draw = NativeModelDraw.get(cartridge.batch().nativeModel());
                pass.applyPipeline(CompiledWeaponScene.RasterStateKey.of(material));
                pass.applyShader(null,frame.weaponRootMatrix());
                pass.applyMaterial(material, 1, false);
                pass.applyInstanceBoneSlot(false);
                pass.applyBoneBase(0);
                for (int i=0;i<cartridge.count();i++) {
                    Matrix4f root = cartridge.transform(i);
                    if (root != null) draw.drawRest(root,frame.packedLight());
                }
                continue;
            }
            DirectGpuMeshCache.GpuMesh mesh = DirectGpuMeshCache.get(
                    cartridge.batch(), cartridge.batch().directBoneMesh());
            if (mesh == null) continue;
            GltfRenderMaterial material = PbrBindingPolicy.route(
                    cartridge.batch().directMaterial(), IrisCompat.isShaderPackInUse());
            pass.applyPipeline(CompiledWeaponScene.RasterStateKey.of(material));
            pass.applyShader(mesh.vertexBuffer(), frame.weaponRootMatrix());
            pass.applyMaterial(material, 1.0F, false);
            pass.applyBoneBase(cartridge.paletteBase());
            pass.applyInstanceBoneSlot(true);
            drawCartridgeInstances(cartridge, mesh, pass);
            pass.applyInstanceBoneSlot(false);

        }
    }

    private static void drawCartridgeInstances(FirstPersonFrameData.CartridgeFrameData cartridge,
                                               DirectGpuMeshCache.GpuMesh mesh, PassState pass) {
        if (cartridge.count() <= 0 || mesh.segments().length == 0) return;
        var segment = mesh.segments()[0];
        pass.draw(segment.vertexCount(), segment.vertexStart(), cartridge.count());
    }

    public static void clearOnRenderThread() {
        if (!RenderSystem.isOnRenderThread()) {
            net.minecraft.client.Minecraft.getInstance().execute(GwoFirstPersonDirectRenderer::clearOnRenderThread);
            return;
        }
        DirectGpuMeshCache.clear();
        WeightedGltfMeshRenderer.clear();
        com.sgr792.gwo.client.GltfGunRenderer.clearScopeStencilAttachmentsOnRenderThread();
        clearShaderBindings();
        uploadedFrame = null;
        uploadedFrameSerial = Long.MIN_VALUE;
        PALETTE_DIFF.clear();
        if (paletteUbo != null) {
            paletteUbo.close();
            paletteUbo = null;
        }
    }

    static void clearShaderBindings() {
        warnedShaderPack = false;
        uploadedFrame = null;
        uploadedFrameSerial = Long.MIN_VALUE;
    }

    private static boolean ensureUnifiedPalette(FirstPersonFrameData frame) {

            if (uploadedFrame == frame.cacheIdentity() && uploadedFrameSerial == frame.frameSerial() && paletteUbo != null) {
                return true;
            }
            BONE_BUFFER.clear();
            DirectGpuMeshCache.GpuScene gpuScene = DirectGpuMeshCache.get(frame.scene());
            if (gpuScene == null) return false;
            int paletteBase = buildCompiledScenePalette(frame, gpuScene);
            if (paletteBase < 0) return false;
            FirstPersonFrameData.ArmFrameData arms = frame.arms();
            if (arms.present() && arms.nativeOwner() == null) {
                DirectGpuMeshCache.GpuMesh mesh = DirectGpuMeshCache.get(arms.modularModel());
                if (mesh == null || paletteBase + mesh.segments().length > DirectGpuMeshCache.MAX_BONES) {
                    return false;
                }
                arms.setPaletteBase(paletteBase);
                for (DirectGpuMeshCache.Segment segment : mesh.segments()) {
                    Matrix4f local = arms.boneMatrix(segment.localBone());
                    TRANSFORM.identity();
                    if (local != null) TRANSFORM.mul(local);
                    putPaletteEntry(TRANSFORM, arms.visible(segment.localBone()), frame.packedLight());
                }
                paletteBase += mesh.segments().length;
            }
            for (FirstPersonFrameData.CartridgeFrameData cartridge : frame.cartridges()) {
                if (!cartridge.present() || cartridge.batch().nativeBacked()) continue;
                DirectGpuMeshCache.GpuMesh mesh = DirectGpuMeshCache.get(
                        cartridge.batch(), cartridge.batch().directBoneMesh());
                int visible = cartridge.count();
                if (mesh == null || visible <= 0
                        || paletteBase + visible > DirectGpuMeshCache.MAX_BONES) {
                    return false;
                }
                cartridge.setPaletteBase(paletteBase);
                for (int i = 0; i < visible; i++) {
                    Matrix4f transform = cartridge.transform(i);
                    TRANSFORM.identity();
                    if (transform != null) TRANSFORM.set(transform);
                    putPaletteEntry(TRANSFORM, transform != null, frame.packedLight());
                }
                paletteBase += visible;
            }
            BONE_BUFFER.flip();
            uploadPaletteBuffer(paletteBase);
            uploadedFrame = frame.cacheIdentity();
            uploadedFrameSerial = frame.frameSerial();
            return true;

    }

    private static int buildCompiledScenePalette(FirstPersonFrameData frame,
                                                  DirectGpuMeshCache.GpuScene scene) {
        int paletteEntries = scene.scenePaletteEntryCount();
        if (paletteEntries < 0 || paletteEntries > DirectGpuMeshCache.MAX_BONES
                || scene.segments().length != paletteEntries) {
            return -1;
        }
        for (CompiledWeaponScene.ModelDescriptor model : frame.scene().models()) {
            int paletteBase = scene.modelPaletteBase(model.index());
            if (model.model().hasNativePose()) { frame.nativePose(model.index()); continue; }
            if (paletteBase < 0) return -1;
            frame.setModelPaletteBase(model.index(), paletteBase);
        }
        for (DirectGpuMeshCache.SceneSegment segment : scene.segments()) {
            Matrix4f modelRoot = frame.modelRootMatrix(segment.modelIndex());
            Matrix4f local = frame.localBoneMatrix(segment.globalBoneSlot());
            TRANSFORM.identity();
            if (modelRoot != null) TRANSFORM.mul(modelRoot);
            if (local != null) TRANSFORM.mul(local);
            putPaletteEntry(TRANSFORM, frame.visible(segment.globalBoneSlot()), frame.packedLight());
        }
        return paletteEntries;
    }

    private static void uploadPaletteBuffer(int paletteEntries) {

        if (BONE_BUFFER.remaining() != paletteEntries * DirectGpuMeshCache.UBO_FLOATS_PER_BONE)
            throw new IllegalStateException("Unexpected palette size");
        var device = RenderSystem.getDevice();
        if (paletteUbo == null) {
            PALETTE_DIFF.clear();
            paletteUbo = device.createBuffer(() -> "GWO hand palette",
                    GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_COPY_DST, PALETTE_BYTES.capacity());
        }
        int first = PALETTE_DIFF.update(BONE_BUFFER);
        if (first < 0) return;
        int start = first * Float.BYTES;
        int bytes = (PALETTE_DIFF.end() - first) * Float.BYTES;
        try {
            device.createCommandEncoder().writeToBuffer(paletteUbo.slice(start, bytes), PALETTE_BYTES.slice(start, bytes));
        } catch (RuntimeException | Error failure) {
            PALETTE_DIFF.clear();
            uploadedFrame = null;
            throw failure;
        }
    }

    private static void putPaletteEntry(Matrix4f transform, boolean visible, int packedLight) {
        putPaletteEntry(transform, NORMAL.set(transform).normal(), visible, packedLight);
    }

    private static void putPaletteEntry(Matrix4f transform, Matrix3f normal, boolean visible, int packedLight) {
        BonePaletteWriter.putMatrix(BONE_BUFFER, transform);
        putMat3(normal);
        BONE_BUFFER.put((float) (packedLight & 0xFFFF));
        BONE_BUFFER.put((float) ((packedLight >> 16) & 0xFFFF));
        BONE_BUFFER.put(visible ? 1.0F : 0.0F).put(0.0F);
    }

    private static void drawSceneBatches(FirstPersonFrameData frame,
                                         DirectGpuMeshCache.GpuScene scene,
                                         DirectGpuMeshCache.SceneBatch[] batches,
                                         PassState pass) {
        for (DirectGpuMeshCache.SceneBatch batch : batches) {
            float alphaMultiplier = batch.pass() == CompiledWeaponScene.DrawPass.TRANSPARENT
                    ? frame.transparentAlpha(batch.alphaDrawIndex()) : 1.0F;
            if (!TransparencyPolicy.isVisible(alphaMultiplier)) continue;
            if (batch.materialIndex() < 0 || batch.materialIndex() >= frame.scene().materials().length) continue;
            int visible = scene.separate() ? countVisibleSegments(frame, scene, batch.segmentIndices())
                    : prepareSceneRanges(frame, scene, batch);
            if (visible == 0 && batch.nativeDrawIndices().length == 0) continue;
            CompiledWeaponScene.MaterialDescriptor descriptor = frame.scene().materials()[batch.materialIndex()];
            GltfRenderMaterial material = descriptor.routed(IrisCompat.isShaderPackInUse());
            pass.applyPipeline(descriptor.rasterState());
            pass.applyShader(scene.vertexBuffer(), frame.weaponRootMatrix());
            pass.applyMaterial(material, alphaMultiplier,
                    opticalTransparentPbr(frame.scene(), batch));
            pass.applyBoneBase(0);
            if (visible > 0) {
                if (scene.separate()) drawSeparateSegments(frame, scene, batch.segmentIndices(), pass);
                else pass.drawRanges(batch.counts(), batch.offsets());
            }
            var descriptors = batch.pass() == CompiledWeaponScene.DrawPass.OPAQUE
                    ? frame.scene().opaqueDraws() : frame.scene().transparentDraws();
            for (int index : batch.nativeDrawIndices()) {
                var draw = descriptors[index];
                var model = frame.scene().models()[draw.modelIndex()];
                var pose = frame.nativePose(draw.modelIndex());
                pass.applyShader(null, frame.weaponRootMatrix());
                pass.applyBoneBase(0);
                NativeModelDraw.get(model.model()).draw(pose.pose().get(), frame.modelRootMatrix(model.index()),
                        frame.packedLight(), (bone, mesh) -> draw.matchedMeshNames().contains(mesh)
                                && pose.visible().test(bone, mesh));
            }

        }
    }

    private static int countVisibleSegments(FirstPersonFrameData frame,
                                            DirectGpuMeshCache.GpuScene scene, int[] indices) {
        int count = 0;
        for (int index : indices) if (frame.visible(scene.segments()[index].globalBoneSlot())) count++;
        return count;
    }

    private static void drawSeparateSegments(FirstPersonFrameData frame,
                                             DirectGpuMeshCache.GpuScene scene, int[] indices,
                                             PassState pass) {
        for (int index : indices) {
            var segment = scene.segments()[index];
            if (!frame.visible(segment.globalBoneSlot())) continue;
            var mesh = scene.modelMesh(segment.modelIndex());
            int base = scene.modelPaletteBase(segment.modelIndex());
            pass.applyShader(mesh.vertexBuffer(), frame.weaponRootMatrix());
            pass.applyBoneBase(base);
            if (mesh.nativeBacked()) mesh.drawNative(segment.paletteSlot() - base);
            else pass.draw(segment.vertexCount(), segment.vertexStart(), 1);
        }
    }

    /**
     * Magazine windows and other structural glass can share a weapon atlas whose PBR sidecars
     * describe the opaque metal around them. Optical lenses are authored reflective surfaces and
     * must keep their own PBR holder; replacing it with the neutral pair makes the lens disappear.
     */
    private static boolean neutralTransparentPbr(CompiledWeaponScene scene,
                                                 DirectGpuMeshCache.SceneBatch batch) {
        if (scene == null || batch == null
                || batch.pass() != CompiledWeaponScene.DrawPass.TRANSPARENT) return false;
        int drawIndex = batch.alphaDrawIndex();
        if (drawIndex < 0 || drawIndex >= scene.transparentDraws().length) return false;
        CompiledWeaponScene.DrawDescriptor draw = scene.transparentDraws()[drawIndex];
        return TransparencyPolicy.usesNeutralIrisPbr(true, draw.opticalSurface());
    }

    private static boolean opticalTransparentPbr(CompiledWeaponScene scene,
                                                 DirectGpuMeshCache.SceneBatch batch) {
        if (scene == null || batch == null
                || batch.pass() != CompiledWeaponScene.DrawPass.TRANSPARENT) return false;
        int drawIndex = batch.alphaDrawIndex();
        if (drawIndex < 0 || drawIndex >= scene.transparentDraws().length) return false;
        return TransparencyPolicy.usesOpticalIrisPbr(
                true, scene.transparentDraws()[drawIndex].opticalSurface());
    }

    private static int prepareSceneRanges(FirstPersonFrameData frame,
                                       DirectGpuMeshCache.GpuScene scene,
                                       DirectGpuMeshCache.SceneBatch batch) {
        // Non-indexed RenderPearl draws use vertex offsets regardless of mesh size.
        if (batch.visibilityOwner() == frame.cacheIdentity()
                && batch.visibilityGeneration() == frame.visibilityGeneration()) {
            return batch.visibleSegments();
        }
        IntBuffer counts = batch.counts();
        IntBuffer offsets = batch.offsets();
        counts.clear();
        offsets.clear();
        int rangeStart = -1;
        int rangeCount = 0;
        int visible = 0;
        for (int segmentIndex : batch.segmentIndices()) {
            if (segmentIndex < 0 || segmentIndex >= scene.segments().length) continue;
            DirectGpuMeshCache.SceneSegment segment = scene.segments()[segmentIndex];
            if (!frame.visible(segment.globalBoneSlot())) {
                appendMultiRange(counts, offsets, rangeStart, rangeCount);
                rangeStart = -1;
                rangeCount = 0;
                continue;
            }
            visible++;
            if (rangeStart >= 0 && segment.vertexStart() == rangeStart + rangeCount) {
                rangeCount += segment.vertexCount();
            } else {
                appendMultiRange(counts, offsets, rangeStart, rangeCount);
                rangeStart = segment.vertexStart();
                rangeCount = segment.vertexCount();
            }
        }
        appendMultiRange(counts, offsets, rangeStart, rangeCount);
        counts.flip();
        offsets.flip();
        batch.visibilityOwner(frame.cacheIdentity());
        batch.visibilityGeneration(frame.visibilityGeneration());
        batch.visibleSegments(visible);
        return visible;
    }

    private static void appendMultiRange(IntBuffer counts, IntBuffer offsets, int start, int count) {
        if (start < 0 || count <= 0) return;
        counts.put(count);
        offsets.put(start);
    }

    private static void putMat3(Matrix3f matrix) {
        BONE_BUFFER.put(matrix.m00()).put(matrix.m01()).put(matrix.m02()).put(0);
        BONE_BUFFER.put(matrix.m10()).put(matrix.m11()).put(matrix.m12()).put(0);
        BONE_BUFFER.put(matrix.m20()).put(matrix.m21()).put(matrix.m22()).put(0);
    }

    private static final class PassState implements AutoCloseable {
        private final BoneDraw drawer = new BoneDraw();
        private GpuBuffer vertices;
        private Matrix4f root;
        private CompiledWeaponScene.RasterStateKey raster;
        private GltfRenderMaterial material;
        private float alpha;
        private int base;
        private boolean optical;
        private boolean instanced;
        private boolean environmentOnly;
        private boolean closed;

        private static PassState begin() {
            if (IrisCompat.isShaderPackInUse() && !warnedShaderPack) {
                warnedShaderPack = true;
                com.mojang.logging.LogUtils.getLogger().info(
                        "GWO draws first-person geometry after Iris composition using Minecraft hand depth");
            }
            return new PassState();
        }

        void applyPipeline(CompiledWeaponScene.RasterStateKey next) { raster = next; }
        void applyShader(GpuBuffer vertices, Matrix4f root) {
            this.vertices = vertices;
            this.root = root;
        }
        void applyMaterial(GltfRenderMaterial material, float alpha, boolean optical) {
            this.material = material;
            this.alpha = alpha;
            this.optical = optical;
        }
        void applyBoneBase(int base) { this.base = base; }
        void applyInstanceBoneSlot(boolean enabled) { instanced = enabled; }

        private RenderPass open() {
            if (closed) throw new IllegalStateException("Closed GWO hand interval");
            var target = Minecraft.getInstance().gameRenderer.mainRenderTarget();
            return drawer.begin(target.getColorTextureView(), HandProjection.depth(), raster,
                    vertices, null, paletteUbo, root, base, instanced, material, alpha, optical, environmentOnly);
        }

        void draw(int count, int start, int instances) {
            try (var pass = open()) {
                pass.draw(count, instances, start, 0);
            }
        }

        void drawRanges(IntBuffer counts, IntBuffer offsets) {
            if (!counts.hasRemaining() && !offsets.hasRemaining()) return;
            try (var pass = open()) {
                VertexBufferLayout.drawRanges(pass, counts, offsets,
                        RenderSystem.getDevice().getDeviceInfo().features().multiDrawDirectSeparate());
            }
        }

        @Override public void close() {
            closed = true;
        }
    }
}
