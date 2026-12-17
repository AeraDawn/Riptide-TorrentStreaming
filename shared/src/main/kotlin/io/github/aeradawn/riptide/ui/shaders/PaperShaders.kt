package io.github.aeradawn.riptide.ui.shaders

// Backdrops built from Paper Shaders (github.com/paper-design/shaders, npm @paper-design/shaders
// 0.0.84, Apache 2.0; see THIRD_PARTY_NOTICES.md): Mesh Gradient, Warp, Water and God Rays.
// Changes from Paper, everywhere: GLSL ES 3.0 -> AGSL/SkSL (same source on Android 13+ and PC);
// Paper's noise texture -> its own procedural hash21; colour arrays -> a few fixed uniforms;
// fixed settings baked in as constants; no fwidth (not available), so no anti-aliasing terms.
// All take iResolution, iTime (frozen for reduced motion) and uIntensity 0..1.

private const val COMMON = """
uniform float2 iResolution;
uniform float iTime;
uniform float uIntensity;

const float PI = 3.14159265358979;
const float TWO_PI = 6.28318530718;

float2 rotate(float2 uv, float th) { return float2x2(cos(th), sin(th), -sin(th), cos(th)) * uv; }

float hash21(float2 p) {
    p = fract(p * float2(0.3183099, 0.3678794)) + 0.1;
    p += dot(p, p + 19.19);
    return fract(p.x * p.y);
}

float hash11(float p) {
    p = fract(p * 0.3183099) + 0.1;
    p *= p + 19.19;
    return fract(p * p);
}

float valueNoise(float2 st) {
    float2 i = floor(st);
    float2 f = fract(st);
    float a = hash21(i);
    float b = hash21(i + float2(1.0, 0.0));
    float c = hash21(i + float2(0.0, 1.0));
    float d = hash21(i + float2(1.0, 1.0));
    float2 u = f * f * (3.0 - 2.0 * f);
    return mix(mix(a, b, u.x), mix(c, d, u.x), u.y);
}
"""

// Paper's simplex noise and the caustics from its Water shader.
private const val WATER_FN = """
float3 permute(float3 x) { return mod(((x * 34.0) + 1.0) * x, 289.0); }
float snoise(float2 v) {
    const float4 C = float4(0.211324865405187, 0.366025403784439, -0.577350269189626, 0.024390243902439);
    float2 i = floor(v + dot(v, C.yy));
    float2 x0 = v - i + dot(i, C.xx);
    float2 i1 = (x0.x > x0.y) ? float2(1.0, 0.0) : float2(0.0, 1.0);
    float4 x12 = x0.xyxy + C.xxzz;
    x12.xy -= i1;
    i = mod(i, 289.0);
    float3 p = permute(permute(i.y + float3(0.0, i1.y, 1.0)) + i.x + float3(0.0, i1.x, 1.0));
    float3 m = max(0.5 - float3(dot(x0, x0), dot(x12.xy, x12.xy), dot(x12.zw, x12.zw)), 0.0);
    m = m * m;
    m = m * m;
    float3 x = 2.0 * fract(p * C.www) - 1.0;
    float3 h = abs(x) - 0.5;
    float3 ox = floor(x + 0.5);
    float3 a0 = x - ox;
    m *= 1.79284291400159 - 0.85373472095314 * (a0 * a0 + h * h);
    float3 g = float3(0.0);
    g.x = a0.x * x0.x + h.x * x0.y;
    g.yz = a0.yz * x12.xz + h.yz * x12.yw;
    return 130.0 * dot(m, g);
}

float causticNoise(float2 uv, float t, float scale) {
    float2 n = float2(0.1);
    float2 N = float2(0.1);
    float2x2 m = float2x2(cos(0.5), sin(0.5), -sin(0.5), cos(0.5));
    for (int j = 0; j < 6; j++) {
        uv = uv * m; // GLSL `uv *= m`: row vector
        n = n * m;
        float fj = float(j);
        float2 q = uv * scale + fj + n + (0.5 + 0.5 * fj) * (mod(fj, 2.0) - 1.0) * t;
        n += sin(q);
        N += cos(q) / scale;
        scale *= 1.1;
    }
    return N.x + N.y + 1.0;
}

// Water highlights over a plain back colour (Paper's Water with no image).
// size 0.8, waves 0.3, caustic layering [layering], highlights 0.4.
float3 water(float2 fragCoord, float3 back, float3 hi, float t, float layering) {
    float2 imageUV = fragCoord / iResolution;
    float2 p = (imageUV - 0.5) * float2(iResolution.x / iResolution.y, 1.0) / (0.01 + 0.09 * 0.8);
    const float WAVES = 0.3;
    const float HIGHLIGHTS = 0.4;
    float wn = snoise((0.3 + 0.1 * sin(t)) * 0.1 * p + float2(0.0, 0.4 * t));
    float cn = causticNoise(p + WAVES * float2(1.0, -1.0) * wn, 2.0 * t, 1.5);
    if (layering > 0.0) cn += layering * causticNoise(p + 2.0 * WAVES * float2(1.0, -1.0) * wn, 1.5 * t, 2.0);
    cn = cn * cn;
    float h = 0.025 * HIGHLIGHTS * cn;
    float3 col = mix(back, hi, clamp(0.05 * HIGHLIGHTS * cn, 0.0, 1.0));
    return clamp(col + h * (0.5 + 0.5 * wn), 0.0, 1.0);
}
"""

/** Glow blobs: Paper Mesh Gradient (distortion 0.8, swirl 0.1, no grain) with 4 theme colours. */
object MeshGradientShader {
    const val SOURCE = COMMON + """
uniform float3 uC0;
uniform float3 uC1;
uniform float3 uC2;
uniform float3 uC3;

const float DISTORTION = 0.8;
const float SWIRL = 0.1;

float2 getPosition(int i, float t) {
    float fi = float(i);
    float a = fi * 0.37;
    float b = 0.6 + fract(fi / 3.0) * 0.9;
    float c = 0.8 + fract((fi + 1.0) / 4.0);
    return 0.5 + 0.5 * float2(sin(t * b + a), cos(t * c + a * 1.5));
}

float3 meshColor(int i) {
    if (i == 0) return uC0;
    if (i == 1) return uC1;
    if (i == 2) return uC2;
    return uC3;
}

half4 main(float2 fragCoord) {
    float2 uv = fragCoord / iResolution;
    uv.y = 1.0 - uv.y; // Paper's y points up
    float t = 0.5 * (iTime + 41.5);
    float radius = smoothstep(0.0, 1.0, length(uv - 0.5));
    float center = 1.0 - radius;
    for (int k = 1; k <= 2; k++) {
        float i = float(k);
        uv.x += DISTORTION * center / i * sin(t + i * 0.4 * smoothstep(0.0, 1.0, uv.y)) * cos(0.2 * t + i * 2.4 * smoothstep(0.0, 1.0, uv.y));
        uv.y += DISTORTION * center / i * cos(t + i * 2.0 * smoothstep(0.0, 1.0, uv.x));
    }
    float2 ur = rotate(uv - 0.5, -3.0 * SWIRL * radius) + 0.5;
    float3 color = float3(0.0);
    float total = 0.0;
    for (int i = 0; i < 4; i++) {
        float d = pow(length(ur - getPosition(i, t)), 3.5);
        float w = 1.0 / (d + 1e-3);
        color += meshColor(i) * w;
        total += w;
    }
    color /= max(1e-4, total);
    color += 1.0 / 256.0 * (fract(sin(dot(0.014 * fragCoord, float2(12.9898, 78.233))) * 43758.5453123) - 0.5);
    float a = uIntensity;
    return half4(half3(clamp(color, 0.0, 1.0) * a), half(a));
}
"""
}

/**
 * Monsoon storm clouds: Paper Warp (checks shape, scale 0.1, softness 1, distortion 0.25,
 * swirl 0.8, 10 swirl steps) in 3 cloud colours; fades out towards the bottom.
 * Extra uniform uDp = pixels per dp (Paper sizes its pattern in CSS pixels).
 */
object StormCloudShader {
    const val SOURCE = COMMON + """
uniform float uDp;
uniform float3 uC0;
uniform float3 uC1;
uniform float3 uC2;

const float DISTORTION = 0.25;
const float SWIRL = 0.8;
const int SWIRL_STEPS = 10;
const float SHAPE_SCALE = 0.1;

half4 main(float2 fragCoord) {
    float2 uv = (fragCoord - 0.5 * iResolution) / uDp * 0.01;
    uv.y = -uv.y;
    uv *= 0.5;
    float t = 0.0625 * (iTime + 118.0);
    float n1 = valueNoise(uv + t);
    float n2 = valueNoise(uv * 2.0 - t);
    float angle = n1 * TWO_PI;
    uv.x += 4.0 * DISTORTION * n2 * cos(angle);
    uv.y += 4.0 * DISTORTION * n2 * sin(angle);
    for (int i = 1; i < SWIRL_STEPS; i++) {
        float fi = float(i);
        uv.x += SWIRL / fi * cos(t + fi * 1.5 * uv.y);
        uv.y += SWIRL / fi * cos(t + fi * uv.x);
    }
    float2 cuv = uv * (0.5 + 3.5 * SHAPE_SCALE);
    float shape = 0.5 + 0.5 * sin(cuv.x) * cos(cuv.y);
    // Softness 1: a plain blend through the colours.
    float mixer = shape * 2.0;
    float3 color = mix(uC0, uC1, clamp(mixer, 0.0, 1.0));
    color = mix(color, uC2, clamp(mixer - 1.0, 0.0, 1.0));
    color += 1.0 / 256.0 * (fract(sin(dot(0.014 * fragCoord, float2(12.9898, 78.233))) * 43758.5453123) - 0.5);
    float y = fragCoord.y / iResolution.y;
    float a = (1.0 - smoothstep(0.5, 0.85, y)) * uIntensity;
    return half4(half3(clamp(color, 0.0, 1.0) * a), half(a));
}
"""
}

/**
 * Deep sea: Paper Water (caustics, layering 0.5) over a surface-to-deep gradient, with Paper
 * God Rays (3 colours, density 0.3, spotty 0.3, mid size 0.2, mid intensity 0.4, intensity 0.8,
 * bloom 0.4) shining down from above the top edge. Fades out towards the bottom.
 */
object AbyssShader {
    const val SOURCE = COMMON + WATER_FN + """
uniform float3 uSurface;
uniform float3 uDeep;
uniform float3 uHighlight;
uniform float3 uRay0;
uniform float3 uRay1;
uniform float3 uRay2;

float raysShape(float2 uv, float r, float freq, float intensity) {
    float a = atan(uv.y, uv.x);
    float nl = pow(valueNoise(float2(a * freq, r)), intensity);
    float nr = pow(valueNoise(float2(fract(a / TWO_PI) * TWO_PI * freq, r)), intensity);
    return mix(nr, nl, smoothstep(-0.15, 0.15, uv.x));
}

float3 rayColor(int i) {
    if (i == 0) return uRay0;
    if (i == 1) return uRay1;
    return uRay2;
}

half4 main(float2 fragCoord) {
    float y = fragCoord.y / iResolution.y;
    float3 back = mix(uSurface, uDeep, smoothstep(0.0, 0.8, y));
    float3 col = water(fragCoord, back, uHighlight, iTime, 0.5);
    col = mix(back, col, 1.0 - smoothstep(0.2, 0.75, y)); // caustics only near the surface

    // God rays from a point above the top edge.
    float2 suv = (fragCoord - float2(0.5 * iResolution.x, -0.25 * iResolution.y)) / iResolution.y;
    suv.y = -suv.y;
    float t = 0.2 * iTime;
    float radius = length(suv);
    const float DENSITY = 0.3;
    const float SPOTTY = 0.3;
    const float MID_SIZE = 0.2;
    const float MID_INTENSITY = 0.4;
    const float BLOOM = 0.4;
    float intensity = 4.0 - 3.0 * 0.8;
    float spots = 6.5 * SPOTTY;
    float midSize = 10.0 * MID_SIZE;
    float middle = pow(pow(MID_INTENSITY, 0.3) * (1.0 - smoothstep(0.02 * midSize, midSize, 3.0 * radius)), 5.0);
    float density = 6.0 * DENSITY;
    float3 acc = float3(0.0);
    float accA = 0.0;
    for (int i = 0; i < 3; i++) {
        float fi = float(i);
        float2 ruv = rotate(suv, fi + 1.0);
        float r1 = radius * (1.0 + 0.4 * fi) - 3.0 * t;
        float r2 = 0.5 * radius * (1.0 + spots) - 2.0 * t;
        float f = mix(1.0, 3.0 + 0.5 * fi, hash11(fi * 15.0)) * density;
        float ray = raysShape(ruv, r1, 5.0 * f, intensity) * raysShape(ruv, r2, 4.0 * f, intensity);
        ray = clamp(ray + (1.0 + 4.0 * ray) * middle, 0.0, 1.0);
        float sa = ray * 0.6; // colours at 60% opacity
        float3 sc = rayColor(i) * sa;
        acc = mix(acc + (1.0 - accA) * sc, acc + sc, BLOOM);
        accA = mix(accA + (1.0 - accA) * sa, accA + sa, BLOOM);
    }
    accA = clamp(accA, 0.0, 1.0) * (1.0 - smoothstep(0.1, 0.8, y)); // rays fade with depth
    col = clamp(acc * (1.0 - smoothstep(0.1, 0.8, y)) + (1.0 - accA) * col, 0.0, 1.0);

    float a = (1.0 - smoothstep(0.6, 0.92, y)) * uIntensity;
    return half4(half3(col * a), half(a));
}
"""
}

/**
 * Tropical island: sunset sky, a striped sun, Paper Water as the sea (one caustic layer), and an
 * island mound with a sandy rim. Clouds are drawn on top by the Canvas code.
 */
object TropicalShader {
    const val SOURCE = COMMON + WATER_FN + """
uniform float3 uSkyTop;
uniform float3 uSkyLow;
uniform float3 uSun;
uniform float3 uSea;
uniform float3 uSeaDeep;
uniform float3 uLand;
uniform float3 uSand;

const float HORIZON = 0.46;

half4 main(float2 fragCoord) {
    float2 uv = fragCoord / iResolution;
    float aspect = iResolution.x / iResolution.y;
    float3 col;
    float2 sunC = float2(0.72, HORIZON * 0.52);
    float sr = 0.075 * min(1.0, 1.0 / aspect) * 1.6;
    float2 dv = (uv - sunC) * float2(aspect, 1.0);
    if (uv.y < HORIZON) {
        col = mix(uSkyTop, uSkyLow, smoothstep(0.0, HORIZON, uv.y));
        float dist = length(dv);
        col += uSun * 0.45 * exp(-dist / (sr * 1.6)); // glow
        // Striped sun: bands widen towards its bottom.
        float sun = smoothstep(sr, sr * 0.97, dist);
        float yd = (uv.y - sunC.y) / sr;
        float stripes = yd > 0.05 ? step(0.12 + 0.35 * yd, fract(yd * 4.0)) : 1.0;
        col = mix(col, uSun, sun * stripes);
    } else {
        float d = (uv.y - HORIZON) / (1.0 - HORIZON);
        float3 back = mix(uSea, uSeaDeep, d);
        col = water(fragCoord, back, uSun, iTime * 0.6, 0.0);
        // The sun's path on the water.
        float path = exp(-abs(dv.x) / (sr * (0.6 + 2.0 * d))) * (1.0 - d);
        col = mix(col, uSun, clamp(path * 0.5, 0.0, 1.0));
    }
    // Island: sandy rim and a green mound sitting on the horizon.
    float2 ic = float2(0.24, HORIZON);
    float2 sp = (uv - ic) * float2(aspect, 1.0);
    float iw = 0.34 * aspect;
    float sand = length(sp / float2(iw * 0.5, 0.0375));
    float land = length((uv - float2(0.24, HORIZON - 0.02)) * float2(aspect, 1.0) / float2(iw * 0.38, 0.04));
    col = mix(col, uSand, smoothstep(1.0, 0.96, sand));
    col = mix(col, uLand, smoothstep(1.0, 0.96, land) * step(uv.y, HORIZON + 0.01));
    float a = uIntensity;
    return half4(half3(clamp(col, 0.0, 1.0) * a), half(a));
}
"""
}
