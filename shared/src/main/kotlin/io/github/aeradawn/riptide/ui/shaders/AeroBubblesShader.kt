package io.github.aeradawn.riptide.ui.shaders

// Frutiger Aero backdrop: floating, colliding bubbles drawn over today's Aero sky (Canvas).
// Port of "Floating Bubbles" by PmkExpert (godotshaders.com, MIT; see THIRD_PARTY_NOTICES.md).
// Changes: the gradient texture is a looping 3-colour gradient from the theme; bubbles are
// round on any screen shape; output has alpha (clear centres, bright rims) so the sky shows through.
// Same source runs as AGSL (Android 13+) and SkSL (PC). Uniforms:
//   iResolution, iTime (frozen for reduced motion), uIntensity 0..1, uRows (bubbles per screen height),
//   uSpeed, uColA/uColB/uColC (gradient stops).
object AeroBubblesShader {
    const val SOURCE = """
uniform float2 iResolution;
uniform float iTime;
uniform float uIntensity;
uniform float uRows;
uniform float uSpeed;
uniform float3 uColA;
uniform float3 uColB;
uniform float3 uColC;

float2 random(float2 uv) {
    return float2(fract(sin(dot(uv, float2(12.9898, 78.233))) * 43758.5453123));
}

// Distance to the nearest moving cell point (Worley noise).
float worley(float2 p) {
    float2 idx = floor(p);
    float2 f = fract(p);
    float m = 1.0;
    for (int y = -1; y <= 1; y++) {
        for (int x = -1; x <= 1; x++) {
            float2 nb = float2(float(x), float(y));
            float2 pt = random(idx + nb);
            pt = float2(cos(iTime * pt.x * uSpeed), sin(iTime * pt.y * uSpeed)) * 0.5 + 0.5;
            m = min(m, length(nb + pt - f));
        }
    }
    return m;
}

// Looping gradient A -> B -> C -> A, stands in for the original's gradient texture.
float3 gradient(float t) {
    t = fract(t) * 3.0;
    if (t < 1.0) return mix(uColA, uColB, t);
    if (t < 2.0) return mix(uColB, uColC, t - 1.0);
    return mix(uColC, uColA, t - 2.0);
}

half4 main(float2 fragCoord) {
    float2 uv = fragCoord / iResolution;
    float cell = iResolution.y / uRows;           // square cells, so bubbles stay round
    float w = worley(fragCoord / cell);
    float3 col = w * gradient(uv.y * 2.0) * 3.0;  // original repeats the gradient twice
    float inside = 1.0 - smoothstep(0.4, 0.5, w * 1.5);
    float a = clamp(w * 3.0, 0.0, 1.0) * inside * uIntensity;
    return half4(half3(clamp(col, 0.0, 1.0) * a), half(a)); // premultiplied
}
"""
}
