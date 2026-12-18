#version 330
#extension GL_ARB_separate_shader_objects : require

layout(location = 0) in vec4 vertexColor;
#ifndef COLOR_ONLY
layout(location = 1) in vec2 texCoord;
uniform sampler2D Sampler0;
#endif
layout(location = 0) out vec4 fragColor;

#if defined(GWO_INSIDE) || defined(GWO_OUTSIDE)
uniform sampler2D Sampler1;
#endif
void main() {
#ifdef GWO_INSIDE
    if (texelFetch(Sampler1, ivec2(gl_FragCoord.xy), 0).r <= 0.5) discard;
#elif defined(GWO_OUTSIDE)
    if (texelFetch(Sampler1, ivec2(gl_FragCoord.xy), 0).r > 0.5) discard;
#endif
    fragColor = vertexColor;
#ifndef COLOR_ONLY
    fragColor *= texture(Sampler0, texCoord);
#endif
#ifdef LIGHTMAPPED
    // The unlit coverage variant must keep the halo and smoke cross-fades.
    if (fragColor.a < 0.1) discard;
#endif
}
