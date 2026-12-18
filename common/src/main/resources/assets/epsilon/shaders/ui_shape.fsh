#version 410 core

layout(location = 0) in vec2 f_Position;
layout(location = 1) in vec4 f_Color;
layout(location = 2) in vec4 f_InnerRect;
layout(location = 3) in vec4 f_Radius;
layout(location = 4) in float f_OutlineWidth;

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

#ifdef EPSILON_RETAINED
layout(location = 7) flat in vec4 epsilonTint;
#define main epsilonOriginalMain
#endif

void main() {
    if (f_OutlineWidth < -1.5) {
        vec2 a = f_InnerRect.xy;
        vec2 b = f_InnerRect.zw;
        vec2 c = f_Radius.xy;
        vec2 ab = b - a;
        vec2 ac = c - a;
        vec2 ap = f_Position - a;
        float det = ab.x * ac.y - ab.y * ac.x;
        if (abs(det) < 0.000001) discard;
        float v = (ap.x * ac.y - ap.y * ac.x) / det;
        float w = (ab.x * ap.y - ab.y * ap.x) / det;
        float d = min(min(v, w), 1.0 - v - w);
        float edgeWidth = max(length(vec2(dFdx(d), dFdy(d))), 0.000001);
        float alpha = smoothstep(-0.5 * edgeWidth, 0.5 * edgeWidth, d);
        if (f_Color.a * alpha < 0.001) discard;
        fragColor = vec4(f_Color.rgb, f_Color.a * alpha);
        return;
    }

    float dist = roundRectDistance(f_Position, f_InnerRect, f_Radius);
    float halfOutline = max(f_OutlineWidth * 0.5, 0.0);
    float delta = max(length(vec2(dFdx(dist), dFdy(dist))), 0.0001);
    float alpha = f_OutlineWidth < 0.0
        ? 1.0 - smoothstep(-0.5 * delta, 0.5 * delta, dist)
        : 1.0 - smoothstep(halfOutline - 0.5 * delta, halfOutline + 0.5 * delta, abs(dist));

    if (f_Color.a * alpha < 0.001) discard;
    fragColor = vec4(f_Color.rgb, f_Color.a * alpha);
}

#ifdef EPSILON_RETAINED
#undef main
void main() {
    epsilonOriginalMain();
    fragColor *= epsilonTint;
}
#endif
