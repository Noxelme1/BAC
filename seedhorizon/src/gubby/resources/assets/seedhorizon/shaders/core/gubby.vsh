#version 330
#extension GL_ARB_separate_shader_objects : require

layout(std140) uniform DynamicTransforms {
    mat4 ModelViewMat;
    mat4 TextureMat;
    vec4 ColorModulator;
    vec3 ModelOffset;
};
layout(std140) uniform Projection {
    mat4 ProjMat;
};

layout(location = 0) in vec3 Position;
layout(location = 1) in vec3 Normal;
layout(location = 2) in vec2 UV0;
layout(location = 3) in vec4 Color;

layout(location = 0) out vec3 normal;
layout(location = 1) out vec4 color;
layout(location = 2) out vec2 place;
layout(location = 3) out vec2 uv;

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
    // Behind the most distant land, but still in the right order within itself.
#ifdef BODY
    gl_Position.z = 1e-12 * (300.0 - gl_Position.w) * gl_Position.w;
#else
    gl_Position.z = 0.0;
#endif
    normal = mat3(ModelViewMat) * Normal;
    color = Color;
    uv = UV0;
    place = Position.xy;
}
