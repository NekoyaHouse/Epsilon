#version 410 core

layout(location = 0) in vec2 v_LocalPos;
layout(location = 1) in vec4 v_Color;
layout(location = 2) in vec4 v_OrbParams;

layout(location = 0) out vec4 fragColor;

void main() {
    float r = length(v_LocalPos);
    float aa = max(fwidth(r) * 1.5, 0.015);
    if (r >= 1.0) {
        discard;
    }

    float pulse = clamp(v_OrbParams.y, 0.0, 1.0);
    float coreRadius = clamp(v_OrbParams.z, 0.12, 0.60);
    float glowGain = max(v_OrbParams.w, 0.0);

    // Smooth radial cutoff reaching zero with zero slope at r = 1.0 (no quad borders)
    float edgeWindow = 1.0 - r * r;
    edgeWindow *= edgeWindow;

    // Softly feathered luminous sphere boundary so it melts naturally into the ribbon trail
    float sphereSoft = max(aa, coreRadius * 0.16);
    float sphereMask = 1.0 - smoothstep(coreRadius - sphereSoft, coreRadius + sphereSoft, r);

    // Analytical 3D sphere normal and optical depth (ray thickness = 2 * z)
    vec2 sp = v_LocalPos / coreRadius;
    float spDot = dot(sp, sp);
    float z = sqrt(max(0.0, 1.0 - min(spDot, 1.0)));
    vec3 normal = normalize(vec3(sp, max(z, 0.001)));

    // Subtle upper-left specular glint for 3D luminous bead volume
    const vec3 HALF_VEC = vec3(-0.191999, 0.298665, 0.934845);
    float specular = pow(max(dot(normal, HALF_VEC), 0.0), 18.0);

    // Lush glowing center + rich colored Fresnel rim
    float hotCore = pow(z, 1.9);
    float fresnelRim = pow(1.0 - z, 1.8);

    // Full volumetric corona & wide atmospheric halo
    float distFromCore = max(r - coreRadius * 0.55, 0.0);
    float innerCorona = exp(-distFromCore * distFromCore * 8.5) * edgeWindow;
    float outerHalo = exp(-r * r * 2.8) * edgeWindow;

    float pulseBoost = mix(0.93, 1.12, pulse);

    vec3 baseColor = v_Color.rgb;
    vec3 hotColor = mix(baseColor, vec3(1.0), 0.62);

    // 3D lit glowing orb radiance
    vec3 coreColor = mix(baseColor * 1.05, hotColor * 1.18, hotCore);
    coreColor += baseColor * (fresnelRim * 0.45);
    coreColor += vec3(1.0) * (specular * 0.26);

    // Wide soft halo radiance
    vec3 haloColor = baseColor * (innerCorona * 0.72 + outerHalo * 0.36);
    haloColor += hotColor * (innerCorona * 0.18);

    float alpha = v_Color.a;
    vec3 radiance = (coreColor * sphereMask + haloColor) * alpha * pulseBoost * glowGain;

    // Premultiplied-alpha dual-mode output:
    // - Halo is pure additive (alpha = 0)
    // - Sphere core keeps rich presence even against bright sky/terrain
    float coreAlpha = sphereMask * clamp(alpha * (0.48 + 0.32 * z), 0.0, 0.78);

    if (max(max(radiance.r, radiance.g), max(radiance.b, coreAlpha)) < 0.001) {
        discard;
    }

    fragColor = vec4(radiance, coreAlpha);
}
