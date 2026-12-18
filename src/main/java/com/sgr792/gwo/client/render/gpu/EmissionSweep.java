package com.sgr792.gwo.client.render.gpu;

import com.sgr792.gwo.client.render.context.GunRenderContext;
import net.minecraft.resources.Identifier;

/** Render-thread scoped; samples the current animation rather than a separate wall clock. */
public final class EmissionSweep {
    private static Identifier texture;
    private static float phase = -1F;
    private EmissionSweep() {}
    public static Scope begin(GunRenderContext context) {
        Identifier previousTexture=texture; float previousPhase=phase;
        texture=null; phase=-1F;
        if(context != null && context.firstPerson() && context.definition().energyEffects().inspectSweep()
                && context.pose()!=null && context.animationSet()!=null) {
            var definition=context.definition();
            var channel=definition.animationController().channels().get("inspect");
            if(channel!=null) {
                var clip=context.animationSet().clip(definition.animationClip(channel.clip()));
                phase=phaseAt(context.pose().sampleTime(clip));
                texture=definition.gltfEmissiveTexture();
            }
        }
        return () -> {texture=previousTexture;phase=previousPhase;};
    }
    public interface Scope extends AutoCloseable { @Override void close(); }
    public static float phaseAt(float seconds) {
        // Sweep once during the two mechanism movements in Fate's 30-FPS inspect.
        float start=11F/30F,end=67F/30F;
        return Float.isFinite(seconds) && seconds>=start && seconds<=end ? (seconds-start)/(end-start) : -1F;
    }
    public static float phaseFor(Identifier emissive) {
        return texture!=null && texture.equals(emissive) ? phase : -1F;
    }
}
