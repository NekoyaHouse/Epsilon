#version 410 core

float msdfCoverage(vec3 d, vec2 dimensions, vec2 dx, vec2 dy) {
    float median = max(min(d.r, d.g), min(max(d.r, d.g), d.b));
    vec2 uvDeriv = max(abs(dx) + abs(dy), vec2(1e-8));
    float range = max(0.5 * dot(8.0 / dimensions, 1.0 / uvDeriv), 1.0);
    return clamp((median - 0.5) * range + 0.5, 0.0, 1.0);
}

layout(location = 0) out vec4 fragColor;
#ifdef VANILLA_GLYPH
layout(location = 0) in vec4 glyphColor;
layout(location = 1) in vec2 glyphUV;
uniform sampler2D Sampler0;

void main() {
    float alpha = msdfCoverage(texture(Sampler0, glyphUV).rgb, vec2(textureSize(Sampler0, 0)), dFdx(glyphUV), dFdy(glyphUV));
    fragColor = vec4(glyphColor.rgb, glyphColor.a * alpha);
    if (fragColor.a < 0.005) discard;
}
#else
layout(location = 7) flat in vec4 detail;
layout(location = 8) flat in vec4 arcMiddle;
layout(location = 9) flat in vec4 arcEnd;
layout(location = 10) flat in vec3 tint;
layout(location = 0) in vec2 position;
layout(location = 1) in vec4 color;
layout(location = 2) flat in vec4 rect;
layout(location = 3) flat in vec4 params;
layout(location = 4) flat in vec4 clipRect;
layout(location = 5) flat in vec4 material;
#ifdef UI_TEXTURES
layout(location = 6) in vec2 uv;
uniform sampler2D Sampler0;
uniform sampler2D Sampler1;
uniform sampler2D Sampler2;
uniform sampler2D Sampler3;
uniform sampler2D Sampler4;
uniform sampler2D Sampler5;
uniform sampler2D Sampler6;
uniform sampler2D Sampler7;

// Explicit gradients keep LOD well defined when adjacent primitives use different slots.
vec4 sampleSlot(vec2 uv, vec2 dx, vec2 dy, out vec2 dimensions) {
    switch (int(material.y)) {
        case 1: dimensions = vec2(textureSize(Sampler1, 0)); return textureGrad(Sampler1, uv, dx, dy);
        case 2: dimensions = vec2(textureSize(Sampler2, 0)); return textureGrad(Sampler2, uv, dx, dy);
        case 3: dimensions = vec2(textureSize(Sampler3, 0)); return textureGrad(Sampler3, uv, dx, dy);
        case 4: dimensions = vec2(textureSize(Sampler4, 0)); return textureGrad(Sampler4, uv, dx, dy);
        case 5: dimensions = vec2(textureSize(Sampler5, 0)); return textureGrad(Sampler5, uv, dx, dy);
        case 6: dimensions = vec2(textureSize(Sampler6, 0)); return textureGrad(Sampler6, uv, dx, dy);
        case 7: dimensions = vec2(textureSize(Sampler7, 0)); return textureGrad(Sampler7, uv, dx, dy);
        default: dimensions = vec2(textureSize(Sampler0, 0)); return textureGrad(Sampler0, uv, dx, dy);
    }
}

const float GLOW_SIGMA_SCALE = 0.65;
const float GLOW_ALPHA_POWER = 1.35;
const float GLOW_ALPHA_SCALE = 0.78;

float glyphAlpha(vec2 uv, vec2 screenDx, vec2 screenDy) {
    vec2 lower = params.xy;
    vec2 upper = params.zw;
    if (uv.x < lower.x || uv.y < lower.y || uv.x > upper.x || uv.y > upper.y) {
        return 0.0;
    }
    vec2 dimensions;
    return sampleSlot(uv, screenDx, screenDy, dimensions).r;
}

float blurredAlpha(vec2 uv, vec2 screenDx, vec2 screenDy, float radius) {
    float sigma = max(radius * GLOW_SIGMA_SCALE, 0.5);
    float sampleRadius = max(radius * 1.1, 1.0);
    float total = 0.0;
    float weightTotal = 0.0;

    for (int y = -4; y <= 4; y++) {
        for (int x = -4; x <= 4; x++) {
            vec2 offset = screenDx * (float(x) * sampleRadius * 0.25) + screenDy * (float(y) * sampleRadius * 0.25);
            float distanceSquared = float(x * x + y * y) * sampleRadius * sampleRadius * 0.0625;
            float weight = exp(-distanceSquared / (2.0 * sigma * sigma));
            total += glyphAlpha(uv + offset, screenDx, screenDy) * weight;
            weightTotal += weight;
        }
    }

    return total / max(weightTotal, 0.0001);
}

#ifdef UI_GLITCH
layout(std140) uniform GlitchData {
    vec4 Params0;
    vec4 Params1;
    vec4 Params2;
    vec4 Params3;
};

float rand(vec2 co) {
    return fract(sin(dot(co, vec2(12.9898, 78.233))) * 43758.5453);
}

vec2 screenPixelOffset(vec2 pixels, vec2 uvDx, vec2 uvDy) {
    return uvDx * pixels.x + uvDy * pixels.y;
}

vec4 glitchColor(vec2 uvDx, vec2 uvDy) {
    float chromX = Params0.x;
    float chromY = Params0.y;
    float glowRadius = max(Params0.z, 0.0);
    float glowIntensity = Params0.w;

    float sliceHeight = max(Params1.x, 1.0);
    float sliceAmount = Params1.y;
    float glitch = clamp(Params1.z, 0.0, 1.0);
    float scanlineStrength = Params1.w;

    vec3 neonColor = clamp(Params2.rgb, 0.0, 3.0);
    float noiseStrength = Params2.w;
    float time = Params3.x;

    float frame = floor(time * 60.0);
    float band = floor(gl_FragCoord.y / sliceHeight);
    float seed1 = rand(vec2(band, frame));
    float seed2 = rand(vec2(band + 17.0, frame + 11.0));
    float shiftPx = (seed1 - 0.5) * 2.0 * sliceAmount * glitch;
    float jumpPx = (seed2 - 0.5) * 2.0 * sliceAmount * 0.18 * glitch;
    vec2 shifted = uv + screenPixelOffset(vec2(shiftPx, jumpPx), uvDx, uvDy);

    vec2 chromaticOffset = screenPixelOffset(vec2(chromX, chromY) * (0.75 + 0.25 * glitch), uvDx, uvDy);
    float centerAlpha = glyphAlpha(shifted, uvDx, uvDy);
    float redAlpha = glyphAlpha(shifted + chromaticOffset, uvDx, uvDy);
    float greenAlpha = centerAlpha;
    float blueAlpha = glyphAlpha(shifted - chromaticOffset, uvDx, uvDy);
    vec3 core = neonColor * vec3(redAlpha, greenAlpha, blueAlpha);

    vec2 radiusX = screenPixelOffset(vec2(glowRadius, 0.0), uvDx, uvDy);
    vec2 radiusY = screenPixelOffset(vec2(0.0, glowRadius), uvDx, uvDy);
    vec2 radiusDiagonal = screenPixelOffset(vec2(glowRadius * 0.7071), uvDx, uvDy);
    vec2 radiusCross = screenPixelOffset(vec2(glowRadius * 0.7071, -glowRadius * 0.7071), uvDx, uvDy);
    float glowAlpha = 0.0;
    glowAlpha += glyphAlpha(shifted + radiusX, uvDx, uvDy);
    glowAlpha += glyphAlpha(shifted - radiusX, uvDx, uvDy);
    glowAlpha += glyphAlpha(shifted + radiusY, uvDx, uvDy);
    glowAlpha += glyphAlpha(shifted - radiusY, uvDx, uvDy);
    glowAlpha += glyphAlpha(shifted + radiusDiagonal, uvDx, uvDy);
    glowAlpha += glyphAlpha(shifted - radiusDiagonal, uvDx, uvDy);
    glowAlpha += glyphAlpha(shifted + radiusCross, uvDx, uvDy);
    glowAlpha += glyphAlpha(shifted - radiusCross, uvDx, uvDy);
    glowAlpha = pow(clamp(glowAlpha * 0.125, 0.0, 1.0), 1.15) * glowIntensity;

    float glowRed = glyphAlpha(shifted + chromaticOffset * 1.5, uvDx, uvDy);
    float glowGreen = centerAlpha;
    float glowBlue = glyphAlpha(shifted - chromaticOffset * 1.5, uvDx, uvDy);
    vec3 glow = neonColor * vec3(glowRed, glowGreen, glowBlue) * glowAlpha;

    float scanline = 1.0 - scanlineStrength * 0.10 * (0.5 + 0.5 * sin(gl_FragCoord.y * 2.4 + time * 24.0));
    float flicker = 0.92 + 0.08 * rand(vec2(frame, band));
    float noise = (rand(floor(gl_FragCoord.xy) + vec2(frame, frame * 1.37)) - 0.5) * noiseStrength * 0.06;

    float coverage = clamp(max(max(redAlpha, max(greenAlpha, blueAlpha)), glowAlpha * 0.65), 0.0, 1.0);
    float alpha = coverage * color.a;
    if (alpha < 0.001) {
        discard;
    }

    vec3 rgb = (core + glow) * scanline * flicker * color.rgb;
    rgb += vec3(max(noise, 0.0)) * coverage;
    return vec4(max(rgb, 0.0), alpha);
}
#endif
#endif

const float TAU = 6.28318530718;

float sdSegment(vec2 p, vec2 a, vec2 b) {
    vec2 pa = p - a;
    vec2 ba = b - a;
    float h = clamp(dot(pa, ba) / dot(ba, ba), 0.0, 1.0);
    return length(pa - ba * h);
}

vec4 arcColor() {
    vec2 center = detail.xy;
    float radius = detail.z;
    float halfStroke = detail.w;

    float start = params.x;
    float sweep = params.y;
    bool roundCap = params.z > 0.5;
    float gradientRotation = params.w;

    vec2 p = position - center;
    float angle = atan(p.y, p.x);

    float ring = abs(length(p) - radius) - halfStroke;

    float dist;
    if (sweep >= TAU - 0.0001) {
        dist = ring;
    } else {
        float rel = mod(angle - start, TAU);

        if (rel <= sweep) {
            dist = ring;
        } else {
            float gapMid = sweep + (TAU - sweep) * 0.5;
            float capAngle = rel < gapMid ? start + sweep : start;
            vec2 dir = vec2(cos(capAngle), sin(capAngle));

            if (roundCap) {
                dist = length(p - dir * radius) - halfStroke;
            } else {
                dist = sdSegment(p, dir * (radius - halfStroke), dir * (radius + halfStroke));
            }
        }
    }

    float delta = fwidth(dist);
    float alpha = 1.0 - smoothstep(-delta, delta, dist);

    float gradientPosition = mod(angle - gradientRotation, TAU) / TAU;
    vec4 gradientColor = gradientPosition <= 0.5
        ? mix(color, arcMiddle, gradientPosition * 2.0)
        : mix(arcMiddle, arcEnd, (gradientPosition - 0.5) * 2.0);

    vec4 result = vec4(gradientColor.rgb, gradientColor.a * alpha);
    if (alpha < 0.001) discard;
    return result;
}

#ifdef UI_SEGMENTS
layout(std140) uniform SegmentedShadowUniforms {
    vec4 ShadowColor;
    vec4 ShadowInfo;
    vec4 SegmentRects[64];
    vec4 SegmentRadii[64];
    vec4 SegmentColors[64];
};

float roundedRectDistance(vec2 position, vec4 rect, float radius) {
    vec2 halfSize = max(rect.zw * 0.5, vec2(0.0));
    vec2 center = rect.xy + halfSize;
    float r = clamp(radius, 0.0, min(halfSize.x, halfSize.y));
    vec2 distance = abs(position - center) - halfSize + r;
    return length(max(distance, 0.0)) + min(max(distance.x, distance.y), 0.0) - r;
}

float segmentedDistance(vec2 position, int count, out int nearestIndex) {
    float distance = 1e20;
    nearestIndex = 0;
    for (int i = 0; i < 64; i++) {
        if (i >= count) break;
        float d = roundedRectDistance(position, SegmentRects[i], SegmentRadii[i].x);
        if (d < distance) {
            distance = d;
            nearestIndex = i;
        }
    }
    return distance;
}

float axisStep(float t, float range) {
    return 1.0 / (1.0 + exp(4.0 * t / range));
}

vec4 segmentedShadow() {
    int count = int(ShadowInfo.y);
    float blurRadius = max(0.0, ShadowInfo.x);
    if (count <= 0 || blurRadius <= 0.0) discard;

    int nearestIndex;
    float dist = segmentedDistance(position, count, nearestIndex);

    float coverage = 0.0;
    for (int i = 0; i < 64; i++) {
        if (i >= count) break;
        vec4 rect = SegmentRects[i];
        float gx = axisStep(rect.x - position.x, blurRadius)
                 * axisStep(position.x - rect.x - max(rect.z, 0.0), blurRadius);
        float gy = axisStep(rect.y - position.y, blurRadius)
                 * axisStep(position.y - rect.y - max(rect.w, 0.0), blurRadius);
        coverage += gx * gy;
    }
    coverage = clamp(coverage, 0.0, 1.0);

    float shadowAlpha = coverage * step(0.0, dist);

    if (shadowAlpha <= 0.0) discard;

    vec4 colorA = SegmentColors[nearestIndex];
    vec4 colorB = SegmentColors[min(nearestIndex + 1, count - 1)];
    float rowTop = SegmentRects[nearestIndex].y;
    float rowHeight = max(0.0, SegmentRects[nearestIndex].w);
    float rowProgress = clamp((position.y - rowTop) / max(rowHeight, 1e-5), 0.0, 1.0);
    vec4 shadowColor = mix(colorA, colorB, rowProgress);

    return vec4(shadowColor.rgb, ShadowColor.a * shadowColor.a * shadowAlpha);
}
#endif

float roundDistance(vec4 radii) {
    vec2 halfSize = (rect.zw - rect.xy) * 0.5;
    vec2 p = position - (rect.xy + rect.zw) * 0.5;
    vec2 s = step(0.0, p);
    float r = clamp(mix(mix(radii.x, radii.w, s.y), mix(radii.y, radii.z, s.y), s.x),
                    0.0, min(halfSize.x, halfSize.y));
    vec2 q = abs(p) - halfSize + r;
    return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
}

float edgeCoverage(float d, vec2 gradient) {
    float major = max(max(gradient.x, gradient.y), 1e-5);
    float minor = min(gradient.x, gradient.y);
    float t = 0.5 * (major + minor) - abs(d);
    if (t <= 0.0) return d < 0.0 ? 1.0 : 0.0;
    float area = t < minor ? 0.5 * t * t / minor : t - 0.5 * minor;
    float coverage = area / major;
    return d < 0.0 ? 1.0 - coverage : coverage;
}

float chevron() {
    vec2 a = material.z > 0.5 ? detail.xy : rect.xy;
    vec2 ab = params.xy - a;
    vec2 ac = params.zw - a;
    vec2 ap = position - a;
    float det = ab.x * ac.y - ab.y * ac.x;
    if (abs(det) < 0.000001) discard;
    float v = (ap.x * ac.y - ap.y * ac.x) / det;
    float w = (ab.x * ap.y - ab.y * ap.x) / det;
    float d = min(min(v, w), 1.0 - v - w);
    float delta = max(length(vec2(dFdx(d), dFdy(d))), 0.000001);
    return smoothstep(-0.5 * delta, 0.5 * delta, d);
}

void main() {
    int kind = int(material.x);
    float style = material.z;
    vec4 result = color;
#ifdef UI_TEXTURES
    vec2 uvDx = dFdx(uv);
    vec2 uvDy = dFdy(uv);
#endif
#ifdef UI_SEGMENTS
    result = segmentedShadow();
#elif defined(UI_GLITCH)
    result = glitchColor(uvDx, uvDy);
#else
    if (kind == 6) {
        result = arcColor();
    } else if (kind == 0 || kind == 2) {
        float d = roundDistance(params);
        vec2 gradient = abs(vec2(dFdx(d), dFdy(d)));
        if (kind == 2) {
            if (d >= style) discard;
            const float edge = 1.0 / (1.0 + exp(4.0));
            float falloff = 0.5 * (1.0 / (1.0 + exp(4.0 * max(d, 0.0) / style)) - edge) / (0.5 - edge);
            result.a *= max(0.0, falloff) * edgeCoverage(-d, gradient);
            if (result.a <= 0.001) discard;
        } else {
            float halfStroke = 0.5 * style;
            result.a *= style < 0.0 ? edgeCoverage(d, gradient) : edgeCoverage(d - halfStroke, gradient) - edgeCoverage(d + halfStroke, gradient);
            if (result.a < 0.001) discard;
        }
    } else if (kind == 3) {
        result.a *= chevron();
        if (result.a < 0.001) discard;
    }
#ifdef UI_TEXTURES
    else if (kind == 7) {
        float blurred = blurredAlpha(uv, uvDx, uvDy, max(style, 0.001));
        result.a *= pow(clamp(blurred, 0.0, 1.0), GLOW_ALPHA_POWER) * GLOW_ALPHA_SCALE;
        if (result.a < 0.001) discard;
    } else if (kind == 4 || kind == 5) {
        vec2 dimensions;
        vec4 texel = sampleSlot(uv, uvDx, uvDy, dimensions);
        if (kind == 4) {
            result.a *= msdfCoverage(texel.rgb, dimensions, uvDx, uvDy);
            if (result.a < 0.005) discard;
        } else {
            result *= texel;
            float d = roundDistance(detail);
            float delta = fwidth(d);
            float coverage = 1.0 - smoothstep(-delta, delta, d);
            if (coverage < 0.001 || result.a < 0.01) discard;
            // The vanilla item atlas stores premultiplied RGB.
            if (style > 0.5) result.rgb /= texel.a;
            result.a *= coverage;
        }
    }
#endif
#endif
    // Clip after derivative calculations. Match the half-open hardware scissor.
    if (any(lessThan(gl_FragCoord.xy, clipRect.xy)) || any(greaterThanEqual(gl_FragCoord.xy, clipRect.zw))) discard;
    fragColor = vec4(result.rgb * tint, result.a * material.w);
}
#endif
