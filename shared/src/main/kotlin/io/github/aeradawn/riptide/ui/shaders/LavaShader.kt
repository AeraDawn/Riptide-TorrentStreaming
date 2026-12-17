package io.github.aeradawn.riptide.ui.shaders

// Lava lamp backdrop: soft blobs rising and sinking, with a glow around them. Our own code, after
// the idea of "2d Lava Lamp" by Dan3008 (godotshaders.com, CC0): blobs summed as a field,
// a threshold for the edge, warmer colour near the top. No lamp sprites.
// Same source runs as AGSL (Android 13+) and SkSL (PC). Uniforms:
//   iResolution, iTime (frozen for reduced motion), uIntensity 0..1,
//   uBgTop, uBgBottom (background), uBlobTop, uBlobBottom (blob colour by height).
object LavaShader {
    const val SOURCE = """
uniform float2 iResolution;
uniform float iTime;
uniform float uIntensity;
uniform float3 uBgTop;
uniform float3 uBgBottom;
uniform float3 uBlobTop;
uniform float3 uBlobBottom;

const int BLOBS = 6;
const float THRESHOLD = 1.0;

float hash(float n) { return fract(sin(n * 91.345) * 47453.5453); }

half4 main(float2 fragCoord) {
    float2 uv = fragCoord / iResolution;            // 0..1, y down
    float aspect = iResolution.x / iResolution.y;
    float2 p = float2(uv.x * aspect, uv.y);
    float field = 0.0;
    for (int i = 0; i < BLOBS; i++) {
        float fi = float(i);
        float r = mix(0.08, 0.16, hash(fi + 1.0));
        float x = mix(0.2, 0.8, hash(fi + 7.0)) * aspect;
        float spd = mix(0.04, 0.09, hash(fi + 13.0));
        // Each blob drifts between top and bottom on its own slow cycle, swaying a little.
        float y = 0.5 + 0.42 * sin(iTime * spd * 6.2832 + hash(fi + 21.0) * 6.2832);
        x += 0.04 * sin(iTime * spd * 9.0 + fi);
        float2 d = p - float2(x, y);
        d.y *= 0.85; // a touch taller than wide
        field += r * r / max(dot(d, d), 1e-4);
    }
    float3 bg = mix(uBgTop, uBgBottom, uv.y);
    float3 blob = mix(uBlobTop, uBlobBottom, uv.y);
    float edge = smoothstep(THRESHOLD - 0.06, THRESHOLD + 0.06, field);
    float glow = smoothstep(0.25, THRESHOLD, field) * (1.0 - edge) * 0.45;
    float3 col = mix(bg, blob, max(edge, glow));
    col = clamp(col, 0.0, 1.0) * mix(0.35, 1.0, uIntensity);
    return half4(half3(col), 1.0);
}
"""
}
