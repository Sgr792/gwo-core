package com.sgr792.gwo.client.render.gpu;

import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.sgr792.gwo.client.render.GwoGeometryBatch;
import com.sgr792.gwo.client.render.GwoRenderPass;
import net.minecraft.client.renderer.SubmitNodeStorage;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.Arrays;
import org.joml.Matrix4f;
import org.lwjgl.system.MemoryStack;

import static com.sgr792.gwo.client.render.PortChecks.check;

public final class SkinningChecks {
    public static float[] joints() {
        var raw = FloatBuffer.allocate(64);
        for (int i = 0; i < 2; i++) {
            BonePaletteWriter.putMatrix(raw, new Matrix4f().translation(i, 0, 0));
            BonePaletteWriter.putMatrix(raw, new Matrix4f());
        }
        return GpuSkinningPass.snapshot(raw, 0x00f000f0);
    }

    public static void geometry(GpuBuffer mesh, GpuBuffer weights) {
        VertexBufferLayout.validate(mesh, weights, new int[] {0, 3, 6, 6});
        for (var range : new int[][]{{0, 15}, {-3, 3}, {0, 2}, {0}, {1, 3}}) {
            try {
                VertexBufferLayout.validate(mesh, weights, range);
                throw new AssertionError("Out of range draw accepted");
            } catch (IllegalArgumentException expected) {
                // Both GPU backends must reject the invalid range before recording a draw.
            }
        }
    }

    public static void drawSeparated(RenderPass pass, boolean multiDraw) {
        try (var stack = MemoryStack.stackPush()) {
            var counts = stack.ints(99, 3, 6).position(1);
            var offsets = stack.ints(99, 99, 0, 6).position(2);
            VertexBufferLayout.drawRanges(pass, counts, offsets, multiDraw);
            if (counts.position() != 1 || offsets.position() != 2) throw new AssertionError("Consumed draw list");
        }
    }

    private static void verifyIrisRoutes() {
        var world = GwoRenderPass.WORLD_ITEM;
        var collector = new SubmitNodeStorage();
        check(!GltfShaderResolver.needsEntityStream(world, true), "no entity draw outside extraction");
        try (var level = new GwoGeometryBatch(collector)) {
            check(GltfShaderResolver.needsEntityStream(world, true)
                    && GltfShaderResolver.needsEntityStream(GwoRenderPass.WORLD_BLOCK_ENTITY, true),
                    "Iris world draws use entity shaders");
            check(!GltfShaderResolver.needsEntityStream(world, false), "stock world retains GPU bones");
            check(!GltfShaderResolver.needsEntityStream(GwoRenderPass.GUI_ITEM, true)
                    && !GltfShaderResolver.needsEntityStream(GwoRenderPass.MODIFY_SCREEN, true),
                    "inventory and refit retain private shader inputs");
            try (var hand = new GwoGeometryBatch(collector, new Matrix4f())) {
                check(!GltfShaderResolver.needsEntityStream(GwoRenderPass.FIRST_PERSON, true)
                        && !GltfShaderResolver.needsEntityStream(world, true),
                        "Iris hand and nested attachment retain the bone pipeline");
            }
            check(GltfShaderResolver.needsEntityStream(world, true), "restore world batch after hand");
        }
        check(GwoGeometryBatch.active() == null, "no collector escapes a frame");
    }

    public static void run() {
        verifyIrisRoutes();
        var empty = IntBuffer.allocate(0);
        VertexBufferLayout.drawRanges(null, empty, empty, true);
        try {
            VertexBufferLayout.drawRanges(null, empty, IntBuffer.allocate(1), false);
            throw new AssertionError("Mismatched draw list accepted");
        } catch (IllegalArgumentException expected) {
            check(true, "reject mismatched draw list");
        }
        var data = FloatBuffer.wrap(joints());
        data.position(5);
        var first = GpuSkinningPass.snapshot(data, 0x00ab0007);
        data.put(44, -7.0f);
        var second = GpuSkinningPass.snapshot(data, 0x00800090);
        check(first[44] == 1 && second[44] == -7, "shared mesh poses remain independent");
        check(first[28] == 7 && first[29] == 171 && first[62] == 1 && first[63] == 0, "palette light and visibility");
        check(data.position() == 5 && data.get(28) == 240, "source pose stays intact");
        check(GpuSkinningPass.visibleTriangles(4, i -> false).length == 0, "hidden skin produces zero ranges");
        check(Arrays.equals(GpuSkinningPass.visibleTriangles(5, i -> i != 2), new int[]{0,6,9,6}),
                "hidden triangle splits adjacent spans");
        check(Arrays.equals(GpuSkinningPass.visibleTriangles(12, i -> i % 2 == 0),
                new int[]{0,3,6,3,12,3,18,3,24,3,30,3}), "disjoint skin spans grow without truncation");
        for (int n : new int[]{0, 33, 257 * 32}) {
            try {
                GpuSkinningPass.snapshot(FloatBuffer.allocate(n), 0);
                throw new AssertionError("Invalid palette accepted");
            } catch (IllegalArgumentException expected) {
                check(true, "invalid palette rejected " + n);
            }
        }
    }
}
