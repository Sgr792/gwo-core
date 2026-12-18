package com.sgr792.gwo.client.render.entity;

import com.sgr792.gwo.client.render.GwoGeometryBatch;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.sgr792.gwo.compat.IrisCompat;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

/** Independent, bounded smoke ribbons; never changes the existing luminous tracer. */
public final class SniperSmokeRibbon {

    private static final int MAX_TRAILS=8;
    private record Key(int shooter,long event) { }
    private static final Map<Key,Shot> SHOTS=new LinkedHashMap<>();
    private static final Map<Key,Pending> PENDING=new LinkedHashMap<>();
    private static ClientLevel activeLevel;
    private SniperSmokeRibbon() { }
    public static void clear() { SHOTS.clear(); PENDING.clear(); activeLevel=null; }
    private static double now(Minecraft mc) {
        return mc.level.getGameTime()+mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
    }
    public static void confirmShot(net.minecraft.world.entity.player.Player player,String identity,long event,
                                   Vec3 direction,boolean tracerVisible) {
        Minecraft mc=Minecraft.getInstance();
        if(activeLevel!=mc.level){clear();activeLevel=mc.level;}
        if(mc.level==null || direction==null || event<=0)return;
        var stack=player.getMainHandItem();
        if(!java.util.Objects.equals(identity,com.sgr792.gwo.item.GunData.identityId(stack))) {
            return;
        }
        var definition=com.sgr792.gwo.content.WeaponContentRegistry.get(com.sgr792.gwo.item.GunData.contentId(stack));
        if(definition==null || !"sniper_rifle".equals(definition.creativeCategory())) {
            return;
        }
        Key key=new Key(player.getId(),event);
        if(SHOTS.containsKey(key)||PENDING.containsKey(key))return;
        var ammo=com.sgr792.gwo.content.AmmoContentRegistry.get(com.sgr792.gwo.item.GunData.loadedAmmoType(stack));
        var profile=com.sgr792.gwo.entity.projectile.ResolvedBallisticProfile.resolve(definition,ammo,0,(name,fallback)->fallback);
        Pending pending=new Pending(player,profile,direction.normalize(),tracerVisible,
                ammo==null?.9F:ammo.tracer().sizeMultiplier(),ammo==null?0xFFFFD9A0:ammo.tracer().color(),now(mc));
        PENDING.put(key,pending);
        while(PENDING.size()>MAX_TRAILS)PENDING.remove(PENDING.keySet().iterator().next());

        resolveMuzzle(key,pending);
    }
    private static void resolveMuzzle(Key key,Pending pending) {
        Minecraft mc=Minecraft.getInstance();
        Vec3[] muzzle=pending.player==mc.player && mc.options.getCameraType().isFirstPerson()
                ? FirstPersonTracerSnapshotManager.smokeMuzzle(key.event)
                : ThirdPersonTracerPoseManager.smokeMuzzle(key.shooter,key.event);
        if(muzzle!=null && muzzle[1]!=null)captureMuzzle(key.shooter,key.event,muzzle[0],muzzle[1]);
    }
    static void captureMuzzle(int shooter,long event,Vec3 muzzle,Vec3 direction) {
        Minecraft mc=Minecraft.getInstance();
        Key key=new Key(shooter,event);
        Pending pending=PENDING.remove(key);
        if(pending==null || mc.level==null)return;
        while(SHOTS.size()>=MAX_TRAILS)SHOTS.remove(SHOTS.keySet().iterator().next());
        double started=now(mc);
        SmokeRibbonTrail trail=new SmokeRibbonTrail(muzzle,started);
        Vec3 velocity=direction.normalize().scale(pending.profile.muzzleVelocityPerTick());
        Vec3 point=muzzle;
        double time=started,total=0;
        for(int step=0;step<80 && total<120;step++) {
            double length=Math.min(velocity.length(),120-total);
            if(length<1e-6)break;
            Vec3 end=point.add(velocity.normalize().scale(length));
            var hit=mc.level.clip(new ClipContext(point,end,ClipContext.Block.COLLIDER,ClipContext.Fluid.ANY,pending.player));
            if(hit.getType()!=HitResult.Type.MISS)end=hit.getLocation();
            double traveled=point.distanceTo(end);
            time+=traveled/Math.max(1e-6,velocity.length());
            trail.append(end,time);total+=traveled;point=end;
            if(hit.getType()!=HitResult.Type.MISS)break;
            velocity=pending.profile.velocityAfterTick(velocity,false);
        }
        SHOTS.put(key,new Shot(trail,event,started,pending));

    }
    static void markTracerRendered(int shooter,long event) {
        Shot shot=SHOTS.get(new Key(shooter,event));
        if(shot!=null)shot.realTracerSeen=true;
    }
    private record Pending(net.minecraft.world.entity.player.Player player,
            com.sgr792.gwo.entity.projectile.ResolvedBallisticProfile profile,Vec3 direction,
            boolean tracerVisible,float size,int color,double created) { }

    public static void render(RenderLevelStageEvent event) {
        if(!(event instanceof RenderLevelStageEvent.AfterLevel) || IrisCompat.isRenderingShadowPass())return;
        Minecraft mc=Minecraft.getInstance();
        if(mc.level!=activeLevel){clear();activeLevel=mc.level;}
        if(mc.level==null)return;
        // Pose capture can arrive a frame after confirmation. Bound stale pending events.
        // Resolve both arrival orders, including a pose already cached before confirmation.
        for(var entry:new java.util.ArrayList<>(PENDING.entrySet())) {
            if(now(mc)-entry.getValue().created>20) {

                PENDING.remove(entry.getKey());
            } else resolveMuzzle(entry.getKey(),entry.getValue());
        }
        if(SHOTS.isEmpty())return;
        double now=now(mc);
        SHOTS.values().removeIf(shot->shot.trail.expired(now));
        boolean smokeEnabled=mc.options.particles().get()!=ParticleStatus.MINIMAL;
        Vec3 camera=event.getLevelRenderState().cameraRenderState.pos;
        SmokeWorldRenderState.submit(buffers -> {
            PoseStack poses=new PoseStack();
            poses.mulPose(event.getModelViewMatrix()); poses.translate(-camera.x,-camera.y,-camera.z);
            VertexConsumer consumer=null;
            int total=0;
            for(Shot shot:SHOTS.values()) {
                if(consumer!=null){buffers.endBatch(Material.VALUE);consumer=null;}
                renderMissingTracer(shot,now,camera,poses,buffers);
                if(!smokeEnabled)continue;
                shot.trail.prune(now);
                var nodes=shot.trail.nodes;
                if(nodes.size()<2)continue;
                double first=nodes.getFirst().distance(),last=shot.trail.head().distance();
                if(!shot.loggedRender && now-shot.started>=1) {
                    float maxAlpha=0;
                    for(var node:nodes)maxAlpha=Math.max(maxAlpha,opacity(node,first,last,now,camera));

                    shot.loggedRender=true;
                }
                int stride=mc.options.particles().get()==ParticleStatus.DECREASED
                        || nodes.getFirst().position().distanceToSqr(camera)>48*48?2:1;
                if(now>=shot.nextLightUpdate) {
                    shot.light=net.minecraft.util.LightCoordsUtil.getLightCoords(mc.level,BlockPos.containing(nodes.get(nodes.size()/2).position()));
                    shot.nextLightUpdate=now+5;
                }
                for(int i=0;i<nodes.size();i+=stride) {
                    var a=nodes.get(i);
                    var b=i+stride<nodes.size()?nodes.get(i+stride):shot.trail.head();
                    if(b.distance()-a.distance()<1e-6)continue;
                    Vec3 midpoint=a.position().add(b.position()).scale(.5);
                    if(midpoint.distanceToSqr(camera)>96*96)continue;
                    if(consumer==null)consumer=buffers.getBuffer(Material.VALUE);
                    emit(a,b,first,last,now,shot.seed,camera,shot.light,consumer,poses.last());
                    if(++total>=640)break;
                }
                if(total>=640)break;
            }
            if(consumer!=null)buffers.endBatch(Material.VALUE);
        });
    }

    private static Vec3 drift(SmokeRibbonTrail.Node n,double now,double seed) {
        double age=Math.max(0,Math.min(1,(now-n.born())/SmokeRibbonTrail.LIFETIME));
        double amplitude=.035*age*age;
        return n.position().add(Math.sin(n.distance()*.7+seed)*amplitude,.02*age,
                Math.cos(n.distance()*.53+seed)*amplitude);
    }
    private static float opacity(SmokeRibbonTrail.Node n,double first,double last,double now,Vec3 camera) {
        double ends=Math.min(1,Math.min((n.distance()-first)/1.5,(last-n.distance())/1.5));
        double distance=n.position().distanceTo(camera);
        double near=Math.max(0,Math.min(1,(distance-2)/4));
        double far=Math.max(0,Math.min(1,(96-distance)/24));
        return SmokeRibbonTrail.alpha(now-n.born())*(float)(Math.max(0,ends)*near*far);
    }
    private static void emit(SmokeRibbonTrail.Node a,SmokeRibbonTrail.Node b,double first,double last,
                             double now,double seed,Vec3 camera,int light,VertexConsumer sink,PoseStack.Pose pose) {
        Vec3 ap=drift(a,now,seed),bp=drift(b,now,seed);
        Vec3 cross=bp.subtract(ap).cross(ap.add(bp).scale(.5).subtract(camera));
        if(cross.lengthSqr()<1e-12)return;
        Vec3 side=cross.normalize();
        double focal=Math.max(1,Math.abs(Minecraft.getInstance().gameRenderer.gameRenderState().levelRenderState.cameraRenderState.projectionMatrix.m11())
                *Minecraft.getInstance().gameRenderer.mainRenderTarget().height*.5);
        double aWidth=Math.min(.28,Math.max(SmokeRibbonTrail.width(now-a.born()),ap.distanceTo(camera)/focal*2.2));
        double bWidth=Math.min(.28,Math.max(SmokeRibbonTrail.width(now-b.born()),bp.distanceTo(camera)/focal*2.2));
        Vec3 aw=side.scale(aWidth*.5),bw=side.scale(bWidth*.5);
        float aa=opacity(a,first,last,now,camera),ba=opacity(b,first,last,now,camera);
        float u=(float)(a.distance()/4+seed),v=(float)(b.distance()/4+seed);
        vertex(sink,pose,ap.subtract(aw),u,0,aa,light);
        vertex(sink,pose,ap.add(aw),u,1,aa,light);
        vertex(sink,pose,bp.add(bw),v,1,ba,light);
        vertex(sink,pose,bp.subtract(bw),v,0,ba,light);
    }
    private static void vertex(VertexConsumer sink,PoseStack.Pose pose,Vec3 p,float u,float v,float alpha,int light) {
        // Shade the grey smoke once on the CPU; don't route it through Iris entity materials.
        int brightness=Math.max((light>>4)&15,(light>>20)&15);
        float shade=.25F+.75F*brightness/15F;
        sink.addVertex(pose,(float)p.x,(float)p.y,(float)p.z)
                .setColor(.83F*shade,.85F*shade,.87F*shade,alpha).setUv(u,v).setLight(light);
    }
    private static void renderMissingTracer(Shot shot,double now,Vec3 camera,PoseStack poses,
                                           GwoGeometryBatch buffers) {
        boolean local=shot.pending.player==Minecraft.getInstance().player;
        if(shot.realTracerSeen || !shot.pending.tracerVisible || now-shot.started>1.2
                || (local && !com.sgr792.gwo.config.GwoClientConfig.FIRST_PERSON_BULLET_TRACER.get()))return;
        var nodes=shot.trail.nodes;
        if(nodes.size()<2)return;
        Vec3 head=shot.trail.sample(now);
        Vec3 origin=nodes.getFirst().position();
        Vec3 delta=head.subtract(origin);double distance=delta.length();
        if(distance<.1)return;
        float yaw=(float)Math.toDegrees(Math.atan2(delta.x,delta.z));
        float pitch=(float)Math.toDegrees(Math.atan2(delta.y,Math.hypot(delta.x,delta.z)));
        poses.pushPose();poses.translate(head.x,head.y,head.z);
        TracerRenderHelper.applyTracerRotation(poses,yaw,pitch);
        var type=TracerRenderHelper.tracerRenderType();
        TracerRenderHelper.renderTracerModelWithLength(poses,buffers.getBuffer(type),Math.min(6,distance),
                head.distanceTo(camera),shot.pending.size,shot.pending.color);
        buffers.endBatch(type);poses.popPose();
    }
    private static final class Shot {
        final SmokeRibbonTrail trail; final double seed,started; final Pending pending;
        boolean realTracerSeen,loggedRender;int light;double nextLightUpdate;
        Shot(SmokeRibbonTrail trail,long id,double started,Pending pending) {
            this.trail=trail;this.started=started;this.pending=pending;
            seed=(Math.floorMod(id,997)/997.0)*6.283185;
        }
    }
    private static final class Material {
        static final RenderType VALUE = com.sgr792.gwo.client.render.GwoRenderTypes.getMuzzleSmoke(
                Identifier.fromNamespaceAndPath("gwo", "textures/effects/sniper_smoke.png"));
    }
}
