layout(std140) uniform CustomSky {
    vec4 SkyColor;
    vec4 BackgroundColor;
    vec4 CustomSkyInfo;
};

layout(location = 0) in vec3 skyDirection;
layout(location = 0) out vec4 fragColor;

const float TAU = 6.28318530718;

float square(float x) {
    return x * x;
}

// Hash lattice coordinates with integers so tiny stars stay put across frames.
vec4 random4(uvec4 x) {
    x ^= x >> 16u;
    x *= 0x7feb352du;
    x ^= x >> 15u;
    x *= 0x846ca68bu;
    x ^= x >> 16u;
    return vec4(x) * (1.0 / 4294967296.0);
}

uint cellId(vec2 p) {
    uvec2 cell = uvec2(ivec2(floor(p)));
    return cell.x + cell.y * 65537u;
}

float noise(vec2 p) {
    vec4 h = random4(cellId(p) + uvec4(0, 1, 65537, 65538));
    vec2 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    vec2 row = mix(h.xz, h.yw, f.x);
    return mix(row.x, row.y, f.y);
}

float cloud(vec2 p) {
    float n = 0.0;
    float weight = 0.52;
    for (int i = 0; i < 6; ++i) {
        n += weight * noise(p);
        p = mat2(1.65, 1.24, -1.24, 1.65) * p + 7.3;
        weight *= 0.49;
    }
    return n;
}

// Evaluate small star profiles in pixels so a wide FOV cannot stretch their cores.
vec3 stars(vec2 p, mat2 toPixels, float pixel, float scale, float phase, float density) {
    vec2 grid = p * scale;
    vec4 rnd = random4(cellId(grid) + uvec4(31, 8387, 17281, 47939));
    vec2 delta = toPixels * (fract(grid) - 0.16 - 0.68 * rnd.xy) / scale;
    float dist2 = dot(delta, delta);
    float radius2 = square((0.012 + 0.036 * square(rnd.z)) / (scale * pixel));
    float core = exp2(-dist2 / (radius2 + 0.36)) * radius2 / (radius2 + 0.36);
    float halo = exp2(-dist2 / (6.0 * radius2 + 0.36)) * 0.33 * radius2 / (6.0 * radius2 + 0.36);
    float glint = 0.8 + 0.2 * sin(TAU * rnd.w + phase * (17.0 + floor(25.0 * rnd.x)));
    vec3 tint = mix(vec3(0.38, 0.67, 1.0), vec3(1.0, 0.78, 0.98), rnd.x);
    return tint * (core + halo) * (0.22 + 3.6 * pow(rnd.z, 5.0)) * glint * step(rnd.w, density);
}

vec3 starField(vec3 ray, vec2 p, mat2 pixelStep, float phase);

// Overlap two stereographic maps just below the horizon. Each map stays clear
// of its singular pole, and the lower sky samples a different patch of stars.
vec3 fullSky(vec3 ray, float phase) {
    vec2 upper = ray.xz / max(1.0 + ray.y, 0.5);
    vec2 lower = -ray.zx / max(1.0 - ray.y, 0.5) + vec2(0.42, -0.28);
    // Derivatives must be taken before the per-fragment branches.
    mat2 upStep = mat2(dFdx(upper), dFdy(upper));
    mat2 downStep = mat2(dFdx(lower), dFdy(lower));
    float blend = smoothstep(-0.33, -0.10, ray.y);
    vec3 sky = vec3(0.0);
    if (blend > 0.0) sky += blend * starField(ray, upper, upStep, phase);
    if (blend < 1.0) sky += (1.0 - blend) * starField(ray, lower, downStep, phase);
    return sky;
}
