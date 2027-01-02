#version 410 core

#include <epsilon:custom_sky_world.glsl>

vec3 starField(vec3 ray, vec2 p, mat2 pixelStep, float phase) {
    // Turquoise emission clouds with bands of cool shadow and copper dust.
    vec2 drift = vec2(cos(phase), sin(phase));
    vec2 warp = vec2(cloud(p * 3.4), cloud(p * 3.4 - 15.3)) - 0.5;
    vec2 q = p + warp * 0.29;
    float folds = cloud(q * 6.3 + 0.09 * drift);
    float knots = cloud(q * 24.0 + warp - 0.12 * drift);
    float grain = cloud(q * 76.0 + folds);
    float gas = 0.52 * folds + 0.31 * knots + 0.17 * grain;
    float lane = ray.y - 0.57 * ray.x + 0.46 * ray.z + 1.02 * warp.x + 0.62 * (gas - 0.5);
    float band = exp2(-square(lane * 2.7));
    float dust = exp2(-square((lane + 0.21) * 6.4));
    float copper = exp2(-square((ray.y + 0.30 * ray.x + 0.51 * ray.z + warp.y + 0.36 * (gas - 0.5)) * 4.0));
    float cluster = smoothstep(0.36, 0.75, gas);
    vec3 sky = vec3(0.011, 0.027, 0.084);
    sky += vec3(0.055, 0.19, 0.47) * square(gas) * (1.3 + 3.1 * band);
    sky += vec3(0.18, 0.69, 0.80) * band * square(cluster);
    sky += vec3(0.29, 0.073, 0.13) * (1.1 - band) * square(folds);
    sky += vec3(0.60, 0.20, 0.07) * dust * square(cluster);
    sky += vec3(0.36, 0.089, 0.035) * copper * (0.13 + square(cluster));

    mat2 toPixels = inverse(pixelStep);
    float pixel = max(length(pixelStep[0]), length(pixelStep[1]));
    sky += stars(p + 4.7, toPixels, pixel, 21.0, phase, 0.25);
    sky += stars(p, toPixels, pixel, 52.0, phase, 0.34) * vec3(1.25, 1.1, 1.0);
    sky += stars(p + 1.7, toPixels, pixel, 113.0, phase, 0.44 + cluster * 0.22) * 2.2;
    sky += stars(p - 2.6, toPixels, pixel, 224.0, phase, 0.27 + cluster * 0.52) * (1.4 + 4.0 * band);

    return sky;
}

// Tapered segments give each column its own spine, cap and smaller offshoots.
float plume(vec2 p, vec3 a, vec3 b) {
    vec2 axis = b.xy - a.xy;
    float t = clamp(dot(p - a.xy, axis) / dot(axis, axis), 0.0, 1.0);
    return length(p - (a.xy + t * axis)) - mix(a.z, b.z, t);
}

float mergeCloud(float a, float b, float width) {
    return min(a, b) - 0.25 * width * square(max(1.0 - abs(a - b) / width, 0.0));
}

float pillars(vec2 p) {
    float mainColumn = plume(p, vec3(-0.45, -0.34, 0.18), vec3(-0.15, 0.369, 0.076));
    float hood = plume(p, vec3(-0.19, 0.405, 0.068), vec3(-0.035, 0.414, 0.043));
    hood = mergeCloud(hood, plume(p, vec3(-0.04, 0.425, 0.035), vec3(0.071, 0.378, 0.003)), 0.03);
    mainColumn = mergeCloud(mainColumn, hood, 0.055);
    mainColumn = mergeCloud(mainColumn, plume(p, vec3(-0.38, -0.22, 0.14), vec3(-0.42, -0.01, 0.058)), 0.07);
    mainColumn = mergeCloud(mainColumn, plume(p, vec3(-0.24, -0.18, 0.11), vec3(-0.085, 0.11, 0.01)), 0.05);

    float middle = plume(p, vec3(-0.092, -0.465, 0.158), vec3(0.196, 0.182, 0.041));
    middle = mergeCloud(middle, plume(p, vec3(0.18, 0.189, 0.04), vec3(0.251, 0.231, 0.018)), 0.034);
    middle = mergeCloud(middle, plume(p, vec3(0.04, -0.08, 0.067), vec3(0.005, 0.022, 0.014)), 0.034);

    float right = plume(p, vec3(0.135, -0.51, 0.142), vec3(0.391, 0.012, 0.045));
    right = mergeCloud(right, plume(p, vec3(0.366, 0.023, 0.044), vec3(0.448, 0.033, 0.009)), 0.025);
    float base = plume(p, vec3(-0.71, -0.77, 0.29), vec3(0.087, -0.64, 0.24));
    base = mergeCloud(base, plume(p, vec3(-0.43, -0.45, 0.165), vec3(-0.12, -1.14, 0.32)), 0.15);
    return mergeCloud(mergeCloud(mainColumn, middle, 0.06), mergeCloud(right, base, 0.075), 0.054);
}

// Premultiplied dust and emission fade together over the independent star field.
vec4 pillarLayer(vec2 p, mat2 pixelStep, float phase) {
    vec2 drift = vec2(sin(phase * 5.0), cos(phase * 5.0));
    vec2 warp = vec2(cloud(p * 5.1 + 8.3), cloud(p * 6.0 - 4.4)) - 0.5;
    vec2 q = p + 0.125 * warp;
    vec2 curl = vec2(cloud(q * 19.0 + drift * 0.073), cloud(q * 21.0 + 11.0)) - 0.5;
    vec2 shape = q + 0.049 * curl + (0.08 * warp + 0.24 * curl) * (1.0 - smoothstep(-1.16, -0.17, p.y));
    float detail = cloud(shape * 63.0 + 0.17 * drift);
    float soot = cloud(p * 126.0 + 4.2 * warp + 1.8 * curl);
    float d = pillars(shape);
    // Compare the warped outline with a sample toward the light to pick out
    // exposed shoulders while keeping the gaps and folded undersides in shadow.
    float edge = d + 0.026 * (detail - 0.5) + 0.017 * (soot - 0.5);
    float sun = smoothstep(-0.022, 0.061, pillars(shape + vec2(0.028, 0.06)) - d);
    float wisps = cloud(vec2(shape.x - 0.43 * shape.y, shape.y * 0.55) * 32.0 + curl);
    float textureLight = 0.38 * wisps + 0.28 * detail + 0.20 * soot + 0.14 * (curl.x + 0.5);
    float ridges = smoothstep(0.24, 0.79, textureLight + warp.y * 0.44);
    float rim = exp2(-abs(edge) * 95.0);
    float scatter = exp2(-abs(edge) * 18.0);
    float mask = 1.0 - smoothstep(-0.012, 0.016, edge);
    float exposed = (0.25 + 0.75 * sun) * (0.24 + 2.65 * square(ridges));
    float opacity = smoothstep(-1.15, -0.21, p.y + warp.y + 0.6 * curl.x);
    float hotGas = smoothstep(0.21, 0.76, wisps + curl.y * 0.46);

    vec3 shadow = mix(vec3(0.025, 0.038, 0.108), vec3(0.084, 0.022, 0.048), hotGas);
    vec3 dust = shadow + mix(vec3(0.25, 0.22, 0.31), vec3(0.72, 0.29, 0.096), hotGas) * square(ridges);
    dust += vec3(0.62, 0.27, 0.055) * exposed * scatter;
    float coverage = mask * (0.17 + 0.79 * opacity);
    vec3 light = dust * coverage;
    light += vec3(1.26, 0.77, 0.34) * rim * exposed * opacity;
    light += vec3(0.52, 0.22, 0.09) * scatter * exposed * (0.16 + 0.84 * opacity);
    light += vec3(0.64, 0.038, 0.008) * scatter * square(hotGas) * (0.43 + sun);

    // Young stars shine through the thinner pockets of the dust.
    float pixel = max(length(pixelStep[0]), length(pixelStep[1]));
    mat2 toPixels = inverse(pixelStep);
    light += stars(p, toPixels, pixel, 42.0, phase, 0.51) * vec3(1.96, 1.05, 0.47) * mask;

    // One fade every 12 seconds at default speed. Thin wisps recede first
    // and the dense cores linger until the end of the fade.
    float pulse = 0.5 + 0.5 * cos(phase * 10.0);
    float density = smoothstep(-0.04, 0.05, -edge + 0.08 * (wisps - 0.5));
    float fade = mix(square(pulse), 1.0 - square(1.0 - pulse), density);
    return vec4(light, coverage) * mix(0.30, 1.0, fade);
}

void main() {
    vec3 ray = normalize(skyDirection);
    float phase = CustomSkyInfo.z;
    vec3 sky = fullSky(ray, phase);
    // Project the formation around a point 30 degrees above the northern horizon.
    float facing = dot(ray.yz, vec2(0.5, -0.8660254));
    vec2 p = 2.0 * vec2(ray.x, dot(ray.yz, vec2(0.8660254, 0.5))) / max(1.0 + facing, 1.1);
    mat2 pixelStep = mat2(dFdx(p), dFdy(p));
    if (facing > 0.28) {
        vec4 layer = pillarLayer(p, pixelStep, phase) * smoothstep(0.28, 0.53, facing);
        sky = sky * (1.0 - layer.a) + layer.rgb;
    }
    fragColor = vec4((1.0 - exp2(-sky * 1.9 * SkyColor.a)) * SkyColor.rgb, 1.0);
}
