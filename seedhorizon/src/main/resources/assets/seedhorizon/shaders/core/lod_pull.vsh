#version 330
#extension GL_ARB_separate_shader_objects : require

// Only a stand-in: Iris replaces this program by one of the pack's, see IrisPull and pull.glsl.
layout(std140) uniform seedhorizon_Places {
    ivec4 Place[1024];
};
uniform usamplerBuffer seedhorizon_Faces;

void main() {
    gl_Position = vec4(2.0 + float(texelFetch(seedhorizon_Faces, 0).x) * 0.0 + float(Place[0].x) * 0.0, 2.0, 2.0, 1.0);
}
