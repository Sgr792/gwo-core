#version 330
#extension GL_ARB_separate_shader_objects : require
layout(location = 0) in vec2 texCoord;
layout(location = 0) out vec4 fragColor;
#ifdef GWO_MASK
void main() { fragColor = vec4(1.0); }
#else
uniform sampler2D Sampler0;
uniform sampler2D GwoLens;
layout(std140) uniform GwoOptic {
    vec4 tint;
    vec4 pupil;
    float blackout;
    int mode;
};
void main() {
    if (mode == 2) {
        vec2 overlap = texelFetch(GwoLens, ivec2(gl_FragCoord.xy), 0).rg;
        if (min(overlap.r, overlap.g) < 0.5) discard;
    }
    if (mode == 1) {
        vec2 p = (texCoord - pupil.xy) / max(pupil.zw, vec2(0.0001));
        float shadow = clamp(max(smoothstep(0.70, 0.94, length(p)), blackout), 0.0, 1.0);
        if (shadow <= 0.001) discard;
        fragColor = vec4(0.0, 0.0, 0.0, shadow);
    } else {
        fragColor = texture(Sampler0, texCoord) * tint;
    }
}
#endif
