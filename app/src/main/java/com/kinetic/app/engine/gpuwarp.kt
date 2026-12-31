package com.kinetic.app.engine

internal const val WARP_SHADER = """#version 300 es
precision highp float;
precision highp int;
const float TAU = 6.2831855;
uniform sampler2D tex, map;
uniform int kind, edge;
uniform vec2 center, size;
uniform vec4 a, b, rect;
out vec4 color;
vec4 bilinear(vec2 q) {
    vec4 c = textureLod(tex, q / size, 0.0);
    if (edge == 1) return c;
    vec2 k = clamp(min(q + 0.5, size + 0.5 - q), 0.0, 1.0);
    return c * k.x * k.y;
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
vec2 bent(int style, float k, float u, float v) {
    float bell = 1.0 - u * u;
    float pi = TAU * 0.5;
    if (style == 0) return vec2(u * (1.0 - 0.3 * k * v), v - k * bell);
    if (style == 1) return vec2(u, v - k * bell * (v + 1.0) * 0.5);
    if (style == 2) return vec2(u, v - k * bell * (1.0 - v) * 0.5);
    if (style == 3) return vec2(u, v - k * bell);
    if (style == 4) return vec2(u, v * (1.0 + k * bell));
    if (style == 5) return vec2(u, v + k * bell * bell * (v + 1.0) * 0.5);
    if (style == 6) return vec2(u, v - k * bell * bell * (1.0 - v) * 0.5);
    if (style == 7) return vec2(u, v - 0.5 * k * sin(pi * u));
    if (style == 8) return vec2(u, v - 0.5 * k * sin(pi * u + 0.5 * pi * v));
    if (style == 9) return vec2(u, v * (1.0 + 0.5 * k * sin(pi * u)));
    if (style == 10) return vec2(u, v - 0.5 * k * sin(0.5 * pi * u));
    if (style == 12) return vec2(u * (1.0 + 0.5 * k * (1.0 - v * v)), v * (1.0 + 0.5 * k * bell));
    if (style == 13) return vec2(u * (1.0 - 0.5 * k * (1.0 - v * v)), v * (1.0 + 0.5 * k * bell));
    float r = sqrt(u * u + v * v);
    if (r >= 1.0) return vec2(u, v);
    if (style == 11) return vec2(u, v) * (1.0 + k * (1.0 - r * r));
    float ang = k * pi * (1.0 - r);
    return vec2(u * cos(ang) - v * sin(ang), u * sin(ang) + v * cos(ang));
}
vec2 forward(vec2 q) {
    vec2 n = q / a.xy;
    bool vertical = b.z > 0.5;
    if (vertical) n = n.yx;
    vec2 o = bent(int(b.y), a.z, n.x, n.y);
    if (vertical) o = o.yx;
    o.y *= 1.0 + 0.5 * a.w * o.x;
    o.x *= 1.0 + 0.5 * b.x * o.y;
    return o * a.xy;
}
void main() {
    vec2 q = gl_FragCoord.xy;
    vec2 d = q - center;
    vec2 s = q;
    if (kind == 8) {
        s = d;
        for (int i = 0; i < 12; i++) {
            vec2 f = forward(s);
            vec2 r = f - d;
            if (abs(r.x) + abs(r.y) < 0.01) break;
            vec2 x = (forward(s + vec2(0.05, 0.0)) - f) / 0.05;
            vec2 y = (forward(s + vec2(0.0, 0.05)) - f) / 0.05;
            float det = x.x * y.y - y.x * x.y;
            if (abs(det) < 1e-9) break;
            s -= vec2(y.y * r.x - y.x * r.y, x.x * r.y - x.y * r.x) / det;
        }
        vec2 miss = abs(forward(s) - d);
        color = vec4(s - d, miss.x + miss.y > 0.5 ? 0.0 : 1.0, 1.0);
        return;
    }
    if (kind == 9) {
        vec4 m = texelFetch(map, ivec2(q), 0);
        color = m.z > 0.5 ? bilinear(q + m.xy) : vec4(0.0);
        return;
    }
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
        color = mix(bilinear(s), texelFetch(tex, ivec2(q), 0), a.x);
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
