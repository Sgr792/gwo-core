package com.sgr792.gwo.client.render;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.List;
import org.lwjgl.system.MemoryStack;

/** Groups cuboid faces in authored order for one buffer submission per chunk. */
public final class QuadVertexBatch {
    private record Api(MethodHandle tryOf, MethodHandle push) {}
    private static final Api API = discover();
    private static final int QUAD_BYTES = 4 * 36;
    private static final int CHUNK_QUADS = 256;

    private final List<CompiledQuad> quads;
    public QuadVertexBatch(List<CompiledQuad> faces) {
        quads = List.copyOf(faces);
    }

    private static Api discover() {
        try {
            var writer = Class.forName("net.caffeinemc.mods.sodium.api.vertex.buffer.VertexBufferWriter");
            var lookup = MethodHandles.publicLookup();
            var find = lookup.findStatic(writer, "tryOf", MethodType.methodType(writer, VertexConsumer.class, VertexFormat.class))
                    .asType(MethodType.methodType(Object.class, VertexConsumer.class, VertexFormat.class));
            var push = lookup.findVirtual(writer, "push", MethodType.methodType(void.class, MemoryStack.class, long.class, int.class, VertexFormat.class))
                    .asType(MethodType.methodType(void.class, Object.class, MemoryStack.class, long.class, int.class, VertexFormat.class));
            return DefaultVertexFormat.ENTITY.getVertexSize() == 36 ? new Api(find, push) : null;
        } catch (ReflectiveOperationException | LinkageError unavailable) {
            return null;
        }
    }

    public static Object writer(VertexConsumer consumer) {
        if (API == null || com.sgr792.gwo.compat.IrisCompat.isShaderPackInUse()) return null;
        try {
            return (Object) API.tryOf.invokeExact(consumer, DefaultVertexFormat.ENTITY);
        } catch (Throwable failure) {
            throw new IllegalStateException("Unable to query bulk vertex consumer", failure);
        }
    }

    public void draw(Object writer, PoseStack.Pose pose, VertexConsumer consumer, int overlay, int light) {
        if (writer == null) {
            for (CompiledQuad quad : quads) quad.draw(pose, consumer, overlay, light);
            return;
        }
        try (var stack = MemoryStack.stackPush()) {
            long memory = stack.nmalloc(4, Math.min(CHUNK_QUADS, quads.size()) * QUAD_BYTES);
            for (int first = 0; first < quads.size(); first += CHUNK_QUADS) {
                int count = Math.min(CHUNK_QUADS, quads.size() - first);
                writeVertices(pose, first, count, memory, overlay, light);
                API.push.invokeExact(writer, stack, memory, count * 4, DefaultVertexFormat.ENTITY);
            }
        } catch (Throwable failure) {
            throw new IllegalStateException("Unable to submit quad vertex batch", failure);
        }
    }

    void writeVertices(PoseStack.Pose pose, int first, int count, long address, int overlay, int light) {
        for (int i = first; i < first + count; i++, address += QUAD_BYTES) {
            quads.get(i).writeVertices(pose, address, overlay, light);
        }
    }
}
