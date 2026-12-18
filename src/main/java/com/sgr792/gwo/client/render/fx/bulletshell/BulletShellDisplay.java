package com.sgr792.gwo.client.render.fx.bulletshell;

import com.sgr792.gwo.content.GunDefinition;
import com.sgr792.gwo.content.AmmoDefinition;
import com.sgr792.gwo.client.render.gpu.GltfRenderMaterial;
import net.minecraft.resources.Identifier;
import org.joml.Vector3f;

public final class BulletShellDisplay {
    public final String bindBoneName;
    public final Identifier modelId;
    public final Identifier texture;
    public final Identifier normal;
    public final Identifier specular;
    public final Identifier roughness;
    public final Identifier metallic;
    public final Identifier emissive;
    public final float specularStrength;
    public final float roughnessValue;
    public final float metallicValue;
    public final float emissiveStrength;
    public final float scale;
    public final float front;
    public final float up;
    public final Vector3f localVelocity;
    public final float upRandomDeg;
    public final float frontRandomDeg;
    public final float velocity;
    public final float velocityRandom;
    public final float rotatePitchRandomOffset;
    public final float rotateYawRandomOffset;
    public final float rotateYawSpeed;
    public final float rotateYawSpeedRandom;
    public final float rotatePitchSpeed;
    public final float rotatePitchSpeedRandom;
    public final int lifeTime;
    public final float drop;
    private final GltfRenderMaterial material;

    private BulletShellDisplay(String bindBoneName, Identifier modelId, Identifier texture,
                               Identifier normal, Identifier specular,
                               Identifier roughness, Identifier metallic, Identifier emissive,
                               float specularStrength, float roughnessValue,
                               float metallicValue, float emissiveStrength,
                               float scale,
                               float front, float up, Vector3f localVelocity,
                               float upRandomDeg, float frontRandomDeg,
                               float velocity, float velocityRandom,
                               float rotatePitchRandomOffset, float rotateYawRandomOffset,
                               float rotateYawSpeed, float rotateYawSpeedRandom,
                               float rotatePitchSpeed, float rotatePitchSpeedRandom,
                               int lifeTime, float drop) {
        this.bindBoneName = bindBoneName;
        this.modelId = modelId;
        this.texture = texture;
        this.normal = normal;
        this.specular = specular;
        this.roughness = roughness;
        this.metallic = metallic;
        this.emissive = emissive;
        this.specularStrength = specularStrength;
        this.roughnessValue = roughnessValue;
        this.metallicValue = metallicValue;
        this.emissiveStrength = emissiveStrength;
        this.scale = scale;
        this.front = front;
        this.up = up;
        this.localVelocity = new Vector3f(localVelocity);
        this.upRandomDeg = upRandomDeg;
        this.frontRandomDeg = frontRandomDeg;
        this.velocity = velocity;
        this.velocityRandom = velocityRandom;
        this.rotatePitchRandomOffset = (float) Math.toRadians(rotatePitchRandomOffset);
        this.rotateYawRandomOffset = (float) Math.toRadians(rotateYawRandomOffset);
        this.rotateYawSpeed = (float) Math.toRadians(rotateYawSpeed);
        this.rotateYawSpeedRandom = rotateYawSpeedRandom;
        this.rotatePitchSpeed = (float) Math.toRadians(rotatePitchSpeed);
        this.rotatePitchSpeedRandom = rotatePitchSpeedRandom;
        this.lifeTime = lifeTime;
        this.drop = drop;
        this.material = new GltfRenderMaterial(texture, normal, specular, roughness, metallic, emissive,
                specularStrength, roughnessValue, metallicValue, emissiveStrength);
    }

    /** Resolves shell motion from the gun and shell appearance only from the fired ammunition. */
    public static BulletShellDisplay from(GunDefinition definition, AmmoDefinition ammunition) {
        GunDefinition.ShellEffectSettings settings = definition == null ? null : definition.shellEffect();
        AmmoDefinition.ModelSettings casing = ammunition == null || ammunition.models() == null
                ? null : ammunition.models().casing();
        String bindBone = settings != null && settings.anchorBone() != null
                ? settings.anchorBone()
                : definition == null ? "tag_brass" : definition.skeleton().brassBone();
        return from(settings, casing, bindBone);
    }

    public static BulletShellDisplay link(GunDefinition definition) {
        var link = definition == null ? null : definition.linkEffect();
        return link == null ? null : from(link.motion(), link.appearance(), link.motion().anchorBone());
    }

    private static BulletShellDisplay from(GunDefinition.ShellEffectSettings settings,
                                           AmmoDefinition.ModelSettings casing, String bindBone) {
        boolean useAmmoAppearance = casing != null && casing.renderable();
        return new BulletShellDisplay(
                bindBone,
                useAmmoAppearance ? casing.model() : null,
                useAmmoAppearance ? casing.texture() : null,
                useAmmoAppearance ? casing.normal() : null,
                useAmmoAppearance ? casing.specular() : null,
                useAmmoAppearance ? casing.roughness() : null,
                useAmmoAppearance ? casing.metallic() : null,
                useAmmoAppearance ? casing.emissive() : null,
                useAmmoAppearance ? casing.specularStrength() : 0.35F,
                useAmmoAppearance ? casing.roughnessValue() : 0.45F,
                useAmmoAppearance ? casing.metallicValue() : 0.8F,
                useAmmoAppearance ? casing.emissiveStrength() : 0.0F,
                useAmmoAppearance ? casing.scale() : 1.0F,
                settings == null ? 15.0F : settings.front(),
                settings == null ? 25.0F : settings.up(),
                settings == null ? new Vector3f(1.0F, 0.0F, 0.0F) : vector(settings.velocity()),
                settings == null ? 20.0F : settings.upRandomDeg(),
                settings == null ? 5.0F : settings.frontRandomDeg(),
                settings == null ? 6.0F : settings.shellVelocity(),
                settings == null ? 0.2F : settings.velocityRandom(),
                settings == null ? 10.0F : settings.rotatePitchRandomOffset(),
                settings == null ? 90.0F : settings.rotateYawRandomOffset(),
                settings == null ? 3600.0F : settings.rotateYawSpeed(),
                settings == null ? 0.25F : settings.rotateYawSpeedRandom(),
                settings == null ? 360.0F : settings.rotatePitchSpeed(),
                settings == null ? 0.8F : settings.rotatePitchSpeedRandom(),
                Math.max(1, Math.round((settings == null ? 0.5F : settings.lifeSeconds()) * 1000.0F)),
                settings == null ? 18.0F : settings.gravity());
    }

    public GltfRenderMaterial material() {
        return material;
    }

    private static Vector3f vector(float[] value) {
        if (value == null || value.length < 3) {
            return new Vector3f(1.0F, 0.0F, 0.0F);
        }
        return new Vector3f(value[0], value[1], value[2]);
    }
}
