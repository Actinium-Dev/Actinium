#version 130

uniform sampler2D inputColor;
out vec4 outputColor;

// Iris 1.12.5 uses row vectors with the following RGB to XYZ and display matrices.
const mat3 srgbToXyz = mat3(
    0.4124564, 0.3575761, 0.1804375,
    0.2126729, 0.7151522, 0.0721750,
    0.0193339, 0.1191920, 0.9503041
);

#if defined(DCI_P3) || defined(DISPLAY_P3)
const mat3 xyzToP3 = mat3(
     2.4933963, -0.9313459, -0.4026945,
    -0.8294868,  1.7626597,  0.0236246,
     0.0358507, -0.0761827,  0.9570140
);
#ifdef DCI_P3
const mat3 d65ToDci = mat3(
    1.02449672775258,     0.0151635410224164, 0.0196885223342068,
    0.0256121933371582,   0.972586305624413,  0.00471635229242733,
    0.00638423065008769, -0.0122680827367302, 1.14794244517368
);
const mat3 displayMatrix = srgbToXyz * xyzToP3 * d65ToDci;
#else
const mat3 displayMatrix = srgbToXyz * xyzToP3;
#endif
#elif defined(REC2020)
const mat3 displayMatrix = srgbToXyz * mat3(
     1.7166511880, -0.3556707838, -0.2533662814,
    -0.6666843518,  1.6164812366,  0.0157685458,
     0.0176398574, -0.0427706133,  0.9421031212
);
#elif defined(ADOBE_RGB)
const mat3 displayMatrix = srgbToXyz * mat3(
     2.04158790381075,   -0.56500697427886,  -0.34473135077833,
    -0.96924363628088,    1.87596750150772,   0.0415550574071756,
     0.0134442806320311, -0.118362392231018,  1.01517499439121
);
#endif

vec3 decodeSrgb(vec3 rgb) {
    return mix(rgb / 12.92, pow(0.947867 * rgb + 0.0521327, vec3(2.4)), step(0.04045, rgb));
}

vec3 encodeDisplay(vec3 rgb) {
#if defined(DCI_P3)
    return pow(rgb, vec3(1.0 / 2.6));
#elif defined(DISPLAY_P3)
    return mix(rgb * 12.92, 1.055 * pow(rgb, vec3(1.0 / 2.4)) - 0.055, step(0.0031308, rgb));
#elif defined(REC2020)
    return mix(rgb * 4.5, 1.099 * pow(rgb, vec3(0.45)) - 0.099, step(0.018, rgb));
#elif defined(ADOBE_RGB)
    return pow(rgb, vec3(1.0 / 2.2));
#endif
}

void main() {
    vec4 pixel = texelFetch(inputColor, ivec2(gl_FragCoord.xy), 0);
    vec3 linear = decodeSrgb(max(pixel.rgb, vec3(0.0))) * displayMatrix;
    outputColor = vec4(encodeDisplay(max(linear, vec3(0.0))), pixel.a);
}
