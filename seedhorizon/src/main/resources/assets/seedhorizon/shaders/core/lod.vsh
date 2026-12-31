#version 330
#extension GL_ARB_separate_shader_objects : require

// Copied from the game: a file included here makes the compiler call back into Java, where the game once crashed.
layout(std140) uniform DynamicTransforms {
    mat4 ModelViewMat;
    mat4 TextureMat;
    vec4 ColorModulator;
    vec3 ModelOffset;
};
// Where the tiles are whose vertices lie in a page of the buffer, and how many blocks one step of their positions is, with the size of big blocks as a power of two from bit 24 on.
layout(std140) uniform Places {
    ivec4 Place[1024];
};
layout(std140) uniform Projection {
    mat4 ProjMat;
};

// Three for every face, see Mesher.COMPACT. In the upper half of the second number:
// face | log2(sprite size) << 3 | grass side << 7 | water << 8 (both: leaves; with open holes: water in ice) | sixteenths << 9 | block light << 10 | open holes << 14
// 128 in the highest byte of the tint: many faces in one, see Joiner.
// Light of a corner: sky light * 4 + 64 * how open it is.
uniform usamplerBuffer Faces;

// Millions of corners pass through here, but far fewer pixels are seen in the end. So a corner only finds its place, and all else is left to the pixels.
// To the right and up, from 0 to 1.
layout(location = 0) out vec2 across;
layout(location = 1) flat out int number;

// How far round the ball something lies: over: so far beyond the flat disc. A radius below 0 is the inside of a hollow ball.
float round_(float over, float radius) { return radius == 0.0 ? 0.0 : radius > 0.0 ? clamp(over / radius, 0.0, 1.5) : clamp(over / radius, -2.6, 0.0); }

// The same as bend(p) - bend(anchor), for places far away seen through the zoom: there p itself is only known to a sixteenth of
// a block, which would tear the faces apart. d: exact way on the map from the anchor, p and from: from the camera to both places,
// h: height above the sea. The anchor lies on the sea.
vec3 between(vec2 d, vec2 p, vec2 from, float h, float radius, float flatly) {
    float way = length(p), wayFrom = length(from), more = dot(d, p + from) / max(way + wayFrom, 0.001);
    float a = round_(way - flatly, radius), b = round_(wayFrom - flatly, radius), most = radius > 0.0 ? 1.5 : 2.6;
    if (a == 0.0 && b == 0.0) return vec3(d.x, h, d.y);
    float turn = sin((a * b > 0.0 && abs(a) < most && abs(b) < most ? more / radius : a - b) * 0.5), mid = (a + b) * 0.5;
    float out_ = min(way, flatly) - min(wayFrom, flatly) + 2.0 * radius * cos(mid) * turn + h * sin(a);
    vec2 side = (p * out_ + (min(wayFrom, flatly) + radius * sin(b)) * (d - from * (more / max(wayFrom, 0.001)))) / max(way, 0.001);
    return vec3(side.x, h * cos(a) - 2.0 * radius * sin(mid) * turn, side.y);
}

// Lays a point of the flat map onto the ball, like Globe.place. planet: radius (0: none), radius of the flat disc around the camera, sea level.
vec3 bend(vec3 p, vec3 planet) {
    float way = length(p.xz), a = round_(way - planet.y, planet.x);
    if (planet.x == 0.0 || a == 0.0) return p;
    float h = p.y - planet.z, s = sin(a * 0.5);
    return vec3(p.xz / way * (planet.y + (planet.x + h) * sin(a)), planet.z + h * cos(a) - 2.0 * planet.x * s * s).xzy;
}

void main() {
    number = gl_VertexIndex >> 2;
    uvec2 r0 = texelFetch(Faces, number * 3).xy, r1 = texelFetch(Faces, number * 3 + 1).xy;
    int info = int(r0.y >> 16), face = info & 7, how = int(r1.y >> 24 & 7u);
    // Counter-clockwise seen from outside, starting top left.
    int corner = gl_VertexIndex + (how & 1) & 3;
    bool right = corner >= 2, top = corner == 0 || corner == 3;
    ivec2 reach = ivec2(r1.x & 65535u, r1.x >> 16);
    ivec3 Position = ivec3(int(r0.x << 16) >> 16, int(r0.x) >> 16, int(r0.y << 16) >> 16);
    if (how > 1) Position += ivec3(right ? reach.x : 0, top ? 16 : 0, right ? how > 3 ? -reach.y : reach.y : 0);
    else {
        int side = right != (face == 1 || face == 3) ? reach.x : 0;
        if (face == 2 || face == 5) Position += ivec3(side, 0, top == (face == 5) ? reach.y : 0);
        else Position += face == 0 || face == 3 ? ivec3(0, top ? reach.y : 0, side) : ivec3(side, top ? reach.y : 0, 0);
    }
    ivec4 place = Place[gl_VertexIndex >> 12];
    ivec3 camera = ivec3(int(TextureMat[0].y) * 4096 + int(TextureMat[0].z), int(TextureMat[0].w), int(TextureMat[3].z) * 4096 + int(TextureMat[3].w));
    bool fine = (info & 512) != 0;
    float scale = fine ? 0.0625 : float(place.w & 16777215);
    vec3 block = vec3(float(Position.x) * scale, float(Position.y) * (fine ? 0.0625 : 1.0) - ((info & 49536) == 256 ? 1.0 / 9.0 : 0.0), float(Position.z) * scale);
    vec3 relative = block + vec3(place.xyz - camera) + ModelOffset;
    // Grass and flowers sink into the ground before they end.
    float sunk = face == 6 ? 2.1 * smoothstep(0.7, 1.0, length(relative) / abs(TextureMat[0].x)) : 0.0;
    relative.y -= sunk;
    // Where the anchor is seen from the camera; zero without one. What is much nearer than that is better off without.
    vec3 anchor = ModelViewMat[3].xyz, seen;
    if (anchor != vec3(0.0) && dot(relative, relative) * 4.0 > dot(anchor, anchor)) {
        ivec2 to = ivec2(TextureMat[1].zw);
        vec2 way = block.xz + vec2(place.xz - camera.xz - to);
        seen = anchor + mat3(ModelViewMat) * between(way, relative.xz, vec2(to) + ModelOffset.xz, block.y + float(place.y - int(TextureMat[2].z)) - sunk, TextureMat[2].x, TextureMat[2].y);
    } else seen = mat3(ModelViewMat) * bend(relative, vec3(TextureMat[2].xy, TextureMat[2].z - float(camera.y) + ModelOffset.y));
    gl_Position = ProjMat * vec4(seen, 1.0);
    across = vec2(right ? 1.0 : 0.0, top ? 1.0 : 0.0);
}
