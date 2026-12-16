#version 410 core

layout(location = 0) in vec2 f_Position;
layout(location = 1) in vec4 f_Color;
layout(location = 2) in vec4 f_InnerRect;
layout(location = 3) in vec4 f_Radius;
layout(location = 4) in float f_BlurRadius;

layout(location = 0) out vec4 fragColor;

float roundRectDistance(vec2 position, vec4 innerRect, vec4 radius) {
    vec2 halfSize = max((innerRect.zw - innerRect.xy) * 0.5, vec2(0.0));
    vec2 center = (innerRect.xy + innerRect.zw) * 0.5;
    vec2 p = position - center;

    vec2 s = step(0.0, p);
    float rCurrent = clamp(
        mix(
            mix(radius.x, radius.w, s.y),
            mix(radius.y, radius.z, s.y),
            s.x
        ),
        0.0,
        min(halfSize.x, halfSize.y)
    );

    vec2 q = abs(p) - halfSize + rCurrent;
    return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - rCurrent;
}

float axisStep(float t, float range) {
    return 1.0 / (1.0 + exp(4.0 * t / range));
}

#ifdef EPSILON_RETAINED
layout(location = 7) flat in vec4 epsilonTint;
#define main epsilonOriginalMain
#endif

void main() {
    float blurRadius = max(0.0, f_BlurRadius);
    vec2 size = max(f_InnerRect.zw - f_InnerRect.xy, vec2(0.0));
    if (blurRadius <= 0.0 || size.x <= 0.0 || size.y <= 0.0) discard;

    float dist = roundRectDistance(f_Position, f_InnerRect, f_Radius);
    float delta = max(length(vec2(dFdx(dist), dFdy(dist))), 0.0001);
    if (dist >= blurRadius) discard;

    float outsideMask = smoothstep(-0.5 * delta, 0.5 * delta, dist);
    if (outsideMask <= 0.0) discard;

    const float edge = 1.0 / (1.0 + exp(4.0));
    float falloff = max(0.0, 0.5 * (axisStep(max(dist, 0.0), blurRadius) - edge) / (0.5 - edge));
    float alpha = f_Color.a * falloff * outsideMask;
    if (alpha <= 0.001) discard;

    fragColor = vec4(f_Color.rgb, alpha);
}

#ifdef EPSILON_RETAINED
#undef main
void main() {
    epsilonOriginalMain();
    fragColor *= epsilonTint;
}
#endif
