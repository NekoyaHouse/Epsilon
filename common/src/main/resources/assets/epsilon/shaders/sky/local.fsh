#version 410 core

#include <epsilon:custom_sky_common.glsl>

layout(location = 0) in vec2 texCoord;

const int MAX_ITER = 5;
const float INTENSITY = 0.005;

void main() {
    vec2 uv = centeredUv(texCoord, screenAspect()) + 0.5;
    vec2 p = mod(uv * TAU, TAU) - 250.0;
    vec2 scaledP = p * INTENSITY;

    vec2 iterPos = p;
    float value = 1.0;
    float timeOffset = CustomSkyInfo.z * 0.5 + 23.0;

    for (int n = 0; n < MAX_ITER; ++n) {
        float iterTime = timeOffset * (1.0 - 3.5 / float(n + 1));
        iterPos = p + vec2(
            cos(iterTime - iterPos.x) + sin(iterTime + iterPos.y),
            sin(iterTime - iterPos.y) + cos(iterTime + iterPos.x)
        );
        vec2 trig = vec2(sin(iterPos.x + iterTime), cos(iterPos.y + iterTime));
        vec2 comp = scaledP / max(abs(trig), 0.001);
        value += inversesqrt(dot(comp, comp));
    }

    value = 1.17 - pow(value * (1.0 / float(MAX_ITER)), 1.4);
    float pwr = square(square(square(value)));

    vec3 enhancedColor = clamp(vec3(pwr) + vec3(0.0, 0.35, 0.5), 0.0, 1.0);
    float luminance = dot(enhancedColor, vec3(0.299, 0.587, 0.114));

    // Premultiplied alpha output so GPU blending replaces an extra sky texture copy.
    float alpha = clamp(luminance * SkyColor.a, 0.0, 1.0);
    float bgAlpha = clamp(BackgroundColor.a, 0.0, 1.0);
    vec3 overlay = (luminance * 1.4) * SkyColor.rgb;
    float outAlpha = 1.0 - (1.0 - alpha) * (1.0 - bgAlpha);
    vec3 outColor = BackgroundColor.rgb * (bgAlpha * (1.0 - alpha)) + overlay * alpha;
    fragColor = vec4(outColor, outAlpha);
}
