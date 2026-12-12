#version 410 core

layout(location = 0) in vec3 Position;

layout(std140) uniform MeshData {
    mat4 u_Proj;
    mat4 u_ModelView;
};

void main() {
    gl_Position = u_Proj * u_ModelView * vec4(Position, 1.0);
}
