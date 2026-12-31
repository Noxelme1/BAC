#version 330
#extension GL_ARB_separate_shader_objects : require

uniform sampler2D InSampler;
#ifdef SHADED
uniform sampler2D ShadeSampler;
layout(std140) uniform Moved {
    mat4 back;
    vec4 shift;
    vec4 shade;
};
#endif

layout(location = 0) in float up;
layout(location = 0) out vec4 fragColor;

vec3 at(ivec2 p) { return texelFetch(InSampler, clamp(p, ivec2(0), textureSize(InSampler, 0) - 1), 0).rgb; }

#ifdef SHADED
// The mean of what is around at the same distance, as after a quick move there are only a few pictures to it.
float shadow(ivec2 p) {
    vec2 own = texelFetch(ShadeSampler, p, 0).rg;
    vec2 sum = vec2(own.r, 1.0);
    for (int y = -1; y <= 1; y++) for (int x = -1; x <= 1; x++) {
        vec2 c = texelFetch(ShadeSampler, clamp(p + ivec2(x, y), ivec2(0), textureSize(ShadeSampler, 0) - 1), 0).rg;
        sum += vec2(c.r, 1.0) * max(1.0 - abs(c.g - own.g) * 8.0, 0.0);
    }
    // Haze lies over the shadows as well.
    return 1.0 - (1.0 - sum.x / sum.y) * shade.w * (1.0 - smoothstep(0.25, 0.8, exp2(own.g) / shade.y));
}
#endif

// Gives back a little of the sharpness that mixing takes, but nothing brighter or darker than what is around.
void main() {
    ivec2 p = ivec2(gl_FragCoord.xy);
    vec3 c = at(p), n = at(p + ivec2(0, 1)), s = at(p - ivec2(0, 1)), e = at(p + ivec2(1, 0)), w = at(p - ivec2(1, 0));
    vec3 sharp = c + (c * 4.0 - n - s - e - w) * SHARP;
    fragColor = vec4(clamp(sharp, min(c, min(min(n, s), min(e, w))), max(c, max(max(n, s), max(e, w)))), 1.0);
#ifdef SHADED
    fragColor.rgb *= shadow(p);
#endif
}
