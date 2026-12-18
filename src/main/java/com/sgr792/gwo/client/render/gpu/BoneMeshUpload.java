package com.sgr792.gwo.client.render.gpu;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;

/** The original bone meshes are triangle lists with a palette slot in UV1. */
public final class BoneMeshUpload {
    private BoneMeshUpload() {}

    // Iris normally extends ENTITY during world rendering. The private bone pipeline
    // has its own vertex bindings, so request the vanilla layout for this builder only.
    private static final ThreadLocal<Boolean> SKIP_EXTENSION = irisExtensionFlag();

    @SuppressWarnings("unchecked")
    private static ThreadLocal<Boolean> irisExtensionFlag() {
        try {
            var state = Class.forName("net.irisshaders.iris.vertices.ImmediateState");
            return (ThreadLocal<Boolean>) state.getField("skipExtension").get(null);
        } catch (ClassNotFoundException absent) {
            return null;
        } catch (ReflectiveOperationException | LinkageError | ClassCastException incompatible) {
            System.getLogger(BoneMeshUpload.class.getName()).log(System.Logger.Level.WARNING,
                    "Iris vertex extension flag unavailable. GWO will validate the resulting mesh stride.", incompatible);
            return null;
        }
    }

    public static BufferBuilder builder(ByteBufferBuilder bytes) {
        if (SKIP_EXTENSION == null) return new BufferBuilder(bytes, PrimitiveTopology.TRIANGLES, DefaultVertexFormat.ENTITY);
        Boolean previous = SKIP_EXTENSION.get();
        try {
            SKIP_EXTENSION.set(true);
            return new BufferBuilder(bytes, PrimitiveTopology.TRIANGLES, DefaultVertexFormat.ENTITY);
        } finally {
            if (previous == null) SKIP_EXTENSION.remove();
            else SKIP_EXTENSION.set(previous);
        }
    }

    public static GpuBuffer upload(GpuDevice device, BufferBuilder builder, int vertices) {
        try (var data = builder.buildOrThrow()) {
            if (vertices <= 0 || vertices % 3 != 0 || data.drawState().vertexCount() != vertices
                    || data.drawState().primitiveTopology() != PrimitiveTopology.TRIANGLES
                    || data.vertexBuffer().remaining() != Math.multiplyExact(vertices, DefaultVertexFormat.ENTITY.getVertexSize()))
                throw new IllegalArgumentException("Invalid GWO entity triangle stream");
            return device.createBuffer(() -> "GWO glTF vertices", GpuBuffer.USAGE_VERTEX, data.vertexBuffer());
        }
    }
}
