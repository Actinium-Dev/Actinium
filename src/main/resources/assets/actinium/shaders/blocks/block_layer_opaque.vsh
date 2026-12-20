#version 330 core

#import <actinium:include/fog.glsl>
#import <actinium:generated/vertex_fetch.glsl>
#import <actinium:include/chunk_vertex.glsl>
#import <actinium:include/chunk_matrices.glsl>
#import <actinium:include/chunk_material.glsl>

// Avoid z-fighting between the solid and cutout copies of this program
invariant gl_Position;

out vec4 v_Color;
out vec2 v_TexCoord;
#ifdef USE_BILINEAR_CORRECTION
out vec4 v_RdhFactor;
out vec2 v_QuadCoord;
#endif

#if defined(USE_FOG) && defined(USE_CHUNK_FADE_IN)
out float v_ChunkFade;
#endif

#ifdef USE_FRAGMENT_DISCARD
out float v_MaterialAlphaCutoff;
#endif
out float v_MaterialUseMip;

#if defined(USE_FOG_POSTMODERN)
out float v_SphericalFragDistance;
out float v_CylindricalFragDistance;
#elif defined(USE_FOG)
out float v_FragDistance;
#endif

uniform int u_FogShape;

uniform vec3 u_RegionOffset;

#ifndef CELERITAS_NO_LIGHTMAP
uniform sampler2D u_LightTex;

vec4 _sample_lightmap(sampler2D lightMap, ivec2 uv) {
    return texture(lightMap, clamp(uv / 256.0, vec2(0.5 / 16.0), vec2(15.5 / 16.0)));
}
#endif

#if defined(USE_FOG) && defined(USE_CHUNK_FADE_IN)
// std140 gives scalar arrays a 16-byte stride. Four fades per slot keep the block within SDL Vulkan's 4 KiB range.
uniform vec4 celeritas_ChunkFade[REGION_SIZE / 4];
#endif

void main() {
    _vert_init();

    vec3 translation = u_RegionOffset + _get_draw_translation(_draw_id);
    vec3 position = _vert_position + translation;

#if defined(USE_FOG_POSTMODERN)
    v_SphericalFragDistance = getFragDistance(FOG_SHAPE_SPHERICAL, position);
    v_CylindricalFragDistance = getFragDistance(FOG_SHAPE_CYLINDRICAL, position);
#elif defined(USE_FOG)
    v_FragDistance = getFragDistance(u_FogShape, position);
#endif

    gl_Position = u_ProjectionMatrix * u_ModelViewMatrix * vec4(position, 1.0);

#ifdef USE_BILINEAR_CORRECTION
    v_RdhFactor = _vert_rdh_factor * 2.0;
#endif
#ifdef CELERITAS_NO_LIGHTMAP
    v_Color = _vert_color;
#else
    vec4 lightColor = _sample_lightmap(u_LightTex, _vert_tex_light_coord);
    v_Color = _vert_color * lightColor;
#ifdef USE_BILINEAR_CORRECTION
    v_RdhFactor.rgb *= lightColor.rgb;
#endif
#endif
#ifdef USE_BILINEAR_CORRECTION
    int corner = gl_VertexID & 3;
    v_QuadCoord = vec2(corner >= 2 ? 1.0 : 0.0,
            corner == 1 || corner == 2 ? 1.0 : 0.0);
#endif
    v_TexCoord = _vert_tex_diffuse_coord;

#ifdef USE_FRAGMENT_DISCARD
    v_MaterialAlphaCutoff = _material_alpha_cutoff(_material_params);
#endif
    v_MaterialUseMip = _material_use_mip(_material_params) ? 1.0 : 0.0;
#ifdef ACTINIUM_BLOOM_LEVELS
    if ((_material_params & 8u) != 0u) {
        v_MaterialUseMip = 2.0;
    }
#endif
#ifdef ACTINIUM_GLASS_COVERAGE
    // Reserve negative values for unmipped glass. Vary the sample phase across overlapping sheets
    // without a frame counter, another interpolator or a dependence on the order of mesh uploads.
    if ((_material_params & 8u) != 0u) {
        v_MaterialUseMip = -2.0 - dot(_vert_position, vec3(0.37, 0.17, 0.61));
    }
#endif
#if defined(USE_FOG) && defined(USE_CHUNK_FADE_IN)
    v_ChunkFade = celeritas_ChunkFade[_draw_id >> 2u][_draw_id & 3u];
#endif
}
