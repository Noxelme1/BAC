#version 330
#extension GL_ARB_separate_shader_objects : require

// Copied from the game: a file included here makes the compiler call back into Java, where the game once crashed.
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
layout(location = 1) in vec4 Color;
layout(location = 2) in vec2 UV0;
layout(location = 3) in ivec2 UV2;

uniform sampler2D Sampler2;

layout(location = 0) out vec3 relative;
layout(location = 1) out vec4 color;
layout(location = 2) out vec2 uv;

void main() {
    relative = Position + ModelOffset;
    gl_Position = ProjMat * ModelViewMat * vec4(relative, 1.0);
    uv = UV0;
#ifdef WINDOW
    color = Color;
#else
    color = Color * vec4(texture(Sampler2, clamp(vec2(UV2) / 256.0 + 0.5 / 16.0, 0.5 / 16.0, 15.5 / 16.0)).rgb, 1.0);
#endif
}
