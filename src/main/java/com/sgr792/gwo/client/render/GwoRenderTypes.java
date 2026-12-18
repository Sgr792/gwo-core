package com.sgr792.gwo.client.render;
import net.minecraft.client.renderer.RenderPassLayouts;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.resources.Identifier;
import net.neoforged.neoforge.client.event.RegisterRenderPipelinesEvent;

/** Each variation owns immutable draw state. No global GL state is changed during submission. */
public final class GwoRenderTypes {
    private GwoRenderTypes() {}

    public static void register(RegisterRenderPipelinesEvent event) {
        for (EffectPass pass : EffectPass.values()) {
            event.registerStaticPipeline(pass.pipeline, RenderPassLayouts.COLOR_DEPTH);
        }
    }

    public static final RenderType WEAPON_HEAT_SMOKE = EffectPass.HEAT.material.apply(
            Identifier.fromNamespaceAndPath("gwo", "textures/effects/heat_smoke.png"));
    public static final RenderType ENERGY_PULSE = EffectPass.PULSE.material.apply(EffectPass.PULSE.pipeline.getLocation());

    public static RenderType getWorkbenchEmissiveMask(Identifier texture) {
        return RenderTypes.eyes(texture);
    }

    public static RenderType getMuzzleFlash(Identifier texture) {
        return EffectPass.FLASH.material.apply(texture);
    }

    public static RenderType getMuzzleSmoke(Identifier texture) {
        return EffectPass.SMOKE.material.apply(texture);
    }

    public static RenderType getMuzzleFlashAdditive(Identifier texture) {
        return EffectPass.FLASH_ADD.material.apply(texture);
    }

    private static RenderType laser(Identifier texture, EffectPass regular, EffectPass capture) {
        return (com.sgr792.gwo.client.render.fx.IrisLaserLayer.capturing() ? capture : regular).material.apply(texture);
    }

    public static RenderType getLaser(Identifier texture) {
        if (com.sgr792.gwo.client.render.scope.ScopeStencilRenderer.mode() < 0)
            return laser(texture, EffectPass.CLIPPED_BEAM, EffectPass.CLIPPED_CAPTURE_BEAM);
        return laser(texture, EffectPass.BEAM, EffectPass.CAPTURE_BEAM);
    }

    public static RenderType getLaserCap(Identifier texture) {
        if (com.sgr792.gwo.client.render.scope.ScopeStencilRenderer.mode() < 0)
            return laser(texture, EffectPass.CLIPPED_CAP, EffectPass.CLIPPED_CAPTURE_CAP);
        return laser(texture, EffectPass.CAP, EffectPass.CAPTURE_CAP);
    }

    public static RenderType getScopeLaserOverlay(Identifier texture) {
        return laser(texture, EffectPass.OVERLAY, EffectPass.CAPTURE_OVERLAY);
    }

    public static RenderType getScopeLaserCapOverlay(Identifier texture) {
        return laser(texture, EffectPass.OVERLAY_CAP, EffectPass.CAPTURE_OVERLAY_CAP);
    }

    public static RenderType thermal(Identifier skin) {
        return EffectPass.THERMAL.material.apply(skin);
    }

    public static RenderType getBulletDecal(Identifier texture) {
        return EffectPass.DECAL.material.apply(texture);
    }
}
