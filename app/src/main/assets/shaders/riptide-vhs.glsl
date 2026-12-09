// Riptide VHS tape (GPL-3.0-or-later). Soft luma, smeared colour that lags to the right, line jitter,
// head-switching wobble along the bottom edge, noise, and a tracking band that rolls down now and then.
//!DESC Riptide VHS
//!HOOK MAIN
//!BIND HOOKED
float hash(vec2 p) { return fract(sin(dot(p, vec2(12.9898, 78.233))) * 43758.5453); }
vec3 toYiq(vec3 c) {
  return vec3(dot(c, vec3(0.299, 0.587, 0.114)), dot(c, vec3(0.596, -0.274, -0.322)), dot(c, vec3(0.211, -0.523, 0.312)));
}
vec3 toRgb(vec3 y) {
  return vec3(y.x + 0.956 * y.y + 0.621 * y.z, y.x - 0.272 * y.y - 0.647 * y.z, y.x - 1.106 * y.y + 1.703 * y.z);
}
vec4 hook() {
  vec2 uv = HOOKED_pos;
  float fr = floor(time * 30.0);
  float line = floor(uv.y * 480.0);
  uv.x += (hash(vec2(line, fr)) - 0.5) * 0.0015;
  float bottom = smoothstep(0.03, 0.0, uv.y);
  uv.x += bottom * (0.015 + 0.01 * sin(uv.y * 300.0 + time * 15.0));
  float dx = 1.0 / 400.0;
  vec3 l = 0.25 * HOOKED_tex(uv - vec2(dx, 0.0)).rgb + 0.5 * HOOKED_tex(uv).rgb + 0.25 * HOOKED_tex(uv + vec2(dx, 0.0)).rgb;
  vec3 ch = vec3(0.0);
  for (int k = 0; k < 5; k++) ch += HOOKED_tex(uv + vec2((float(k) - 0.5) * 2.0 * dx, 0.0)).rgb;
  vec3 c = toRgb(vec3(toYiq(l).x, toYiq(ch / 5.0).yz * 0.85));
  c += (hash(gl_FragCoord.xy + fr) - 0.5) * 0.06;
  float phase = fract(time / 25.0);
  if (phase < 0.16) {
    float y = 1.0 - phase / 0.16;
    float band = smoothstep(0.04, 0.0, abs(uv.y - y));
    c = mix(c, vec3(hash(gl_FragCoord.xy * 0.7 + fr)), band * 0.55);
  }
  c = mix(c, vec3(bottom * hash(vec2(gl_FragCoord.y, fr))), bottom * 0.5);
  return vec4(clamp(c * 0.92 + 0.04, 0.0, 1.0), 1.0);
}
