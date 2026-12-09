package io.github.aeradawn.riptide.ui.shaders

// Frutiger Aero backdrop: floating, colliding bubbles drawn over today's Aero sky (Canvas).
// Port of "Floating Bubbles" by PmkExpert (godotshaders.com, MIT; see THIRD_PARTY_NOTICES.md).
// Changes: the gradient texture is a looping 3-colour gradient from the theme; bubbles are
// round on any screen shape and drawn one by one (no straight cuts where they meet), vary in size.
// Owner, 2026-12-09: cleaner and crisper, white outlines, slide straight up (no sideways drift):
// each column rises at its own steady speed; thin anti-aliased white rim, faint tinted body,
// small sharp highlight. Output has alpha so the sky shows through.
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

float hash(float2 p) {
    return fract(sin(dot(p, float2(12.9898, 78.233))) * 43758.5453123);
}

// Looping gradient A -> B -> C -> A, stands in for the original's gradient texture.
float3 gradient(float t) {
    t = fract(t) * 3.0;
    if (t < 1.0) return mix(uColA, uColB, t);
    if (t < 2.0) return mix(uColB, uColC, t - 1.0);
    return mix(uColC, uColA, t - 2.0);
}

half4 main(float2 fragCoord) {
    float cell = iResolution.y / uRows;           // square cells, so bubbles stay round
    float2 p = fragCoord / cell;
    float px = 1.0 / cell;                         // one pixel, in cell units
    float4 acc = float4(0.0);                      // premultiplied
    for (int x = -1; x <= 1; x++) {
        // Each column scrolls up at its own steady speed; bubbles never move sideways.
        float col = floor(p.x) + float(x);
        float rise = uSpeed * (0.12 + 0.10 * hash(float2(col, 3.7)));
        float py = p.y + iTime * rise;
        for (int y = -1; y <= 1; y++) {
            float row = floor(py) + float(y);
            float2 id = float2(col, row);
            float h = hash(id);
            if (h > 0.45) continue;                // most cells stay empty
            float r = mix(0.22, 0.42, hash(id + 5.1));
            float2 c = float2(col + mix(0.3, 0.7, hash(id + 1.3)), row + mix(0.3, 0.7, hash(id + 2.9)));
            float2 d = float2(p.x, py) - c;
            float s = length(d) / r;
            float aa = px / r;                     // one pixel, in bubble-radius units
            if (s > 1.0 + aa) continue;
            float edge = 1.0 - smoothstep(1.0 - aa, 1.0, s);
            float rimW = 1.6 * aa;                 // about a 1.5 px outline at any size
            float rim = smoothstep(1.0 - rimW - aa, 1.0 - rimW, s) * edge;
            float bodyA = s * s * s * 0.30 * edge; // clear centre, tint toward the edge
            float2 hd = (d / r - float2(-0.36, -0.40)) * float2(1.0, 1.6);
            float hl = (1.0 - smoothstep(0.15 - 1.5 * aa, 0.15, length(hd))) * 0.85;
            float3 rgb = gradient(c.y * 0.15 + d.y / r * 0.25 + h) * bodyA;
            float a = bodyA;
            float w = max(rim * 0.95, hl);         // white outline and highlight over the body
            rgb = rgb * (1.0 - w) + float3(w);
            a = a * (1.0 - w) + w;
            acc = float4(rgb + acc.rgb * (1.0 - a), a + acc.a * (1.0 - a));
        }
    }
    acc *= uIntensity;
    return half4(half3(clamp(acc.rgb, 0.0, 1.0)), half(clamp(acc.a, 0.0, 1.0)));
}
"""
}
