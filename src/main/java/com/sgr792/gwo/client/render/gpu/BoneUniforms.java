package com.sgr792.gwo.client.render.gpu;

import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.device.GpuDevice;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.function.Consumer;
import org.joml.Matrix4fc;

/** std140 bindings in entity_cutout_bone_ubo_26. The encoder owns transient slices. */
public final class BoneUniforms {
    public static final int DRAW_BYTES = 112, MATERIAL_BYTES = 64, SURFACE_BYTES = 112;
    private BoneUniforms() {}

    public static GpuBufferSlice write(GpuDevice device, CommandEncoder encoder, int size, Consumer<ByteBuffer> fill) {
        int alignment = device.getDeviceInfo().limits().minUniformOffsetAlignment();
        try (var mapped = encoder.transientMemory().allocateGpuMapped(size, alignment, GpuBuffer.USAGE_UNIFORM)) {
            ByteBuffer b = mapped.data().order(ByteOrder.nativeOrder());
            for (int i = 0; i < size; i += Long.BYTES) b.putLong(i, 0);
            fill.accept(b);
            return mapped.slice();
        }
    }

    public static void draw(ByteBuffer b, Matrix4fc root, int base, boolean instanced, boolean skinned,
                            float x, float y, float z, float intensity, float radius) {
        if (base < 0 || base >= 256) throw new IllegalArgumentException("Invalid GWO palette offset " + base);
        if (root != null) root.get(0, b);
        b.putInt(64, root != null ? 1 : 0).putInt(68, base).putInt(72, instanced ? 1 : 0)
                .putInt(76, skinned ? 1 : 0).putFloat(80, x).putFloat(84, y).putFloat(88, z)
                .putFloat(92, intensity).putFloat(96, Math.max(0.0001F, radius));
    }

    public static void material(ByteBuffer b, boolean normal, boolean specular, boolean roughness,
            boolean metallic, boolean emissive, boolean optical, boolean environmentOnly,
            float specularStrength, float roughnessValue, float metallicValue, float emissiveStrength,
            float heat, float sweep, float alpha) {
        b.putInt(0, normal ? 1 : 0).putInt(4, specular ? 1 : 0).putInt(8, roughness ? 1 : 0)
                .putInt(12, metallic ? 1 : 0).putInt(16, emissive ? 1 : 0).putInt(20, optical ? 1 : 0)
                .putInt(24, environmentOnly ? 1 : 0).putFloat(28, specularStrength)
                .putFloat(32, roughnessValue).putFloat(36, metallicValue).putFloat(40, emissiveStrength)
                .putFloat(44, heat).putFloat(48, sweep).putFloat(52, alpha);
    }
}
