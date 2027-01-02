layout(std140) uniform CustomSky {
    vec4 SkyColor;
    vec4 BackgroundColor;
    vec4 CustomSkyInfo;
};

layout(location = 0) out vec4 fragColor;

const float PI = 3.14159265359;
const float TAU = 6.28318530718;

float square(float x) {
    return x * x;
}

mat2 rot2(float a) {
    float s = sin(a);
    float c = cos(a);
    return mat2(c, -s, s, c);
}

vec2 screenAspect() {
    vec2 resolution = max(CustomSkyInfo.xy, vec2(1.0));
    return vec2(resolution.x / resolution.y, 1.0);
}

vec2 centeredUv(vec2 texCoord, vec2 aspect) {
    return (texCoord - 0.5) * aspect;
}
