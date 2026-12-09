// FidelityFX CAS (contrast adaptive sharpening), no-scaling path, ported from ffx_cas.h CasFilter
// to an mpv-style shader for Riptide: soft min/max of the cross, amount from the distance to
// clipping, one weight (green) for all channels. SHARPNESS 0..1 (Riptide sets it per effect).
//
// Copyright (c) 2020 Advanced Micro Devices, Inc. All rights reserved.
//
// Permission is hereby granted, free of charge, to any person obtaining a copy
// of this software and associated documentation files (the "Software"), to deal
// in the Software without restriction, including without limitation the rights
// to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
// copies of the Software, and to permit persons to whom the Software is
// furnished to do so, subject to the following conditions:
//
// The above copyright notice and this permission notice shall be included in
// all copies or substantial portions of the Software.
//
// THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
// IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
// FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT.  IN NO EVENT SHALL THE
// AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
// LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
// OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
// THE SOFTWARE.

//!PARAM SHARPNESS
//!TYPE float
0.4

//!DESC FidelityFX CAS
//!HOOK MAIN
//!BIND HOOKED
vec4 hook() {
  float peak = -1.0 / mix(8.0, 5.0, clamp(float(SHARPNESS), 0.0, 1.0));
  vec3 b = HOOKED_texOff(vec2(0.0, -1.0)).rgb;
  vec3 d = HOOKED_texOff(vec2(-1.0, 0.0)).rgb;
  vec3 e = HOOKED_tex(HOOKED_pos).rgb;
  vec3 f = HOOKED_texOff(vec2(1.0, 0.0)).rgb;
  vec3 h = HOOKED_texOff(vec2(0.0, 1.0)).rgb;
  vec3 mn = min(min(min(d, e), min(f, b)), h);
  vec3 mx = max(max(max(d, e), max(f, b)), h);
  vec3 amp = sqrt(clamp(min(mn, 1.0 - mx) / max(mx, vec3(1e-4)), 0.0, 1.0));
  float w = amp.g * peak;
  return vec4(clamp((b * w + d * w + f * w + h * w + e) / (1.0 + 4.0 * w), 0.0, 1.0), 1.0);
}
