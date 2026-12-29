#version 330
#extension GL_ARB_separate_shader_objects : require

layout(std140) uniform Fog {
    vec4 FogColor;
    float FogEnvironmentalStart;
    float FogEnvironmentalEnd;
    float FogRenderDistanceStart;
    float FogRenderDistanceEnd;
    float FogSkyEnd;
    float FogCloudsEnd;
};

float linear_fog_value(float at, float start, float end) { return at <= start ? 0.0 : at >= end ? 1.0 : (at - start) / (end - start); }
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
// Three for every face, see Mesher.COMPACT. In the upper half of the second number:
// face | log2(sprite size) << 3 | grass side << 7 | water << 8 (both: leaves; with open holes: water in ice) | sixteenths << 9 | block light << 10 | open holes << 14
// 128 in the highest byte of the tint: many faces in one, see Joiner.
// Light of a corner: sky light * 4 + 64 * how open it is.
uniform usamplerBuffer Faces;

uniform sampler2D Sampler0;
uniform sampler2D Sampler2;

// west, north, up, east, south, down like in the real game
const float SHADE[8] = float[8](0.6, 0.8, 1.0, 0.6, 0.8, 0.5, 1.0, 1.0);


// Whole numbers of 64 bits, low half first. The game picks the turn of a block's texture with them.
uint high(uint a, uint b) {
    uint al = a & 65535u, ah = a >> 16, bl = b & 65535u, bh = b >> 16, m = ah * bl + (al * bl >> 16), n = al * bh + (m & 65535u);
    return ah * bh + (m >> 16) + (n >> 16);
}
uvec2 times(uvec2 a, uvec2 b) { return uvec2(a.x * b.x, high(a.x, b.x) + a.x * b.y + a.y * b.x); }
uvec2 plus(uvec2 a, uint b) { return uvec2(a.x + b, a.y + (a.x + b < b ? 1u : 0u)); }

// Which of four ways the game lays the texture of the block there: Mth.getSeed, then the first number of a LegacyRandomSource.
int turn(ivec3 b) {
    int x = b.x * 3129871;
    uvec2 l = uvec2(x, x >> 31) ^ times(uvec2(b.z, b.z >> 31), uvec2(116129781u, 0u)) ^ uvec2(b.y, b.y >> 31);
    l = times(l, plus(times(l, uvec2(42317861u, 0u)), 11u));
    // The middle 48 bits of that are the seed.
    uvec2 seed = uvec2(l.x >> 16 | l.y << 16, l.y >> 16) ^ uvec2(0xDEECE66Du, 5u);
    return int(plus(times(seed, uvec2(0xDEECE66Du, 5u)), 11u).y >> 14 & 3u);
}

layout(location = 0) in vec2 across;
layout(location = 1) flat in int number;

layout(location = 0) out vec4 fragColor;

vec3 lightOf(uvec2 lights, int info, int corner) {
    int lit = int(lights.y >> (corner * 8) & 255u);
    return textureLod(Sampler2, vec2(float((info >> 10) & 15) + 0.5, float(lit & 63) * 0.25 + 0.5) / 16.0, 0.0).rgb * (0.4 + 0.2 * float(lit >> 6));
}

// ColorModulator carries the LOD settings: fog start, fog end, fade start, fade end.
void main() {
    uvec2 r0 = texelFetch(Faces, number * 3).xy, r1 = texelFetch(Faces, number * 3 + 1).xy, r2 = texelFetch(Faces, number * 3 + 2).xy;
    int info = int(r0.y >> 16), face = info & 7, how = int(r1.y >> 24 & 7u);
    // The same place as in the vertex shader, only anywhere between the corners.
    vec2 reach = vec2(float(r1.x & 65535u), float(r1.x >> 16));
    vec3 Position = vec3(float(int(r0.x << 16) >> 16), float(int(r0.x) >> 16), float(int(r0.y << 16) >> 16));
    vec2 inner = across;
    if (r1.y >> 31 != 0u) {
        // Many faces in one: what the one here looks like stands in a table.
        bool turned = face == 1 || face == 3, upright = face != 2;
        // 64: all cells of a row look the same, 8192: all of a column. Then there is one of them in the table.
        ivec2 cell = ivec2(1 << (info >> 3 & 7), 1 << (info >> 10 & 7)), cells = ivec2(reach) / cell, table = ivec2((info & 64) != 0 ? 1 : cells.x, (info & 8192) != 0 ? 1 : cells.y);
        vec2 on = vec2(turned ? 1.0 - across.x : across.x, upright ? across.y : 1.0 - across.y) * vec2(cells);
        ivec2 which = clamp(ivec2(floor(on)), ivec2(0), cells - 1);
        inner = clamp(on - vec2(which), 0.0, 1.0);
        if (turned) inner.x = 1.0 - inner.x;
        if (!upright) inner.y = 1.0 - inner.y;
        uvec2 looks = texelFetch(Faces, number * 3 + int(r2.y) + min(which.y, table.y - 1) * table.x + min(which.x, table.x - 1)).xy, picture = texelFetch(Faces, number * 3 + int(r2.x) + int(looks.y >> 25)).xy;
        r2 = uvec2(picture.x, looks.x);
        r1.y = looks.y & 33554431u;
        info = int(picture.y);
        how = int(looks.y >> 24 & 1u);
    }
    if (how > 1) Position += vec3(across.x * reach.x, across.y * 16.0, across.x * (how > 3 ? -reach.y : reach.y));
    else {
        float side = (face == 1 || face == 3 ? 1.0 - across.x : across.x) * reach.x;
        if (face == 2 || face == 5) Position += vec3(side, 0.0, (face == 5 ? across.y : 1.0 - across.y) * reach.y);
        else Position += face == 0 || face == 3 ? vec3(0.0, across.y * reach.y, side) : vec3(side, across.y * reach.y, 0.0);
    }
    ivec4 place = Place[number >> 10];
    ivec3 camera = ivec3(int(TextureMat[0].y) * 4096 + int(TextureMat[0].z), int(TextureMat[0].w), int(TextureMat[3].z) * 4096 + int(TextureMat[3].w));
    bool fine = (info & 512) != 0;
    float scale = fine ? 0.0625 : float(place.w & 16777215);
    vec3 block = vec3(Position.x * scale, Position.y * (fine ? 0.0625 : 1.0) - ((info & 49536) == 256 ? 1.0 / 9.0 : 0.0), Position.z * scale);
    vec3 relative = block + vec3(place.xyz - camera) + ModelOffset;
    // Between the corners the light goes straight, on each side of the diagonal for itself.
    vec3 light;
    if ((r2.y ^ (r2.y >> 8 | r2.y << 24)) == 0u) light = lightOf(r2, info, 0);
    else {
        float u = inner.x, v = inner.y;
        vec4 part = (how & 1) == 0 ? u + v < 1.0 ? vec4(v, 1.0 - u - v, u, 0.0) : vec4(1.0 - u, 0.0, 1.0 - v, u + v - 1.0) : u > v ? vec4(0.0, 1.0 - u, u - v, v) : vec4(v - u, 1.0 - v, 0.0, u);
        light = lightOf(r2, info, 0) * part.x + lightOf(r2, info, 1) * part.y + lightOf(r2, info, 2) * part.z + lightOf(r2, info, 3) * part.w;
    }
    light *= SHADE[face];
    vec2 at = face == 2 || face == 5 ? block.xz : vec2(face == 0 ? block.z : face == 3 ? -block.z : face == 1 ? -block.x : block.x, -block.y);
    // A big block shows its picture once.
    int big = fine || face == 6 ? 0 : place.w >> 24;
    at /= float(1 << big);
    if (face == 6) at = vec2(across.x, 1.0 - across.y);
    vec3 tint = vec3(r1.y & 255u, r1.y >> 8 & 255u, r1.y >> 16 & 255u) / 255.0;
    vec2 sprite = vec2(r2.x & 65535u, r2.x >> 16) / 65535.0;
    // The texture repeats every block. Gradients come from the unbroken coordinate, or seams would show.
    float pixels = float(1 << ((info >> 3) & 15));
    vec2 size = pixels / vec2(textureSize(Sampler0, 0)), alongX = dFdx(at), alongY = dFdy(at), dx = alongX * size, dy = alongY * size;
    vec2 part = clamp(fract(at), 0.002, 0.998);
    // Only where the pattern can be seen at all.
    if ((info & 33024) == 32768 && max(dot(alongX, alongX), dot(alongY, alongY)) < 0.06) {
        vec3 into = vec3(face == 0 ? 0.5 : face == 3 ? -0.5 : 0.0, face == 2 ? -0.5 : 0.0, face == 1 ? 0.5 : face == 4 ? -0.5 : 0.0);
        ivec3 cube = camera + ivec3(floor(relative - ModelOffset + into));
        // Big blocks are stacked from the sea on.
        if (big > 0) cube = ivec3(cube.x, cube.y - int(TextureMat[2].z), cube.z) >> ivec3(big);
        int k = turn(cube);
        bool mirrored = (info & 16384) != 0;
        if (mirrored ? face == 2 && k >= 2 : k >= 2) {
            part = 1.0 - part;
            dx = -dx;
            dy = -dy;
        }
        if ((k & 1) != 0) {
            if (mirrored) {
                part.x = 1.0 - part.x;
                dx.x = -dx.x;
                dy.x = -dy.x;
            } else {
                part = vec2(part.y, 1.0 - part.x);
                dx = vec2(dx.y, -dx.x);
                dy = vec2(dy.y, -dy.x);
            }
        }
    }
    vec2 inside = part * size;

    float dist = length(relative.xz);
#ifdef HOLES
    float fade = linear_fog_value(dist, ColorModulator.z, ColorModulator.w);
    // Interleaved gradient noise gives an order independent fade.
    float noise = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715))));
    if (fade > 0.0 && noise < fade) discard;
    // Dissolves in front of real chunks: 1 + how much is left, and where the render distance ends.
    if (TextureMat[2].w >= 1.0 && noise >= max(TextureMat[2].w - 1.0, smoothstep(TextureMat[3].x, TextureMat[3].y, max(dist, abs(relative.y))))) discard;
    // What gives way to another tile: -1 - how much has gone. The other one shows in just those pixels.
    if (TextureMat[2].w <= -1.0 && noise < -1.0 - TextureMat[2].w) discard;
#endif

    vec4 color = textureGrad(Sampler0, sprite + inside, dx, dy);
    if ((info & 384) == 128) {
        vec4 over = textureGrad(Sampler0, TextureMat[1].xy + inside, dx, dy);
        color = vec4(mix(color.rgb, over.rgb * tint, over.a), 1.0);
    } else {
        color.rgb *= tint;
#ifdef HOLES
        if ((info & 49408) == 16384) {
            if (color.a < 0.3) discard;
        } else
#endif
        if ((info & 384) != 256) {
#ifdef HOLES
            // Nearby one looks through them, at a second layer of leaves or out on the other side. Negative: the player does not want that.
            if ((info & 384) == 384 && color.a < 0.5 && TextureMat[0].x > 0.0 && max(dot(alongX, alongX), dot(alongY, alongY)) < 0.0256) discard;
#endif
            // Gaps between leaves show the leaves behind them. Those are not drawn, so darken the average instead.
            if (color.a < 0.5) color.rgb = textureLod(Sampler0, sprite + size * 0.5, log2(pixels)).rgb * tint * 0.55;
            color.a = 1.0;
        }
    }
    color.rgb *= light;

    float fog = linear_fog_value(dist, ColorModulator.x, ColorModulator.y);
    fog *= fog;
    // Vanilla's clear weather fog would hide everything beyond the real chunks, so only dense fog
    // (under water, in lava, blindness) is taken over.
    if (FogEnvironmentalEnd < 256.0) fog = max(fog, linear_fog_value(length(relative), FogEnvironmentalStart, FogEnvironmentalEnd));
    fragColor = vec4(mix(color.rgb, FogColor.rgb, fog), color.a);
}
