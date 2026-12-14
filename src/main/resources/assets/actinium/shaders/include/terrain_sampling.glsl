const vec2 ATLAS_TEXEL_SIZE = 1.0 / CELERITAS_ATLAS_SIZE;

uniform usampler2D u_AtlasEdgeMask;

const uint EDGE_MASK_BORDER_LEFT = 1u;
const uint EDGE_MASK_BORDER_RIGHT = 2u;
const uint EDGE_MASK_BORDER_TOP = 4u;
const uint EDGE_MASK_BORDER_BOTTOM = 8u;
const uint EDGE_MASK_FALLBACK = 16u;

vec2 _atlas_bound_min;
vec2 _atlas_bound_max;

bool _atlas_load_bounds(vec2 uv) {
    ivec2 cell = clamp(ivec2(uv * (CELERITAS_ATLAS_SIZE / CELERITAS_ATLAS_CELL_SIZE)),
            ivec2(0), CELERITAS_ATLAS_EDGE_MASK_CELLS - 1);
    uint flags = texelFetch(u_AtlasEdgeMask, cell, 0).r;
    vec2 origin = vec2(cell) * CELERITAS_ATLAS_CELL_SIZE;
    // Each clear edge bit guarantees only the adjacent cell belongs to this sprite.
    _atlas_bound_min = origin - CELERITAS_ATLAS_CELL_SIZE * vec2(
            (flags & EDGE_MASK_BORDER_LEFT) == 0u, (flags & EDGE_MASK_BORDER_TOP) == 0u);
    _atlas_bound_max = origin + CELERITAS_ATLAS_CELL_SIZE * (1.0 + vec2(
            (flags & EDGE_MASK_BORDER_RIGHT) == 0u, (flags & EDGE_MASK_BORDER_BOTTOM) == 0u));
    return (flags & EDGE_MASK_FALLBACK) == 0u;
}

vec4 _atlas_tap_bounds(float level) {
    float inset = 0.5 * exp2(level);
    return vec4((_atlas_bound_min + inset) * ATLAS_TEXEL_SIZE,
            (_atlas_bound_max - inset) * ATLAS_TEXEL_SIZE);
}

vec2 _atlas_clamp(vec2 uv, vec4 bounds) {
    return clamp(uv, bounds.xy, bounds.zw);
}

float _atlas_limit_level(float level) {
    return min(level, CELERITAS_ATLAS_MAX_MIP);
}

float _atlas_lod(vec2 du, vec2 dv) {
    vec2 dx = du * CELERITAS_ATLAS_SIZE;
    vec2 dy = dv * CELERITAS_ATLAS_SIZE;
    return _atlas_limit_level(0.5 * log2(max(1.0, max(dot(dx, dx), dot(dy, dy)))));
}

vec4 _sample_texel_center(sampler2D tex, vec2 uv, float level) {
    float scale = exp2(level);
#ifdef CELERITAS_ATLAS_ANISOTROPIC
    ivec2 coord = ivec2(floor(uv * CELERITAS_ATLAS_SIZE / scale));
    return texelFetch(tex, clamp(coord, ivec2(0), textureSize(tex, int(level)) - 1), int(level));
#else
    vec2 texel = floor(uv * CELERITAS_ATLAS_SIZE / scale) + 0.5;
    return textureLod(tex, texel * (ATLAS_TEXEL_SIZE * scale), level);
#endif
}

vec4 _sample_level_zero_nearest(sampler2D tex, vec2 uv) {
    ivec2 texel = clamp(ivec2(floor(uv * CELERITAS_ATLAS_SIZE)),
            ivec2(0), ivec2(CELERITAS_ATLAS_SIZE) - 1);
    return texelFetch(tex, texel, 0);
}

vec4 _sample_native(sampler2D tex, vec2 uv, vec2 du, vec2 dv) {
    float lod = _atlas_lod(du, dv);
    float low = floor(lod);
    float high = _atlas_limit_level(low + 1.0);
    return mix(_sample_texel_center(tex, uv, low), _sample_texel_center(tex, uv, high), lod - low);
}

vec4 _sample_mipped(sampler2D tex, vec2 uv, vec2 du, vec2 dv) {
    float lod = _atlas_lod(du, dv);
    float low = floor(lod);
    float high = ceil(lod);
    vec4 bounds = _atlas_tap_bounds(high);
    vec2 room = min(uv - bounds.xy, bounds.zw - uv);
#ifdef CELERITAS_ATLAS_ANISOTROPIC
    room -= 0.5 * (abs(du) + abs(dv));
#endif
    if (all(greaterThanEqual(room, vec2(0.0)))) {
        return textureGrad(tex, uv, du, dv);
    }

    // The coarser mip may contain just one texel while the finer mip still has detail.
    vec4 fine = textureLod(tex, _atlas_clamp(uv, _atlas_tap_bounds(low)), low);
    vec4 coarse = textureLod(tex, _atlas_clamp(uv, bounds), high);
    return mix(fine, coarse, lod - low);
}

vec4 _sample_snapped(sampler2D tex, vec2 uv, vec2 du, vec2 dv, vec2 texelsPerPixel, bool mipped) {
    vec2 uvTexelCoords = uv * CELERITAS_ATLAS_SIZE;
    vec2 texelCenter = floor(uvTexelCoords - 0.5) + 0.5;
    vec2 texelOffset = uvTexelCoords - texelCenter;
    // Blend across one screen pixel when magnified, leaving minified coordinates intact.
    vec2 rampWidth = clamp(texelsPerPixel, 1.0e-8, 1.0);
    texelOffset = clamp((texelOffset - 0.5) / rampWidth + 0.5, 0.0, 1.0);

    vec2 sampleUv = _atlas_clamp((texelCenter + texelOffset) * ATLAS_TEXEL_SIZE, _atlas_tap_bounds(0.0));
    vec4 color = mipped ? _sample_mipped(tex, sampleUv, du, dv) : textureLod(tex, sampleUv, 0.0);

#if defined(USE_FRAGMENT_DISCARD) && defined(CELERITAS_TEX_FILTER_LINEAR)
    float correction = 1.0 - smoothstep(1.0, 2.0, max(texelsPerPixel.x, texelsPerPixel.y));
    if (correction > 0.0 && color.a > 0.0 && color.a < 1.0) {
        vec2 weight = clamp(sampleUv * CELERITAS_ATLAS_SIZE - texelCenter, 0.0, 1.0);
        vec4 bounds = _atlas_tap_bounds(0.0);
        vec4 t00 = textureLod(tex, _atlas_clamp(texelCenter * ATLAS_TEXEL_SIZE, bounds), 0.0);
        vec4 t10 = textureLod(tex, _atlas_clamp((texelCenter + vec2(1.0, 0.0)) * ATLAS_TEXEL_SIZE, bounds), 0.0);
        vec4 t01 = textureLod(tex, _atlas_clamp((texelCenter + vec2(0.0, 1.0)) * ATLAS_TEXEL_SIZE, bounds), 0.0);
        vec4 t11 = textureLod(tex, _atlas_clamp((texelCenter + vec2(1.0, 1.0)) * ATLAS_TEXEL_SIZE, bounds), 0.0);
        vec4 premultiplied = mix(
                mix(vec4(t00.rgb * t00.a, t00.a), vec4(t10.rgb * t10.a, t10.a), weight.x),
                mix(vec4(t01.rgb * t01.a, t01.a), vec4(t11.rgb * t11.a, t11.a), weight.x),
                weight.y);
        if (premultiplied.a > 0.0) {
            color.rgb = mix(color.rgb, premultiplied.rgb / premultiplied.a, correction);
        }
    }
#endif

    return color;
}

#ifdef CELERITAS_TEX_FILTER_RGSS
vec4 _rgss_taps(sampler2D tex, vec2 uv, float level, vec4 bounds) {
    vec4 color = textureLod(tex, _atlas_clamp(uv + vec2(0.125, 0.375) * ATLAS_TEXEL_SIZE, bounds), level);
    color += textureLod(tex, _atlas_clamp(uv + vec2(-0.125, -0.375) * ATLAS_TEXEL_SIZE, bounds), level);
    color += textureLod(tex, _atlas_clamp(uv + vec2(0.375, -0.125) * ATLAS_TEXEL_SIZE, bounds), level);
    color += textureLod(tex, _atlas_clamp(uv + vec2(-0.375, 0.125) * ATLAS_TEXEL_SIZE, bounds), level);
    return color * 0.25;
}

vec4 _sample_rgss(sampler2D tex, vec2 uv, vec2 du, vec2 dv, vec2 texelsPerPixel) {
    float blendFactor = smoothstep(1.0, 2.0, max(texelsPerPixel.x, texelsPerPixel.y));
    if (blendFactor <= 0.0) {
        return _sample_snapped(tex, uv, du, dv, texelsPerPixel, true);
    }

    vec2 duTexels = du * CELERITAS_ATLAS_SIZE;
    vec2 dvTexels = dv * CELERITAS_ATLAS_SIZE;
    float areaSquared = dot(duTexels, duTexels) * dot(dvTexels, dvTexels);
    float lod = _atlas_limit_level(0.25 * log2(max(1.0, areaSquared)));
    float lowLevel = floor(lod);
    float highLevel = _atlas_limit_level(lowLevel + 1.0);
#ifdef CELERITAS_ATLAS_ANISOTROPIC
    vec4 bounds = _atlas_tap_bounds(highLevel);
    vec2 safeUv = _atlas_clamp(uv, bounds);
    vec2 room = max(vec2(0.0), min(safeUv - bounds.xy, bounds.zw - safeUv));
    vec2 footprint = abs(du) + abs(dv);
    vec2 fit = room / max(footprint, vec2(1.0e-10));
    float scale = min(1.0, min(fit.x, fit.y));
    vec2 gradU = du * scale;
    vec2 gradV = dv * scale;
    vec4 rgssColor = (
        textureGrad(tex, safeUv + 0.125 * gradU + 0.375 * gradV, gradU, gradV) +
        textureGrad(tex, safeUv - 0.125 * gradU - 0.375 * gradV, gradU, gradV) +
        textureGrad(tex, safeUv + 0.375 * gradU - 0.125 * gradV, gradU, gradV) +
        textureGrad(tex, safeUv - 0.375 * gradU + 0.125 * gradV, gradU, gradV)
    ) * 0.25;
    if (scale < 1.0) {
        vec4 lowColor = _rgss_taps(tex, uv, lowLevel, _atlas_tap_bounds(lowLevel));
        vec4 highColor = _rgss_taps(tex, uv, highLevel, bounds);
        vec4 isotropic = mix(lowColor, highColor, lod - lowLevel);
        rgssColor = mix(isotropic, rgssColor, smoothstep(0.5, 1.0, scale));
    }
#else
    vec4 lowColor = _rgss_taps(tex, uv, lowLevel, _atlas_tap_bounds(lowLevel));
    vec4 highColor = _rgss_taps(tex, uv, highLevel, _atlas_tap_bounds(highLevel));
    vec4 rgssColor = mix(lowColor, highColor, lod - lowLevel);
#endif
    if (blendFactor >= 1.0) {
        return rgssColor;
    }
    return mix(_sample_snapped(tex, uv, du, dv, texelsPerPixel, true), rgssColor, blendFactor);
}
#endif

vec4 _sample_terrain(sampler2D tex, vec2 uv, bool mipped) {
    vec2 du = dFdx(uv);
    vec2 dv = dFdy(uv);
    vec2 texelsPerPixel = sqrt(du * du + dv * dv) * CELERITAS_ATLAS_SIZE;
    if (!_atlas_load_bounds(uv)) {
        return mipped ? _sample_native(tex, uv, du, dv) : _sample_level_zero_nearest(tex, uv);
    }
#ifdef CELERITAS_TEX_FILTER_RGSS
    if (mipped) {
        return _sample_rgss(tex, uv, du, dv, texelsPerPixel);
    }
#endif
    return _sample_snapped(tex, uv, du, dv, texelsPerPixel, mipped);
}
