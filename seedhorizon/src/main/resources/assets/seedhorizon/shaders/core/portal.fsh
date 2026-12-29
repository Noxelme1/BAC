#version 330
#extension GL_ARB_separate_shader_objects : require

// Copied from the game: a file included here makes the compiler call back into Java, where the game once crashed.
layout(std140) uniform DynamicTransforms {
    mat4 ModelViewMat;
    mat4 TextureMat;
    vec4 ColorModulator;
    vec3 ModelOffset;
};

uniform sampler2D Sampler0;
#ifdef WINDOW
uniform sampler2D Sampler2;
#endif

layout(location = 0) in vec3 relative;
layout(location = 1) in vec4 color;
layout(location = 2) in vec2 uv;

layout(location = 0) out vec4 fragColor;

// TextureMat: plane of the portal, fog colour and start, x: fog end.
void main() {
#ifdef WINDOW
    // ColorModulator.x: how much of the view is there already. The rest is the ordinary surface.
    vec3 surface = texture(Sampler0, uv).rgb * color.rgb;
    vec3 view = texelFetch(Sampler2, ivec2(gl_FragCoord.xy), 0).rgb;
    fragColor = vec4(mix(surface, view, ColorModulator.x), 1.0);
#elif defined(SKY)
    // The horizon has the colour of the fog, as in the game.
    fragColor = vec4(mix(TextureMat[0].rgb, TextureMat[1].rgb, smoothstep(-0.02, 0.35, normalize(relative).y)), 1.0);
#else
    if (dot(vec4(relative, 1.0), TextureMat[0]) < 0.0) discard;
    vec4 c = texture(Sampler0, uv) * color;
#ifdef SOLID
    if (c.a < 0.5) discard;
    c.a = 1.0;
#endif
    float dist = length(relative), fog = clamp((dist - TextureMat[1].w) / max(TextureMat[2].x - TextureMat[1].w, 0.001), 0.0, 1.0);
    fragColor = vec4(mix(c.rgb, TextureMat[1].rgb, fog), c.a);
#endif
}
