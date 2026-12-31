// Goes into the terrain shaders of packs, see IrisTransformMixin. The same as between in lod.vsh. What it needs lies where the
// texture matrix has no effect; without it the place stays as it is.
float seedhorizon_round(float over, float radius) { return radius == 0.0f ? 0.0f : radius > 0.0f ? clamp(over / radius, 0.0f, 1.5f) : clamp(over / radius, -2.6f, 0.0f); }
vec3 seedhorizon_between(vec2 d, vec2 p, vec2 from, float h, float radius, float edge) {
    float way = length(p), wayFrom = length(from), more = dot(d, p + from) / max(way + wayFrom, 0.001f);
    float a = seedhorizon_round(way - edge, radius), b = seedhorizon_round(wayFrom - edge, radius), most = radius > 0.0f ? 1.5f : 2.6f;
    if (a == 0.0f && b == 0.0f) return vec3(d.x, h, d.y);
    float turn = sin((a * b > 0.0f && abs(a) < most && abs(b) < most ? more / radius : a - b) * 0.5f), mid = (a + b) * 0.5f;
    float outward = min(way, edge) - min(wayFrom, edge) + 2.0f * radius * cos(mid) * turn + h * sin(a);
    vec2 side = (p * outward + (min(wayFrom, edge) + radius * sin(b)) * (d - from * (more / max(wayFrom, 0.001f)))) / max(way, 0.001f);
    return vec3(side.x, h * cos(a) - 2.0f * radius * sin(mid) * turn, side.y);
}
// See LodRenderer.sink.
float seedhorizon_sunk = 0.0f;
vec3 seedhorizon_place() {
    mat4 m = iris_transforms.TextureMat;
    if (m[2].x == 0.0f) return iris_Position;
    vec3 at = iris_Position * floor(m[3].z);
    vec2 way = at.xz + vec2(m[1].z, m[1].w), from = vec2(m[0].z, m[0].w);
    seedhorizon_sunk = fract(m[3].z) * 1024.0f * clamp((at.y + m[2].z) * -0.5f, 0.0f, 1.0f);
    return seedhorizon_between(way, from + way, from, at.y + m[2].z, m[2].y, m[2].x);
}
vec3 seedhorizon_position = seedhorizon_place();
