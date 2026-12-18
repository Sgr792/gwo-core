#version 330
#extension GL_ARB_separate_shader_objects : require
uniform sampler2D InSampler;
layout(location = 0) in vec2 texCoord;
layout(location = 0) out vec4 fragColor;

const vec2 SOURCE_SIZE = vec2(512.0, 256.0);

float bodyMask(vec2 uv) {
    return smoothstep(0.48, 0.78, texture(InSampler, clamp(uv, 0.0, 1.0)).a);
}

// Sample nearby alpha values to give the weapon silhouette a soft outer edge.
float glowMask(vec2 uv) {
    vec2 px = 1.0 / SOURCE_SIZE;
    float mask = bodyMask(uv) * 0.28;
    mask += (bodyMask(uv + vec2(2.0, 0.0) * px)
            + bodyMask(uv + vec2(-2.0, 0.0) * px)
            + bodyMask(uv + vec2(0.0, 2.0) * px)
            + bodyMask(uv + vec2(0.0, -2.0) * px)) * 0.09;
    mask += (bodyMask(uv + vec2(2.0, 2.0) * px)
            + bodyMask(uv + vec2(-2.0, 2.0) * px)
            + bodyMask(uv + vec2(2.0, -2.0) * px)
            + bodyMask(uv + vec2(-2.0, -2.0) * px)) * 0.045;
    mask += (bodyMask(uv + vec2(5.0, 0.0) * px)
            + bodyMask(uv + vec2(-5.0, 0.0) * px)
            + bodyMask(uv + vec2(0.0, 5.0) * px)
            + bodyMask(uv + vec2(0.0, -5.0) * px)) * 0.025;
    return clamp(mask * 1.18, 0.0, 1.0);
}

void main() {
    vec4 source = texture(InSampler, texCoord);
    float body = smoothstep(0.48, 0.78, source.a);
    float glow = max(body, glowMask(texCoord) * 0.86);
    if (glow <= 0.001) discard;

    // Source luminance preserves surface detail inside the silhouette.
    // Outside it, the offset blurred mask sets the shadow brightness.
    // The unshifted mask sets its opacity.
    float luminance = dot(source.rgb, vec3(0.2126, 0.7152, 0.0722));
    float grayscale = pow(clamp(luminance, 0.0, 1.0), 0.58);
    grayscale = clamp((grayscale - 0.04) * 1.35 + 0.10, 0.0, 1.0);
    vec2 shadowOffset = vec2(-4.0, 4.0) / SOURCE_SIZE;
    float shadow = glowMask(texCoord + shadowOffset);
    vec3 shadowRgb = vec3(0.025 + shadow * 0.16);
    vec3 sRgb = mix(shadowRgb, vec3(grayscale), body);
    fragColor = vec4(sRgb, glow);
}
