layout(std140) uniform GlslSandboxInfo {
    vec4 SandboxResolutionTime;
    vec4 SandboxMouse;
};

layout(location = 0) out vec4 fragColor;

#define resolution SandboxResolutionTime.xy
#define time SandboxResolutionTime.z
#define mouse SandboxMouse.xy
