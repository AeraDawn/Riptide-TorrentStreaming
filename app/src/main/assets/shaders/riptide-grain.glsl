// Riptide film grain (GPL-3.0-or-later): animated grain, strongest in the mid tones, like film.
//!DESC Riptide film grain
//!HOOK MAIN
//!BIND HOOKED
float hash(vec2 p) { return fract(sin(dot(p, vec2(12.9898, 78.233))) * 43758.5453); }
vec4 hook() {
  vec3 c = HOOKED_tex(HOOKED_pos).rgb;
  float l = dot(c, vec3(0.2126, 0.7152, 0.0722));
  vec2 seed = gl_FragCoord.xy + fract(time * vec2(7.13, 3.71)) * 300.0;
  // Two uniform samples make a softer, film-like spread.
  float n = hash(seed) + hash(seed * 1.37 + 17.0) - 1.0;
  float k = 0.07 * (0.35 + 0.65 * (1.0 - (2.0 * l - 1.0) * (2.0 * l - 1.0)));
  return vec4(clamp(c + n * k, 0.0, 1.0), 1.0);
}
