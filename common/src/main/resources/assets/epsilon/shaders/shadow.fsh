#version 410 core

layout(location = 0) in vec2 f_Position;
layout(location = 1) in vec4 f_Color;
layout(location = 2) in vec4 f_InnerRect;
layout(location = 3) in vec4 f_Radius;
layout(location = 4) in float f_BlurRadius;

layout(location = 0) out vec4 fragColor;

float roundedRectDistance(vec2 position, vec2 center, vec2 halfSize) {
    vec2 local = position - center;
    vec2 side = step(0.0, local);

    float radius = max(0.0, mix(
        mix(f_Radius.x, f_Radius.w, side.y),
        mix(f_Radius.y, f_Radius.z, side.y),
        side.x
    ));

    vec2 distance = abs(local) - halfSize + radius;
    return length(max(distance, 0.0)) + min(max(distance.x, distance.y), 0.0) - radius;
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
    if (blurRadius <= 0.0) discard;

    vec2 innerMin = f_InnerRect.xy;
    vec2 innerMax = max(f_InnerRect.zw, innerMin);
    vec2 halfSize = (innerMax - innerMin) * 0.5;
    vec2 center = (innerMin + innerMax) * 0.5;

    float dist = roundedRectDistance(f_Position, center, halfSize);

    float gx = axisStep(innerMin.x - f_Position.x, blurRadius)
             * axisStep(f_Position.x - innerMax.x, blurRadius);
    float gy = axisStep(innerMin.y - f_Position.y, blurRadius)
             * axisStep(f_Position.y - innerMax.y, blurRadius);
    float coverage = clamp(gx * gy, 0.0, 1.0);

    float shadowAlpha = coverage * step(0.0, dist);
    if (shadowAlpha <= 0.0) discard;

    fragColor = vec4(f_Color.rgb, f_Color.a * shadowAlpha);
}

#ifdef EPSILON_RETAINED
#undef main
void main() {
    epsilonOriginalMain();
    fragColor *= epsilonTint;
}
#endif
