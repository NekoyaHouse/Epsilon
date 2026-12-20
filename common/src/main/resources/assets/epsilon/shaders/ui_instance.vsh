#version 410 core

#include <minecraft:dynamictransforms.glsl>
#include <minecraft:projection.glsl>

#ifdef VANILLA_GLYPH
layout(location = 0) in vec3 Position;
layout(location = 1) in vec2 UV0;
layout(location = 2) in vec4 Color;
layout(location = 0) out vec4 glyphColor;
layout(location = 1) out vec2 glyphUV;

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
    glyphColor = Color;
    glyphUV = UV0;
}
#else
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

layout(location = 10) in vec3 Linear;
layout(location = 11) in vec4 Tint;
layout(location = 12) in vec4 Detail;

layout(location = 7) flat out vec4 detail;
layout(location = 8) flat out vec4 arcMiddle;
layout(location = 9) flat out vec4 arcEnd;
layout(location = 10) flat out vec3 tint;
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
    int kind = int(Material.x);
    float pad = kind == 0 ? max(0.0, Material.z * 0.5) + 1.0 : 0.0;
    if (kind == 2 || kind == 9) pad = Material.z;
    if (kind == 3 && Material.z > 0.5) pad = 1.0;
    if (kind == 7 || kind == 8) pad = Detail.x;
    vec2 local = mix(Bounds.xy - pad, Bounds.zw + pad, Corner);
    gl_Position = ProjMat * ModelViewMat * vec4(mat2(Transform.x, Linear.y, Linear.x, Linear.z) * local + Transform.yz, 0.0, 1.0);
    position = local;
    color = mix(mix(TopLeft, BottomLeft, Corner.y), mix(TopRight, BottomRight, Corner.y), Corner.x);
    if (kind == 6) color = TopLeft;
    arcMiddle = BottomLeft;
    arcEnd = BottomRight;
    detail = Detail;
    tint = Tint.rgb;
    rect = Bounds;
    params = Parameters;
    clipRect = Clip;
    material = vec4(Material.xyz, Transform.w);
#ifdef UI_TEXTURES
    uv = mix(Parameters.xy, Parameters.zw, Corner);
    if (kind == 7 || kind == 8) {
        uv += (Corner * 2.0 - 1.0) * pad * (Parameters.zw - Parameters.xy) / max(Bounds.zw - Bounds.xy, vec2(0.0001));
    }
#endif
}
#endif
