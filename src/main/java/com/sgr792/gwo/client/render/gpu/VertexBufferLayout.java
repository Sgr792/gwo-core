package com.sgr792.gwo.client.render.gpu;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.commands.RenderPass;
import java.nio.IntBuffer;

/** Validation and submission of non-indexed triangle ranges. */
final class VertexBufferLayout {
    private VertexBufferLayout() {}

    static void drawRanges(RenderPass pass, IntBuffer counts, IntBuffer offsets, boolean multiDrawDirectSeparate) {
        int ranges = counts.remaining();
        if (ranges != offsets.remaining()) throw new IllegalArgumentException("Mismatched GWO draw ranges");
        if (ranges > 1 && multiDrawDirectSeparate) {
            pass.multiDraw(offsets.duplicate(), counts.duplicate(), ranges);
            return;
        }
        // Keep the same bindings and submission order on devices without separate multi-draw.
        for (int i = 0; i < ranges; i++) {
            pass.draw(counts.get(counts.position() + i), 1, offsets.get(offsets.position() + i), 0);
        }
    }

    static void validate(GpuBuffer vertices, GpuBuffer skin, int[] ranges) {
        long count = vertices.size() / DefaultVertexFormat.ENTITY.getVertexSize();
        if (vertices.isClosed() || count % 3 != 0 || (ranges.length & 1) != 0)
            throw new IllegalArgumentException("Invalid GWO triangle list");
        if (skin != null && (skin.isClosed() || skin.size() != count * 8 * Float.BYTES))
            throw new IllegalArgumentException("GWO joint stream does not match vertex count");
        for (int i = 0; i < ranges.length; i += 2) {
            int start = ranges[i], length = ranges[i + 1];
            if (start < 0 || length < 1 || start % 3 != 0 || length % 3 != 0 || (long) start + length > count)
                throw new IllegalArgumentException("Invalid GWO triangle range");
        }
    }
}
