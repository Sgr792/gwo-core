#version 330
#extension GL_ARB_separate_shader_objects : require
#include <minecraft:dynamictransforms.glsl>
#include <minecraft:projection.glsl>
layout(location = 0) in vec3 Position;
layout(location = 2) in vec2 UV0;
layout(location = 5) in vec3 Normal;
layout(location = 0) out vec2 uv;
layout(location = 1) out float facing;
void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
    uv = UV0;
    facing = 0.7 * abs(Normal.z) + 0.3 * (0.5 + 0.5 * Normal.y);
}
