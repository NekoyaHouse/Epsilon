#version 410 core

#include <minecraft:fullscreen_triangle.glsl>
#include <minecraft:projection.glsl>
#include <minecraft:dynamictransforms.glsl>

layout(location = 0) out vec3 skyDirection;

void main() {
    vec2 position = fullscreen_triangle_position();
    gl_Position = vec4(position, 0.0, 1.0);

    // Invert only the directional part of the projection. View bobbing may rotate
    // the sky, but camera translation must never produce parallax at infinity.
    mat3 projection = mat3(ProjMat[0].xyw, ProjMat[1].xyw, ProjMat[2].xyw);
    skyDirection = transpose(mat3(ModelViewMat)) * inverse(projection) * vec3(position, 1.0);
}
