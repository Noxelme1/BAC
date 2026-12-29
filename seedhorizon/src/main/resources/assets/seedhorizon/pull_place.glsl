// For faces from pull.glsl. The tile lies where its page says; the anchor and the height of the sea are in the texture matrix.
float seedhorizon_sunk = 0.0f;
vec3 seedhorizon_place() {
    mat4 m = iris_transforms.TextureMat;
    ivec2 anchor = ivec2(int(m[1].z) * 4096 + int(m[1].w), int(m[2].z) * 4096 + int(m[3].w));
    vec2 way = seedhorizon_block.xz + vec2(seedhorizon_tile.xz - anchor), from = vec2(m[0].z, m[0].w);
    float h = seedhorizon_block.y + float(seedhorizon_tile.y - int(floor(m[3].z)));
    seedhorizon_sunk = fract(m[3].z) * 1024.0f * clamp(h * -0.5f, 0.0f, 1.0f);
    return seedhorizon_between(way, from + way, from, h, m[2].y, m[2].x);
}
vec3 seedhorizon_position = seedhorizon_place();
