#version 410 core

layout(location = 0) in vec2 f_Position;

layout(std140) uniform SegmentedShadowUniforms {
    vec4 ShadowColor;
    vec4 ShadowInfo;
    vec4 SegmentRects[64];
    vec4 SegmentRadii[64];
    vec4 SegmentColors[64];
};

layout(location = 0) out vec4 fragColor;

float roundedRectDistance(vec2 position, vec4 rect, float radius) {
    vec2 halfSize = max(rect.zw * 0.5, vec2(0.0));
    vec2 center = rect.xy + halfSize;
    float r = clamp(radius, 0.0, min(halfSize.x, halfSize.y));
    vec2 distance = abs(position - center) - halfSize + r;
    return length(max(distance, 0.0)) + min(max(distance.x, distance.y), 0.0) - r;
}

float segmentedDistance(vec2 position, int count, out int nearestIndex) {
    float distance = 1e20;
    nearestIndex = 0;
    for (int i = 0; i < 64; i++) {
        if (i >= count) break;
        float d = roundedRectDistance(position, SegmentRects[i], SegmentRadii[i].x);
        if (d < distance) {
            distance = d;
            nearestIndex = i;
        }
    }
    return distance;
}

float axisStep(float t, float range) {
    return 1.0 / (1.0 + exp(4.0 * t / range));
}

#ifdef EPSILON_RETAINED
layout(location = 7) flat in vec4 epsilonTint;
#define main epsilonOriginalMain
#endif

void main() {
    int count = int(ShadowInfo.y);
    float blurRadius = max(0.0, ShadowInfo.x);
    if (count <= 0 || blurRadius <= 0.0) discard;

    int nearestIndex;
    float dist = segmentedDistance(f_Position, count, nearestIndex);

    float coverage = 0.0;
    for (int i = 0; i < 64; i++) {
        if (i >= count) break;
        vec4 rect = SegmentRects[i];
        float gx = axisStep(rect.x - f_Position.x, blurRadius)
                 * axisStep(f_Position.x - rect.x - max(rect.z, 0.0), blurRadius);
        float gy = axisStep(rect.y - f_Position.y, blurRadius)
                 * axisStep(f_Position.y - rect.y - max(rect.w, 0.0), blurRadius);
        coverage += gx * gy;
    }
    coverage = clamp(coverage, 0.0, 1.0);

    float shadowAlpha = coverage * step(0.0, dist);

    if (shadowAlpha <= 0.0) discard;

    vec4 colorA = SegmentColors[nearestIndex];
    vec4 colorB = SegmentColors[min(nearestIndex + 1, count - 1)];
    float rowTop = SegmentRects[nearestIndex].y;
    float rowHeight = max(0.0, SegmentRects[nearestIndex].w);
    float rowProgress = clamp((f_Position.y - rowTop) / max(rowHeight, 1e-5), 0.0, 1.0);
    vec4 shadowColor = mix(colorA, colorB, rowProgress);

    fragColor = vec4(shadowColor.rgb, ShadowColor.a * shadowColor.a * shadowAlpha);
}

#ifdef EPSILON_RETAINED
#undef main
void main() {
    epsilonOriginalMain();
    fragColor *= epsilonTint;
}
#endif
