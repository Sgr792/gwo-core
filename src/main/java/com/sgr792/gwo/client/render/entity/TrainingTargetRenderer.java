package com.sgr792.gwo.client.render.entity;

import com.sgr792.gwo.client.render.GwoGeometryBatch;

import net.minecraft.client.renderer.rendertype.RenderTypes;

import com.mojang.blaze3d.vertex.*;
import com.mojang.math.Axis;
import com.sgr792.gwo.entity.target.*;
import com.sgr792.gwo.client.render.CompiledQuad;
import com.sgr792.gwo.client.render.QuadVertexBatch;
import net.minecraft.client.renderer.*;
import net.minecraft.client.renderer.entity.*;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;
import java.util.*;

/** Draws the bundled Bedrock cubes with two batched material passes and a single moving bone. */
public final class TrainingTargetRenderer extends EntityRenderer<TrainingTargetEntity, TrainingTargetRenderer.State> {
    private static final Identifier TEXTURE=Identifier.fromNamespaceAndPath("gwo","textures/entity/training_target/training_target.png");
    private static final Identifier EMISSIVE=Identifier.fromNamespaceAndPath("gwo","textures/entity/training_target/training_target_e.png");
    private static final Map<String,QuadVertexBatch> QUADS=compile(TrainingTargetModel.INSTANCE.cubes);
    public TrainingTargetRenderer(EntityRendererProvider.Context context) { super(context);shadowRadius=.45F; }
    public static final class State extends net.minecraft.client.renderer.entity.state.EntityRenderState {
        float yaw;
    }
    @Override public State createRenderState() { return new State(); }
    @Override public void extractRenderState(TrainingTargetEntity entity, State state, float partial) {
        super.extractRenderState(entity, state, partial);
        state.yaw = entity.getYRot();
    }
    @Override public void submit(State state, PoseStack poses, SubmitNodeCollector collector,
                                 net.minecraft.client.renderer.state.level.CameraRenderState camera) {
        try (var buffers = new GwoGeometryBatch(collector)) {
            renderModel(state.yaw, 0, poses, buffers, state.lightCoords);
        }
        super.submit(state, poses, collector, camera);
    }
    public static void renderModel(float yaw,double angle,PoseStack poses,GwoGeometryBatch buffers,int light){
        poses.pushPose();
        poses.rotate(Axis.YP.rotationDegrees(-yaw));
        renderParts(angle, TrainingTargetModel.INSTANCE.pivot, QUADS, poses, buffers, light);
        poses.popPose();
    }

    static void renderParts(double angle, Vec3 pivot, Map<String, QuadVertexBatch> parts, PoseStack poses,
                            GwoGeometryBatch buffers, int light) {
        var textures = net.minecraft.client.Minecraft.getInstance().getTextureManager();
        TrainingTargetEmissionTexture.register(textures, EMISSIVE);
        textures.getTexture(TEXTURE);
        draw(poses, buffers.getBuffer(RenderTypes.entityCutout(TEXTURE)), angle, pivot, parts, light);
        draw(poses, buffers.getBuffer(RenderTypes.eyes(EMISSIVE)), angle, pivot, parts, net.minecraft.util.LightCoordsUtil.FULL_BRIGHT);
    }

    private static void draw(PoseStack poses, VertexConsumer consumer, double angle, Vec3 pivot,
                             Map<String, QuadVertexBatch> parts, int light) {
        var writer = QuadVertexBatch.writer(consumer);
        var base = parts.get("base");
        if (base != null) {
            base.draw(writer, poses.last(), consumer, OverlayTexture.NO_OVERLAY, light);
        }
        poses.pushPose();
        poses.translate(pivot.x, pivot.y, pivot.z);
        poses.rotate(Axis.XP.rotationDegrees((float) angle));
        poses.translate(-pivot.x, -pivot.y, -pivot.z);
        parts.get("target_board").draw(writer, poses.last(), consumer, OverlayTexture.NO_OVERLAY, light);
        poses.popPose();
    }
    static Map<String,QuadVertexBatch> compile(List<TrainingTargetModel.Cube> cubes) {
        Map<String,List<CompiledQuad>> groups=new LinkedHashMap<>();
        for(var cube:cubes) {
            var b=cube.box();float x=(float)b.minX,y=(float)b.minY,z=(float)b.minZ,X=(float)b.maxX,Y=(float)b.maxY,Z=(float)b.maxZ;
            for(var face:cube.faces()) {
                float[][] points;float nx=0,ny=0,nz=0;
                switch(face.side()) {
                    case "north" -> {points=new float[][]{{X,y,z},{x,y,z},{x,Y,z},{X,Y,z}};nz=-1;}
                    case "south" -> {points=new float[][]{{x,y,Z},{X,y,Z},{X,Y,Z},{x,Y,Z}};nz=1;}
                    case "west" -> {points=new float[][]{{x,y,z},{x,y,Z},{x,Y,Z},{x,Y,z}};nx=-1;}
                    case "east" -> {points=new float[][]{{X,y,Z},{X,y,z},{X,Y,z},{X,Y,Z}};nx=1;}
                    case "up" -> {points=new float[][]{{x,Y,Z},{X,Y,Z},{X,Y,z},{x,Y,z}};ny=1;}
                    case "down" -> {points=new float[][]{{x,y,z},{X,y,z},{X,y,Z},{x,y,Z}};ny=-1;}
                    default -> throw new IllegalArgumentException(face.side());
                }
                float u=face.u(),v=face.v(),U=u+face.width(),V=v+face.height();
                float[][] uv={{u,V},{U,V},{U,v},{u,v}};float[] vertices = new float[20];
                for(int i=0;i<4;i++) {
                    var p=cube.toModel(new net.minecraft.world.phys.Vec3(points[i][0],points[i][1],points[i][2]));
                    int offset = i * 5;
                    vertices[offset] = (float)p.x;
                    vertices[offset + 1] = (float)p.y;
                    vertices[offset + 2] = (float)p.z;
                    vertices[offset + 3] = uv[i][0];
                    vertices[offset + 4] = uv[i][1];
                }
                var normal=cube.normalToModel(new net.minecraft.world.phys.Vec3(nx,ny,nz));
                nx=(float)normal.x;ny=(float)normal.y;nz=(float)normal.z;
                groups.computeIfAbsent(cube.bone(),ignored->new ArrayList<>()).add(new CompiledQuad(vertices,nx,ny,nz));
            }
        }
        Map<String,QuadVertexBatch> result = new LinkedHashMap<>();
        groups.forEach((name, faces) -> result.put(name, new QuadVertexBatch(faces)));
        return Collections.unmodifiableMap(result);
    }
}
