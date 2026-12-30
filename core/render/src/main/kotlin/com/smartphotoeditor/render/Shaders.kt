package com.smartphotoeditor.render

/*
 * Same-size passes read their centre pixel with texelFetch: normalised coordinates are not exact
 * on every GPU, and errors of a few levels would differ between tile sizes.
 *
 * Coordinate convention: in every offscreen pass, framebuffer row 0 is the top row of the image,
 * matching Bitmap upload and glReadPixels order. Only the on-screen pass flips.
 */
internal object Shaders {

    private const val HEADER = """#version 300 es
precision highp float;
precision highp int;
"""

    const val FULLSCREEN_VERTEX = HEADER + """
void main() {
    vec2 p = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
    gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
}
"""

    /**
     * Crop, rotation, flips, straighten and EXIF orientation as one resampling step. The sample
     * position is found in stored-image pixels, which do not depend on the tile, and interpolated
     * here: hardware filter weights are coarse and would differ between tiles.
     */
    const val GEOMETRY = HEADER + """
uniform sampler2D uSource;
uniform mat3 uOutputToRaw;
uniform mat3 uRawToTexture;
uniform vec2 uTileOrigin;
uniform vec2 uOutputSize;
out vec4 color;
void main() {
    vec2 p = clamp(gl_FragCoord.xy + uTileOrigin, vec2(0.5), uOutputSize - 0.5);
    vec3 raw = uOutputToRaw * vec3(p, 1.0);
    ivec2 size = textureSize(uSource, 0);
    vec2 position = (uRawToTexture * raw).xy * vec2(size) - 0.5;
    vec2 lower = floor(position);
    vec2 weight = position - lower;
    // Positions that are a whole pixel apart from rounding noise copy that pixel exactly.
    weight = mix(weight, vec2(0.0), lessThan(weight, vec2(0.005)));
    weight = mix(weight, vec2(1.0), greaterThan(weight, vec2(0.995)));
    ivec2 i0 = clamp(ivec2(lower), ivec2(0), size - 1);
    ivec2 i1 = clamp(ivec2(lower) + 1, ivec2(0), size - 1);
    vec3 top = mix(texelFetch(uSource, i0, 0).rgb, texelFetch(uSource, ivec2(i1.x, i0.y), 0).rgb, weight.x);
    vec3 bottom = mix(texelFetch(uSource, ivec2(i0.x, i1.y), 0).rgb, texelFetch(uSource, i1, 0).rgb, weight.x);
    color = vec4(mix(top, bottom, weight.y), 1.0);
}
"""

    /** 5x5 bilateral filter in YCbCr; chroma is smoothed harder than luma. */
    const val DENOISE = HEADER + """
uniform sampler2D uImage;
uniform float uStep;
uniform float uAmount;
out vec4 color;
vec3 toYcc(vec3 c) {
    float y = dot(c, vec3(0.2126, 0.7152, 0.0722));
    return vec3(y, (c.b - y) / 1.8556, (c.r - y) / 1.5748);
}
vec3 toRgb(vec3 v) {
    float r = v.x + 1.5748 * v.z;
    float b = v.x + 1.8556 * v.y;
    float g = (v.x - 0.2126 * r - 0.0722 * b) / 0.7152;
    return vec3(r, g, b);
}
void main() {
    vec2 size = vec2(textureSize(uImage, 0));
    vec3 center = toYcc(texelFetch(uImage, ivec2(gl_FragCoord.xy), 0).rgb);
    float sigmaLuma = 0.008 + 0.06 * uAmount;
    float sigmaChroma = 0.03 + 0.15 * uAmount;
    float luma = 0.0;
    vec2 chroma = vec2(0.0);
    float lumaWeight = 0.0;
    float chromaWeight = 0.0;
    for (int y = -2; y <= 2; y++) {
        for (int x = -2; x <= 2; x++) {
            vec2 offset = vec2(float(x), float(y));
            vec3 s = toYcc(texture(uImage, (gl_FragCoord.xy + offset * uStep) / size).rgb);
            float spatial = exp(-dot(offset, offset) / 4.5);
            float dl = s.x - center.x;
            vec2 dc = s.yz - center.yz;
            float wl = spatial * exp(-dl * dl / (2.0 * sigmaLuma * sigmaLuma));
            float wc = spatial * exp(-(dot(dc, dc) + 0.25 * dl * dl) / (2.0 * sigmaChroma * sigmaChroma));
            luma += s.x * wl;
            lumaWeight += wl;
            chroma += s.yz * wc;
            chromaWeight += wc;
        }
    }
    float blend = min(1.0, uAmount * 1.5);
    vec3 result = vec3(mix(center.x, luma / lumaWeight, blend), mix(center.yz, chroma / chromaWeight, blend));
    color = vec4(clamp(toRgb(result), 0.0, 1.0), 1.0);
}
"""

    /**
     * White balance and exposure in linear light; everything after in display-referred sRGB.
     * Order: white balance, exposure, clarity, highlights/shadows, whites/blacks, brightness,
     * contrast, luminance curve, RGB curves, HSL, vibrance, saturation.
     */
    const val TONE = HEADER + """
uniform sampler2D uImage;
uniform sampler2D uBase;
uniform sampler2D uCurves;
uniform mat3 uOutputToBase;
uniform vec2 uTileOrigin;
uniform vec2 uOutputSize;
uniform vec3 uWhiteBalance;
uniform float uGain;
uniform float uClarity;
uniform float uHighlights;
uniform float uShadows;
uniform float uWhites;
uniform float uBlacks;
uniform float uBrightness;
uniform float uContrast;
uniform float uSaturation;
uniform float uVibrance;
uniform float uUseCurves;
uniform float uUseHsl;
uniform vec3 uHsl[8];
out vec4 color;

const vec3 LUMA = vec3(0.2126, 0.7152, 0.0722);

vec3 toLinear(vec3 c) {
    return mix(c / 12.92, pow((c + 0.055) / 1.055, vec3(2.4)), step(vec3(0.04045), c));
}
vec3 toSrgb(vec3 c) {
    return mix(c * 12.92, 1.055 * pow(c, vec3(1.0 / 2.4)) - 0.055, step(vec3(0.0031308), c));
}
// Positive exposure rolls off into white instead of clipping.
vec3 expose(vec3 c) {
    vec3 y = c * uGain;
    return uGain > 1.0 ? y / (1.0 + c * (uGain - 1.0)) : y;
}
// Moves a pixel from luminance 'from' to 'to', keeping hue.
vec3 retone(vec3 c, float from, float to) {
    vec3 scaled = from > 0.0001 ? c * (to / from) : vec3(to);
    vec3 shifted = c + (to - from);
    vec3 r = mix(shifted, scaled, smoothstep(0.0, 0.2, from));
    float peak = max(r.r, max(r.g, r.b));
    if (peak > 1.0 && peak > to) r = mix(vec3(to), r, clamp((1.0 - to) / (peak - to), 0.0, 1.0));
    return clamp(r, 0.0, 1.0);
}
// Components are selected by name at the call site: some drivers mishandle a computed index.
vec4 curve(float v, float row) {
    return texture(uCurves, vec2((v * 255.0 + 0.5) / 256.0, (row + 0.5) / 2.0));
}
vec3 rgbToHsl(vec3 c) {
    float hi = max(c.r, max(c.g, c.b));
    float lo = min(c.r, min(c.g, c.b));
    float l = (hi + lo) * 0.5;
    float d = hi - lo;
    if (d < 0.00001) return vec3(0.0, 0.0, l);
    float s = d / (1.0 - abs(2.0 * l - 1.0));
    float h;
    if (hi == c.r) h = mod((c.g - c.b) / d, 6.0);
    else if (hi == c.g) h = (c.b - c.r) / d + 2.0;
    else h = (c.r - c.g) / d + 4.0;
    return vec3(h * 60.0, s, l);
}
vec3 hslToRgb(vec3 hsl) {
    float chroma = (1.0 - abs(2.0 * hsl.z - 1.0)) * hsl.y;
    vec3 k = mod(vec3(0.0, 8.0, 4.0) + hsl.x / 30.0, 12.0);
    vec3 f = clamp(min(k - 3.0, 9.0 - k), -1.0, 1.0);
    return hsl.z - chroma * 0.5 * f;
}
// Weights of neighbouring hue bands always sum to one. Written without loops or computed
// indices, which some drivers evaluate incorrectly when neighbouring pixels diverge.
vec3 bandShift(float h) {
    vec3 r = mix(uHsl[0], uHsl[1], smoothstep(0.0, 30.0, h));
    r = mix(r, uHsl[2], smoothstep(30.0, 60.0, h));
    r = mix(r, uHsl[3], smoothstep(60.0, 120.0, h));
    r = mix(r, uHsl[4], smoothstep(120.0, 180.0, h));
    r = mix(r, uHsl[5], smoothstep(180.0, 225.0, h));
    r = mix(r, uHsl[6], smoothstep(225.0, 275.0, h));
    r = mix(r, uHsl[7], smoothstep(275.0, 320.0, h));
    return mix(r, uHsl[0], smoothstep(320.0, 360.0, h));
}

void main() {
    vec3 source = texelFetch(uImage, ivec2(gl_FragCoord.xy), 0).rgb;
    vec2 p = clamp(gl_FragCoord.xy + uTileOrigin, vec2(0.5), uOutputSize - 0.5);
    float base = texture(uBase, (uOutputToBase * vec3(p, 1.0)).xy).r;

    vec3 linear = expose(toLinear(source) * uWhiteBalance);
    vec3 c = clamp(toSrgb(linear), 0.0, 1.0);
    float adjustedBase = clamp(toSrgb(expose(toLinear(vec3(base)))), 0.0, 1.0).r;

    float y0 = dot(c, LUMA);
    float y = y0;
    float midtone = 1.0 - 0.7 * pow(2.0 * y - 1.0, 2.0);
    y = clamp(y + uClarity * (dot(source, LUMA) - base) * midtone, 0.0, 1.0);

    float shadowMask = 1.0 - smoothstep(0.0, 0.65, adjustedBase);
    float highlightMask = smoothstep(0.35, 1.0, adjustedBase);
    if (uShadows != 0.0) y = pow(y, exp2(-uShadows * shadowMask * 0.9));
    if (uHighlights != 0.0) y = 1.0 - pow(1.0 - y, exp2(uHighlights * highlightMask * 0.9));

    y = clamp(y + uWhites * 0.22 * smoothstep(0.45, 1.0, y), 0.0, 1.0);
    y = clamp(y + uBlacks * 0.14 * (1.0 - smoothstep(0.0, 0.55, y)), 0.0, 1.0);
    if (uBrightness != 0.0) y = pow(y, exp2(-uBrightness * 0.7));
    if (uContrast > 0.0) y = mix(y, y * y * (3.0 - 2.0 * y), uContrast * 0.85);
    else y = mix(y, 0.5, -uContrast * 0.5);
    c = retone(c, y0, y);

    if (uUseCurves > 0.5) {
        float l = dot(c, LUMA);
        c = retone(c, l, curve(l, 1.0).r);
        c = vec3(curve(c.r, 0.0).r, curve(c.g, 0.0).g, curve(c.b, 0.0).b);
    }

    if (uUseHsl > 0.5) {
        vec3 hsl = rgbToHsl(c);
        float chromatic = smoothstep(0.02, 0.25, max(c.r, max(c.g, c.b)) - min(c.r, min(c.g, c.b)));
        vec3 shift = bandShift(hsl.x) * chromatic;
        hsl.x = mod(hsl.x + shift.x * 30.0, 360.0);
        hsl.y = clamp(hsl.y * (1.0 + shift.y), 0.0, 1.0);
        hsl.z = pow(hsl.z, exp2(-shift.z * 0.6));
        c = clamp(hslToRgb(hsl), 0.0, 1.0);
    }

    if (uVibrance != 0.0) {
        float spread = max(c.r, max(c.g, c.b)) - min(c.r, min(c.g, c.b));
        float hue = rgbToHsl(c).x;
        float skin = smoothstep(5.0, 20.0, hue) * (1.0 - smoothstep(40.0, 55.0, hue));
        float amount = uVibrance * (1.0 - spread) * (1.0 - 0.5 * skin);
        c = clamp(mix(vec3(dot(c, LUMA)), c, 1.0 + amount), 0.0, 1.0);
    }
    c = clamp(mix(vec3(dot(c, LUMA)), c, 1.0 + uSaturation), 0.0, 1.0);
    color = vec4(c, 1.0);
}
"""

    /** Output sharpening (a correction), then the creative grade, then fade, vignette and grain. */
    const val FINISH = HEADER + """
uniform sampler2D uImage;
uniform vec2 uTileOrigin;
uniform vec2 uOutputSize;
uniform float uSharpness;
uniform float uRadius;
uniform float uFade;
uniform float uVignette;
uniform float uGrain;
uniform sampler2D uLut;
uniform float uGrade;
out vec4 color;
const vec3 LUMA = vec3(0.2126, 0.7152, 0.0722);

float hash(ivec2 p) {
    uint h = uint(p.x) * 374761393u + uint(p.y) * 668265263u;
    h = (h ^ (h >> 13)) * 1274126177u;
    h ^= h >> 16;
    return float(h & 65535u) / 65535.0;
}
// Trilinear by hand: hardware filter weights are coarse and differ between GPUs.
// The table is a strip of blue slices: x is red + blue * size, y is green.
vec3 entry(int r, int g, int b, int size) {
    return texelFetch(uLut, ivec2(r + b * size, g), 0).rgb;
}
vec3 grade(vec3 c) {
    int size = textureSize(uLut, 0).y;
    vec3 p = c * float(size - 1);
    ivec3 i = min(ivec3(p), ivec3(size - 2));
    ivec3 j = i + 1;
    vec3 f = p - vec3(i);
    vec3 a = mix(entry(i.r, i.g, i.b, size), entry(j.r, i.g, i.b, size), f.r);
    vec3 b = mix(entry(i.r, j.g, i.b, size), entry(j.r, j.g, i.b, size), f.r);
    vec3 d = mix(entry(i.r, i.g, j.b, size), entry(j.r, i.g, j.b, size), f.r);
    vec3 e = mix(entry(i.r, j.g, j.b, size), entry(j.r, j.g, j.b, size), f.r);
    return mix(mix(a, b, f.g), mix(d, e, f.g), f.b);
}
float noise(vec2 p) {
    ivec2 i = ivec2(floor(p));
    vec2 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    return mix(mix(hash(i), hash(i + ivec2(1, 0)), f.x), mix(hash(i + ivec2(0, 1)), hash(i + ivec2(1, 1)), f.x), f.y);
}
void main() {
    vec2 size = vec2(textureSize(uImage, 0));
    vec3 c = texelFetch(uImage, ivec2(gl_FragCoord.xy), 0).rgb;
    if (uSharpness > 0.0) {
        float blur = 0.0;
        for (int y = -1; y <= 1; y++) {
            for (int x = -1; x <= 1; x++) {
                float w = (x == 0 ? 2.0 : 1.0) * (y == 0 ? 2.0 : 1.0);
                vec2 at = (gl_FragCoord.xy + vec2(float(x), float(y)) * uRadius) / size;
                blur += w * dot(texture(uImage, at).rgb, LUMA);
            }
        }
        float detail = dot(c, LUMA) - blur / 16.0;
        // Coring keeps flat, noisy areas from being amplified.
        detail *= smoothstep(0.002, 0.012, abs(detail));
        c = clamp(c + clamp(detail * uSharpness * 2.0, -0.25, 0.25), 0.0, 1.0);
    }
    if (uGrade > 0.0) c = clamp(mix(c, grade(c), uGrade), 0.0, 1.0);
    c = uFade * 0.14 + c * (1.0 - uFade * 0.20);

    vec2 p = gl_FragCoord.xy + uTileOrigin;
    if (uVignette != 0.0) {
        float d = length(p / uOutputSize - 0.5) * 1.4142136;
        float mask = smoothstep(0.3, 1.0, d) * 0.85;
        c = uVignette < 0.0 ? c * (1.0 + uVignette * mask) : mix(c, vec3(1.0), uVignette * mask);
    }
    if (uGrain > 0.0) {
        float n = noise(p / max(uOutputSize.x, uOutputSize.y) * 1400.0) - 0.5;
        float weight = 1.0 - 0.6 * pow(2.0 * dot(c, LUMA) - 1.0, 2.0);
        c += n * uGrain * 0.22 * weight;
    }
    color = vec4(clamp(c, 0.0, 1.0), 1.0);
}
"""

    const val PRESENT_VERTEX = HEADER + """
uniform vec4 uRect;
uniform vec2 uViewSize;
out vec2 vUv;
void main() {
    vec2 corner = vec2(float(gl_VertexID & 1), float(gl_VertexID >> 1));
    vec2 p = (uRect.xy + corner * uRect.zw) / uViewSize;
    vUv = corner;
    gl_Position = vec4(p.x * 2.0 - 1.0, 1.0 - p.y * 2.0, 0.0, 1.0);
}
"""

    const val PRESENT_FRAGMENT = HEADER + """
uniform sampler2D uEdited;
uniform sampler2D uOriginal;
uniform float uSplitX;
in vec2 vUv;
out vec4 color;
void main() {
    color = gl_FragCoord.x < uSplitX ? texture(uOriginal, vUv) : texture(uEdited, vUv);
}
"""
}
