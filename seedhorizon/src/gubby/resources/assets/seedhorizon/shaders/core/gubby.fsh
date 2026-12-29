#version 330
#extension GL_ARB_separate_shader_objects : require

layout(std140) uniform DynamicTransforms {
    mat4 ModelViewMat;
    mat4 TextureMat;
    vec4 ColorModulator;
    vec3 ModelOffset;
};

layout(location = 0) in vec3 normal;
layout(location = 1) in vec4 color;
layout(location = 2) in vec2 place;
layout(location = 3) in vec2 uv;

uniform sampler2D Sampler0;

layout(location = 0) out vec4 fragColor;

void main() {
#ifdef BODY
    vec3 n = normalize(normal);
    if (n.z < 0.0) n = -n;
    float light = 0.5 + 0.5 * dot(n, normalize(vec3(-0.4, 0.8, 0.45))), rim = pow(1.0 - n.z, 2.5);
    // Parts without a picture have their place far outside of it.
    vec3 paint = uv.x < -5.0 ? color.rgb : texture(Sampler0, uv).rgb;
    vec3 c = paint * mix(vec3(0.78, 0.62, 0.42), vec3(1.0, 0.98, 0.9), light) + vec3(1.0, 0.7, 0.2) * rim * 0.35;
    fragColor = vec4(min(c, vec3(1.0)), ColorModulator.a);
#else
    float far = max(1.0 - length(place), 0.0);
    fragColor = vec4(vec3(1.0, 0.78, 0.35) * far * far * 0.75 * ColorModulator.a, 1.0);
#endif
}
