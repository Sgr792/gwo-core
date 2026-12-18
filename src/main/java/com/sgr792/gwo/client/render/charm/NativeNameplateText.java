package com.sgr792.gwo.client.render.charm;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.sgr792.gwo.client.GltfModelCache;
import com.sgr792.gwo.client.render.gpu.NativeModelDraw;
import com.sgr792.gwo.client.render.scope.RangefinderDisplay;
import com.sgr792.gwo.media.RuntimePose;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import com.mojang.renderpearl.backend.opengl.GlTextureView;
import net.minecraft.client.gui.font.TextRenderable;
import org.joml.Matrix4f;
import org.lwjgl.opengl.*;
import java.util.*;
import java.util.function.BiPredicate;

/** Only public font quads cross JNI; signed nameplate fitting and animation stay native. */
public final class NativeNameplateText {
    private static int program;
    private static final String VERTEX = """
        #version 150
        in vec3 Position;
        in vec2 UV0;
        in ivec2 UV1;
        struct Bone { mat4 transform; mat4 normalLightVisible; };
        layout(std140) uniform GwoBoneUBO { Bone bones[256]; };
        uniform int GwoBoneBase;
        uniform mat4 Projection;
        uniform mat4 View;
        out vec2 texCoord;
        out vec2 lightCoord;
        void main() {
            Bone bone = bones[UV1.x + GwoBoneBase];
            gl_Position = bone.normalLightVisible[3][2] > 0.5
                ? Projection * View * bone.transform * vec4(Position, 1.0) : vec4(2.0,2.0,2.0,1.0);
            texCoord = UV0;
            lightCoord = bone.normalLightVisible[3].xy;
        }
        """;
    private static final String FRAGMENT = """
        #version 150
        uniform sampler2D Sampler0;
        uniform sampler2D Sampler2;
        uniform vec4 Tint;
        in vec2 texCoord;
        in vec2 lightCoord;
        out vec4 color;
        void main() {
            color = Tint * texture(Sampler0, texCoord) * texelFetch(Sampler2, ivec2(lightCoord) / 16, 0);
            if (color.a < 0.1) discard;
        }
        """;
    static void render(GltfModelCache.BakedGltfModel model,RuntimePose pose,Matrix4f root,int light,
            BiPredicate<String,String> surface,String text,float scale) {
        renderText(model,pose,root,light,surface,text,scale,0,0,0xFFFFFFFF);
    }
    public static void renderScreen(GltfModelCache.BakedGltfModel model,RuntimePose pose,Matrix4f root,int light,
            String node,String text,String right,String down) {
        int r=axis(right),d=axis(down);if(Math.abs(r)==Math.abs(d))return;
        renderText(model,pose,root,light,(bone,mesh)->com.sgr792.gwo.client.render.TransparentNodeMatcher.matchesPathSegment(mesh,node)
                || com.sgr792.gwo.client.render.TransparentNodeMatcher.matchesPathSegment(bone,node),text,1,r,d,RangefinderDisplay.color(text));
    }
    private static int axis(String value) {return switch(value){case "+x"->1;case "-x"->-1;case "+y"->2;case "-y"->-2;case "-z"->-3;default->3;};}
    private static void renderText(GltfModelCache.BakedGltfModel model,RuntimePose pose,Matrix4f root,int light,
            BiPredicate<String,String> surface,String text,float scale,int right,int down,int rgba) {
        if(text.length()>1024)throw new IllegalArgumentException("Surface text exceeds glyph budget");
        Font font=Minecraft.getInstance().font;
        var game = Minecraft.getInstance().gameRenderer;
        if (!(game.lightmap() instanceof GlTextureView lightmap))
            throw new IllegalStateException("The legacy signed-text JNI backend requires an OpenGL context");
        Map<GlTextureView,Glyphs> groups=new LinkedHashMap<>();
        RangefinderDisplay.TextSink sink = (matrix, message, x, y, color, packed) ->
                font.prepareText(message, x, y, color, false, 0).visit(new Font.GlyphVisitor() {
                    @Override public void acceptRenderable(TextRenderable part) {
                        if (!(part.textureView() instanceof GlTextureView atlas))
                            throw new IllegalStateException("Expected native GL glyph atlas");
                        part.render(matrix, groups.computeIfAbsent(atlas, ignored -> new Glyphs()), packed, false);
                    }
                });
        if (right != 0) RangefinderDisplay.layout(font,text,new Matrix4f(),sink,light);
        else sink.submitText(new Matrix4f(),text,-font.width(text)*.5F,-font.lineHeight*.5F,0xFFFFFFFF,light);
        if(groups.isEmpty())return;
        if(program==0)program=createProgram();
        int oldProgram=GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        int active=GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        int[] previousTextures=new int[2];
        for(int i=0;i<2;i++){GL13.glActiveTexture(GL13.GL_TEXTURE0+i*2);previousTextures[i]=GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);}
        try {
            for(var entry:groups.entrySet()) {
                int atlas = entry.getKey().glId();
                {
                    GL20.glUseProgram(program);
                    GL20.glUniform4f(GL20.glGetUniformLocation(program,"Tint"),((rgba>>>16)&255)/255f,((rgba>>>8)&255)/255f,(rgba&255)/255f,((rgba>>>24)&255)/255f);
                    GL20.glUniformMatrix4fv(GL20.glGetUniformLocation(program,"Projection"),false,game.gameRenderState().levelRenderState.cameraRenderState.projectionMatrix.get(new float[16]));
                    GL20.glUniformMatrix4fv(GL20.glGetUniformLocation(program,"View"),false,RenderSystem.getModelViewMatrixCopy().get(new float[16]));
                    for(int unit:new int[]{0,2}) {
                        GL13.glActiveTexture(GL13.GL_TEXTURE0+unit);GL11.glBindTexture(GL11.GL_TEXTURE_2D,unit == 0 ? atlas : lightmap.glId());
                        GL20.glUniform1i(GL20.glGetUniformLocation(program,"Sampler"+unit),unit);
                    }
                    if(right==0)NativeModelDraw.get(model).drawNameGlyphs(pose,root,light,surface,entry.getValue().triangles(),
                            Math.max(1,font.width(text)),Math.max(1,font.lineHeight),scale);
                    else NativeModelDraw.get(model).drawScreenGlyphs(pose,root,light,surface,entry.getValue().triangles(),
                            RangefinderDisplay.WIDTH,RangefinderDisplay.HEIGHT,right,down);
                }
            }
        } finally {
            GL20.glUseProgram(oldProgram);
            for(int i=0;i<2;i++){GL13.glActiveTexture(GL13.GL_TEXTURE0+i*2);GL11.glBindTexture(GL11.GL_TEXTURE_2D,previousTextures[i]);}
            GL13.glActiveTexture(active);
        }
    }
    static void clear(){if(program!=0)GL20.glDeleteProgram(program);program=0;}
    private static int compile(int type,String code) {
        int shader=GL20.glCreateShader(type);GL20.glShaderSource(shader,code);GL20.glCompileShader(shader);
        if(GL20.glGetShaderi(shader,GL20.GL_COMPILE_STATUS)!=0)return shader;
        String reason=GL20.glGetShaderInfoLog(shader);GL20.glDeleteShader(shader);throw new IllegalStateException(reason);
    }
    private static int createProgram() {
        int vertex=0,fragment=0,result=0;
        try {
            vertex=compile(GL20.GL_VERTEX_SHADER,VERTEX);fragment=compile(GL20.GL_FRAGMENT_SHADER,FRAGMENT);
            result=GL20.glCreateProgram();GL20.glAttachShader(result,vertex);GL20.glAttachShader(result,fragment);GL20.glLinkProgram(result);
            if(GL20.glGetProgrami(result,GL20.GL_LINK_STATUS)==0)throw new IllegalStateException(GL20.glGetProgramInfoLog(result));
            return result;
        } catch(RuntimeException|Error failure){if(result!=0)GL20.glDeleteProgram(result);throw failure;}
        finally{if(vertex!=0)GL20.glDeleteShader(vertex);if(fragment!=0)GL20.glDeleteShader(fragment);}
    }
    static final class Glyphs implements VertexConsumer {
        private final List<float[]> vertices=new ArrayList<>();
        private float[] current;
        public VertexConsumer addVertex(float x,float y,float z){current=new float[]{x,y,0,0};vertices.add(current);return this;}
        public VertexConsumer setUv(float u,float v){current[2]=u;current[3]=v;return this;}
        public VertexConsumer setColor(int r,int g,int b,int a){return this;}
        public VertexConsumer setColor(int color){return this;}
        public VertexConsumer setLineWidth(float width){return this;}
        public VertexConsumer setUv3(float u,float v){return this;}
        public VertexConsumer setUv1(int u,int v){return this;}
        public VertexConsumer setUv2(int u,int v){return this;}
        public VertexConsumer setNormal(float x,float y,float z){return this;}
        float[] triangles(){
            if(vertices.size()%4!=0)throw new IllegalStateException("Font emitted incomplete quads");
            float[] result=new float[vertices.size()/4*24];int at=0;
            for(int base=0;base<vertices.size();base+=4)for(int corner:new int[]{0,1,2,0,2,3}){
                System.arraycopy(vertices.get(base+corner),0,result,at,4);at+=4;
            }
            return result;
        }
    }
}
