package com.kinetic.app.engine

internal const val STYLE_SHADER = """#version 300 es
precision highp float;
precision highp int;
uniform sampler2D tex, map;
uniform int kind, edge;
uniform vec2 center, size;
uniform vec4 a, b;
out vec4 color;
float luma(vec3 c) { return dot(c, vec3(0.2126, 0.7152, 0.0722)); }
vec4 fetch(ivec2 p) { return texelFetch(tex, clamp(p, ivec2(0), textureSize(tex, 0) - 1), 0); }
vec4 open(vec2 q) {
    vec2 k = clamp(min(q + 0.5, size + 0.5 - q), 0.0, 1.0);
    vec4 c = textureLod(tex, q / size, 0.0);
    return edge == 1 ? c : c * k.x * k.y;
}
vec3 straight(vec4 p) { return p.a > 0.000001 ? p.rgb / p.a : vec3(0.0); }
void main() {
    vec2 q = gl_FragCoord.xy;
    ivec2 at = ivec2(q);
    vec4 p = fetch(at);
    if (kind == 0) {
        int r = int(a.x);
        vec2 dir = a.zw;
        vec4 sum = vec4(0.0);
        for (int i = -r - 1; i <= r + 1; i++) {
            float w = abs(i) > r ? a.y : 1.0;
            if (w <= 0.0) continue;
            vec2 s = q + dir * float(i);
            if (edge == 1 || (s.x > 0.0 && s.y > 0.0 && s.x < size.x && s.y < size.y)) sum += fetch(ivec2(floor(s))) * w;
        }
        color = sum / (float(2 * r + 1) + 2.0 * a.y);
    } else if (kind == 1) {
        int n = int(a.w);
        vec4 sum = vec4(0.0);
        for (int i = 0; i < n; i++) sum += open(q + a.xy * ((float(i) / float(n - 1) - 0.5) * a.z));
        color = sum / float(n);
    } else if (kind == 2) {
        vec3 d = p.rgb - texelFetch(map, at, 0).rgb;
        vec3 o = p.rgb;
        for (int i = 0; i < 3; i++) if (abs(d[i]) * 255.0 >= a.y) o[i] = max(o[i] + d[i] * a.x, 0.0);
        float al = clamp(p.a, 0.0, 1.0);
        color = vec4(min(o, vec3(al)), al);
    } else if (kind == 3) {
        color = texelFetch(map, at, 0) + a * vec4(straight(p), p.a);
    } else if (kind == 4) {
        float al = clamp(p.a, 0.0, 1.0);
        color = vec4(clamp(p.rgb, 0.0, 1.0) * al, al);
    } else if (kind == 5) {
        color = vec4(floor(clamp(straight(p), 0.0, 1.0) * a.x + 0.5) / a.x * p.a, p.a);
    } else if (kind == 6) {
        color = vec4(vec3(luma(straight(p)) >= a.x ? p.a : 0.0), p.a);
    } else if (kind == 7) {
        float l[9];
        for (int i = 0; i < 9; i++) l[i] = luma(fetch(at + ivec2(i % 3 - 1, i / 3 - 1)).rgb);
        float gx = l[2] + 2.0 * l[5] + l[8] - l[0] - 2.0 * l[3] - l[6];
        float gy = l[6] + 2.0 * l[7] + l[8] - l[0] - 2.0 * l[1] - l[2];
        float e = min(length(vec2(gx, gy)), 1.0);
        float v = a.x > 0.5 ? e : 1.0 - e;
        color = mix(vec4(vec3(v * p.a), p.a), p, a.y);
    } else if (kind == 8) {
        float d = luma(textureLod(tex, (q + a.xy) / size, 0.0).rgb) - luma(textureLod(tex, (q - a.xy) / size, 0.0).rgb);
        float v = clamp(0.5 + d * a.z, 0.0, 1.0);
        color = mix(vec4(vec3(v * p.a), p.a), p, a.w);
    } else if (kind == 9) {
        if (p.a <= 0.0) { color = p; return; }
        vec3 c = straight(p);
        vec3 one = straight(textureLod(tex, (q + a.xy) / size, 0.0));
        vec3 two = straight(textureLod(tex, (q - a.xy) / size, 0.0));
        vec3 e = max(c + (one - two) * a.z, 0.0);
        color = vec4(mix(e, c, a.w) * p.a, p.a);
    } else if (kind == 10) {
        if (p.a <= 0.0) { color = p; return; }
        vec3 c = straight(p);
        int channel = int(a.y);
        float value = luma(c);
        if (channel == 2) {
            float hi = max(c.r, max(c.g, c.b));
            float lo = min(c.r, min(c.g, c.b));
            float l = (hi + lo) * 0.5;
            value = hi - lo <= 0.000001 ? 0.0 : (hi - lo) / (l > 0.5 ? 2.0 - hi - lo : hi + lo);
        }
        vec3 o = vec3(float((value >= a.x) != (a.z > 0.5)));
        float al = p.a;
        if (channel == 1) o = vec3(float((c.r >= a.x) != (a.z > 0.5)), float((c.g >= a.x) != (a.z > 0.5)), float((c.b >= a.x) != (a.z > 0.5)));
        if (channel == 3) { o = c; al = float((p.a >= a.x) != (a.z > 0.5)); }
        o = mix(o, c, a.w);
        al = al + (p.a - al) * a.w;
        color = vec4(o * al, al);
    } else if (kind == 11) {
        vec3 c = straight(p);
        vec3 o = vec3(float((c.r >= a.x) != (b.x > 0.5)), float((c.g >= a.y) != (b.y > 0.5)), float((c.b >= a.z) != (b.z > 0.5)));
        color = vec4(mix(o, c, a.w) * p.a, p.a);
    } else if (kind == 12) {
        color = fetch(ivec2((floor((q - 0.5) / a.xy) + 0.5) * a.xy));
    } else if (kind == 13) {
        bool across = a.y < 0.5;
        float cell = a.x;
        float along = (across ? q.x : q.y) - 0.5;
        int end = int(across ? size.x : size.y);
        float tile = floor(along / cell);
        int first = int(ceil(tile * cell));
        int last = max(min(int(ceil((tile + 1.0) * cell)), end), first + 1);
        int stride = max((last - first + 63) / 64, 1);
        vec4 sum = vec4(0.0);
        float count = 0.0;
        for (int i = first; i < last; i += stride) {
            sum += fetch(across ? ivec2(i, at.y) : ivec2(at.x, i));
            count += 1.0;
        }
        color = sum / count;
    } else {
        if (p.a <= 0.0) { color = p; return; }
        vec3 c = straight(p);
        float r = length(q - center) / a.y;
        float f = 1.0 / (1.0 + r * r);
        float k = 1.0 - a.x * (1.0 - f * f);
        if (a.z > 0.0) k += (1.0 - k) * a.z * clamp(luma(c), 0.0, 1.0);
        color = vec4(max(c * k, 0.0) * p.a, p.a);
    }
}"""
