#version 410 core

#include <minecraft:dynamictransforms.glsl>
#include <minecraft:projection.glsl>

layout(location = 0) in vec2 Corner;
layout(location = 1) in vec4 Bounds;
layout(location = 2) in vec4 Parameters;
layout(location = 3) in vec4 Clip;
layout(location = 4) in vec4 TopLeft;
layout(location = 5) in vec4 BottomLeft;
layout(location = 6) in vec4 BottomRight;
layout(location = 7) in vec4 TopRight;
layout(location = 8) in vec4 Transform;
layout(location = 9) in vec4 Material;

layout(location = 0) out vec2 position;
layout(location = 1) out vec4 color;
layout(location = 2) flat out vec4 rect;
layout(location = 3) flat out vec4 params;
layout(location = 4) flat out vec4 clipRect;
layout(location = 5) flat out vec4 material;
#ifdef UI_TEXTURES
layout(location = 6) out vec2 uv;
#endif

void main() {
    float pad = Material.x == 2.0 ? Material.z : max(0.0, Material.z * 0.5);
    vec2 local = mix(Bounds.xy - pad, Bounds.zw + pad, Corner);
    gl_Position = ProjMat * ModelViewMat * vec4(local * Transform.x + Transform.yz, 0.0, 1.0);
    position = local;
    color = mix(mix(TopLeft, BottomLeft, Corner.y), mix(TopRight, BottomRight, Corner.y), Corner.x);
    rect = Bounds;
    params = Parameters;
    clipRect = Clip;
    material = vec4(Material.xyz, Transform.w);
#ifdef UI_TEXTURES
    uv = mix(Parameters.xy, Parameters.zw, Corner);
    if (Material.x == 5.0) position = Corner * (Bounds.zw - Bounds.xy);
#endif
}
