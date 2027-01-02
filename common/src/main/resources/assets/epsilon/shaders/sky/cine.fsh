#version 410 core

#include <epsilon:custom_sky_common.glsl>

layout(location = 0) in vec2 texCoord;

const float DIVX = 35.0;
const float POLAR_LINE_SCALE = 2.0 / DIVX;
const float ZOOM_NOISE = 9.0;

const mat3 ACES_INPUT_MAT = mat3(
    0.59719, 0.35458, 0.04823,
    0.07600, 0.90834, 0.01566,
    0.02840, 0.13383, 0.83777
);

const mat3 ACES_OUTPUT_MAT = mat3(
    1.60475, -0.53108, -0.07367,
    -0.10208, 1.10813, -0.00605,
    -0.00327, -0.07276, 1.07602
);

struct PolarCoords {
    vec2 puv;
    vec2 tuv;
    float bandIdx;
    vec2 shiftx2;
};

mat3 rotX(float a) {
    float s = sin(a);
    float c = cos(a);
    return mat3(vec3(1.0, 0.0, 0.0), vec3(0.0, c, s), vec3(0.0, -s, c));
}

mat3 rotY(float a) {
    float s = sin(a);
    float c = cos(a);
    return mat3(vec3(c, 0.0, s), vec3(0.0, 1.0, 0.0), vec3(-s, 0.0, c));
}

mat3 rotZ(float a) {
    float s = sin(a);
    float c = cos(a);
    return mat3(vec3(c, s, 0.0), vec3(-s, c, 0.0), vec3(0.0, 0.0, 1.0));
}

float linearstep(float begin, float end, float t) {
    return clamp((t - begin) / (end - begin), 0.0, 1.0);
}

float hash(vec2 p) {
    vec3 p3 = fract(vec3(p.xyx) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return -1.0 + 2.0 * fract((p3.x + p3.y) * p3.z);
}

float noise(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    vec2 u = f * f * (3.0 - 2.0 * f);
    return mix(
        mix(hash(i + vec2(0.0, 0.0)), hash(i + vec2(1.0, 0.0)), u.x),
        mix(hash(i + vec2(0.0, 1.0)), hash(i + vec2(1.0, 1.0)), u.x),
        u.y
    );
}

float fbm(vec2 p) {
    p *= 0.25;
    float s = 0.5;
    float f = 0.0;
    for (int i = 0; i < 4; ++i) {
        f += s * noise(p);
        s *= 0.8;
        p = 2.01 * mat2(0.8, 0.6, -0.6, 0.8) * p;
    }
    return 0.5 + 0.5 * f;
}

float angleShift(vec2 p, float timer) {
    vec2 n = p * inversesqrt(max(dot(p, p), 1e-6));
    return 0.5 * ((n.x + n.y) * 0.70710678) + fract(timer * 0.025);
}

vec3 fcos(vec3 x) {
    return cos(x) * smoothstep(TAU, 0.0, fwidth(x));
}

vec3 getColor(float t) {
    vec3 col = vec3(0.3, 0.4, 0.5);
    col += 0.12 * fcos(TAU * t * 1.0 + vec3(0.0, 0.8, 1.1));
    col += 0.11 * fcos(TAU * t * 3.1 + vec3(0.3, 0.4, 0.1));
    col += 0.10 * fcos(TAU * t * 5.1 + vec3(0.1, 0.7, 1.1));
    col += 0.10 * fcos(TAU * t * 17.1 + vec3(0.2, 0.6, 0.7));
    col += 0.10 * fcos(TAU * t * 31.1 + vec3(0.1, 0.6, 0.7));
    col += 0.10 * fcos(TAU * t * 65.1 + vec3(0.0, 0.5, 0.8));
    col += 0.10 * fcos(TAU * t * 115.1 + vec3(0.1, 0.4, 0.7));
    col += 0.10 * fcos(TAU * t * 265.1 + vec3(1.1, 1.4, 2.7));
    return col;
}

PolarCoords computePolar(vec2 p, vec2 res, float timer) {
    vec2 drift = 0.25 + 0.25 * vec2(sin(timer * 0.0851), cos(timer * 0.0851));
    vec2 tp = p + res * 0.625 + drift;
    vec2 puv = vec2((atan(tp.y, tp.x) / PI) * 0.5, length(tp) + angleShift(tp, timer));
    vec2 tuv = puv * DIVX;
    return PolarCoords(puv, tuv, mod(floor(tuv.y), DIVX), res + drift);
}

vec3 getNoise(vec2 p, PolarCoords polar, float timer) {
    float idx = polar.bandIdx + 200.0;
    vec2 puv = vec2(
        abs(fract(polar.puv.x / DIVX) - 0.5) * DIVX - 0.5 * timer * (0.035 - 0.005 * sin(idx * 0.2)),
        fract(polar.puv.y)
    );
    vec2 base = p * 0.5 + polar.shiftx2;
    vec2 idxOffset = vec2(4.0 + 2.0 * idx);
    return vec3(
        smoothstep(0.43, 0.73, fbm((base * rot2(-timer * (0.13951 / ZOOM_NOISE))) * (ZOOM_NOISE * 2.0) + idxOffset)),
        smoothstep(0.543, 0.73, fbm((base * rot2(timer * (0.2751 / ZOOM_NOISE))) * (ZOOM_NOISE * 1.4) + idxOffset)),
        fbm(idxOffset * puv * (ZOOM_NOISE * 0.01))
    );
}

vec3 getLinesColor(PolarCoords polar, vec3 n, float timer) {
    float idx = polar.bandIdx + 1.0;
    float v = cos(PI * DIVX * polar.puv.y);
    float fv = max(fwidth(v), 0.0001);
    float d = 1.0 - smoothstep(-1.0, 1.0, 0.3 * abs(v) / fv);

    float fy = abs(fract(polar.tuv.y) - 0.5);
    float d2 = 1.0 - smoothstep(0.0, 0.473, fy);

    float speedStep = timer * (0.01 + DIVX / 200.0);
    float tx = abs(fract((polar.tuv.x + 3.5 * speedStep - 0.435 * idx) / DIVX) - 0.5) * DIVX;
    float f1 = fract(POLAR_LINE_SCALE * tx * idx * 0.1 + idx / 3.0);
    float ld = smoothstep(0.1, 0.9, f1) * (1.0 - smoothstep(0.98, 1.0, f1));

    tx += speedStep - 1.135 * idx;
    float f2 = fract(POLAR_LINE_SCALE * tx * idx * 0.1 + idx / 6.5);
    ld *= 1.0 - smoothstep(0.1, 0.9, f2) * (1.0 - smoothstep(0.98, 1.0, f2));

    float denom = max(fy * 1.46, 0.0001) + ld;
    float ld2 = 0.1 / denom;
    ld = min(0.1 / (denom * (2.5 - (n.y + max(n.y, n.z)))), 13.0) * smoothstep(0.0, 0.15, 0.5 - fy);

    float nzz = n.z * n.z;
    d *= nzz * 2.0;
    float baseLine = d * n.y * (n.x + n.y) + d2 * ld * nzz;
    float d3 = min(baseLine + d2 * ld2, 4.0);
    float a = clamp(baseLine + d2 * ld, 0.0, 1.0);

    float puvY = fract(polar.puv.y);
    puvY = mix(puvY, fract(polar.puv.y + 0.5), smoothstep(0.0, 0.1, abs(puvY - 0.5)));
    vec3 col = getColor(0.54 * puvY);
    col = 3.5 * a * col * col + 2.0 * (mix(col.bgr, col.grb, 0.5 + 0.5 * sin(timer * 0.1)) - col * 0.5) * col;

    d3 *= d3 * n.y - n.y * n.x * n.z;
    d3 = max(d3 * n.y / max(n.z + n.x, 0.001), 0.0);
    vec3 col2 = clamp(0.5 * d3 * vec3(0.3, 0.7, 0.98), 0.0, 2.0);

    float wave = cos(timer * 0.96);
    return clamp(col2 * (0.25 - 0.25 * wave) + mix(col, col2, 0.45 + 0.45 * wave), 0.0, 1.0);
}

vec4 planet(vec3 rd, float timer) {
    const vec3 lightDir = vec3(-0.523, 0.41, -0.747);
    const float far = 400.0;
    float sd = clamp(dot(lightDir, rd) * 0.5 + 0.5, 0.0, 1.0);
    float dtp = -127.0 - rd.y * (far * 3.5);
    float hori = abs((linearstep(-1900.0, 0.0, dtp) - linearstep(11.0, 700.0, dtp)) * pow(sd, 0.04));

    vec3 palCol = vec3(0.8, 0.5, 0.04) + vec3(0.3, 0.04, 0.82) * cos(TAU * (vec3(2.0, 1.0, 1.0) * (timer * 0.048) + vec3(0.0, 0.25, 0.25)));
    vec3 col = clamp(
        pow(hori, 200.0) * vec3(0.9, 2.1, 3.0) +
        pow(hori, 25.0) * vec3(0.25, 0.25, 0.5) +
        pow(hori, 7.0) * palCol,
        0.0, 1.0
    );

    float t = mod(timer, 15.0);
    float t2 = mod(timer + 7.5, 15.0);
    float tdBase = 0.1051 * dtp / far + 0.025;
    vec3 c1 = getColor(0.071 * dtp / far + 5.1);
    vec3 c2 = getColor(tdBase + t * 0.00715);
    vec3 c3 = getColor(tdBase + t2 * 0.00715);
    c2 = clamp(mix(c2, c3.bbr, abs(t - 7.5) / 7.5), 0.0001, 1.0);

    col = clamp(col + sd * hori * clamp(c1 / (2.0 * c2), 0.0, 3.0) * smoothstep(0.0, 50.0, dtp), 0.0, 1.0);
    float a = clamp((0.15 + 0.95 * (1.0 - sd)) * hori * (1.0 - smoothstep(0.0, 25.0, dtp)), 0.0, 1.0);
    return vec4(col, a);
}

vec3 cam(vec2 uv, float timer) {
    float t = timer * 0.48;
    vec2 im = vec2(cos(mod(t, PI)), 0.02 - 0.06 * cos(t * 0.17)) * PI;
    return (rotY(-im.x) * rotX(im.y) * rotZ(0.32 * sin(t * 0.07))) * normalize(vec3(uv, 1.0));
}

vec3 ACESFitted(vec3 color) {
    color = color * ACES_INPUT_MAT;
    vec3 a = color * (color + 0.0245786) - 0.000090537;
    vec3 b = color * (0.983729 * color + 0.4329510) + 0.238081;
    return clamp((a / b) * ACES_OUTPUT_MAT, 0.0, 1.0);
}

void main() {
    float timer = 0.65 * CustomSkyInfo.z + 220.0;
    vec2 res = screenAspect();
    vec2 uv = centeredUv(texCoord, res) * 2.5;

    PolarCoords polar = computePolar(uv, res, timer);
    vec3 noisev = getNoise(uv, polar, timer);
    vec3 lcol = getLinesColor(polar, noisev, timer);
    vec4 planetc = planet(cam(uv, timer), timer);

    vec3 col = clamp(lcol * (planetc.a * 0.75 + 0.5 * min(12.0 * planetc.a, 1.0)) + planetc.rgb, 0.0, 1.0);
    vec3 overlay = col * (0.85 + 0.15 * col);
    overlay = clamp(overlay * 0.15 + overlay * overlay * 0.65 + (overlay * 0.7 + 0.3) * ACESFitted(overlay), 0.0, 1.0);

    fragColor = vec4(clamp(overlay * SkyColor.rgb, 0.0, 1.0) * clamp(SkyColor.a, 0.0, 1.0), 1.0);
}
