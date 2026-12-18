package com.sgr792.gwo.client.render.scope;

/** Shared fixed layout for the lens and physical instrument, independent of localization/fonts. */
public final class RangefinderDisplay {
    public static final float WIDTH = 58, HEIGHT = 24;
    private RangefinderDisplay() {}
    public static boolean locked(String text) { return text.startsWith("L "); }
    public static boolean held(String text) { return text.startsWith("~ "); }
    public static String digits(String text) { return text.length() >= 4 ? text.substring(2).replace(" m", "") : "----"; }
    public static String status(String text) {
        if (locked(text)) return "LOCK";
        if (held(text)) return "HOLD";
        return digits(text).equals("----") ? "----" : "LIVE";
    }
    public static int color(String text) {
        if (held(text)) return 0xFF777F89;
        if (locked(text)) return 0xFF7FF0B1;
        return digits(text).equals("----") ? 0xFF88919C : 0xFFFF7770;
    }

    /** Fixed four-cell number field, small unit and separate status; shared by both screen paths. */
    public static void draw(net.minecraft.client.gui.Font font, String text, org.joml.Matrix4f matrix,
                            com.sgr792.gwo.client.render.GwoGeometryBatch buffers, int light) {
        layout(font, text, matrix, buffers::submitText, light);
    }

    @FunctionalInterface
    public interface TextSink {
        void submitText(org.joml.Matrix4f matrix, String text, float x, float y, int color, int light);
    }

    public static void layout(net.minecraft.client.gui.Font font, String text, org.joml.Matrix4f matrix,
                              TextSink buffers, int light) {
        int color = color(text);
        buffers.submitText(new org.joml.Matrix4f(matrix).translate(-21, -10, 0).scale(.65F),
                status(text), 0, 0, color, light);
        String digits = digits(text);
        for (int i = 0; i < digits.length(); i++) {
            String glyph = digits.substring(i, i + 1);
            float x = -21 + (4 - digits.length() + i) * 9;
            buffers.submitText(new org.joml.Matrix4f(matrix).translate(x, -1, 0).scale(1.5F),
                glyph, (6 - font.width(glyph)) * .5F, 0, color, light);
        }
        buffers.submitText(new org.joml.Matrix4f(matrix).translate(18, 4, 0),
                "m", 0, 0, color, light);
    }
}
