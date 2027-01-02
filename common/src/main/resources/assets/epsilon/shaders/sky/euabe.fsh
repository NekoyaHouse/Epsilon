#version 410 core

#include <epsilon:custom_sky_common.glsl>

layout(location = 0) in vec2 texCoord;

// pow(vec3(1.0, 0.35, 0.6), vec3(1.6))
const vec3 TOP_COLOR = vec3(1.0, 0.186427, 0.441613);
const vec3 BOTTOM_COLOR = vec3(3.8, 3.2, 4.5);

float streak(vec2 uv, float t) {
    uv += t * 0.1;
    uv.x += sin(uv.y * 4.0 + t) * 0.15;
    return smoothstep(0.02, 0.0, abs(fract(uv.x * 20.0) - 0.5)) * 0.5;
}

float shimmer(vec2 uv, float t) {
    uv += t * 0.08;
    float n = sin((uv.x + uv.y) * 15.0 + t * 2.0) * 0.5 + 0.5;
    return smoothstep(0.85, 1.0, n) * 0.15;
}

float cloudTwinkle(vec2 uv, float t, float sunX) {
    uv.x -= sunX * 0.5;
    uv.y += sin(t * 0.4 + uv.x * 3.0) * 0.02;
    float n = sin((uv.x * 10.0 + uv.y * 12.0) + t * 5.0) * 0.5 + 0.5;
    return square(square(square(n))) * 0.25;
}

void main() {
    vec2 uv = centeredUv(texCoord, screenAspect());
    float t = CustomSkyInfo.z;

    float angle = cos(t * 0.6) * 0.12;
    vec2 rayXY = (uv * 0.5) * rot2(angle);
    float tOffset = t * 3.0;
    float yShift = sin(t * 0.3);
    float qBase = t + 24.0;

    float acc = 1.0;
    float d = 0.0;
    for (int i = 0; i < 100; ++i) {
        vec3 q = vec3(rayXY * d, d * 0.5 + tOffset);
        vec3 p = q;
        p.y += yShift;

        for (float s = 0.03; s < 2.0; s += s) {
            float invS = 1.0 / s;
            p += abs(dot(sin((16.0 * s) * p), vec3(0.012 * invS)));
            q += abs(dot(sin((qBase + q) * (p * s)), vec3(0.002 * invS)));
        }

        float stepDist = 0.04 + min(
            0.2 * abs(3.0 - q.y - cos(p.x) * 0.2) + 0.001,
            0.9 * abs(1.0 + p.y) + 0.005
        );
        d += stepDist;
        acc += 1.0 / stepDist;
    }

    uv -= vec2(0.3, 0.2);

    vec2 sunPos = vec2(0.23 + 0.7 * fract(t * 0.05), 0.83);
    float sunGlow = clamp(1.0 - length(uv - sunPos) / 0.38, 0.0, 1.0);
    acc += streak(uv, t) + shimmer(uv, t) + cloudTwinkle(uv, t, sunPos.x);
    vec3 o = vec3(acc) + vec3(1.0, 0.9, 0.7) * (sunGlow * 0.85);

    o *= mix(TOP_COLOR, BOTTOM_COLOR, smoothstep(0.2, -0.5, uv.y));
    o *= mix(0.35, 1.0, smoothstep(-0.4, -0.05, uv.y));

    o = tanh((o * o) / (3e6 * max(length(uv), 1e-4)));
    o = clamp(o * 1.1, 0.0, 1.0) * SkyColor.rgb;
    fragColor = vec4(o * clamp(SkyColor.a, 0.0, 1.0), 1.0);
}
