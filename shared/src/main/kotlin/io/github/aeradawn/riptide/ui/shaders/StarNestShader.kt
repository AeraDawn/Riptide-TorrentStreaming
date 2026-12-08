package io.github.aeradawn.riptide.ui.shaders

// Deep space backdrop. Port of "Star Nest" by Pablo Roman Andrioli (Kali), Shadertoy, MIT;
// see THIRD_PARTY_NOTICES.md. Changes: no mouse (fixed view), 12 volume steps on phones
// (20 on PC; far steps are faded to ~2% anyway), tinted towards the accent colour.
// Same source runs as AGSL (Android 13+) and SkSL (PC). Uniforms:
//   iResolution, iTime (frozen for reduced motion), uIntensity 0..1, uTint, uTintAmount 0..1.
object StarNestShader {
    const val VOLSTEPS_PHONE = 12
    const val VOLSTEPS_PC = 20

    fun source(volsteps: Int): String = "const int VOLSTEPS = $volsteps;\n" + BODY

    private const val BODY = """
uniform float2 iResolution;
uniform float iTime;
uniform float uIntensity;
uniform float3 uTint;
uniform float uTintAmount;

const int ITERATIONS = 17;
const float FORMUPARAM = 0.53;
const float STEPSIZE = 0.1;
const float ZOOM = 0.8;
const float TILE = 0.85;
const float SPEED = 0.01;
const float BRIGHTNESS = 0.0015;
const float DARKMATTER = 0.3;
const float DISTFADING = 0.73;
const float SATURATION = 0.85;

half4 main(float2 fragCoord) {
    float2 uv = fragCoord / iResolution - 0.5;
    uv.y = -uv.y * iResolution.y / iResolution.x; // canvas y points down
    float3 dir = float3(uv * ZOOM, 1.0);
    float time = iTime * SPEED + 0.25;

    // The original's mouse rotation, fixed at mouse = (0, 0).
    const float a1 = 0.5;
    const float a2 = 0.8;
    float2x2 rot1 = float2x2(cos(a1), sin(a1), -sin(a1), cos(a1));
    float2x2 rot2 = float2x2(cos(a2), sin(a2), -sin(a2), cos(a2));
    dir.xz = dir.xz * rot1; // same order as the original (row vector)
    dir.xy = dir.xy * rot2;
    float3 from = float3(1.0, 0.5, 0.5) + float3(time * 2.0, time, -2.0);
    from.xz = from.xz * rot1;
    from.xy = from.xy * rot2;

    // Volumetric rendering.
    float s = 0.1;
    float fade = 1.0;
    float3 v = float3(0.0);
    for (int r = 0; r < VOLSTEPS; r++) {
        float3 p = from + s * dir * 0.5;
        p = abs(float3(TILE) - mod(p, float3(TILE * 2.0))); // tiling fold
        float pa = 0.0;
        float a = 0.0;
        for (int i = 0; i < ITERATIONS; i++) {
            p = abs(p) / dot(p, p) - FORMUPARAM; // the magic formula
            float lp = length(p);
            a += abs(lp - pa);
            pa = lp;
        }
        float dm = max(0.0, DARKMATTER - a * a * 0.001);
        a *= a * a;
        if (r > 6) fade *= 1.0 - dm;
        v += fade;
        v += float3(s, s * s, s * s * s * s) * a * BRIGHTNESS * fade;
        fade *= DISTFADING;
        s += STEPSIZE;
    }
    v = mix(float3(length(v)), v, SATURATION);
    float3 col = v * 0.01;
    col = mix(col, length(col) * 0.577 * uTint, uTintAmount);
    col = clamp(col, 0.0, 1.0) * mix(0.35, 1.0, uIntensity);
    return half4(half3(col), 1.0);
}
"""
}
