package io.github.aeradawn.riptide.ui.shaders

// Northern lights backdrop: aurora curtains drawn over today's Borealis sky (stars, gradient).
// Port of "Aurora Borealis" by miskatonicstudio (godotshaders.com; see THIRD_PARTY_NOTICES.md).
// Changes, mostly for cost: the 3D mesh becomes a fixed camera looking up into a wide box;
// a fixed number of steps (24 phone / 48 PC) instead of 0.01-sized steps (~350);
// the noise texture is procedural value noise; colour fades from uColor (low) to uColTop (high);
// softer edges, jittered steps and a soft brightness curve (no clipping to white).
// Same source runs as AGSL (Android 13+) and SkSL (PC). Uniforms:
//   iResolution, iTime (frozen for reduced motion), uIntensity 0..1, uColor, uColTop.
object AuroraShader {
    const val STEPS_PHONE = 24
    const val STEPS_PC = 48

    fun source(steps: Int): String = "const int STEPS = $steps;\n" + BODY

    private const val BODY = """
uniform float2 iResolution;
uniform float iTime;
uniform float uIntensity;
uniform float3 uColor;
uniform float3 uColTop;

// Original defaults.
const float SPEED = 0.01;
const float OFFSET = 0.0;
const float SMOOTHNESS = 0.35; // original 0.15: hard-edged gaps with our fewer steps
const float DISTORT = 1.0;
const float SCALE = 0.02;
const float BASE_DENSITY = 2.0;
const float EMISSION = 5.0;
const float3 BOX = float3(3.0, 1.0, 1.0); // wide box so the curtains fill a landscape screen

float hash(float2 p) { return fract(sin(dot(p, float2(127.1, 311.7))) * 43758.5453); }

// Value noise, stands in for the original's noise texture (~5 features across it).
float noise(float2 uv) {
    float2 p = uv * 5.0;
    float2 i = floor(p);
    float2 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    return mix(mix(hash(i), hash(i + float2(1.0, 0.0)), f.x),
               mix(hash(i + float2(0.0, 1.0)), hash(i + float2(1.0, 1.0)), f.x), f.y);
}

float amplify(float v) {
    const float m = 0.166504;
    float o = 0.0;
    v = clamp(v, 0.0, 1.0);
    v *= v;
    o += m * m * m * m * v;
    v *= v;
    o += m * v;
    v *= v;
    o += v;
    return o;
}

float randomWave(float2 uv) {
    float2 d = float2(noise(uv)) * DISTORT * 0.5;
    float t = iTime * SPEED;
    float2 uv1 = uv * SCALE + float2(t, t - OFFSET) + d;
    float2 uv2 = uv * SCALE + float2(t + 0.5, t + OFFSET) + d;
    float n = smoothstep(-SMOOTHNESS, SMOOTHNESS, noise(uv1) - noise(uv2));
    return amplify(0.2 + clamp((0.5 - abs(n - 0.5)) * 1.5, 0.0, 1.0));
}

half4 main(float2 fragCoord) {
    float2 uv = (2.0 * fragCoord - iResolution) / iResolution.y;
    uv.y = -uv.y; // canvas y points down
    // Camera below and in front of the box, looking up into it.
    float3 ro = float3(0.0, -1.4, -1.6);
    float3 rd = normalize(float3(uv.x * 0.9, 0.55 + uv.y * 0.9, 1.0));
    rd += float3(1e-5); // no divide by zero below

    // Where the ray enters and leaves the box.
    float3 t1 = (-BOX - ro) / rd;
    float3 t2 = (BOX - ro) / rd;
    float3 tn = min(t1, t2);
    float3 tf = max(t1, t2);
    float t0 = max(max(tn.x, tn.y), max(tn.z, 0.0));
    float tEnd = min(min(tf.x, tf.y), tf.z);
    if (tEnd <= t0) return half4(0.0);

    float stepLen = (tEnd - t0) / float(STEPS);
    float jitter = hash(fragCoord); // per-pixel start offset hides banding between steps
    float density = 0.0;
    float hSum = 0.0;
    for (int i = 0; i < STEPS; i++) {
        float3 p = ro + rd * (t0 + (float(i) + jitter) * stepLen);
        float2 tuv = float2(p.x / BOX.x + 1.0, p.z + 1.0) * 0.5;
        float pd = BASE_DENSITY * stepLen * (1.0 - p.y) * 0.5 * randomWave(tuv);
        density += pd;
        hSum += pd * (p.y * 0.5 + 0.5);
    }
    float h = density > 0.0 ? hSum / density : 0.0;
    float3 col = mix(uColor, uColTop, smoothstep(0.3, 0.9, h));
    // Original: colour * density * (1 + emission), clamped, which turns white once bright.
    // Here a soft curve on the amount keeps the colour.
    float a = (1.0 - exp(-density * (1.0 + EMISSION) * 0.35)) * uIntensity;
    return half4(half3(col * a), half(a)); // premultiplied
}
"""
}
