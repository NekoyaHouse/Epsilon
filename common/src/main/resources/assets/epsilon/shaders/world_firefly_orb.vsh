#version 410 core

layout(location = 0) in vec3 Position;
layout(location = 1) in vec2 UV0;
layout(location = 2) in vec4 Color;
layout(location = 3) in vec4 OrbParams;

layout(std140) uniform MeshData {
    mat4 u_Proj;
    mat4 u_ModelView;
};

layout(location = 0) out vec2 v_LocalPos;
layout(location = 1) out vec4 v_Color;
layout(location = 2) out vec4 v_OrbParams;

void main() {
    gl_Position = u_Proj * u_ModelView * vec4(Position, 1.0);
    v_LocalPos = UV0;
    v_Color = Color;
    v_OrbParams = OrbParams;
}
