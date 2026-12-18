package com.sgr792.gwo.client.render;

import net.minecraft.client.renderer.rendertype.RenderTypes;

import com.mojang.blaze3d.vertex.*;
import com.mojang.math.Axis;
import com.sgr792.gwo.workbench.*;

import net.minecraft.client.renderer.*;
import net.minecraft.client.renderer.blockentity.*;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.AABB;

import java.util.*;

public final class WorkbenchRenderer implements BlockEntityRenderer<WorkbenchEntity, WorkbenchRenderer.State> {
    private static final Identifier TEXTURE =
            Identifier.fromNamespaceAndPath(
                    "gwo", "textures/block/gunsmith_workbench/gunsmith_workbench.png");
    private static final Identifier EMISSIVE =
            Identifier.fromNamespaceAndPath(
                    "gwo", "textures/block/gunsmith_workbench/gunsmith_workbench_e.png");

    private record Vertex(float x, float y, float z, float u, float v) {}

    private record Quad(
            Vertex[] vertices,
            float nx,
            float ny,
            float nz,
            com.sgr792.gwo.client.render.CompiledQuad compiled) {
        Quad(Vertex[] vertices, float nx, float ny, float nz) {
            this(vertices, nx, ny, nz, compileQuad(vertices, nx, ny, nz));
        }

        private static com.sgr792.gwo.client.render.CompiledQuad compileQuad(
                Vertex[] vertices, float nx, float ny, float nz) {
            float[] data = new float[20];
            for (int i = 0; i < 4; i++) {
                var v = vertices[i];
                int o = i * 5;
                data[o] = v.x();
                data[o + 1] = v.y();
                data[o + 2] = v.z();
                data[o + 3] = v.u();
                data[o + 4] = v.v();
            }
            return new com.sgr792.gwo.client.render.CompiledQuad(data, nx, ny, nz);
        }
    }

    private static final Map<String, List<Quad>> QUADS = compile();
    private static final Map<String, QuadVertexBatch> baseBatches = batches(QUADS);
    private static volatile Map<String, QuadVertexBatch> emissiveQuads = baseBatches;

    private static Map<String, QuadVertexBatch> batches(Map<String, List<Quad>> groups) {
        Map<String, QuadVertexBatch> result = new LinkedHashMap<>();
        groups.forEach(
                (name, faces) ->
                        result.put(
                                name,
                                new QuadVertexBatch(faces.stream().map(Quad::compiled).toList())));
        return Collections.unmodifiableMap(result);
    }

    private static volatile boolean vanillaEyesCompatible;

    /** Rebuild from the active resource pack; missing or unreadable masks retain all geometry. */
    public static void reloadEmissive(
            net.minecraft.server.packs.resources.ResourceManager resources) {
        vanillaEyesCompatible = false;
        Map<String, List<Quad>> filtered = new LinkedHashMap<>();
        try (var stream = resources.open(EMISSIVE);
                var image = com.mojang.blaze3d.platform.NativeImage.read(stream)) {
            boolean eyesCompatible =
                    BinaryAlphaMask.supportsAdditiveEyes(
                            image.getWidth(), image.getHeight(), image::getPixel);
            for (var group : QUADS.entrySet()) {
                List<Quad> visible = new ArrayList<>();
                for (var quad : group.getValue()) {
                    float u0 = Float.POSITIVE_INFINITY,
                            v0 = u0,
                            u1 = Float.NEGATIVE_INFINITY,
                            v1 = u1;
                    for (var vertex : quad.vertices()) {
                        u0 = Math.min(u0, vertex.u());
                        v0 = Math.min(v0, vertex.v());
                        u1 = Math.max(u1, vertex.u());
                        v1 = Math.max(v1, vertex.v());
                    }
                    if (EmissiveUvMask.visible(
                            image.getWidth(),
                            image.getHeight(),
                            u0,
                            v0,
                            u1,
                            v1,
                            (x, y) -> image.getPixel(x, y) >>> 24)) visible.add(quad);
                }
                if (!visible.isEmpty()) filtered.put(group.getKey(), List.copyOf(visible));
            }
            emissiveQuads = batches(filtered);
            vanillaEyesCompatible = eyesCompatible;
        } catch (java.io.IOException | RuntimeException failure) {
            emissiveQuads = baseBatches;
            com.mojang.logging.LogUtils.getLogger()
                    .warn(
                            "Unable to filter workbench emissive geometry; keeping full model",
                            failure);
        }
    }

    public WorkbenchRenderer(BlockEntityRendererProvider.Context c) {}

    private final com.sgr792.gwo.client.WorkbenchTableModel workpiece =
            new com.sgr792.gwo.client.WorkbenchTableModel();

    @Override
    public AABB getRenderBoundingBox(WorkbenchEntity e) {
        return new AABB(e.getBlockPos()).inflate(2);
    }

    public static final class State extends net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState {
        net.minecraft.core.Direction facing;
        String type;
        double time;
        com.sgr792.gwo.client.WorkbenchTableModel.Snapshot piece;
    }

    @Override public State createRenderState() { return new State(); }

    @Override public void extractRenderState(WorkbenchEntity e, State state, float partial,
            net.minecraft.world.phys.Vec3 camera, net.minecraft.client.renderer.feature.ModelFeatureRenderer.CrumblingOverlay overlay) {
        BlockEntityRenderer.super.extractRenderState(e, state, partial, camera, overlay);
        state.facing = e.getBlockState().getValue(WorkbenchBlock.FACING);
        state.type = e.animationType;
        state.time = WorkbenchAnimations.time(e.animationType, e.animationSeconds(partial), e.total);
        state.piece = workpiece.extract(e);
    }

    @Override public void submit(State state, PoseStack poses, SubmitNodeCollector collector,
            net.minecraft.client.renderer.state.level.CameraRenderState camera) {
        var facing = state.facing;
        int light = state.lightCoords;
        poses.pushPose();
        try (var buffers = new GwoGeometryBatch(collector)) {
            var right = facing.getClockWise();
            poses.translate(.5 + right.getStepX() * .5, 0, .5 + right.getStepZ() * .5);
            poses.rotate(Axis.YP.rotationDegrees(WorkbenchModel.angle(facing)));
            net.minecraft.client.Minecraft.getInstance()
                            .getTextureManager()
                            .getTexture(TEXTURE);
            double t = state.time;
            draw(
                    baseBatches,
                    poses,
                    buffers.getBuffer(RenderTypes.entityCutout(TEXTURE)),
                    state.type,
                    t,
                    light);
            var emissive = emissiveQuads;
            if (!emissive.isEmpty()) {
                var layer =
                        vanillaEyesCompatible && com.sgr792.gwo.compat.IrisCompat.isShaderPackInUse()
                                ? RenderTypes.eyes(EMISSIVE)
                                : GwoRenderTypes.getWorkbenchEmissiveMask(EMISSIVE);
                draw(
                        emissive,
                        poses,
                        buffers.getBuffer(layer),
                        state.type,
                        t,
                        net.minecraft.util.LightCoordsUtil.FULL_BRIGHT);
            }
            if (state.piece != null) state.piece.submit(poses, buffers, light);
        } finally {
            poses.popPose();
        }
    }

    private static void draw(
            Map<String, QuadVertexBatch> groups,
            PoseStack poses,
            VertexConsumer consumer,
            String type,
            double time,
            int light) {
        var writer = QuadVertexBatch.writer(consumer);
        for (var group : groups.entrySet()) {
            poses.pushPose();
            var animation = WorkbenchAnimations.pose(type, group.getKey(), time);
            var position = animation.position();
            var rotation = animation.rotation();
            var pivot = WorkbenchAnimations.pivot(group.getKey());
            poses.translate(position.x, position.y, position.z);
            poses.translate(pivot.x, pivot.y, pivot.z);
            poses.rotate(Axis.ZP.rotationDegrees((float) rotation.z));
            poses.rotate(Axis.YP.rotationDegrees((float) rotation.y));
            poses.rotate(Axis.XP.rotationDegrees((float) rotation.x));
            poses.translate(-pivot.x, -pivot.y, -pivot.z);
            group.getValue().draw(writer, poses.last(), consumer, OverlayTexture.NO_OVERLAY, light);
            poses.popPose();
        }
    }

    private static Map<String, List<Quad>> compile() {
        Map<String, List<Quad>> groups = new LinkedHashMap<>();
        for (var cube : WorkbenchModel.CUBES) {
            var b = cube.box();
            float x = (float) b.minX,
                    y = (float) b.minY,
                    z = (float) b.minZ,
                    X = (float) b.maxX,
                    Y = (float) b.maxY,
                    Z = (float) b.maxZ;
            for (var face : cube.faces()) {
                float[][] points;
                float nx = 0, ny = 0, nz = 0;
                switch (face.side()) {
                    case "north" -> {
                        points = new float[][] {{X, y, z}, {x, y, z}, {x, Y, z}, {X, Y, z}};
                        nz = -1;
                    }
                    case "south" -> {
                        points = new float[][] {{x, y, Z}, {X, y, Z}, {X, Y, Z}, {x, Y, Z}};
                        nz = 1;
                    }
                    case "west" -> {
                        points = new float[][] {{x, y, z}, {x, y, Z}, {x, Y, Z}, {x, Y, z}};
                        nx = -1;
                    }
                    case "east" -> {
                        points = new float[][] {{X, y, Z}, {X, y, z}, {X, Y, z}, {X, Y, Z}};
                        nx = 1;
                    }
                    case "up" -> {
                        points = new float[][] {{x, Y, Z}, {X, Y, Z}, {X, Y, z}, {x, Y, z}};
                        ny = 1;
                    }
                    case "down" -> {
                        points = new float[][] {{x, y, z}, {X, y, z}, {X, y, Z}, {x, y, Z}};
                        ny = -1;
                    }
                    default -> throw new IllegalArgumentException(face.side());
                }
                float u = face.u(), v = face.v(), U = u + face.width(), V = v + face.height();
                float[][] uv = {{u, V}, {U, V}, {U, v}, {u, v}};
                Vertex[] vertices = new Vertex[4];
                for (int i = 0; i < 4; i++)
                    vertices[i] =
                            new Vertex(
                                    points[i][0], points[i][1], points[i][2], uv[i][0], uv[i][1]);
                groups.computeIfAbsent(cube.bone(), ignored -> new ArrayList<>())
                        .add(new Quad(vertices, nx, ny, nz));
            }
        }
        groups.replaceAll((name, list) -> List.copyOf(list));
        return Collections.unmodifiableMap(groups);
    }
}
