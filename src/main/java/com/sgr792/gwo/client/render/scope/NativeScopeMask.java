package com.sgr792.gwo.client.render.scope;

import com.sgr792.gwo.client.GltfModelCache;
import com.sgr792.gwo.client.render.gpu.NativeModelDraw;
import com.sgr792.gwo.client.render.TransparentNodeMatcher;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL33;

/** Draws the signed ocular directly into the current stencil; no vertices leave native storage. */
public final class NativeScopeMask {
    private static int program;
    static final String VERTEX = """
            #version 150
            in vec3 Position;
            in ivec2 UV1;
            in vec4 GwoSkinJoints;
            in vec4 GwoSkinWeights;
            struct Bone { mat4 transform; mat4 normalLightVisible; };
            layout(std140) uniform GwoBoneUBO { Bone bones[256]; };
            uniform int GwoBoneBase;
            uniform int GwoUseSkinning;
            uniform mat4 Projection;
            void main() {
                Bone bone = bones[UV1.x + GwoBoneBase];
                mat4 transform = bone.transform;
                float visible = bone.normalLightVisible[3][2];
                if (GwoUseSkinning == 1) {
                    transform = mat4(0.0);
                    float total = 0.0;
                    visible = 1.0;
                    for (int i = 0; i < 4; i++) {
                        float weight = GwoSkinWeights[i];
                        if (weight <= 0.0) continue;
                        Bone joint = bones[int(GwoSkinJoints[i])];
                        transform += joint.transform * weight;
                        total += weight;
                        visible *= step(0.5, joint.normalLightVisible[3][2]);
                    }
                    transform /= max(total, 0.000001);
                }
                gl_Position = visible > 0.5 ? Projection * transform * vec4(Position, 1.0)
                                           : vec4(2.0, 2.0, 2.0, 1.0);
            }
            """;
    private static final String FRAGMENT = """
            #version 150
            out vec4 color;
            void main() { color = vec4(1.0); }
            """;

    private NativeScopeMask() {}

    static boolean hasSurface(GltfModelCache.BakedGltfModel model, String node) {
        return NativeModelDraw.get(model).hasSurface((bone, mesh) -> matches(mesh, node));
    }

    private static boolean matches(String mesh, String node) {
        return TransparentNodeMatcher.matchesPathSegment(mesh, node);
    }

    public static void draw(GltfModelCache.BakedGltfModel model, String node,
                     Matrix4f modelView, Matrix4f projection) {
        if (!(net.minecraft.client.Minecraft.getInstance().gameRenderer.mainRenderTarget().getColorTextureView()
                instanceof com.mojang.renderpearl.backend.opengl.GlTextureView))
            throw new IllegalStateException("The legacy signed-mask JNI backend requires an OpenGL context");
        int previous = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        boolean cull = GL11.glIsEnabled(GL11.GL_CULL_FACE);
        try {
            if (program == 0) program = createProgram();
            GL20.glUseProgram(program);
            GL20.glUniformMatrix4fv(GL20.glGetUniformLocation(program, "Projection"), false,
                    projection.get(new float[16]));
            GL11.glDisable(GL11.GL_CULL_FACE);
            NativeModelDraw draw = NativeModelDraw.get(model);
            draw.drawSurfaces(draw.restPose(), modelView, 0,
                    (bone, mesh) -> matches(mesh, node), null);
        } finally {
            GL20.glUseProgram(previous);
            if (cull) GL11.glEnable(GL11.GL_CULL_FACE); else GL11.glDisable(GL11.GL_CULL_FACE);
        }
    }

    private static int createProgram() {
        int vertex = 0, fragment = 0, result = 0;
        try {
            vertex = compile(GL20.GL_VERTEX_SHADER, VERTEX);
            fragment = compile(GL20.GL_FRAGMENT_SHADER, FRAGMENT);
            result = GL20.glCreateProgram();
            GL20.glAttachShader(result, vertex);
            GL20.glAttachShader(result, fragment);
            GL20.glLinkProgram(result);
            if (GL20.glGetProgrami(result, GL20.GL_LINK_STATUS) == 0)
                throw new IllegalStateException("Native scope mask link: " + GL20.glGetProgramInfoLog(result));
            return result;
        } catch (RuntimeException | Error failure) {
            if (result != 0) GL20.glDeleteProgram(result);
            throw failure;
        } finally {
            if (vertex != 0) GL20.glDeleteShader(vertex);
            if (fragment != 0) GL20.glDeleteShader(fragment);
        }
    }

    private static int compile(int type, String source) {
        int shader = GL20.glCreateShader(type);
        GL20.glShaderSource(shader, source);
        GL20.glCompileShader(shader);
        if (GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS) != 0) return shader;
        String log = GL20.glGetShaderInfoLog(shader);
        GL20.glDeleteShader(shader);
        throw new IllegalStateException("Native scope mask compile: " + log);
    }

    static void clear() {
        if (program != 0) GL20.glDeleteProgram(program);
        program = 0;
    }

    /** Empty/offscreen ocular geometry must not install an all-rejecting stencil. */
    static boolean drawVisible(Runnable submission) {
        // Do not nest or steal another renderer's occlusion query.
        if (GL15.glGetQueryi(GL15.GL_SAMPLES_PASSED, GL15.GL_CURRENT_QUERY) != 0
                || GL15.glGetQueryi(GL33.GL_ANY_SAMPLES_PASSED, GL15.GL_CURRENT_QUERY) != 0)
            throw new IllegalStateException("Native ocular mask cannot nest an occlusion query");
        int query = GL15.glGenQueries();
        try {
            GL15.glBeginQuery(GL33.GL_ANY_SAMPLES_PASSED, query);
            try { submission.run(); }
            finally { GL15.glEndQuery(GL33.GL_ANY_SAMPLES_PASSED); }
            return GL15.glGetQueryObjecti(query, GL15.GL_QUERY_RESULT) != 0;
        } finally { GL15.glDeleteQueries(query); }
    }
}
