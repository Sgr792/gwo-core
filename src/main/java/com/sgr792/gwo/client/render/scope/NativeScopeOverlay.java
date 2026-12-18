package com.sgr792.gwo.client.render.scope;

import com.sgr792.gwo.client.MagnifiedScopeOptics;
import com.sgr792.gwo.client.render.gpu.NativeModelDraw;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import org.joml.Matrix4f;
import org.lwjgl.opengl.*;

/** Deferred lens decoration, using signed geometry directly instead of projected CPU triangles. */
final class NativeScopeOverlay {
    private static int program;
    static final String VERTEX=vertexSource();
    private static String vertexSource(){
        String source=NativeScopeMask.VERTEX.replace("void main() {","uniform vec3 UvX; uniform vec3 UvY; uniform int Mode; out vec2 texCoord;\nvoid main() {");
        int start=source.indexOf("gl_Position ="),end=source.indexOf(';',start);
        if(start<0||end<0)throw new IllegalStateException("Native scope vertex template changed");
        return source.substring(0,start)+"""
                vec4 clip = Projection * transform * vec4(Position, 1.0);
                vec2 point = clip.xy / clip.w;
                texCoord = vec2(dot(UvX,vec3(point,1.0)),dot(UvY,vec3(point,1.0)));
                if (Mode == 1) texCoord = clamp(texCoord,0.0,1.0);
                gl_Position = visible > 0.5 && abs(clip.w) >= 0.000001
                    ? vec4(point,0.0,1.0) : vec4(2.0,2.0,2.0,1.0);
                """+source.substring(end+1);
    }
    static final String FRAGMENT="""
        #version 150
        uniform sampler2D Sampler0;
        uniform int Mode;
        uniform float Alpha;
        uniform vec4 Pupil;
        uniform float Blackout;
        in vec2 texCoord;
        out vec4 color;
        void main() {
            if (Mode == 0) {
                vec2 local = (texCoord-Pupil.xy)/max(Pupil.zw,vec2(0.0001));
                float shadow=clamp(max(smoothstep(0.70,0.94,length(local)),Blackout),0.0,1.0);
                if(shadow<=0.001)discard;
                color=vec4(0.0,0.0,0.0,shadow);
            } else color=texture(Sampler0,texCoord)*vec4(1.0,1.0,1.0,Alpha);
        }
        """;
    static void render(MagnifiedScopePostRenderer.Frame frame){
        var geometry=frame.nativeClip();var pupil=frame.eyeBox()==null?null:frame.eyeBox().exitPupil();
        if(pupil!=null)draw(geometry,frame.modelView(),frame.projection(),null,0,1,new float[]{.5f,0,.5f,0,.5f,.5f},pupil,frame.eyeBox().blackoutAlpha());
        float reflection=MagnifiedScopeOptics.reflectionAlpha(frame.reflectionAlpha(),frame.opticalBlend(),frame.eyeBox(),frame.reflectionGrazingStrength());
        var a=frame.aperture();
        if(frame.reflectionTexture()!=null&&reflection>.001f){
            float ix=1/Math.max(.001f,a.radiusX()*2),iy=1/Math.max(.001f,a.radiusY()*2);
            draw(geometry,frame.modelView(),frame.projection(),frame.reflectionTexture(),1,reflection,
                    new float[]{ix,0,-(a.centerX()-a.radiusX())*ix,0,-iy,1+(a.centerY()-a.radiusY())*iy},null,0);
        }
        var states=frame.module().states();
        reticle(frame,frame.reticlePoint(),frame.reticleTexture(),frame.reticleScale(),frame.fixedScreenReticle(),frame.reticleAlpha(),frame.reticleRoll(),
                integer(states,"reticle_preview_texture_width",256),integer(states,"reticle_preview_texture_height",256),
                integer(states,"reticle_preview_u",0),integer(states,"reticle_preview_v",0),integer(states,"reticle_preview_width",256),integer(states,"reticle_preview_height",256));
        if(!frame.rangefinderText().isBlank())reticle(frame,new MagnifiedScopeOptics.Point(a.centerX()-a.radiusX()*.40f,a.centerY()+a.radiusY()*.48f),
                RangefinderReticleTexture.update(frame.rangefinderText()),.55f,false,Math.min(1,frame.reticleAlpha()),0,256,256,0,0,256,256);
        if(frame.impact()!=null)reticle(frame,frame.impact().point(),RangefinderImpactTexture.get(),1.2f,true,
                frame.impact().alpha()*Math.min(1,frame.reticleAlpha()),0,32,32,0,0,32,32);
    }
    private static int integer(java.util.Map<String,String> states,String key,int fallback){
        return com.sgr792.gwo.content.ModuleStateValues.integer(states.getOrDefault(key,Integer.toString(fallback)),key,fallback,1);
    }
    private static void reticle(MagnifiedScopePostRenderer.Frame frame,MagnifiedScopeOptics.Point point,Identifier texture,
            float scale,boolean fixed,float alpha,float rotation,int tw,int th,int cu,int cv,int cw,int ch){
        if(point==null||texture==null||alpha<=.001f)return;
        var window=Minecraft.getInstance().getWindow();float width=Math.max(1,window.getWidth()),height=Math.max(1,window.getHeight());
        float half=MagnifiedScopeOptics.reticleHalfPixels(frame.aperture(),width,height,scale,fixed,(float)window.getGuiScale());
        float cos=(float)Math.cos(rotation),sin=(float)Math.sin(rotation);
        float ux=width*cos/(4*half),uy=height*sin/(4*half),vx=width*sin/(4*half),vy=-height*cos/(4*half);
        float u0=.5f-ux*point.x()-uy*point.y(),v0=.5f-vx*point.x()-vy*point.y();
        float ua=MagnifiedScopeOptics.reticleTextureCoordinate(0,tw,cu,cw,fixed),us=MagnifiedScopeOptics.reticleTextureCoordinate(1,tw,cu,cw,fixed)-ua;
        float va=MagnifiedScopeOptics.reticleTextureCoordinate(0,th,cv,ch,fixed),vs=MagnifiedScopeOptics.reticleTextureCoordinate(1,th,cv,ch,fixed)-va;
        draw(frame.nativeClip(),frame.modelView(),frame.projection(),texture,2,alpha,new float[]{ux*us,uy*us,ua+u0*us,vx*vs,vy*vs,va+v0*vs},null,0);
    }
    static void draw(MagnifiedScopePostRenderer.Geometry geometry,Matrix4f view,Matrix4f projection,Identifier texture,
            int mode,float alpha,float[] uv,MagnifiedScopeOptics.Aperture pupil,float blackout){
        if (!(Minecraft.getInstance().gameRenderer.mainRenderTarget().getColorTextureView()
                instanceof com.mojang.renderpearl.backend.opengl.GlTextureView))
            throw new IllegalStateException("The legacy signed-overlay JNI backend requires an OpenGL context");
        if(program==0)program=createProgram();
        int oldProgram=GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM),active=GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        boolean depth=GL11.glIsEnabled(GL11.GL_DEPTH_TEST),blend=GL11.glIsEnabled(GL11.GL_BLEND),cull=GL11.glIsEnabled(GL11.GL_CULL_FACE),write=GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK);
        int sr=GL11.glGetInteger(GL14.GL_BLEND_SRC_RGB),dr=GL11.glGetInteger(GL14.GL_BLEND_DST_RGB),sa=GL11.glGetInteger(GL14.GL_BLEND_SRC_ALPHA),da=GL11.glGetInteger(GL14.GL_BLEND_DST_ALPHA);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);int oldTexture=GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        int bound=0,wrapS=0,wrapT=0;
        try {
            if(texture!=null){bound=((com.mojang.renderpearl.backend.opengl.GlTextureView) Minecraft.getInstance().getTextureManager().getTexture(texture).textureView()).glId();GL11.glBindTexture(GL11.GL_TEXTURE_2D,bound);
                wrapS=GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_WRAP_S);wrapT=GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_WRAP_T);
                if(mode==2){GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_WRAP_S,GL12.GL_CLAMP_TO_EDGE);GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_WRAP_T,GL12.GL_CLAMP_TO_EDGE);}}
            GL11.glDisable(GL11.GL_DEPTH_TEST);GL11.glDepthMask(false);GL11.glDisable(GL11.GL_CULL_FACE);GL11.glEnable(GL11.GL_BLEND);
            GL14.glBlendFuncSeparate(GL11.GL_SRC_ALPHA,GL11.GL_ONE_MINUS_SRC_ALPHA,GL11.GL_ONE,GL11.GL_ONE_MINUS_SRC_ALPHA);
            GL20.glUseProgram(program);GL20.glUniform1i(uniform("Mode"),mode);GL20.glUniform1i(uniform("Sampler0"),0);GL20.glUniform1f(uniform("Alpha"),Math.clamp(alpha,0,1));
            GL20.glUniform3f(uniform("UvX"),uv[0],uv[1],uv[2]);GL20.glUniform3f(uniform("UvY"),uv[3],uv[4],uv[5]);
            GL20.glUniformMatrix4fv(uniform("Projection"),false,projection.get(new float[16]));
            if(pupil!=null){GL20.glUniform4f(uniform("Pupil"),pupil.centerX()*.5f+.5f,pupil.centerY()*.5f+.5f,pupil.radiusX()*.5f,pupil.radiusY()*.5f);GL20.glUniform1f(uniform("Blackout"),blackout);}
            var draw=NativeModelDraw.get(geometry.nativeModel());
            draw.drawSurfaces(draw.restPose(),view,0,(bone,mesh)->com.sgr792.gwo.client.render.TransparentNodeMatcher.matchesPathSegment(mesh,geometry.nativeNode()),null);
        } finally {
            if(bound!=0&&mode==2){GL11.glBindTexture(GL11.GL_TEXTURE_2D,bound);GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_WRAP_S,wrapS);GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_WRAP_T,wrapT);}
            GL11.glBindTexture(GL11.GL_TEXTURE_2D,oldTexture);GL13.glActiveTexture(active);GL20.glUseProgram(oldProgram);
            GL14.glBlendFuncSeparate(sr,dr,sa,da);state(GL11.GL_DEPTH_TEST,depth);state(GL11.GL_BLEND,blend);state(GL11.GL_CULL_FACE,cull);GL11.glDepthMask(write);
        }
    }
    private static void state(int state,boolean enabled){if(enabled)GL11.glEnable(state);else GL11.glDisable(state);}
    private static int uniform(String name){return GL20.glGetUniformLocation(program,name);}
    static int createProgram(){
        int vertex=0,fragment=0,result=0;
        try{vertex=compile(GL20.GL_VERTEX_SHADER,VERTEX);fragment=compile(GL20.GL_FRAGMENT_SHADER,FRAGMENT);
            result=GL20.glCreateProgram();GL20.glAttachShader(result,vertex);GL20.glAttachShader(result,fragment);GL20.glLinkProgram(result);
            if(GL20.glGetProgrami(result,GL20.GL_LINK_STATUS)==0)throw new IllegalStateException(GL20.glGetProgramInfoLog(result));return result;
        }catch(RuntimeException|Error e){if(result!=0)GL20.glDeleteProgram(result);throw e;}
        finally{if(vertex!=0)GL20.glDeleteShader(vertex);if(fragment!=0)GL20.glDeleteShader(fragment);}
    }
    private static int compile(int kind,String source){int shader=GL20.glCreateShader(kind);GL20.glShaderSource(shader,source);GL20.glCompileShader(shader);
        if(GL20.glGetShaderi(shader,GL20.GL_COMPILE_STATUS)!=0)return shader;String log=GL20.glGetShaderInfoLog(shader);GL20.glDeleteShader(shader);throw new IllegalStateException(log);}
    static void clear(){if(program!=0)GL20.glDeleteProgram(program);program=0;}
}
