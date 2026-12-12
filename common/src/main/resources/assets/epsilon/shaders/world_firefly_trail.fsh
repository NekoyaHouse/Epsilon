#version 410 core

layout(location = 0) in vec2 v_TrailUV;
layout(location = 1) in vec4 v_Color;

layout(location = 0) out vec4 fragColor;

void main() {
    // u: 0.0 at tail tip -> 1.0 at head orb center
    // v: -1.0 .. 1.0 across ribbon width
    float u = clamp(v_TrailUV.x, 0.0, 1.0);
    float v = abs(v_TrailUV.y);
    if (v >= 1.0) {
        discard;
    }

    // Smooth radial cutoff reaching zero with zero slope at ribbon edge v = 1.0
    float edgeWindow = 1.0 - v * v;
    edgeWindow *= edgeWindow;

    // Keep most of the trail lush and luminous, tapering cleanly at the very tip
    float tailFade = smoothstep(0.0, 0.16, u) * mix(0.28, 1.0, pow(u, 0.55));
    float headBlend = 1.0 - smoothstep(0.94, 1.0, u) * 0.20;
    float lengthMask = tailFade * headBlend;

    // Full-bodied luminous ribbon: bright inner core + rich colored body + wide soft halo
    float hotCore = exp(-v * v * 12.0) * edgeWindow;
    float body = exp(-v * v * 4.6) * edgeWindow;
    float halo = exp(-v * v * 2.1) * edgeWindow;

    vec3 baseColor = v_Color.rgb;
    vec3 coreTint = mix(baseColor, vec3(1.0), 0.50 * smoothstep(0.20, 1.0, u));

    // Vibrant color along the body & halo, warm luminous highlight along the centerline
    vec3 radiance = (
        coreTint * (hotCore * 0.62) +
        baseColor * (body * 0.80 + halo * 0.48)
    ) * lengthMask * v_Color.a;

    // Premultiplied-alpha dual-mode output:
    // - Outer halo is pure additive (alpha = 0)
    // - Body & core carry soft opacity so the ribbon looks full and vivid in bright daylight
    float coreAlpha = clamp((body * 0.44 + hotCore * 0.24) * lengthMask * v_Color.a, 0.0, 0.60);

    if (max(max(radiance.r, radiance.g), max(radiance.b, coreAlpha)) < 0.001) {
        discard;
    }

    fragColor = vec4(radiance, coreAlpha);
}
