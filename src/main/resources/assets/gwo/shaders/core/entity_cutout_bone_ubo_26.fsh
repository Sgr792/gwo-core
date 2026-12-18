#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:light.glsl>
#include <minecraft:fog.glsl>
#include <minecraft:dynamictransforms.glsl>
#include <gwo:animated_surface_26.glsl>

uniform sampler2D Sampler0;
uniform sampler2D GwoLens;
uniform sampler2D Sampler1;
uniform sampler2D Sampler3;
uniform sampler2D Sampler4;
uniform sampler2D Sampler5;
uniform sampler2D Sampler6;

layout(std140) uniform GwoMaterial {
    int GwoHasNormalMap;
    int GwoHasSpecularMap;
    int GwoHasRoughnessMap;
    int GwoHasMetallicMap;
    int GwoHasEmissiveMap;
    int GwoOpticalSurface;
    int GwoEnvironmentLightOnly;
    float GwoSpecularStrength;
    float GwoRoughnessValue;
    float GwoMetallicValue;
    float GwoEmissiveStrength;
    float GwoHeatRedShift;
    float GwoEmissionSweep;
    float GwoAlpha;
    int GwoClip;
};

layout(location = 0) in vec2 vertexDistance;
layout(location = 1) in vec4 vertexColor;
layout(location = 2) in vec4 lightMapColor;
layout(location = 3) in vec2 texCoord0;
layout(location = 4) in vec3 fragPosition;
layout(location = 5) in vec3 surfaceNormal;
layout(location = 6) in vec3 muzzleLightContribution;

layout(location = 0) out vec4 fragColor;
#ifdef GWO_EMISSION_TARGET
layout(location = 1) out vec4 GwoContribution;
#endif

const float PI = 3.14159265359;

vec3 gwo_perturb_normal(vec3 normal, vec3 position, vec2 uv) {
    vec3 tangentNormal = texture(Sampler1, uv).xyz * 2.0 - 1.0;
    vec3 q1 = dFdx(position);
    vec3 q2 = dFdy(position);
    vec2 st1 = dFdx(uv);
    vec2 st2 = dFdy(uv);
    vec3 n = normalize(normal);
    vec3 t = normalize(q1 * st2.t - q2 * st1.t);
    vec3 b = normalize(-q1 * st2.s + q2 * st1.s);
    mat3 tbn = mat3(t, b, n);
    return normalize(tbn * tangentNormal);
}

float gwo_distribution_ggx(vec3 normal, vec3 halfDir, float roughness) {
    float a = roughness * roughness;
    float a2 = a * a;
    float nDotH = max(dot(normal, halfDir), 0.0);
    float nDotH2 = nDotH * nDotH;
    float denom = nDotH2 * (a2 - 1.0) + 1.0;
    return a2 / max(PI * denom * denom, 0.0001);
}

float gwo_geometry_schlick_ggx(float nDotV, float roughness) {
    float r = roughness + 1.0;
    float k = (r * r) / 8.0;
    return nDotV / max(nDotV * (1.0 - k) + k, 0.0001);
}

float gwo_geometry_smith(vec3 normal, vec3 viewDir, vec3 lightDir, float roughness) {
    float nDotV = max(dot(normal, viewDir), 0.0);
    float nDotL = max(dot(normal, lightDir), 0.0);
    return gwo_geometry_schlick_ggx(nDotV, roughness)
            * gwo_geometry_schlick_ggx(nDotL, roughness);
}

vec3 gwo_fresnel_schlick(float cosTheta, vec3 f0) {
    return f0 + (1.0 - f0) * pow(1.0 - cosTheta, 5.0);
}

void main() {
    if (GwoClip != 0) {
        bool inside = texelFetch(GwoLens, ivec2(gl_FragCoord.xy), 0).r > 0.5;
        if (inside != (GwoClip > 0)) discard;
    }
#ifdef GWO_EMISSION_TARGET
    vec3 extraLight = muzzleLightContribution;
#endif
    vec4 color = texture(Sampler0, texCoord0);
    // Blended screens retain authored low-alpha details; opaque cutouts keep their cutoff.
    float alphaCutoff = GwoAlpha < 0.999 ? 0.001 : 0.05;
    if (color.a < alphaCutoff) {
        discard;
    }
    vec3 normal = normalize(surfaceNormal);
    if (GwoHasNormalMap != 0) {
        normal = gwo_perturb_normal(normal, fragPosition, texCoord0);
    }
    vec3 albedo = color.rgb * vertexColor.rgb * ColorModulator.rgb;
    float alpha = color.a * vertexColor.a * ColorModulator.a * GwoAlpha;
    float roughness = clamp(GwoRoughnessValue, 0.02, 1.0);
    float metallic = clamp(GwoMetallicValue, 0.0, 1.0);
    if (GwoHasRoughnessMap != 0) {
        roughness = clamp(texture(Sampler4, texCoord0).r, 0.02, 1.0);
    }
    if (GwoHasMetallicMap != 0) {
        metallic = clamp(texture(Sampler5, texCoord0).r, 0.0, 1.0);
    }

    if (GwoEnvironmentLightOnly != 0) {
        // Detached cases follow environmental lighting without the additional directional
        // normal shading. This is not full-bright: dark environments still darken the case.
        color = vec4(albedo, alpha) * lightMapColor;
    } else if (GwoOpticalSurface != 0) {
        // Physical glass is not a diffuse surface. In the vanilla route its PBR sidecars are
        // deliberately absent, and some weapon atlases store lens texels almost black. Multiplying
        // those texels by the light map again made correctly submitted glass indistinguishable
        // from the scene behind it. Preserve a minimum transmitted tint and a restrained rim.
        vec3 viewDir = normalize(-fragPosition);
        float fresnel = pow(1.0 - clamp(abs(dot(normal, viewDir)), 0.0, 1.0), 5.0);
        float illumination = clamp(max(max(lightMapColor.r, lightMapColor.g), lightMapColor.b), 0.35, 1.0);
        vec3 transmitted = albedo * illumination;
        vec3 glassTint = vec3(0.030, 0.050, 0.065) * (0.55 + 0.45 * fresnel);
        color = vec4(transmitted + glassTint, alpha);
    } else {
        vec4 diffuseLight = minecraft_mix_light(Light0_Direction, Light1_Direction, normal, vec4(1.0));
        color = vec4(albedo, alpha) * diffuseLight;
        color *= lightMapColor;
    }

    if (GwoHasSpecularMap != 0) {
        float specMask = texture(Sampler3, texCoord0).r;
        vec3 viewDir = normalize(-fragPosition);
        vec3 lightDir = normalize(Light0_Direction + Light1_Direction + vec3(0.0, 0.0001, 0.0));
        vec3 halfDir = normalize(lightDir + viewDir);
        vec3 f0 = mix(vec3(0.04), albedo, metallic);
        vec3 fresnel = gwo_fresnel_schlick(max(dot(halfDir, viewDir), 0.0), f0);
        float distribution = gwo_distribution_ggx(normal, halfDir, roughness);
        float geometry = gwo_geometry_smith(normal, viewDir, lightDir, roughness);
        float nDotV = max(dot(normal, viewDir), 0.0);
        float nDotL = max(dot(normal, lightDir), 0.0);
        vec3 specular = distribution * geometry * fresnel
                / max(4.0 * nDotV * nDotL, 0.0001);
        color.rgb += specular * specMask * GwoSpecularStrength * max(nDotL, 0.15);
    }
    if (GwoHasEmissiveMap != 0 || GwoEmissiveStrength > 0.0) {
        vec4 emissiveSample = GwoHasEmissiveMap != 0
                ? texture(Sampler6, texCoord0) : vec4(albedo, 1.0);
        // Alpha is the emissive mask. Blend toward the authored glow color instead of adding the
        // same bright texel over the already-lit albedo: raw addition clips green first and shifts
        // mint-green emission toward cyan in the vanilla path. Strength 1.0 now means full-bright
        // authored color, matching the shader-pack path; values above 1.0 remain available as an
        // intentional overbright boost.
        if (emissiveSample.r > emissiveSample.g && emissiveSample.r > emissiveSample.b)
            emissiveSample.rgb *= mix(vec3(1.0), vec3(1.0, 0.12, 0.22), clamp(GwoHeatRedShift, 0.0, 1.0));
        float emissiveLevel = max(emissiveSample.a * GwoEmissiveStrength, 0.0);
        if (GwoEmissionSweep >= 0.0) {
            float band = 1.0 - smoothstep(0.0, 0.06, abs(texCoord0.y - mix(0.48, 1.02, GwoEmissionSweep)));
            emissiveLevel *= 1.0 + 1.1 * band;
        }
        color.rgb = mix(color.rgb, emissiveSample.rgb, clamp(emissiveLevel, 0.0, 1.0));
#ifdef GWO_EMISSION_TARGET
        extraLight += emissiveSample.rgb * max(emissiveLevel - 1.0, 0.0);
#else
        color.rgb += emissiveSample.rgb * max(emissiveLevel - 1.0, 0.0);
#endif
    }
#ifdef GWO_EMISSION_TARGET
    GwoContribution = vec4(extraLight, color.a);
#else
    color.rgb += muzzleLightContribution;
#endif
    if (GwoSurfaceMode != 0) {
        vec4 effect = gwoAnimatedSurface(texCoord0, (ModelViewMat * vec4(fragPosition, 1.0)).xyz);
        color.rgb = mix(color.rgb, effect.rgb, min(effect.a,1.0))
                + effect.rgb * max(effect.a - 1.0,0.0);
    }
    fragColor = apply_fog(color, vertexDistance.x, vertexDistance.y, FogEnvironmentalStart, FogEnvironmentalEnd,
            FogRenderDistanceStart, FogRenderDistanceEnd, FogColor);
}
