#version 330
#extension GL_ARB_separate_shader_objects : require

layout(location = 0) out float up;

// One triangle over the whole picture.
void main() {
    vec2 p = vec2((gl_VertexIndex & 1) * 4 - 1, (gl_VertexIndex >> 1) * 4 - 1);
    up = p.y;
    gl_Position = vec4(p, 0.5, 1.0);
}
