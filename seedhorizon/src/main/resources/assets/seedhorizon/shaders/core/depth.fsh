#version 330
#extension GL_ARB_separate_shader_objects : require

uniform sampler2D InSampler;

layout(location = 0) in float up;
layout(location = 0) out vec4 farNear;

// The farthest and the nearest depth of 2 by 2 pixels; near is 1, the sky 0. See Veil.
void main() {
    ivec2 from = ivec2(gl_FragCoord.xy) * 2, last = textureSize(InSampler, 0) - 1;
    vec2 a = texelFetch(InSampler, from, 0).rg, b = texelFetch(InSampler, min(from + ivec2(1, 0), last), 0).rg;
    vec2 c = texelFetch(InSampler, min(from + ivec2(0, 1), last), 0).rg, d = texelFetch(InSampler, min(from + 1, last), 0).rg;
#ifdef FIRST
    a.g = a.r;
    b.g = b.r;
    c.g = c.r;
    d.g = d.r;
#endif
    farNear = vec4(min(min(a.r, b.r), min(c.r, d.r)), max(max(a.g, b.g), max(c.g, d.g)), 0.0, 0.0);
}
