#version 410 core

uniform sampler2D InputSampler;

layout(std140) uniform BlurUniforms {
    vec3 InputInfo;
    vec4 Rect;
    vec4 CornerRadii;
    vec4 SegmentInfo;
    vec4 SegmentRects[64];
    vec4 SegmentRadii[64];
};

layout(location = 0) out vec4 fragColor;

float roundedRectCoverage(vec2 pos, vec2 halfSize, float radius) {
    float r = clamp(radius, 0.0, min(halfSize.x, halfSize.y));
    vec2 d = abs(pos) - halfSize + r;
    float dist = length(max(d, 0.0)) + min(max(d.x, d.y), 0.0) - r;
    return 1.0 - smoothstep(-0.5, 0.5, dist);
}

vec3 blur() {
    const float TAU = 6.28318530718;
    const int DIRECTION_COUNT = 16;
    const int RING_COUNT = 5;
    const float ANGLE_STEP = TAU / float(DIRECTION_COUNT);
    const float INV_RING_COUNT = 1.0 / float(RING_COUNT);
    const float INV_SAMPLE_COUNT = 1.0 / float(1 + DIRECTION_COUNT * RING_COUNT);

    vec2 invRes = 1.0 / InputInfo.xy;
    vec2 stepRadius = (InputInfo.z * INV_RING_COUNT) * invRes;
    vec2 uv = gl_FragCoord.xy * invRes;

    vec3 centerColor = texture(InputSampler, uv).rgb;
    vec3 colorSum = centerColor;

    for (int dir = 0; dir < DIRECTION_COUNT; dir++) {
        float angle = ANGLE_STEP * float(dir);
        vec2 stepOffset = vec2(cos(angle), sin(angle)) * stepRadius;
        vec2 sampleUv = uv;
        for (int ring = 1; ring <= RING_COUNT; ring++) {
            sampleUv += stepOffset;
            vec4 s = texture(InputSampler, sampleUv);
            colorSum += any(greaterThan(s, vec4(1e-5))) ? s.rgb : centerColor;
        }
    }

    return colorSum * INV_SAMPLE_COUNT;
}

void main() {
    int segmentCount = int(SegmentInfo.x);
    float alpha = 0.0;

    if (segmentCount <= 0) {
        vec2 halfSize = Rect.xy * 0.5;
        vec2 pos = gl_FragCoord.xy - (Rect.zw + halfSize);
        vec2 q = step(0.0, pos);
        alpha = roundedRectCoverage(
            pos,
            halfSize,
            mix(mix(CornerRadii.x, CornerRadii.w, q.y), mix(CornerRadii.y, CornerRadii.z, q.y), q.x)
        );
    } else {
        for (int i = 0; i < 64; i++) {
            if (i >= segmentCount) break;
            vec4 rect = SegmentRects[i];
            vec2 halfSize = rect.zw * 0.5;
            alpha = min(1.0, alpha + roundedRectCoverage(gl_FragCoord.xy - (rect.xy + halfSize), halfSize, SegmentRadii[i].x));
            if (alpha >= 1.0) break;
        }
    }

    if (alpha < 0.001) discard;
    fragColor = vec4(blur(), alpha);
}
