package com.sgr792.gwo.client.render.scope;

import com.sgr792.gwo.client.GltfModelCache;
import com.sgr792.gwo.client.render.context.GunRenderContext;
import com.sgr792.gwo.compat.IrisCompat;
import com.sgr792.gwo.content.GunDefinition;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.util.LightCoordsUtil;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

/** Renders fitted, depth-tested instrument text on the authored screen plane. */
public final class RangefinderScreenRenderer {
    private RangefinderScreenRenderer() {}

    public static void render(GunDefinition.ModuleDefinition module, GltfModelCache.BakedGltfModel model,
                              GunRenderContext context) {
        String node = module.states().getOrDefault("rangefinder_screen_node", "");
        if (node.isBlank() || IrisCompat.isRenderingShadowPass()) return;
        if (model.hasNativePose()) {
            var draw = com.sgr792.gwo.client.render.gpu.NativeModelDraw.get(model);
            com.sgr792.gwo.client.render.charm.NativeNameplateText.renderScreen(model, draw.restPose(),
                    context.poseStack().last().pose(), LightCoordsUtil.FULL_BRIGHT, node,
                    RangefinderClient.displayText(module, context),
                    module.states().getOrDefault("rangefinder_screen_right", "+z"),
                    module.states().getOrDefault("rangefinder_screen_down", "-y"));
            return;
        }
        var geometry = MagnifiedScopePostRenderer.geometry(model, node);
        if (geometry.vertices().isEmpty()) return;
        // Axes are specified in model space, independently of the atlas UV layout.
        Vector3f right = axis(module.states().getOrDefault("rangefinder_screen_right", "+z"));
        Vector3f down = axis(module.states().getOrDefault("rangefinder_screen_down", "-y"));
        Vector3f normal = new Vector3f(right).cross(down).negate();
        if (normal.lengthSquared() < 0.5F) return;
        float left = Float.POSITIVE_INFINITY, top = Float.POSITIVE_INFINITY;
        float farRight = Float.NEGATIVE_INFINITY, bottom = Float.NEGATIVE_INFINITY;
        float depth = 0;
        for (var v : geometry.vertices()) {
            float x = v.x() * right.x + v.y() * right.y + v.z() * right.z;
            float y = v.x() * down.x + v.y() * down.y + v.z() * down.z;
            left = Math.min(left, x); farRight = Math.max(farRight, x);
            top = Math.min(top, y); bottom = Math.max(bottom, y);
            depth += v.x() * normal.x + v.y() * normal.y + v.z() * normal.z;
        }
        float width = farRight - left, height = bottom - top;
        if (width <= 0.00001F || height <= 0.00001F) return;
        Vector3f center = new Vector3f(right).mul((left + farRight) * 0.5F)
                .fma((top + bottom) * 0.5F, down)
                .fma(depth / geometry.vertices().size() + 0.003F, normal);
        Matrix4f surface = new Matrix4f().setColumn(0, new Vector4f(right, 0))
                .setColumn(1, new Vector4f(down, 0))
                .setColumn(2, new Vector4f(new Vector3f(normal).negate(), 0))
                .setColumn(3, new Vector4f(center, 1));
        Font font = Minecraft.getInstance().font;
        String text = RangefinderClient.displayText(module, context);
        // Fixed reference width prevents the digits changing size when distance gains a digit.
        float scale = Math.min(width * 0.88F / RangefinderDisplay.WIDTH, height * 0.88F / RangefinderDisplay.HEIGHT);
        var pose = context.poseStack();
        pose.pushPose();
        try {
            pose.mulPose(surface);
            pose.scale(scale, scale, scale);
            RangefinderDisplay.draw(font, text, pose.last().pose(), context.buffers(), LightCoordsUtil.FULL_BRIGHT);
        } finally {
            pose.popPose();
        }
    }

    private static Vector3f axis(String axis) {
        return switch (axis) {
            case "+x" -> new Vector3f(1, 0, 0);
            case "-x" -> new Vector3f(-1, 0, 0);
            case "+y" -> new Vector3f(0, 1, 0);
            case "-y" -> new Vector3f(0, -1, 0);
            case "-z" -> new Vector3f(0, 0, -1);
            default -> new Vector3f(0, 0, 1);
        };
    }
}
