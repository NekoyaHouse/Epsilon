#version 410 core

#include <minecraft:globals.glsl>

layout(location = 0) in vec3 Position;
layout(location = 1) in vec4 Color;
layout(location = 2) in vec3 Normal;
layout(location = 3) in float LineWidth;

layout(std140) uniform MeshData {
    mat4 u_Proj;
    mat4 u_ModelView;
};

layout(location = 0) out vec4 v_Color;

const float VIEW_SHRINK = 1.0 - (1.0 / 256.0);
const mat4 VIEW_SCALE = mat4(
    VIEW_SHRINK, 0.0, 0.0, 0.0,
    0.0, VIEW_SHRINK, 0.0, 0.0,
    0.0, 0.0, VIEW_SHRINK, 0.0,
    0.0, 0.0, 0.0, 1.0
);

void main() {
    vec4 clipStart = u_Proj * VIEW_SCALE * u_ModelView * vec4(Position, 1.0);
    vec4 clipDir = u_Proj * VIEW_SCALE * u_ModelView * vec4(Normal, 0.0);

    vec2 screenDir = (clipDir.xy * clipStart.w - clipStart.xy * clipDir.w) * ScreenSize;
    float dirLen = length(screenDir);
    vec2 lineScreenDirection = dirLen > 1e-6 ? screenDir / dirLen : vec2(1.0, 0.0);
    vec2 lineOffset = vec2(-lineScreenDirection.y, lineScreenDirection.x) * (LineWidth / ScreenSize);

    gl_Position = clipStart + vec4(lineOffset * clipStart.w, 0.0, 0.0);
    v_Color = Color;
}
