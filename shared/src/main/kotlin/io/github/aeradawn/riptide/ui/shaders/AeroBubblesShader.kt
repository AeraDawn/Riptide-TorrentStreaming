package io.github.aeradawn.riptide.ui.shaders

// Frutiger Aero backdrop: floating, colliding bubbles drawn over today's Aero sky (Canvas).
// Port of "Floating Bubbles" by PmkExpert (godotshaders.com, MIT; see THIRD_PARTY_NOTICES.md).
// Changes: the gradient texture is a looping 3-colour gradient from the theme; bubbles are
// round on any screen shape and drawn one by one (no straight cuts where they meet), vary in size,
// rise slowly; output has alpha (clear centres, bright rims) so the sky shows through.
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

// Every bubble near this pixel, drawn on its own: the original took the nearest one only
// (Worley), which cut overlapping bubbles along a straight line. Returns (alpha, rim position).
float2 bubbles(float2 p) {
    float2 idx = floor(p);
    float2 f = fract(p);
    float2 best = float2(0.0);
    for (int y = -1; y <= 1; y++) {
        for (int x = -1; x <= 1; x++) {
            float2 nb = float2(float(x), float(y));
            float2 id = idx + nb;
            float2 rnd = random(id);
            float h = fract(rnd.x * 17.13);
            if (h > 0.5) continue; // half the cells stay empty: fewer bubbles
            float r = mix(0.28, 0.44, fract(rnd.x * 7.31));
            // Wobble around the cell centre; every bubble moves (speed never near zero).
            float sp = uSpeed * (0.5 + rnd.x);
            float2 pt = 0.5 + 0.25 * float2(cos(iTime * sp + h * 6.28), sin(iTime * sp * 0.8 + rnd.x * 6.28));
            float s = length(nb + pt - f) / r;
            if (s < 1.0) {
                // Clear centre, bright rim (the original's look), soft outer edge.
                float a = s * s * (1.0 - smoothstep(0.9, 1.0, s));
                if (a > best.x) best = float2(a, s);
            }
        }
    }
    return best;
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
    float2 p = fragCoord / cell;
    p.y += iTime * 0.05;                          // slowly rising
    float2 b = bubbles(p);
    float3 col = gradient(uv.y * 2.0 + b.y * 0.3) * (0.6 + 0.9 * b.y);
    float a = clamp(b.x * 1.6, 0.0, 1.0) * uIntensity;
    return half4(half3(clamp(col, 0.0, 1.0) * a), half(a)); // premultiplied
}
"""
}
