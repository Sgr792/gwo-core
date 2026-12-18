package com.sgr792.gwo.client.render.gpu;

import java.nio.ByteBuffer;
import com.sgr792.gwo.client.render.fx.WeaponHeatEffects;

/** Shared std140 material parameters for direct and submitted draws. */
public final class GltfMaterialUniformUploader {
    private GltfMaterialUniformUploader() {}

    static void upload(ByteBuffer b, GltfRenderMaterial next, float alpha, boolean optical, boolean environmentOnly) {
        BoneUniforms.material(b, next.hasNormal(), next.hasSpecular(), next.hasRoughness(),
                next.hasMetallic(), next.hasEmissive(), optical || next.opticalSurface(), environmentOnly,
                next.specularStrength(), next.roughnessValue(), next.metallicValue(),
                next.emissiveStrength() * WeaponHeatEffects.emission(next.emissive()),
                WeaponHeatEffects.redShift(next.emissive()), EmissionSweep.phaseFor(next.emissive()),
                alpha * next.alpha());
    }
}
