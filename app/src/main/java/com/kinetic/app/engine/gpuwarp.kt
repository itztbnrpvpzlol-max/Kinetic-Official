package com.kinetic.app.engine

internal const val WARP_SHADER = """#version 300 es
precision highp float;
precision highp int;
const float TAU = 6.2831855;
uniform sampler2D tex;
uniform int kind, edge;
uniform vec2 center, size;
uniform vec4 a, b, rect;
out vec4 color;
vec4 get(ivec2 p) {
    ivec2 n = ivec2(size);
    if (edge == 1) p = clamp(p, ivec2(0), n - 1);
    else if (p.x < 0 || p.y < 0 || p.x >= n.x || p.y >= n.y) return vec4(0.0);
    return texelFetch(tex, p, 0);
}
vec4 bilinear(vec2 q) {
    vec2 f = q - 0.5;
    vec2 o = floor(f);
    vec2 t = f - o;
    ivec2 p = ivec2(o);
    return mix(mix(get(p), get(p + ivec2(1, 0)), t.x), mix(get(p + ivec2(0, 1)), get(p + ivec2(1, 1)), t.x), t.y);
}
float arc(float u) {
    float v = 2.0 * u - 1.0;
    return sqrt(max(1.0 - v * v, 0.0));
}
float wave(int type, float ph) {
    if (type == 1) return ph < 0.5 ? 1.0 : -1.0;
    if (type == 2) return 1.0 - 4.0 * abs(ph - 0.5);
    if (type == 3) return 2.0 * ph - 1.0;
    if (type == 4) return ph < 0.5 ? arc(ph * 2.0) : -arc(ph * 2.0 - 1.0);
    if (type == 5) return 2.0 * arc(fract(ph * 2.0)) - 1.0;
    if (type == 6) return 1.0 - 2.0 * arc(fract(ph * 2.0));
    return sin(ph * TAU);
}
float pinned(int pin, vec2 q) {
    float u = clamp((q.x - rect.x - 0.5) / max(rect.z - 1.0, 1.0), 0.0, 1.0);
    float v = clamp((q.y - rect.y - 0.5) / max(rect.w - 1.0, 1.0), 0.0, 1.0);
    float h = clamp(min(v, 1.0 - v) * 2.0, 0.0, 1.0);
    float w = clamp(min(u, 1.0 - u) * 2.0, 0.0, 1.0);
    if (pin == 1) return min(h, w);
    if (pin == 2) return min(length(vec2(u, v) - 0.5) * 2.0, 1.0);
    if (pin == 3) return u;
    if (pin == 4) return v;
    if (pin == 5) return 1.0 - u;
    if (pin == 6) return 1.0 - v;
    if (pin == 7) return h;
    if (pin == 8) return w;
    return 1.0;
}
void main() {
    vec2 q = gl_FragCoord.xy;
    vec2 d = q - center;
    vec2 s = q;
    if (kind == 0) {
        float len = length(d);
        if (len < a.x) {
            float t = 1.0 - len / a.x;
            float ang = -a.y * t * t;
            s = center + vec2(d.x * cos(ang) - d.y * sin(ang), d.x * sin(ang) + d.y * cos(ang));
        }
    } else if (kind == 1) {
        vec2 n = d / a.xy;
        float d2 = dot(n, n);
        if (d2 < 1.0) {
            float amt = a.z * pow(1.0 - d2, a.w) * 0.5;
            if (b.x > 0.5) {
                float ex = clamp(min(q.x - rect.x - 0.5, rect.x + rect.z - 0.5 - q.x) / b.y, 0.0, 1.0);
                float ey = clamp(min(q.y - rect.y - 0.5, rect.y + rect.w - 0.5 - q.y) / b.y, 0.0, 1.0);
                amt *= min(ex, ey);
            }
            s = center + n * a.xy * (1.0 - amt);
        }
    } else if (kind == 2) {
        float len = length(d);
        if (len < a.x && len > 0.0) {
            float n = len / a.x;
            s = center + d * (asin(n) / (TAU * 0.25) / n);
        }
    } else if (kind == 3) {
        float side = dot(d, a.xy);
        if (side > 0.0) s = q - 2.0 * side * a.xy;
    } else if (kind == 4) {
        s = mod(q - (center - size * 0.5), size);
        color = mix(bilinear(s), get(ivec2(q)), a.x);
        return;
    } else if (kind == 5) {
        float disp = wave(int(b.x), fract(dot(q, a.xy) / a.z + a.w)) * b.z * pinned(int(b.y), q);
        s = q + vec2(a.y, -a.x) * disp;
    } else if (kind == 6) {
        float len = length(d);
        if (len < a.x && len != 0.0) {
            float fall = 1.0 - len / a.x;
            float arg = len / a.y * TAU + a.w;
            float o = sin(arg) * a.z * fall;
            float t = b.x > 0.5 ? cos(arg) * a.z * fall * 0.5 : 0.0;
            vec2 u = d / len;
            s = q + vec2(u.x * o - u.y * t, u.y * o + u.x * t);
        }
    } else {
        vec2 half_ = size * 0.5;
        float rmax = min(half_.x, half_.y);
        vec2 p;
        if (a.y > 0.5) {
            vec2 e = q - half_;
            float ang = mod(atan(e.x, -e.y), TAU);
            p = vec2(ang / TAU * size.x, size.y - length(e) / rmax * size.y);
        } else {
            float ang = q.x / size.x * TAU;
            float r = (size.y - q.y) / size.y * rmax;
            p = half_ + vec2(r * sin(ang), -r * cos(ang));
        }
        s = q + (p - q) * a.x;
    }
    color = bilinear(s);
}"""
