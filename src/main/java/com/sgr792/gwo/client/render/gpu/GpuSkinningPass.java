package com.sgr792.gwo.client.render.gpu;

import java.nio.FloatBuffer;
import java.util.Arrays;
import java.util.function.IntPredicate;

/** RenderPearl blends four joints in the vertex stage without a GL transform feedback pass. */
final class GpuSkinningPass {
    private GpuSkinningPass() {}

    static float[] snapshot(FloatBuffer source, int light) {
        var data = source.duplicate().rewind();
        if (data.remaining() == 0 || data.remaining() % 32 != 0 || data.remaining() > 256 * 32)
            throw new IllegalArgumentException("Invalid skin palette length");
        var values = new float[data.remaining()];
        data.get(values);
        for (int i = 16; i < values.length; i += 32) {
            values[i + 3] = values[i + 7] = values[i + 11] = 0;
            values[i + 12] = light & 65535;
            values[i + 13] = light >>> 16;
            values[i + 14] = 1;
            values[i + 15] = 0;
        }
        return values;
    }

    // A hidden corner must remove the entire triangle. Clipping one vertex can leave a long sliver.
    static int[] visibleTriangles(int count, IntPredicate visible) {
        int[] pairs = new int[8];
        int size = 0;
        int start = -1;
        for (int i = 0; i < count; i++) {
            if (visible.test(i)) {
                if (start < 0) start = i;
            } else if (start >= 0) {
                if (size == pairs.length) pairs = Arrays.copyOf(pairs, size * 2);
                pairs[size++] = start * 3;
                pairs[size++] = (i - start) * 3;
                start = -1;
            }
        }
        if (start >= 0) {
            pairs = Arrays.copyOf(pairs, size + 2);
            pairs[size] = start * 3;
            pairs[size + 1] = (count - start) * 3;
            return pairs;
        }
        return Arrays.copyOf(pairs, size);
    }
}
