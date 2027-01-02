#version 410 core

#include <epsilon:custom_sky_world.glsl>

// A twisted dust lane divides the broad nebula from its thin stream of stars.
vec3 galaxy(vec3 ray, vec2 p, out float dust) {
    float north = ray.y + 0.49 * ray.x - 0.18 * ray.z + 0.19 * ray.x * ray.z - 0.62;
    float south = -ray.y - 0.38 * ray.x + 0.46 * ray.z - 0.26 * ray.x * ray.z - 0.88;
    float latitude = max(north, south);
    vec2 warp = vec2(cloud(p * 3.1), cloud(p * 3.1 + 31.4)) - 0.5;
    vec2 q = p + 0.16 * warp;
    float h = latitude + 0.38 * warp.x + 0.18 * warp.y;
    float clouds = cloud(q * 11.0 + 2.2 * h);
    float grains = cloud(q * 54.0 + warp);
    float wisps = 0.65 * clouds + 0.35 * grains;
    float band = exp2(-square(h * 4.2));
    float vein = h + 0.23 * (wisps - 0.5);
    float lane = exp2(-square((vein + 0.018) * 28.0));
    float core = exp2(-square(vein * 10.0)) * smoothstep(0.26, 0.78, wisps);
    float stream = exp2(-square((latitude + 0.16 * warp.x + 0.09 * warp.y + 0.095) * 64.0));
    stream *= smoothstep(0.28, 0.68, clouds);
    dust = core * (0.4 + grains) + 2.8 * stream;

    vec3 tint = mix(vec3(0.09, 0.26, 0.82), vec3(0.46, 0.17, 0.85),
                    smoothstep(-0.25, 0.28, warp.y + 0.16 * ray.x));
    vec3 glow = tint * band * (0.18 + square(wisps) * 2.2);
    glow += vec3(0.66, 0.55, 1.15) * core * (0.35 + grains);
    glow *= 1.0 - 0.71 * lane;
    glow += vec3(0.65, 0.74, 1.0) * stream * square(grains) * 0.6;
    return glow;
}

// Keep the fine filaments close to the rim. Only diffuse light reaches higher.
vec3 curtain(float azimuth, float elevation, float phase, float offset, float edgeScale) {
    float a = azimuth + offset + elevation * 0.12;
    float fold = a + 0.13 * sin(4.0 * a + phase * 2.0) + 0.06 * sin(7.0 * a - phase * 3.0);
    float edge = 0.20 + 0.14 * sin(3.0 * fold + phase) + 0.064 * sin(7.0 * fold - phase * 2.0)
                 + 0.021 * sin(13.0 * fold + phase * 4.0);
    float sweep = a + 0.045 * sin(phase * 3.0 + 5.0 * a) + 0.08 * sin(phase * 2.0);
    vec2 arc = vec2(cos(sweep), sin(sweep));
    float height = elevation - edge + 0.026 * (noise(arc * 22.0) - 0.5);
    float ripple = mix(noise(arc * 72.0 + height * 5.0), noise(arc * 230.0), 0.36);
    float intensity = 0.12 + 0.88 * smoothstep(-0.78, 0.87, sin(fold * 4.0 - phase * 3.0));
    float mist = noise(arc * 10.0 + height * 7.0);
    float rim = exp2(-square(height * 49.0));
    float veil = smoothstep(-0.06, 0.05, height) * exp2(-square(height * 6.4));
    // Tighten the cutoff at the screen edges, where perspective magnifies the rays.
    float rayHeight = height * edgeScale;
    float rays = smoothstep(-0.012, 0.023, rayHeight) * (1.0 - smoothstep(0.023, 0.083, rayHeight));
    vec3 color = mix(vec3(0.02, 1.00, 0.78), vec3(0.11, 0.27, 0.96),
                     smoothstep(0.0, 0.18, height + 0.06 * sin(a * 5.0 + phase)));
    return color * intensity * (0.28 * rim + veil * (0.25 + 0.94 * mist) + 0.65 * rays * square(ripple));
}

vec3 jewel(vec2 p, mat2 shapeCorrection, vec2 center, float size, float phase) {
    vec2 v = shapeCorrection * (p - center) / size;
    float r2 = dot(v, v);
    if (r2 > 32.0) return vec3(0.0);
    v = abs(mat2(0.79, -0.613, 0.613, 0.79) * v);
    float flare = 0.9 + 0.1 * sin(phase * 12.0 + center.y * 32.0);
    float shape = (max(v.x, v.y) + 2.15 * min(v.x, v.y)) / flare;
    float star = 1.0 - smoothstep(0.91, 1.03, shape);
    vec3 light = vec3(0.015, 0.18, 0.70) * exp2(-r2 * 0.34);
    light += vec3(0.09, 0.48, 0.88) * exp2(-r2 * 3.0);
    vec3 crystal = mix(vec3(0.10, 0.83, 1.9), vec3(3.2, 4.0, 4.5), smoothstep(0.1, 0.89, shape));
    return (light + star * crystal) * flare;
}

vec3 starField(vec3 ray, vec2 p, mat2 pixelStep, float phase) {
    float dust;
    vec3 light = galaxy(ray, p, dust);
    float haze = square(cloud(p * 4.2 + 21.8));
    light += haze * (vec3(0.056, 0.092, 0.26) + vec3(0.0, 0.28, 0.45) * exp2(-square((ray.y - 0.17) * 5.0)));
    mat2 toPixels = inverse(pixelStep);
    float pixel = pixelSize(pixelStep);
    light += stars(p + 2.3, toPixels, pixel, 32.0, phase, 0.20);
    light += stars(p, toPixels, pixel, 87.0, phase, 0.21 + 0.47 * dust);
    const mat2 rotation = mat2(0.8, 0.6, -0.6, 0.8);
    light += stars(rotation * p - 4.2, toPixels * transpose(rotation), pixel, 242.0, phase, 0.08 + dust) * (0.77 + 3.6 * dust);

    mat2 shapeCorrection = toPixels * pixel;
    light += jewel(p, shapeCorrection, vec2(0.31, -0.60), 0.031, phase);
    light += jewel(p, shapeCorrection, vec2(-0.52, 0.18), 0.019, phase);
    light += jewel(p, shapeCorrection, vec2(0.20, 0.35), 0.015, phase);
    light += jewel(p, shapeCorrection, vec2(0.48, 0.08), 0.012, phase);

    return light;
}

void main() {
    float dirLen = length(skyDirection);
    vec3 ray = skyDirection / dirLen;
    float phase = CustomSkyInfo.z;
    float horizon = exp2(-sqrt(ray.y * ray.y + 0.004) * 4.8);
    vec3 sky = mix(vec3(0.012, 0.025, 0.091), vec3(0.052, 0.32, 0.72), horizon);
    sky += fullSky(ray, phase);
    if (abs(ray.y) < 0.97) {
        float azimuth = atan(ray.z, ray.x);
        float edgeScale = max(1.0, dirLen * 0.8);
        vec3 aurora = curtain(azimuth, ray.y, phase, 0.0, edgeScale);
        aurora += curtain(azimuth, ray.y - 0.13, -phase, 2.7, edgeScale) * vec3(0.8, 0.48, 0.77);
        aurora += curtain(azimuth, -ray.y - 0.16, phase + 1.9, 4.1, edgeScale) * vec3(1.4, 0.54, 1.05);
        sky += aurora * (1.0 - smoothstep(0.62, 0.97, abs(ray.y)));
    }
    fragColor = toneMapSky(sky);
}
