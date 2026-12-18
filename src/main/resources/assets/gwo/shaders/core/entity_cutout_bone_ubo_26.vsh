#version 330
#extension GL_ARB_separate_shader_objects : require
#extension GL_ARB_shader_draw_parameters : enable
#include <minecraft:dynamictransforms.glsl>
#include <minecraft:projection.glsl>
#include <minecraft:fog.glsl>
#include <minecraft:sample_lightmap.glsl>

layout(location = 0) in vec3 Position;
layout(location = 1) in vec4 Color;
layout(location = 2) in vec2 UV0;
layout(location = 3) in ivec2 UV1;
layout(location = 4) in ivec2 UV2;
layout(location = 5) in vec3 Normal;
uniform sampler2D Sampler2;

layout(std140) uniform GwoDraw {
    mat4 GwoWeaponRoot;
    int GwoUseWeaponRoot;
    int GwoBoneBase;
    int GwoUseInstanceBoneSlot;
    int GwoUseSkinning;
    vec3 MuzzleFlashPosition;
    float MuzzleFlashIntensity;
    float MuzzleFlashRadius;
};

struct GwoBoneData {
    mat4 Transform;
    mat4 NormalLightVisible;
};

layout (std140) uniform GwoBoneUBO {
    GwoBoneData bones[256];
};

#ifdef WEIGHTED
layout(location = 6) in vec4 GwoSkinJoints;
layout(location = 7) in vec4 GwoSkinWeights;
GwoBoneData gwoWeightedBone() {
    GwoBoneData result;
    result.Transform = mat4(0.0);
    result.NormalLightVisible = mat4(0.0);
    float total = 0.0;
    float visible = 1.0;
    for (int i = 0; i < 4; ++i) {
        float weight = GwoSkinWeights[i];
        if (weight <= 0.0) continue;
        GwoBoneData joint = bones[int(GwoSkinJoints[i])];
        result.Transform += joint.Transform * weight;
        result.NormalLightVisible += joint.NormalLightVisible * weight;
        visible *= step(0.5, joint.NormalLightVisible[3][2]);
        total += weight;
    }
    result.Transform /= max(total, 0.000001);
    result.NormalLightVisible /= max(total, 0.000001);
    result.NormalLightVisible[3][2] = visible;
    return result;
}
#endif

layout(location = 0) out vec2 vertexDistance;
layout(location = 1) out vec4 vertexColor;
layout(location = 2) out vec4 lightMapColor;
layout(location = 3) out vec2 texCoord0;
layout(location = 4) out vec3 fragPosition;
layout(location = 5) out vec3 surfaceNormal;
layout(location = 6) out vec3 muzzleLightContribution;

void main() {
    int boneId = (GwoUseInstanceBoneSlot == 1 ? gl_InstanceIndex : UV1.x) + GwoBoneBase;
    GwoBoneData bone = bones[boneId];
#ifdef WEIGHTED
    if (GwoUseSkinning == 1) bone = gwoWeightedBone();
#endif
    bool visible = bone.NormalLightVisible[3][2] > 0.5;
    if (!visible) {
        gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
        vertexDistance = vec2(0.0);
        vertexColor = vec4(0.0);
        lightMapColor = vec4(0.0);
        texCoord0 = UV0;
        fragPosition = vec3(0.0);
        surfaceNormal = vec3(0.0);
        muzzleLightContribution = vec3(0.0);
        return;
    }

    mat4 weaponRoot = GwoUseWeaponRoot == 1 ? GwoWeaponRoot : mat4(1.0);
    vec4 transformedPos = weaponRoot * bone.Transform * vec4(Position, 1.0);
    vec3 transformedNormal = normalize(mat3(weaponRoot) * mat3(bone.NormalLightVisible) * Normal);
    ivec2 light = ivec2(bone.NormalLightVisible[3][0], bone.NormalLightVisible[3][1]);

    gl_Position = ProjMat * ModelViewMat * transformedPos;
    vertexDistance = vec2(fog_spherical_distance(transformedPos.xyz), fog_cylindrical_distance(transformedPos.xyz));
    vertexColor = Color;
    lightMapColor = sample_lightmap(Sampler2, light);
    texCoord0 = UV0;
    fragPosition = transformedPos.xyz;
    surfaceNormal = transformedNormal;

    vec3 lightVector = MuzzleFlashPosition - transformedPos.xyz;
    float distance = length(lightVector);
    vec3 lightDir = normalize(lightVector);
    float attenuation = 1.0 - smoothstep(0.0, MuzzleFlashRadius, distance);
    attenuation *= MuzzleFlashIntensity;
    float diffuse = max(0.0, dot(transformedNormal, lightDir));
    muzzleLightContribution = vec3(1.0, 0.8, 0.5) * diffuse * attenuation;
}
