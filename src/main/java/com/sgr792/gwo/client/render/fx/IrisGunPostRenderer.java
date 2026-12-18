package com.sgr792.gwo.client.render.fx;

import com.sgr792.gwo.client.render.IrisExtendRT;
import com.sgr792.gwo.compat.IrisCompat;
import net.minecraft.client.Minecraft;

public final class IrisGunPostRenderer {
    private IrisGunPostRenderer() {}

    public static void composite() {
        var emission = IrisExtendRT.consume();
        if (emission == null || !IrisCompat.isShaderPackInUse() || IrisCompat.isRenderingShadowPass()) return;
        PostPipeline.CONTRIBUTION.draw(Minecraft.getInstance().gameRenderer.mainRenderTarget()
                .getColorTextureView(), null, emission);
    }
}
