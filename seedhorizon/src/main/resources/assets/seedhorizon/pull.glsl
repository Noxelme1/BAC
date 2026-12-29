// Goes into the terrain shaders of packs, see IrisTransformMixin: reads whole faces from a buffer, as lod.vsh does, and works out
// what packs expect of each corner. Four pairs of numbers for every face, see Mesher.PULLED. In the upper half of the second number:
// face | turned << 3 | starts with its second corner << 6 | sixteenths << 7 | water << 8 | plant << 9 | block light << 11
uniform usamplerBuffer seedhorizon_Faces;
layout(std140) uniform seedhorizon_Places { ivec4 seedhorizon_places[1024]; };
int seedhorizon_record = (gl_VertexID >> 2) * 4;
uvec2 seedhorizon_r0 = texelFetch(seedhorizon_Faces, seedhorizon_record).xy, seedhorizon_r1 = texelFetch(seedhorizon_Faces, seedhorizon_record + 1).xy;
uvec2 seedhorizon_r2 = texelFetch(seedhorizon_Faces, seedhorizon_record + 2).xy, seedhorizon_r3 = texelFetch(seedhorizon_Faces, seedhorizon_record + 3).xy;
ivec4 seedhorizon_tile = seedhorizon_places[gl_VertexID >> 12];
int seedhorizon_info = int(seedhorizon_r0.y >> 16), seedhorizon_face = seedhorizon_info & 7, seedhorizon_more = int(seedhorizon_r3.y >> 16);
int seedhorizon_corner = gl_VertexID + (seedhorizon_info >> 6 & 1) & 3;
bool seedhorizon_right = seedhorizon_corner >= 2, seedhorizon_top = seedhorizon_corner == 0 || seedhorizon_corner == 3;
int seedhorizon_plant = seedhorizon_info >> 9 & 3;
// In blocks from the corner of the tile.
vec3 seedhorizon_corner_place() {
    ivec2 reach = ivec2(seedhorizon_r1.x & 65535u, seedhorizon_r1.x >> 16);
    ivec3 p = ivec3(int(seedhorizon_r0.x << 16) >> 16, int(seedhorizon_r0.x) >> 16, int(seedhorizon_r0.y << 16) >> 16);
    int face = seedhorizon_face;
    bool fine = (seedhorizon_info & 128) != 0;
    vec3 shift = vec3(0.0f);
    if (seedhorizon_plant == 1 || seedhorizon_plant == 2) p += ivec3(seedhorizon_right ? reach.x : 0, seedhorizon_top ? 16 : 0, seedhorizon_right ? seedhorizon_plant == 2 ? -reach.y : reach.y : 0);
    else {
        int side = seedhorizon_right != (face == 1 || face == 3) ? reach.x : 0;
        if (face == 2 || face == 5) p += ivec3(side, 0, seedhorizon_top == (face == 5) ? reach.y : 0);
        else p += face == 0 || face == 3 ? ivec3(0, seedhorizon_top ? reach.y : 0, side) : ivec3(side, seedhorizon_top ? reach.y : 0, 0);
        // The green rim of a grass block, a hair in front of the dirt.
        if (seedhorizon_plant == 0 && seedhorizon_more != 0) {
            float o = float(seedhorizon_more) / 1024.0f;
            shift = vec3(face == 0 ? -o : face == 3 ? o : 0.0f, seedhorizon_top ? 0.0f : 0.78f, face == 1 ? -o : face == 4 ? o : 0.0f);
        }
    }
    float scale = fine ? 0.0625f : float(seedhorizon_tile.w & 16777215);
    return vec3(float(p.x) * scale, float(p.y) * (fine ? 0.0625f : 1.0f) - ((seedhorizon_info & 256) != 0 ? 1.0f / 9.0f : 0.0f), float(p.z) * scale) + shift;
}
vec2 seedhorizon_from = vec2(seedhorizon_r2.x & 65535u, seedhorizon_r2.x >> 16) / 65535.0f, seedhorizon_to = vec2(seedhorizon_r2.y & 65535u, seedhorizon_r2.y >> 16) / 65535.0f;
vec2 seedhorizon_uv() {
    bool right = seedhorizon_right, low = !seedhorizon_top;
    int way = seedhorizon_info >> 3 & 7;
    if ((way & 2) != 0 && (way < 4 || seedhorizon_face == 2)) {
        right = !right;
        low = !low;
    }
    if ((way & 1) != 0) {
        bool was = right;
        right = way < 4 ? low : !right;
        if (way < 4) low = !was;
    }
    return vec2(right ? seedhorizon_to.x : seedhorizon_from.x, low ? seedhorizon_to.y : seedhorizon_from.y);
}
vec2 seedhorizon_mid() {
    // Part of a picture on the ground.
    if (seedhorizon_plant == 3) return seedhorizon_from + (seedhorizon_to - seedhorizon_from) * (8.0f - vec2(seedhorizon_more & 31, seedhorizon_more >> 5 & 31)) / float(seedhorizon_more >> 10);
    return (seedhorizon_from + seedhorizon_to) * 0.5f;
}
int seedhorizon_lit = int(seedhorizon_r3.x >> (seedhorizon_corner * 8) & 255u);
vec3 seedhorizon_block = seedhorizon_corner_place();
vec4 seedhorizon_color = vec4(vec3(seedhorizon_r1.y & 255u, seedhorizon_r1.y >> 8 & 255u, seedhorizon_r1.y >> 16 & 255u) * (0.4f + 0.2f * float(seedhorizon_lit >> 6)), seedhorizon_r1.y >> 24) / 255.0f;
ivec2 seedhorizon_light = ivec2((seedhorizon_info >> 11 & 15) * 16, (seedhorizon_lit & 63) * 4);
ivec2 seedhorizon_entity = ivec2(int(seedhorizon_r3.y << 16) >> 16, -1);
vec4 seedhorizon_normal = vec4(seedhorizon_face == 0 ? -1.0f : seedhorizon_face == 3 ? 1.0f : 0.0f, seedhorizon_face == 5 ? -1.0f : seedhorizon_face == 2 ? 1.0f : 0.0f, seedhorizon_face == 1 ? -1.0f : seedhorizon_face == 4 ? 1.0f : 0.0f, 0.0f);
vec4 seedhorizon_tangent = seedhorizon_face == 0 || seedhorizon_face == 3 ? vec4(0.0f, 0.0f, 1.0f, 1.0f) : vec4(1.0f, 0.0f, 0.0f, 1.0f);
vec4 seedhorizon_picture = vec4(seedhorizon_uv(), 0.0f, 1.0f), seedhorizon_middle = vec4(seedhorizon_mid(), 0.0f, 1.0f);
