// Riptide NTSC: a composite video signal, encoded and decoded the way a TV without a comb filter did.
// Part of Riptide (GPL-3.0-or-later). Expects the picture at standard-definition size (Riptide scales
// it to 480 lines first). Colour rides on a subcarrier of 4 samples per cycle, shifted half a cycle
// each line and each frame; the decoder low-passes the colour (bleed), subtracts it from the signal
// for brightness (dot crawl on colour edges, rainbows on fine detail) and lets red and blue land two
// samples either side of green (colour fringing).

//!DESC Riptide NTSC encode
//!HOOK MAIN
//!BIND HOOKED
//!SAVE NTSC_SIGNAL
//!WIDTH HOOKED.w 1.18 *
//!HEIGHT HOOKED.h
#define HALF_PI 1.5707963
#define PI 3.1415927
vec4 hook() {
  vec2 px = floor(HOOKED_pos * out_size);
  vec3 c = HOOKED_tex(HOOKED_pos).rgb;
  vec3 yiq = vec3(dot(c, vec3(0.299, 0.587, 0.114)), dot(c, vec3(0.596, -0.274, -0.322)), dot(c, vec3(0.211, -0.523, 0.312)));
  float ph = HALF_PI * mod(px.x, 4.0) + PI * mod(px.y + float(frame), 2.0);
  float s = yiq.x + yiq.y * cos(ph) + yiq.z * sin(ph);
  // Stored with an offset so 8-bit textures keep the signal's negative swings.
  return vec4(vec3((s + 1.0) / 3.0), 1.0);
}

//!DESC Riptide NTSC decode
//!HOOK MAIN
//!BIND HOOKED
//!BIND NTSC_SIGNAL
//!SAVE MAIN
//!WIDTH HOOKED.w
//!HEIGHT HOOKED.h
#define HALF_PI 1.5707963
#define PI 3.1415927
vec3 decodeAt(float x0, float y, float lf) {
  vec2 iq = vec2(0.0);
  float wsum = 0.0;
  float sc = 0.0;
  for (int k = -6; k <= 6; k++) {
    float x = x0 + float(k);
    float s = texture(NTSC_SIGNAL, vec2((x + 0.5) * NTSC_SIGNAL_pt.x, y)).r * 3.0 - 1.0;
    float ph = HALF_PI * mod(x, 4.0) + PI * lf;
    float w = exp(-float(k * k) / 18.0);
    iq += 2.0 * s * vec2(cos(ph), sin(ph)) * w;
    wsum += w;
    if (k == 0) sc = s;
  }
  iq /= wsum;
  float ph0 = HALF_PI * mod(x0, 4.0) + PI * lf;
  return vec3(sc - (iq.x * cos(ph0) + iq.y * sin(ph0)), iq);
}
vec3 toRgb(vec3 y) {
  return vec3(y.x + 0.956 * y.y + 0.621 * y.z, y.x - 0.272 * y.y - 0.647 * y.z, y.x - 1.106 * y.y + 1.703 * y.z);
}
vec4 hook() {
  float x0 = floor(HOOKED_pos.x * NTSC_SIGNAL_size.x);
  float line = floor(HOOKED_pos.y * NTSC_SIGNAL_size.y);
  float y = (line + 0.5) * NTSC_SIGNAL_pt.y;
  float lf = mod(line + float(frame), 2.0);
  float r = toRgb(decodeAt(x0 - 2.0, y, lf)).r;
  float g = toRgb(decodeAt(x0, y, lf)).g;
  float b = toRgb(decodeAt(x0 + 2.0, y, lf)).b;
  return vec4(clamp(vec3(r, g, b), 0.0, 1.0), 1.0);
}
