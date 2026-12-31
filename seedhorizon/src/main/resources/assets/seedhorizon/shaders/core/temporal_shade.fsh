#version 330
#extension GL_ARB_separate_shader_objects : require

uniform sampler2D DepthSampler;
uniform sampler2D BeforeSampler;

layout(std140) uniform Moved {
    // From a place on this picture to the one before.
    mat4 back;
    // How far this picture was shifted, and whether there is one before it.
    vec4 shift;
    // Which picture it is, where fog hides the land, how much a pixel is at a distance of 1, and how dark it gets.
    vec4 shade;
};

layout(location = 0) in float up;
layout(location = 0) out vec4 fragColor;

// Soft shadows where land, trees and houses stand close together. Kept over time: brightness, distance as a power of 2, number of pictures.
// The depth of everything flat changes evenly along the picture. So if two points on opposite sides are nearer than the one between
// them on average, that one lies in a hollow. Nothing else has to be known, not even which way a surface looks.
const int PAIRS = 6;
// Of a block, and in the distance as a part of it, so that there are shadows of whole trees and hills.
const float NEARBY = 1.5, PART = 0.045, MOST = 0.12;

void main() {
    ivec2 p = ivec2(gl_FragCoord.xy), last = textureSize(DepthSampler, 0) - 1;
    vec2 size = vec2(last + 1);
    float depth = texelFetch(DepthSampler, p, 0).r;
    if (depth <= 0.0) {
        fragColor = vec4(1.0, 40.0, 0.0, 1.0);
        return;
    }
    // The near plane is at 0.05.
    float far = 0.05 / depth, reach = clamp(NEARBY / far, PART, MOST), wide = reach / shade.z;
    float turn = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715))) + shade.x * 0.61803399), start = fract(turn * 7.0 + shade.x * 0.75487767);
    float dark = 0.0;
    for (int i = 0; i < PAIRS; i++) {
        float angle = (float(i) + turn) * 3.14159265 / float(PAIRS), way = (float(i * 5 % PAIRS) + start) / float(PAIRS);
        way = max(way * way, 0.02);
        ivec2 to = ivec2(round(vec2(cos(angle), sin(angle)) * max(way * wide, 1.5)));
        ivec2 a = p + to, b = p - to;
        // Beyond the rim nothing is known.
        if (any(lessThan(min(a, b), ivec2(0))) || any(greaterThan(max(a, b), last))) continue;
        float mean = (texelFetch(DepthSampler, a, 0).r + texelFetch(DepthSampler, b, 0).r) * 0.5;
        float deep = (mean / depth - 1.0) / (length(vec2(to)) * shade.z);
        // What stands far in front has nothing to do with it.
        dark += clamp(deep - 0.05, 0.0, 1.0) * (1.0 - smoothstep(1.2, 4.0, deep));
    }
    float light = 1.0 - dark / float(PAIRS), n = 0.0;

    vec2 here = vec2(gl_FragCoord.x / size.x * 2.0 - 1.0, up) - shift.xy;
    vec4 there = back * vec4(here, depth, 1.0);
    vec2 way = (there.xy / there.w - here) * 0.5 * size;
    if (dFdy(up) < 0.0) way.y = -way.y;
    vec2 at = gl_FragCoord.xy + way;
    float log = log2(far);
    if (shift.z > 0.5 && there.w > 0.0 && all(greaterThan(at, vec2(0.0))) && all(lessThan(at, size))) {
        vec4 old = textureLod(BeforeSampler, at / size, 0.0);
        // Pixels at edges show one thing and then the other, so that is no reason to begin anew at once.
        n = min(old.b, mix(24.0, 64.0, clamp(1.0 - dot(way, way) * 100.0, 0.0, 1.0)));
        float off = abs(old.g - log2(far * there.w));
        n *= 1.0 - smoothstep(0.1, 0.4, off);
        light = mix(old.r, light, 1.0 / (n + 1.0));
    }
    fragColor = vec4(light, log, n + 1.0, 1.0);
}
