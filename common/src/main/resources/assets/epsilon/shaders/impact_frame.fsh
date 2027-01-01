#version 410 core

uniform sampler2D InputSampler;

layout(std140) uniform ImpactFrame {
    vec4 Frame;
    vec4 Accent;
    ivec2 Options;
};

layout(location = 0) in vec2 texCoord;
layout(location = 0) out vec4 fragColor;

float luma(vec3 color) {
    return dot(color, vec3(0.299, 0.587, 0.114));
}

float hash(float x) {
    x = fract(x * 0.1031);
    x *= x + 33.33;
    return fract(x * (x + x));
}

float strokes(float angle, float radius, float travel) {
    float sector = angle * 92.0;
    float seed = floor(sector);
    float tip = 0.11 + 0.39 * hash(seed + 3.0) + 0.14 * travel;
    float weight = hash(seed + 17.0);
    float width = clamp((radius - tip) * (0.04 + 0.68 * weight * weight), 0.0, 0.24);
    float offset = fract(sector) - mix(0.29, 0.61, hash(seed + 41.0));
    float stroke = 1.0 - smoothstep(width, width + 0.025, abs(offset));
    float thin = 1.0 - smoothstep(0.012, 0.035, abs(offset - width - 0.10));
    return stroke * smoothstep(tip, tip + 0.04, radius) + thin * smoothstep(tip + 0.09, tip + 0.18, radius) * step(0.35, weight);
}

void main() {
    vec2 size = vec2(textureSize(InputSampler, 0));
    vec2 delta = texCoord - Frame.xy;
    vec2 radial = delta * size / min(size.x, size.y);
    float radius = length(radial);
    float travel = 1.0 - pow(1.0 - Frame.z, 3.0);
    vec2 uv = texCoord - delta * (0.025 + 0.045 * travel);
    vec3 scene = texture(InputSampler, uv).rgb;
    vec3 black = vec3(0.015, 0.015, 0.025);
    vec3 color;

    if (Options.x == 2) {
        vec2 shift = delta * 0.035 * (1.0 - travel);
        vec3 split = vec3(texture(InputSampler, uv + shift).r, scene.g, texture(InputSampler, uv - shift).b);
        color = clamp((split - 0.42) * 1.8 + 0.5, 0.0, 1.0);
    } else {
        vec2 stepUV = max(1.0, size.y / 720.0) / size;
        float dx = luma(texture(InputSampler, uv + vec2(stepUV.x, 0.0)).rgb) - luma(texture(InputSampler, uv - vec2(stepUV.x, 0.0)).rgb);
        float dy = luma(texture(InputSampler, uv + vec2(0.0, stepUV.y)).rgb) - luma(texture(InputSampler, uv - vec2(0.0, stepUV.y)).rgb);
        float edge = smoothstep(0.09, 0.32, length(vec2(dx, dy)));
        float value = luma(scene);
        float tone = smoothstep(0.36, 0.44, value);
        vec2 grid = mat2(0.866, 0.5, -0.5, 0.866) * gl_FragCoord.xy / max(4.0, size.y / 170.0);
        float dotSize = 0.36 * (1.0 - smoothstep(0.40, 0.76, value));
        float dots = 1.0 - smoothstep(dotSize - 0.12, dotSize + 0.04, length(fract(grid) - 0.5));
        tone *= 1.0 - 0.75 * dots;
        tone = mix(tone, 1.0 - tone, edge);
        if (Options.x == 1) tone = 1.0 - tone;
        color = mix(black, Accent.rgb, tone);
    }

    float angle = atan(radial.y, radial.x + 1e-6);
    float arc = sin(3.0 * angle + travel) + 0.32 * sin(11.0 * angle);
    float wave = abs(radius - 0.16 - 0.44 * travel - 0.008 * sin(5.0 * angle));
    float ring = (1.0 - smoothstep(0.001, 0.004, wave - 0.005 * arc)) * smoothstep(-0.4, 0.3, arc);
    float lines = Options.y == 1 ? strokes(angle / 6.2831853 + 0.5, radius, travel) : 0.0;
    vec3 ink = luma(color) > 0.5 * luma(Accent.rgb) ? black : Accent.rgb;
    color = mix(color, ink, max(lines, ring * (1.0 - travel)));
    fragColor = vec4(color, Frame.w * (1.0 - smoothstep(0.22, 1.0, Frame.z)));
}
