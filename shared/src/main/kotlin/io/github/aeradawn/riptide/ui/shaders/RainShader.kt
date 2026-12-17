package io.github.aeradawn.riptide.ui.shaders

// Monsoon backdrop rain layer: slanted streaks with near/far parallax, drawn over the storm clouds
// and today's flash and ripples. Port of "Rain and Snow with Parallax Effect" by Brian Smith
// (steampunkdemon.itch.io, MIT; see THIRD_PARTY_NOTICES.md). Uses the author's "blurred trail"
// line (meant for rain); outputs alpha instead of mixing into COLOR.
// Same source runs as AGSL (Android 13+) and SkSL (PC). Uniforms:
//   iResolution, iTime (frozen for reduced motion), uIntensity 0..1,
//   uAmount (streak columns across the screen), uColor.
object RainShader {
    const val SOURCE = """
uniform float2 iResolution;
uniform float iTime;
uniform float uIntensity;
uniform float uAmount;
uniform float3 uColor;

// Original defaults.
const float NEAR_LEN = 0.2;
const float FAR_LEN = 0.1;
const float NEAR_W = 1.0;
const float FAR_W = 0.5;
const float NEAR_A = 1.0;
const float FAR_A = 0.5;
const float BASE_SPEED = 0.5;
const float ADD_SPEED = 0.5;
const float SLANT = 0.2;

half4 main(float2 fragCoord) {
    float2 UV = fragCoord / iResolution;
    float time = mod(iTime, 1000.0); // original adds 10000; kept small for float precision
    float sx = UV.x - UV.y * SLANT;
    float rem = mod(sx, 1.0 / uAmount);
    float colX = sx - rem;
    float rn = fract(sin(colX * uAmount));      // per-column random: depth, speed, length
    float y = fract(UV.y + rn);
    float len = FAR_LEN + (NEAR_LEN - FAR_LEN) * rn;
    float streak = smoothstep(1.0 - len, 1.0, fract(y - time * (BASE_SPEED + ADD_SPEED * rn)));
    float a = streak
        * (FAR_A + (NEAR_A - FAR_A) * rn)
        * step(rem * uAmount, FAR_W + (NEAR_W - FAR_W) * rn)
        * uIntensity;
    return half4(half3(uColor * a), half(a)); // premultiplied
}
"""
}
