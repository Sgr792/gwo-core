package com.sgr792.gwo.client.render.entity;

import com.sgr792.gwo.client.render.GwoEffectBatch;
import com.sgr792.gwo.client.render.GwoGeometryBatch;
import com.sgr792.gwo.client.render.fx.IrisLaserLayer;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;

/** AfterLevel still has world depth. Capture before the hand pass clears it. */
final class SmokeWorldRenderState {
    static void submit(Consumer<GwoGeometryBatch> emit) {
        var target = Minecraft.getInstance().gameRenderer.mainRenderTarget();
        try (var layer = IrisLaserLayer.begin()) {
            GwoEffectBatch.render("GWO world smoke", null,
                    layer == null ? target.getColorTextureView() : layer.color(), target.getDepthTextureView(), emit);
        }
    }
}
