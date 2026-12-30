#version 330
#extension GL_ARB_separate_shader_objects : require

uniform sampler2D InSampler;

layout(location = 0) in float up;
layout(location = 0) out vec4 fragColor;

vec3 at(ivec2 p) { return texelFetch(InSampler, clamp(p, ivec2(0), textureSize(InSampler, 0) - 1), 0).rgb; }

// Gives back a little of the sharpness that mixing takes, but nothing brighter or darker than what is around.
void main() {
    ivec2 p = ivec2(gl_FragCoord.xy);
    vec3 c = at(p), n = at(p + ivec2(0, 1)), s = at(p - ivec2(0, 1)), e = at(p + ivec2(1, 0)), w = at(p - ivec2(1, 0));
    vec3 sharp = c + (c * 4.0 - n - s - e - w) * SHARP;
    fragColor = vec4(clamp(sharp, min(c, min(min(n, s), min(e, w))), max(c, max(max(n, s), max(e, w)))), 1.0);
}
