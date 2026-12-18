package com.sgr792.gwo.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Objects;
import net.minecraft.client.renderer.OrderedSubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderType;

/**
 * One extraction scope. The draw callback retains only transformed vertex data,
 * never a mutable entity, a matrix stack, or a reference to the game level.
 * Closing a batch publishes its records to Minecraft, not to a raw GL context.
 */
public final class GwoGeometryBatch implements AutoCloseable {
    private static final ThreadLocal<GwoGeometryBatch> ACTIVE = new ThreadLocal<>();
    private final GwoGeometryBatch parent;
    private final PoseStack.Pose cameraCorrection;
    private final OrderedSubmitNodeCollector collector;
    private final ArrayList<Pass> passes = new ArrayList<>();
    private boolean closed;

    public GwoGeometryBatch(OrderedSubmitNodeCollector collector) {
        this(collector, null);
    }

    public GwoGeometryBatch(OrderedSubmitNodeCollector collector, org.joml.Matrix4f inverseCamera) {
        this.collector = Objects.requireNonNull(collector);
        if (inverseCamera == null) cameraCorrection = null;
        else {
            var stack = new PoseStack();
            stack.mulPose(inverseCamera);
            cameraCorrection = stack.last();
        }
        parent = ACTIVE.get();
        ACTIVE.set(this);
    }

    public static GwoGeometryBatch active() { return ACTIVE.get(); }

    public boolean cameraSpace() { return cameraCorrection != null; }

    public void submitSpecial(net.minecraft.client.renderer.feature.submit.SubmitNode node, boolean transparent) {
        if (closed) throw new IllegalStateException("Extraction scope has ended");
        endBatch();
        collector.submitSpecial(transparent
                ? net.neoforged.neoforge.client.submit.RenderPhaseKeys.TRANSLUCENT_CUSTOM_GEOMETRY
                : net.neoforged.neoforge.client.submit.RenderPhaseKeys.SOLID, node);
    }

    public VertexConsumer getBuffer(RenderType type) {
        if (closed) throw new IllegalStateException("Extraction scope has ended");
        if (passes.isEmpty() || passes.getLast().type() != type || !type.canConsolidateConsecutiveGeometry())
            passes.add(new Pass(Objects.requireNonNull(type), new Vertices()));
        return passes.getLast().vertices();
    }

    public void endBatch(RenderType type) {
        // Keep the original order of adjacent opaque and translucent passes.
        int last = passes.size() - 1;
        while (last >= 0 && passes.get(last).type() != type) last--;
        if (last >= 0) publish(last + 1);
    }

    public void submitText(org.joml.Matrix4f matrix, String text, float x, float y, int color, int light) {
        if (closed) throw new IllegalStateException("Extraction scope has ended");
        endBatch();
        PoseStack poses = new PoseStack();
        if (cameraCorrection != null) poses.mulPose(cameraCorrection.pose());
        poses.mulPose(matrix);
        collector.submitText(poses, x, y, net.minecraft.network.chat.Component.literal(text).getVisualOrderText(),
                false, net.minecraft.client.gui.Font.DisplayMode.NORMAL, light, color, 0, 0);
    }

    public void submitItem(net.minecraft.client.renderer.item.ItemStackRenderState item, PoseStack poses,
                           int light, int overlay) {
        if (closed) throw new IllegalStateException("Extraction scope has ended");
        if (!(collector instanceof net.minecraft.client.renderer.SubmitNodeCollector nodes))
            throw new IllegalStateException("Item submission requires an unordered node collector");
        endBatch();
        item.submit(poses, nodes, light, overlay, 0);
    }

    public void endBatch() {
        publish(passes.size());
    }

    private void publish(int count) {
        if (count == 0) return;
        PoseStack identity = new PoseStack();
        for (int i = 0; i < count; i++) {
            Pass pass = passes.get(i);
            Vertices vertices = pass.vertices();
            var correction = cameraCorrection;
            if (vertices.seal() != 0)
                collector.submitCustomGeometry(identity, pass.type(), (pose, out) -> vertices.replay(out, correction));
        }
        passes.subList(0, count).clear();
    }

    @Override public void close() {
        if (!closed) {
            if (ACTIVE.get() != this) throw new IllegalStateException("GWO extraction scopes closed out of order");
            closed = true;
            if (parent == null) ACTIVE.remove(); else ACTIVE.set(parent);
            endBatch();
        }
    }

    private record Pass(RenderType type, Vertices vertices) {}

    /** Variable attributes. Avoid writing a default attribute into an unrelated vertex format. */
    static final class Vertices implements VertexConsumer {
        private static final int COLOR=1, UV=2, OVERLAY=4, LIGHT=8, NORMAL=16, WIDTH=32, UV3=64;
        private static final int STRIDE = 17;
        private int[] data = new int[STRIDE * 32];
        private int base = -STRIDE;
        private boolean sealed;

        int seal() {
            sealed = true;
            return base / STRIDE + 1;
        }

        private void mark(int field) {
            if (sealed || base < 0) throw new IllegalStateException("No writable vertex");
            data[base] |= field;
        }

        private void put(int offset, float value) {
            data[base + offset] = Float.floatToRawIntBits(value);
        }

        private float value(int index) {
            return Float.intBitsToFloat(data[index]);
        }

        @Override public VertexConsumer addVertex(float x, float y, float z) {
            if (sealed) throw new IllegalStateException("Vertex stream already published");
            base += STRIDE;
            if (base == data.length) data = Arrays.copyOf(data, Math.multiplyExact(data.length, 2));
            put(1, x); put(2, y); put(3, z);
            return this;
        }

        @Override public VertexConsumer setColor(int r, int g, int b, int a) {
            return setColor((a & 255) << 24 | (r & 255) << 16 | (g & 255) << 8 | (b & 255));
        }

        @Override public VertexConsumer setColor(int argb) {
            mark(COLOR); data[base + 4] = argb; return this;
        }

        @Override public VertexConsumer setUv(float u, float v) {
            mark(UV); put(5, u); put(6, v); return this;
        }

        @Override public VertexConsumer setUv1(int u, int v) {
            mark(OVERLAY); data[base + 7] = u; data[base + 8] = v; return this;
        }

        @Override public VertexConsumer setUv2(int u, int v) {
            mark(LIGHT); data[base + 9] = u; data[base + 10] = v; return this;
        }

        @Override public VertexConsumer setNormal(float x, float y, float z) {
            mark(NORMAL); put(11, x); put(12, y); put(13, z); return this;
        }

        @Override public VertexConsumer setLineWidth(float width) {
            mark(WIDTH); put(14, width); return this;
        }

        @Override public VertexConsumer setUv3(float u, float v) {
            mark(UV3); put(15, u); put(16, v); return this;
        }

        void replay(VertexConsumer out) { replay(out, null); }

        void replay(VertexConsumer out, PoseStack.Pose correction) {
            if (!sealed) throw new IllegalStateException("Vertex stream still open");
            for (int i = 0; i <= base; i += STRIDE) {
                int fields = data[i];
                if (correction == null) out.addVertex(value(i+1), value(i+2), value(i+3));
                else out.addVertex(correction, value(i+1), value(i+2), value(i+3));
                if ((fields & COLOR) != 0) out.setColor(data[i+4]);
                if ((fields & UV) != 0) out.setUv(value(i+5), value(i+6));
                if ((fields & OVERLAY) != 0) out.setUv1(data[i+7], data[i+8]);
                if ((fields & LIGHT) != 0) out.setUv2(data[i+9], data[i+10]);
                if ((fields & NORMAL) != 0) {
                    if (correction == null) out.setNormal(value(i+11), value(i+12), value(i+13));
                    else out.setNormal(correction, value(i+11), value(i+12), value(i+13));
                }
                if ((fields & WIDTH) != 0) out.setLineWidth(value(i+14));
                if ((fields & UV3) != 0) out.setUv3(value(i+15), value(i+16));
            }
        }
    }
}
