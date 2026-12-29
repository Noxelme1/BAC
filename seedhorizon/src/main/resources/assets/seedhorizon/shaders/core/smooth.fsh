#version 330
#extension GL_ARB_separate_shader_objects : require

uniform sampler2D InSampler;

layout(location = 0) in float up;
layout(location = 0) out vec4 fragColor;

// An edge that is nearly level looks like stairs with long steps. For each pixel at one: find both ends of its step and mix in
// the other side by how much of the pixel a straight line through the middles of the steps would leave to it.

vec2 one;

float bright(vec3 c) { return dot(c, vec3(0.299, 0.587, 0.114)); }

float at(vec2 p) { return bright(textureLod(InSampler, p * one, 0.0).rgb); }

float next(ivec2 p) { return bright(texelFetch(InSampler, clamp(p, ivec2(0), textureSize(InSampler, 0) - 1), 0).rgb); }

void main() {
    ivec2 p = ivec2(gl_FragCoord.xy);
    one = 1.0 / vec2(textureSize(InSampler, 0));
    vec4 own = texelFetch(InSampler, p, 0);
    fragColor = own;
    float c = bright(own.rgb), n = next(p + ivec2(0, 1)), s = next(p - ivec2(0, 1)), e = next(p + ivec2(1, 0)), w = next(p - ivec2(1, 0));
    float most = max(c, max(max(n, s), max(e, w))), least = min(c, min(min(n, s), min(e, w)));
    if (most - least < max(0.045, most * 0.12)) return;

    float ne = next(p + ivec2(1, 1)), nw = next(p + ivec2(-1, 1)), se = next(p + ivec2(1, -1)), sw = next(p + ivec2(-1, -1));
    // Which way the brightness bends the most: across the edge.
    float upward = 2.0 * abs(n + s - 2.0 * c) + abs(ne + se - 2.0 * e) + abs(nw + sw - 2.0 * w);
    float aside = 2.0 * abs(e + w - 2.0 * c) + abs(ne + nw - 2.0 * n) + abs(se + sw - 2.0 * s);
    bool level = upward >= aside;
    vec2 along = level ? vec2(1.0, 0.0) : vec2(0.0, 1.0), across = along.yx;
    float a = level ? n : e, b = level ? s : w;
    if (abs(a - c) < abs(b - c)) {
        across = -across;
        a = b;
    }
    float jump = abs(a - c) * 0.25, middle = (a + c) * 0.5;

    // Half way between both sides a single look shows their mean. Where that changes, the step ends.
    vec2 from = vec2(p) + 0.5 + across * 0.5;
    float ahead = 0.0, behind = 0.0, endAhead = 0.0, endBehind = 0.0;
    bool goAhead = true, goBehind = true;
    float far = 0.0;
    for (int i = 0; i < REACH && (goAhead || goBehind); i++) {
        far += i < 6 ? 1.0 : 2.0;
        if (goAhead) {
            ahead = far;
            endAhead = at(from + along * far) - middle;
            goAhead = abs(endAhead) < jump;
        }
        if (goBehind) {
            behind = far;
            endBehind = at(from - along * far) - middle;
            goBehind = abs(endBehind) < jump;
        }
    }
    float near = min(ahead, behind), end = ahead < behind ? endAhead : endBehind;
    // Only on the side that sticks out at this end.
    float mixed = (end < 0.0) != (c < middle) && abs(end) >= jump ? 0.5 - near / (ahead + behind) : 0.0;

    // Dots and lines of a single pixel, as twigs far away.
    float around = (2.0 * (n + s + e + w) + ne + nw + se + sw) / 12.0;
    float alone = clamp(abs(around - c) / (most - least), 0.0, 1.0);
    mixed = max(mixed, alone * alone * (3.0 - 2.0 * alone) * 0.35);
    fragColor = vec4(textureLod(InSampler, (vec2(p) + 0.5 + across * mixed) * one, 0.0).rgb, own.a);
}
