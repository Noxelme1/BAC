#version 330
#extension GL_ARB_separate_shader_objects : require

uniform sampler2D InSampler;
uniform sampler2D DepthSampler;
uniform sampler2D BeforeSampler;

layout(std140) uniform Moved {
    // From a place on this picture to the one before.
    mat4 back;
    // How far this picture was shifted, and whether there is one before it.
    vec4 shift;
};

layout(location = 0) in float up;
layout(location = 0) out vec4 fragColor;

// See Temporal. In alpha: how many pictures are in the mean.
// Nearby is where animals and flowing water are, and its pixels are bigger than those of the screen.
const float NEAR = 8.0, FAR = 16.0, FAR_STILL = 64.0;

// Brightness and two colours, as the eye sees brightness much finer.
vec3 split(vec3 c) { return vec3(dot(c, vec3(0.25, 0.5, 0.25)), 0.5 * (c.r - c.b), dot(c, vec3(-0.25, 0.5, -0.25))); }
vec3 join(vec3 c) { return vec3(c.x + c.y - c.z, c.x + c.z, c.x - c.y - c.z); }

// Between the pixels with a cubic curve, as straight mixing blurs more with every picture.
vec3 kept(vec2 at, vec2 size) {
    vec2 middle = floor(at - 0.5) + 0.5, f = at - middle;
    vec2 w0 = f * (-0.5 + f * (1.0 - 0.5 * f)), w1 = 1.0 + f * f * (-2.5 + 1.5 * f), w2 = f * (0.5 + f * (2.0 - 1.5 * f)), w3 = f * f * (-0.5 + 0.5 * f);
    vec2 w = w1 + w2, a = (middle - 1.0) / size, b = (middle + w2 / w) / size, c = (middle + 2.0) / size;
    vec4 sum = vec4(textureLod(BeforeSampler, b, 0.0).rgb, 1.0) * w.x * w.y;
    sum += vec4(textureLod(BeforeSampler, vec2(b.x, a.y), 0.0).rgb, 1.0) * w.x * w0.y;
    sum += vec4(textureLod(BeforeSampler, vec2(b.x, c.y), 0.0).rgb, 1.0) * w.x * w3.y;
    sum += vec4(textureLod(BeforeSampler, vec2(a.x, b.y), 0.0).rgb, 1.0) * w0.x * w.y;
    sum += vec4(textureLod(BeforeSampler, vec2(c.x, b.y), 0.0).rgb, 1.0) * w3.x * w.y;
    return max(sum.rgb / sum.a, 0.0);
}

void main() {
    ivec2 p = ivec2(gl_FragCoord.xy), last = textureSize(InSampler, 0) - 1;
    vec2 size = vec2(last + 1);
    vec3 own = texelFetch(InSampler, p, 0).rgb;

    // The nearest thing around says where the pixel came from, so that edges move with what is in front.
    float depth = texelFetch(DepthSampler, p, 0).r;
    for (int i = 0; i < 4; i++) depth = max(depth, texelFetch(DepthSampler, clamp(p + ivec2(i & 1, i >> 1) * 2 - 1, ivec2(0), last), 0).r);
    vec2 here = vec2(gl_FragCoord.x / size.x * 2.0 - 1.0, up) - shift.xy;
    vec4 there = back * vec4(here, depth, 1.0);
    vec2 way = (there.xy / there.w - here) * 0.5 * size;
    if (dFdy(up) < 0.0) way.y = -way.y;
    vec2 at = gl_FragCoord.xy + way;
    if (shift.z < 0.5 || there.w <= 0.0 || any(lessThan(at, vec2(0.0))) || any(greaterThan(at, size))) {
        fragColor = vec4(own, 1.0);
        return;
    }

    vec3 mean = vec3(0.0), square = vec3(0.0), least = vec3(9.0), most = vec3(-9.0);
    for (int y = -1; y <= 1; y++) for (int x = -1; x <= 1; x++) {
        vec3 c = split(texelFetch(InSampler, clamp(p + ivec2(x, y), ivec2(0), last), 0).rgb);
        mean += c;
        square += c * c;
        least = min(least, c);
        most = max(most, c);
    }
    mean /= 9.0;
    // Far away nothing changes while the camera stands still, so there is no need to be strict, and the picture gets calm. The near plane is at 0.05.
    float far = smoothstep(48.0, 256.0, 0.05 / max(depth, 1e-9)), still = far * clamp(1.0 - dot(way, way) * 100.0, 0.0, 1.0);
    vec3 spread = sqrt(max(square / 9.0 - mean * mean, 0.0)) * (1.5 + still * 2.0) + 0.004;
    vec3 old = split(kept(at, size));
    // Only what could be here now: land that has just come out from behind something has another colour.
    vec3 fits = clamp(old, max(least, mean - spread), min(most, mean + spread));
    float n = min(textureLod(BeforeSampler, at / size, 0.0).a, mix(mix(NEAR, FAR, far), FAR_STILL, still));
    n = mix(n, min(n, 4.0), clamp(distance(fits, old) * 4.0, 0.0, 1.0) * (1.0 - still));
    fragColor = vec4(mix(join(fits), own, 1.0 / (n + 1.0)), n + 1.0);
}
