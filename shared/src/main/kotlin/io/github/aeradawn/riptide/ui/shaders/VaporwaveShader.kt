package io.github.aeradawn.riptide.ui.shaders

// Vaporwave backdrop: low-poly hills with glowing edges under a striped sun.
// Cut-down port of "another synthwave sunset thing" by stduhpf (Shadertoy); credit and the
// author's permission are in THIRD_PARTY_NOTICES.md. Changes from the original, all for cost:
// 40/80 steps instead of 500, no motion blur / AA / sound / stereo / city, 2 terrain lookups
// for the normal instead of 3, one-layer stars, no stars in reflections.
// Same source runs as AGSL (Android 13+) and SkSL (PC). Uniforms:
//   iResolution, iTime (frozen for reduced motion), uIntensity 0..1,
//   uSky (upper sky), uHaze (horizon), uGlow (hill edges), uSun.
object VaporwaveShader {
    const val STEPS_PHONE = 40
    const val STEPS_PC = 80

    fun source(steps: Int): String = "const int STEPS = $steps;\n" + BODY

    private const val BODY = """
uniform float2 iResolution;
uniform float iTime;
uniform float uIntensity;
uniform float3 uSky;
uniform float3 uHaze;
uniform float3 uGlow;
uniform float3 uSun;

const float SPEED = 2.0; // original 10 felt far too fast as a background

float hash21(float2 co) { return fract(sin(dot(co, float2(1.9898, 7.233))) * 45758.5433); }

float pow512(float a) {
    a *= a; a *= a; a *= a; a *= a; a *= a; a *= a; a *= a; a *= a;
    return a * a;
}

// Height of one lattice point: flat valley in the middle, a slow wave rolling through the hills.
float height(float2 uv, float t) {
    float a = smoothstep(1.0, 8.0, abs(uv.x));
    if (a <= 0.0) return 0.0;
    float w = 1.0 - 0.4 * pow512(0.51 + 0.49 * sin((0.02 * (uv.y + 0.5 * uv.x) - t) * 2.0));
    float h = hash21(uv);
    return a * h * sqrt(h) * w;
}

// Triangle-lattice noise: x = height, y = distance to the nearest triangle edge.
float2 trinoise(float2 uv, float t) {
    uv.x *= 1.2247449;
    uv.y -= 0.5 * uv.x;
    float2 d = fract(uv);
    uv -= d;
    bool c = d.x + d.y > 1.0;
    float2 dd = 1.0 - d;
    float2 da = c ? dd : d;
    float2 db = c ? d : dd;
    float nn = height(uv + (c ? 1.0 : 0.0), t);
    float n2 = height(uv + float2(1.0, 0.0), t);
    float n3 = height(uv + float2(0.0, 1.0), t);
    float nmid = mix(n2, n3, d.y);
    float ns = mix(nn, c ? n2 : n3, da.y);
    float dx = da.x / db.y;
    float edge = min(min((1.0 - dx) * db.y, da.x), da.y);
    return float2(mix(ns, nmid, dx), edge);
}

float2 map(float3 p, float t) {
    float2 n = trinoise(p.xz, t);
    return float2(p.y - 2.0 * n.x, n.y);
}

// Returns (distance, edge); distance < 0 = sky.
float2 intersect(float3 ro, float3 rd, float t) {
    float d = 0.0;
    for (int i = 0; i < STEPS; i++) {
        float3 p = ro + d * rd;
        float2 s = map(p, t);
        if (abs(s.x) < 0.003 * d) return float2(d, s.y);
        d += s.x * 0.6;
        if (d > 60.0 || p.y > 2.0) break;
    }
    return float2(-1.0, 0.0);
}

float3 sky(float3 rd, float3 ld, bool stars) {
    float haze = exp2(-5.0 * (abs(rd.y) - 0.2 * dot(rd, ld)));
    float st = 0.0;
    if (stars && rd.y > 0.0) {
        float2 sp = rd.xy / (rd.z + 1.0) * 140.0;
        float2 q = fract(sp) - 0.5;
        st = step(hash21(floor(sp)), 0.03) * smoothstep(0.2, 0.0, length(q)) * (1.0 - min(haze, 1.0));
    }
    float3 col = clamp(mix(uSky, uHaze, haze) + st, 0.0, 1.0);
    // Striped sun: bands get thicker towards the bottom.
    float sun = smoothstep(0.21, 0.2, distance(rd, ld));
    if (sun > 0.0) {
        float a = sin(3.1 * exp(-(rd.y - ld.y) * 14.0));
        col = mix(col, uSun * 0.75, sun * smoothstep(-0.8, 0.0, a));
    }
    return col;
}

half4 main(float2 fragCoord) {
    float2 uv = (2.0 * fragCoord - iResolution) / iResolution.y;
    uv.y = -uv.y; // canvas y points down
    float t = mod(iTime, 4000.0);
    float3 ro = float3(0.0, 1.0, -20000.0 + t * SPEED);
    float3 rd = normalize(float3(uv, 4.0 / 3.0));
    float3 ld = normalize(float3(0.0, 0.125 + 0.05 * sin(0.1 * t), 1.0));

    float2 hit = intersect(ro, rd, t);
    float d = hit.x;
    float3 col;
    if (d < 0.0) {
        col = sky(rd, ld, true);
    } else {
        float3 p = ro + d * rd;
        // Height doesn't depend on y, so the normal needs only x and z differences.
        const float e = 0.005;
        float a = map(p, t).x;
        float3 n = normalize(float3(map(p + float3(e, 0.0, 0.0), t).x - a, e,
                                    map(p + float3(0.0, 0.0, e), t).x - a));
        float diff = dot(n, ld) + 0.1 * n.y;
        col = float3(0.1, 0.11, 0.18) * diff;
        float3 rf = sky(reflect(rd, n), ld, false);
        col = mix(col, rf, 0.05 + 0.95 * pow(max(1.0 + dot(rd, n), 0.0), 5.0));
        col = mix(col, uGlow, smoothstep(0.05, 0.0, hit.y));
        float3 fog = exp2(-d * float3(0.14, 0.1, 0.28));
        col = mix(sky(rd, ld, false), col, fog);
    }
    col = clamp(col, 0.0, 1.0) * mix(0.35, 1.0, uIntensity);
    return half4(half3(col), 1.0);
}
"""
}
