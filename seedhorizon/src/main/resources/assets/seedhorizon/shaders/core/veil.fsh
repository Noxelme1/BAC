#version 330
#extension GL_ARB_separate_shader_objects : require

// Each step half as big as the one before, the first one half as big as the picture: farthest and nearest depth.
uniform sampler2D Depth0;
uniform sampler2D Depth1;
uniform sampler2D Depth2;
uniform sampler2D Depth3;
uniform sampler2D Depth4;
uniform sampler2D Depth5;
// The camera, then eight pairs for each tile, see Veil.ask.
uniform usamplerBuffer Tiles;

layout(location = 0) in float up;
layout(location = 0) out vec4 hidden;

vec2 pair(int i) { return uintBitsToFloat(texelFetch(Tiles, i).xy); }

vec2 depth(int step, ivec2 at) {
    if (step == 0) return texelFetch(Depth0, at, 0).rg;
    if (step == 1) return texelFetch(Depth1, at, 0).rg;
    if (step == 2) return texelFetch(Depth2, at, 0).rg;
    if (step == 3) return texelFetch(Depth3, at, 0).rg;
    if (step == 4) return texelFetch(Depth4, at, 0).rg;
    return texelFetch(Depth5, at, 0).rg;
}

// As in lod.vsh.
vec3 bend(vec3 p, vec3 planet) {
    float way = length(p.xz), a = clamp((way - planet.y) / max(planet.x, 1.0), 0.0, 1.5);
    if (planet.x == 0.0 || a == 0.0) return p;
    float h = p.y - planet.z, s = sin(a * 0.5);
    return vec3(p.xz / way * (planet.y + (planet.x + h) * sin(a)), planet.z + h * cos(a) - 2.0 * planet.x * s * s).xzy;
}

// Which of the 16 parts of a tile lie behind something, one bit each.
void main() {
    vec2 size = pair(9);
    bool top = (up > 0.0) == (gl_FragCoord.y * 2.0 < 126.0);
    int tile = int(gl_FragCoord.y) * 64 + int(gl_FragCoord.x), at = 16 + tile * 8;
    hidden = vec4(0.0);
    vec2 more = pair(12);
    if (tile >= int(more.y)) return;
    vec2 corner = pair(at), wide = pair(at + 1);
    if (wide.x == 0.0) return;
    mat4 view = mat4(pair(0), pair(1), pair(2), pair(3), pair(4), pair(5), pair(6), pair(7));
    vec2 lens = pair(8), ball = pair(10), rest = pair(11);
    vec3 planet = vec3(ball, rest.x);
    float shift = rest.y, reach = more.x, beyond = pair(at + 2).x, part = wide.x * 0.25;
    int bits = 0;
    for (int i = 0; i < 16; i++) {
        uvec2 tops = texelFetch(Tiles, at + 3 + (i >> 2)).xy;
        uint high = ((i & 2) == 0 ? tops.x : tops.y) >> ((i & 1) * 16) & 65535u;
        if (high == 65535u) {
            bits |= 1 << i;
            continue;
        }
        // Things may stick out of their part a little, but not out of the tile.
        vec2 low = vec2(i & 3, i >> 2) * part;
        vec3 a = vec3(corner + max(low - 16.0, 0.0), wide.y).xzy - beyond, b = vec3(corner + min(low + part + 16.0, wide.x), wide.y + float(high)).xzy + beyond;
        vec2 least = vec2(1e9), most = vec2(-1e9);
        float closest = 1e30;
        for (int c = 0; c < 8; c++) {
            vec4 p = view * vec4(bend(vec3((c & 1) == 0 ? a.x : b.x, (c & 2) == 0 ? a.y : b.y, (c & 4) == 0 ? a.z : b.z), planet), 1.0);
            closest = min(closest, p.w);
            vec2 on = p.xy / max(p.w, 0.1);
            least = min(least, on);
            most = max(most, on);
        }
        // Behind the camera, or not all of it on the screen.
        if (closest < 0.1 || least.x <= -1.0 || least.y <= -1.0 || most.x >= 1.0 || most.y >= 1.0) continue;
        if (top) {
            float y = least.y;
            least.y = -most.y;
            most.y = -y;
        }
        vec2 from = (least + 1.0) * 0.5 * size, to = (most + 1.0) * 0.5 * size;
        // The nearest thing around decides how far the picture may shift.
        float near = 0.0;
        ivec2 last = (ivec2(size) + 63) / 64 - 1, lo = max(ivec2(from - 64.0) / 64, 0), hi = min(ivec2(to + 64.0) / 64, last);
        if ((hi.x - lo.x + 1) * (hi.y - lo.y + 1) > 200) continue;
        for (int y = lo.y; y <= hi.y; y++) for (int x = lo.x; x <= hi.x; x++) near = max(near, depth(5, ivec2(x, y)).g);
        float nearest = lens.y / (near + lens.x), room = shift / nearest;
        if (room > 64.0) continue;
        // Packs that smooth edges move the whole picture by up to a pixel.
        from = max(from - room - 1.5, 0.0);
        to = min(to + room + 1.5, size - 1.0);
        int step = 0;
        while (step < 5) {
            ivec2 n = (ivec2(to) >> step + 1) - (ivec2(from) >> step + 1) + 1;
            if (n.x * n.y <= 128) break;
            step++;
        }
        lo = ivec2(from) >> step + 1;
        hi = ivec2(to) >> step + 1;
        float limit = (closest - 1.0 - reach) / 1.001, far = 0.0;
        near = 0.0;
        bool covered = limit > 0.0;
        for (int y = lo.y; covered && y <= hi.y; y++) for (int x = lo.x; x <= hi.x; x++) {
            vec2 d = depth(step, ivec2(x, y));
            float away = lens.y / max(d.r + lens.x, 1e-30);
            far = max(far, away);
            near = max(near, d.g);
            if (away >= limit) {
                covered = false;
                break;
            }
        }
        // Next to an edge the camera soon sees what is behind the nearer thing, and nothing is known about that.
        if (covered && shift * ((near + lens.x) / lens.y - 1.0 / far) <= 4.0) bits |= 1 << i;
    }
    hidden = vec4(float(bits & 255), float(bits >> 8), 0.0, 255.0) / 255.0;
}
