package com.sgr792.gwo.client.render.fx;

import net.minecraft.client.Minecraft;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

/** Small light-space depth maps traced against block shapes, independent of the screen frustum. */
final class FlashlightBlockShadows {
    static final int SIZE = 17;
    record MapData(Vec3 origin, Vector3f forward, Vector3f right, Vector3f up,
                   float tangent, float range, float[] depth, long tick) {}
    private static final FlashlightShadowCache<MapData> CACHE = new FlashlightShadowCache<>();
    private static long diagnosticTime;
    private FlashlightBlockShadows() {}
    static void clear() { CACHE.clear(); }
    static void beginFrame() { CACHE.beginFrame(); }
    static MapData[] prepare(FlashlightLightBudget lights, int count) {
        boolean diagnostics=com.sgr792.gwo.config.GwoClientConfig.FLASHLIGHT_DIAGNOSTICS.get();
        long start=diagnostics?System.nanoTime():0;
        int traced=0;
        var mc = Minecraft.getInstance();
        MapData[] result = new MapData[count];
        if (mc.level == null || mc.player == null) return result;
        var camera = mc.gameRenderer.mainCamera();
        long tick = mc.level.getGameTime();
        for (int i=0;i<count;i++) {
            var light=lights.get(i);
            Vector3f offset=new Vector3f(light.position()).rotate(camera.rotation());
            Vec3 origin=camera.position().add(offset.x,offset.y,offset.z);
            Vector3f forward=new Vector3f(light.direction()).rotate(camera.rotation()).normalize();
            var cached=CACHE.get(light.key());
            // Stable lights reuse the tick's grid; moving/turning emitters refresh before drawing.
            float tangent=(float)Math.tan(Math.toRadians(light.outer()+2f));
            if(cached==null || cached.tick()!=tick
                    || FlashlightShadowGrid.poseChanged(cached.origin().distanceToSqr(origin),cached.forward(),forward)
                    || cached.range()!=light.range() || Math.abs(cached.tangent()-tangent)>.0001f) {
                Vector3f right=new Vector3f(forward).cross(Math.abs(forward.y)>.99f?new Vector3f(1,0,0):new Vector3f(0,1,0)).normalize();
                Vector3f up=new Vector3f(right).cross(forward).normalize();
                traced++;
                float[] depth=FlashlightShadowGrid.trace(SIZE,forward,right,up,tangent,light.range(),direction -> {
                    Vec3 end=origin.add(direction.x*light.range(),direction.y*light.range(),direction.z*light.range());
                    var hit=mc.level.clip(new ClipContext(origin,end,ClipContext.Block.VISUAL,ClipContext.Fluid.NONE,mc.player));
                    return hit.getType()==HitResult.Type.MISS?light.range():(float)hit.getLocation().distanceTo(origin);
                });
                cached=new MapData(origin,forward,right,up,tangent,light.range(),depth,tick);
                CACHE.put(light.key(),cached);
            }
            result[i]=cached;
        }
        if(diagnostics && traced>0 && System.nanoTime()-diagnosticTime>5_000_000_000L) {
            diagnosticTime=System.nanoTime();
            org.slf4j.LoggerFactory.getLogger(FlashlightBlockShadows.class).info(
                    "GWO flashlight block trace: {} lights, {} rays, {} ms",traced,traced*SIZE*SIZE,(diagnosticTime-start)/1_000_000.0);
        }
        return result;
    }
}
