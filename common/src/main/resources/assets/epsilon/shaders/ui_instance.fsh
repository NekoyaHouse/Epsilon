#version 410 core

layout(location = 0) in vec2 position;
layout(location = 1) in vec4 color;
layout(location = 2) flat in vec4 rect;
layout(location = 3) flat in vec4 params;
layout(location = 4) flat in vec4 clipRect;
layout(location = 5) flat in vec4 material;
layout(location = 0) out vec4 fragColor;

#ifdef UI_TEXTURES
layout(location = 6) in vec2 uv;
uniform sampler2D Sampler0;
uniform sampler2D Sampler1;
uniform sampler2D Sampler2;
uniform sampler2D Sampler3;
uniform sampler2D Sampler4;
uniform sampler2D Sampler5;
uniform sampler2D Sampler6;
uniform sampler2D Sampler7;

// Explicit gradients keep LOD well defined when adjacent primitives use different slots.
vec4 sampleSlot(out vec2 dimensions) {
    vec2 dx = dFdx(uv);
    vec2 dy = dFdy(uv);
    switch (int(material.y)) {
        case 1: dimensions = vec2(textureSize(Sampler1, 0)); return textureGrad(Sampler1, uv, dx, dy);
        case 2: dimensions = vec2(textureSize(Sampler2, 0)); return textureGrad(Sampler2, uv, dx, dy);
        case 3: dimensions = vec2(textureSize(Sampler3, 0)); return textureGrad(Sampler3, uv, dx, dy);
        case 4: dimensions = vec2(textureSize(Sampler4, 0)); return textureGrad(Sampler4, uv, dx, dy);
        case 5: dimensions = vec2(textureSize(Sampler5, 0)); return textureGrad(Sampler5, uv, dx, dy);
        case 6: dimensions = vec2(textureSize(Sampler6, 0)); return textureGrad(Sampler6, uv, dx, dy);
        case 7: dimensions = vec2(textureSize(Sampler7, 0)); return textureGrad(Sampler7, uv, dx, dy);
        default: dimensions = vec2(textureSize(Sampler0, 0)); return textureGrad(Sampler0, uv, dx, dy);
    }
}
#endif

float roundDistance() {
    vec2 halfSize = (rect.zw - rect.xy) * 0.5;
    vec2 p = position - (rect.xy + rect.zw) * 0.5;
    vec2 s = step(0.0, p);
    float r = clamp(mix(mix(params.x, params.w, s.y), mix(params.y, params.z, s.y), s.x),
                    0.0, min(halfSize.x, halfSize.y));
    vec2 q = abs(p) - halfSize + r;
    return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
}

float chevron() {
    vec2 ab = params.xy - rect.xy;
    vec2 ac = params.zw - rect.xy;
    vec2 ap = position - rect.xy;
    float det = ab.x * ac.y - ab.y * ac.x;
    if (abs(det) < 0.000001) discard;
    float v = (ap.x * ac.y - ap.y * ac.x) / det;
    float w = (ab.x * ap.y - ab.y * ap.x) / det;
    float d = min(min(v, w), 1.0 - v - w);
    float delta = max(length(vec2(dFdx(d), dFdy(d))), 0.000001);
    return smoothstep(-0.5 * delta, 0.5 * delta, d);
}

void main() {
    int kind = int(material.x);
    float style = material.z;
    vec4 result = color;
    if (kind == 0 || kind == 2) {
        float d = roundDistance();
        float aa = 0.5 * max(length(vec2(dFdx(d), dFdy(d))), 0.0001);
        if (kind == 2) {
            if (d >= style) discard;
            const float edge = 1.0 / (1.0 + exp(4.0));
            float falloff = 0.5 * (1.0 / (1.0 + exp(4.0 * max(d, 0.0) / style)) - edge) / (0.5 - edge);
            result.a *= max(0.0, falloff) * smoothstep(-aa, aa, d);
            if (result.a <= 0.001) discard;
        } else {
            result.a *= style < 0.0 ? 1.0 - smoothstep(-aa, aa, d)
                : 1.0 - smoothstep(0.5 * style - aa, 0.5 * style + aa, abs(d));
            if (result.a < 0.001) discard;
        }
    } else if (kind == 3) {
        result.a *= chevron();
        if (result.a < 0.001) discard;
    }
#ifdef UI_TEXTURES
    else if (kind == 4 || kind == 5) {
        vec2 dimensions;
        vec4 texel = sampleSlot(dimensions);
        if (kind == 4) {
            vec3 d = texel.rgb;
            float median = max(min(d.r, d.g), min(max(d.r, d.g), d.b));
            // MsdfGlyphGenerator.PIXEL_RANGE
            float range = max(0.5 * dot(8.0 / dimensions, 1.0 / max(fwidth(uv), vec2(1e-8))), 1.0);
            result.a *= clamp((median - 0.5) * range + 0.5, 0.0, 1.0);
            if (result.a < 0.005) discard;
        } else {
            result *= texel;
            vec2 halfSize = (rect.zw - rect.xy) * 0.5;
            vec2 q = abs(position - halfSize) - halfSize;
            float d = length(max(q, 0.0)) + min(max(q.x, q.y), 0.0);
            float delta = fwidth(d);
            float coverage = 1.0 - smoothstep(-delta, delta, d);
            if (coverage < 0.001 || result.a < 0.01) discard;
            result.a *= coverage;
        }
    }
#endif
    // Clip after derivative calculations. Match the half-open hardware scissor.
    if (any(lessThan(gl_FragCoord.xy, clipRect.xy)) || any(greaterThanEqual(gl_FragCoord.xy, clipRect.zw))) discard;
    fragColor = vec4(result.rgb, result.a * material.w);
}
