package com.sgr792.gwo.client.render.fx.muzzleFlash;

import com.mojang.blaze3d.vertex.PoseStack;
import com.sgr792.gwo.client.render.GwoRenderTypes;
import com.sgr792.gwo.compat.IrisCompat;
import com.sgr792.gwo.content.GunDefinition;
import java.util.List;
import net.minecraft.util.LightCoordsUtil;
import com.sgr792.gwo.client.render.GwoGeometryBatch;

public final class MuzzleFlashRenderer {
    public static final MuzzleFlashRenderer COMMON = new MuzzleFlashRenderer(
            new MuzzleEntry("default", "tag_flash", 1.0F, CommonMuzzleFlashes.COMMON));
    private final List<MuzzleEntry> entries;

    public MuzzleFlashRenderer(MuzzleEntry... entries) {
        this.entries = List.of(entries);
    }

    public static void prepareRenderTypes(GunDefinition.MuzzleVisualSettings visual) {
        if (visual.flameLayers().isEmpty()) {
            if (visual.flameFrontTexture() != null) GwoRenderTypes.getMuzzleFlashAdditive(visual.flameFrontTexture());
            if (visual.flameSideTexture() != null) GwoRenderTypes.getMuzzleFlashAdditive(visual.flameSideTexture());
        } else {
            for (var layer : visual.flameLayers()) {
                if (layer.texture() != null && layer.type() != GunDefinition.MuzzleFlashLayerType.SPARKS
                        && layer.type() != GunDefinition.MuzzleFlashLayerType.ENERGY_PULSE) {
                    GwoRenderTypes.getMuzzleFlashAdditive(layer.texture());
                }
            }
        }
        if (visual.smokePuffTexture() != null) GwoRenderTypes.getMuzzleSmoke(visual.smokePuffTexture());
    }

    public void render(PoseStack.Pose muzzlePose, GwoGeometryBatch bufferSource, long startTime,
                       boolean firstPerson, float scale, float smokeScale) {
        render(muzzlePose, bufferSource, startTime, firstPerson, scale, 1.0F, smokeScale, 0.9F, 1.0F);
    }

    public void render(PoseStack.Pose muzzlePose, GwoGeometryBatch bufferSource, long startTime,
                       boolean firstPerson, float scale, float flameScale, float smokeScale,
                       float flameAlpha, float smokeAlpha) {
        if (IrisCompat.isRenderingShadowPass() || muzzlePose == null) return;
        for (MuzzleEntry entry : entries) {
            if (!entry.enabled || !entry.muzzleFlash().shouldRender(startTime, firstPerson)) continue;
            entry.muzzleFlash().render(muzzlePose, bufferSource, entry.scale() * scale, flameScale, smokeScale,
                    flameAlpha, smokeAlpha, startTime, firstPerson, LightCoordsUtil.FULL_BRIGHT);
        }
    }

    public void render(PoseStack.Pose muzzlePose, GwoGeometryBatch bufferSource, long startTime,
                       boolean firstPerson, GunDefinition.MuzzleEffectSettings settings,
                       float flameAlpha, float smokeAlpha) {
        if (IrisCompat.isRenderingShadowPass() || muzzlePose == null) return;
        if (settings != null && settings.visual().hasSequencedFlame()) {
            SequencedMuzzleEffectRenderer.renderFlame(muzzlePose, bufferSource, settings,
                    startTime, firstPerson, flameAlpha);
            for (MuzzleEntry entry : entries) {
                if (entry.enabled) entry.muzzleFlash().renderSmoke(muzzlePose, bufferSource,
                        settings.smokeScale(), smokeAlpha, startTime, firstPerson, LightCoordsUtil.FULL_BRIGHT);
            }
            return;
        }
        render(muzzlePose, bufferSource, startTime, firstPerson,
                settings == null ? 2.0F : settings.scale(),
                settings == null ? 1.0F : settings.flameScale(),
                settings == null ? 1.0F : settings.smokeScale(),
                flameAlpha, smokeAlpha);
    }
}
