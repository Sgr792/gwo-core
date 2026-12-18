package com.sgr792.gwo.client.render.gpu;

import net.minecraft.resources.Identifier;

public record GltfRenderMaterial(Identifier diffuse, Identifier normal, Identifier specular,
                                 Identifier roughness, Identifier metallic, Identifier emissive,
                                 float specularStrength, float roughnessValue,
                                 float metallicValue, float emissiveStrength, float alpha,
                                 boolean depthWrite, boolean depthTest, boolean doubleSided,
                                 com.sgr792.gwo.content.AnimatedSurfaceSettings animatedSurface) {
    public GltfRenderMaterial(Identifier diffuse, Identifier normal, Identifier specular,
                              Identifier roughness, Identifier metallic, Identifier emissive,
                              float specularStrength, float roughnessValue, float metallicValue,
                              float emissiveStrength, float alpha, boolean depthWrite, boolean depthTest,
                              boolean doubleSided) {
        this(diffuse, normal, specular, roughness, metallic, emissive, specularStrength, roughnessValue,
                metallicValue, emissiveStrength, alpha, depthWrite, depthTest, doubleSided, null);
    }
    public enum AlphaMode {
        OPAQUE,
        BLEND
    }
    public GltfRenderMaterial(Identifier diffuse, Identifier normal, Identifier specular,
                              Identifier roughness, Identifier metallic, Identifier emissive,
                              float specularStrength, float roughnessValue,
                              float metallicValue, float emissiveStrength) {
        this(diffuse, normal, specular, roughness, metallic, emissive,
                specularStrength, roughnessValue, metallicValue, emissiveStrength,
                1.0F, true, true, false);
    }

    public static GltfRenderMaterial of(Identifier diffuse) {
        return new GltfRenderMaterial(diffuse, null, null, null, null, null,
                0.35F, 0.55F, 0.0F, 0.0F);
    }

    public static GltfRenderMaterial of(Identifier diffuse, Identifier normal, Identifier specular) {
        return new GltfRenderMaterial(diffuse, normal, specular, null, null, null,
                0.35F, 0.55F, 0.0F, 0.0F);
    }

    public GltfRenderMaterial withAlpha(float alpha) {
        return withTransparency(alpha, depthWrite, depthTest, doubleSided);
    }

    public GltfRenderMaterial withEmissiveStrength(float strength) {
        float safeStrength = Float.isFinite(strength) ? Math.max(0.0F, strength) : 0.0F;
        return new GltfRenderMaterial(diffuse, normal, specular, roughness, metallic, emissive,
                specularStrength, roughnessValue, metallicValue, safeStrength,
                alpha, depthWrite, depthTest, doubleSided, animatedSurface);
    }

    public GltfRenderMaterial withTransparency(float alpha, boolean depthWrite, boolean depthTest,
                                               boolean doubleSided) {
        return new GltfRenderMaterial(diffuse, normal, specular, roughness, metallic, emissive,
                specularStrength, roughnessValue, metallicValue, emissiveStrength,
                Math.clamp(alpha, 0.0F, 1.0F), depthWrite, depthTest, doubleSided, animatedSurface);
    }

    /** An explicit texture opts out of the weapon atlas; optional node PBR maps are applied separately. */
    public GltfRenderMaterial forTransparentNode(com.sgr792.gwo.content.GunDefinition.TransparentNodeSettings node) {
        GltfRenderMaterial base = node.texture() == null ? this
                : new GltfRenderMaterial(node.texture(), null, null, null, null,
                    node.emissive(), 0F, 1F, 0F, node.emissiveStrength());
        if (node.pbr() != null) {
            var p = node.pbr();
            base = new GltfRenderMaterial(base.diffuse(), p.normal(), p.specular(), p.roughness(), p.metallic(),
                    node.emissive(), p.specularStrength(), p.roughnessValue(), p.metallicValue(), node.emissiveStrength());
        }
        return base.withAnimatedSurface(node.animatedSurface())
                .withTransparency(node.alpha(), node.depthWrite(), node.depthTest(), node.doubleSided());
    }

    public GltfRenderMaterial withAnimatedSurface(com.sgr792.gwo.content.AnimatedSurfaceSettings settings) {
        return new GltfRenderMaterial(diffuse, normal, specular, roughness, metallic, emissive,
                specularStrength, roughnessValue, metallicValue, emissiveStrength,
                alpha, depthWrite, depthTest, doubleSided, settings);
    }

    public GltfRenderMaterial withOpticalSurface(float specular, float roughness) {
        return new GltfRenderMaterial(diffuse, normal, specular(), roughness(), metallic(), emissive,
                Math.clamp(specular, 0.0F, 4.0F), Math.clamp(roughness, 0.01F, 1.0F),
                0.0F, emissiveStrength, alpha, depthWrite, depthTest, true, animatedSurface);
    }

    public GltfRenderMaterial withoutReflectiveMaps() {
        if (normal == null && specular == null && roughness == null && metallic == null
                && specularStrength == 0.0F && roughnessValue == 1.0F && metallicValue == 0.0F) {
            return this;
        }
        return new GltfRenderMaterial(diffuse, null, null, null, null, emissive,
                0.0F, 1.0F, 0.0F, emissiveStrength,
                alpha, depthWrite, depthTest, doubleSided, animatedSurface);
    }

    public GltfRenderMaterial forShaderPack(boolean shaderPackInUse) {
        return shaderPackInUse ? this : withoutReflectiveMaps();
    }

    public boolean hasNormal() {
        return normal != null;
    }

    public boolean hasSpecular() {
        return specular != null;
    }

    public boolean hasRoughness() {
        return roughness != null;
    }

    public boolean hasMetallic() {
        return metallic != null;
    }

    public boolean hasEmissive() {
        return emissive != null;
    }

    /** True for materials produced by {@link #withOpticalSurface(float, float)}. */
    public boolean opticalSurface() {
        return transparent() && doubleSided && specularStrength >= 0.8F && roughnessValue <= 0.2F;
    }

    public Identifier textureOrDefault(int unit, Identifier fallback) {
        Identifier texture = switch (unit) {
            case 0 -> diffuse;
            case 1 -> normal;
            case 3 -> specular;
            case 4 -> roughness;
            case 5 -> metallic;
            case 6 -> emissive;
            default -> null;
        };
        return texture == null ? fallback : texture;
    }

    public AlphaMode alphaMode() {
        return alpha < 0.999F ? AlphaMode.BLEND : AlphaMode.OPAQUE;
    }

    public boolean transparent() {
        return alphaMode() == AlphaMode.BLEND;
    }
}
