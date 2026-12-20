#version 330 core

#import <actinium:include/fog.glsl>

in vec4 v_Color;
in vec2 v_TexCoord;
#ifdef USE_BILINEAR_CORRECTION
in vec4 v_RdhFactor;
in vec2 v_QuadCoord;
#endif

#if defined(USE_FOG) && defined(USE_CHUNK_FADE_IN)
in float v_ChunkFade;
#endif

#ifdef USE_FRAGMENT_DISCARD
in float v_MaterialAlphaCutoff;
#endif
in float v_MaterialUseMip;

#if defined(USE_FOG_POSTMODERN)
in float v_SphericalFragDistance;
in float v_CylindricalFragDistance;
#elif defined(USE_FOG)
in float v_FragDistance;
#endif

uniform sampler2D u_BlockTex; // The block texture

#ifdef CELERITAS_ATLAS_EDGE_MASK
#import <actinium:include/terrain_sampling.glsl>
#endif
#ifdef ACTINIUM_GLASS_COVERAGE
#import <actinium:include/cutout_glass.glsl>
#endif

uniform int u_FogShape;
uniform vec4 u_FogColor; // The color of the shader fog

#ifdef USE_FOG_SMOOTH
uniform float u_FogStart; // The starting position of the shader fog
uniform float u_FogEnd; // The ending position of the shader fog
#endif

#ifdef USE_FOG_POSTMODERN
uniform float u_RenderDistFogStart;
uniform float u_RenderDistFogEnd;
uniform float u_EnvFogStart;
uniform float u_EnvFogEnd;
#endif

#if defined(USE_FOG_EXP) || defined(USE_FOG_EXP2)
uniform float u_FogDensity; // The density of the shader fog
#endif

#ifndef LEGACY
layout(location = 0) out vec4 fragColor;
#else
#define fragColor gl_FragColor
#endif

#if !defined(LEGACY) && defined(TRANSLUCENCY_SPLIT)
uniform bool u_Layered;
uniform bool u_SplitEnabled;
uniform sampler2D u_SplitDepth;
layout(location = 1) out vec4 fragBehind;
#endif

void main() {
    // CUTOUT and CUTOUT_MIPPED can share a pass, so each material selects its own mip policy.
#ifdef LEGACY
    vec4 diffuseColor = texture(u_BlockTex, v_TexCoord);
#elif defined(CELERITAS_ATLAS_EDGE_MASK)
    vec4 diffuseColor = _sample_terrain(u_BlockTex, v_TexCoord, v_MaterialUseMip > 0.5);
#elif defined(ACTINIUM_GLASS_COVERAGE)
    vec4 diffuseColor = v_MaterialUseMip > 0.5 ? texture(u_BlockTex, v_TexCoord)
            : v_MaterialUseMip < -0.5 ? _sample_cutout_glass(u_BlockTex, v_TexCoord, v_MaterialUseMip)
            : textureLod(u_BlockTex, v_TexCoord, 0.0);
#else
    vec4 diffuseColor = v_MaterialUseMip > 0.5
            ? texture(u_BlockTex, v_TexCoord)
            : textureLod(u_BlockTex, v_TexCoord, 0.0);
#endif

#ifdef USE_FRAGMENT_DISCARD
    if (diffuseColor.a < v_MaterialAlphaCutoff) {
        discard;
    }
#endif

    vec4 m_color = v_Color;
#ifdef USE_BILINEAR_CORRECTION
    // min(x, y) * (1 - max(x, y)) == min(x, y) - (x * y)
    float correctionWeight = min(v_QuadCoord.x, v_QuadCoord.y)
            - (v_QuadCoord.x * v_QuadCoord.y);
    m_color += v_RdhFactor * correctionWeight;
#endif

#ifdef USE_VANILLA_COLOR_FORMAT
    // Apply per-vertex color. AO shade is applied ahead of time on the CPU.
    diffuseColor *= m_color;
#else
    // Apply per-vertex color
    diffuseColor.rgb *= m_color.rgb;

    // Apply ambient occlusion "shade"
    diffuseColor.rgb *= m_color.a;
#endif

#ifdef USE_FOG
#ifdef USE_CHUNK_FADE_IN
    if (v_ChunkFade < 1.0) {
        diffuseColor.rgb = mix(u_FogColor.rgb, diffuseColor.rgb, v_ChunkFade);
    }
#endif

#ifdef USE_FOG_POSTMODERN
    float fogValue = max(_linearFogValue(v_CylindricalFragDistance, u_RenderDistFogStart, u_RenderDistFogEnd),
                         _linearFogValue(v_SphericalFragDistance, u_EnvFogStart, u_EnvFogEnd));

    fragColor = vec4(mix(diffuseColor.rgb, u_FogColor.rgb, fogValue * u_FogColor.a), diffuseColor.a);
#else // Legacy fog
    float fragDistance;
    if (u_FogShape == FOG_SHAPE_PLANAR) {
        fragDistance = gl_FragCoord.z / gl_FragCoord.w;
    } else {
        fragDistance = v_FragDistance;
    }
#if defined(USE_FOG_EXP2)
    fragColor = _exp2Fog(diffuseColor, fragDistance, u_FogColor, u_FogDensity);
#elif defined(USE_FOG_EXP)
    fragColor = _expFog(diffuseColor, fragDistance, u_FogColor, u_FogDensity);
#elif defined(USE_FOG_SMOOTH)
    fragColor = _linearFog(diffuseColor, fragDistance, u_FogColor, u_FogStart, u_FogEnd);
#endif
#endif

#else // No fog
    fragColor = diffuseColor;
#endif

#if !defined(LEGACY) && defined(TRANSLUCENCY_SPLIT)
    if (u_Layered && fragColor.a <= 0.0) {
        discard;
    }
    fragBehind = vec4(0.0);
    if (u_SplitEnabled && gl_FragCoord.z > texelFetch(u_SplitDepth, ivec2(gl_FragCoord.xy), 0).r) {
        fragBehind = fragColor;
        fragColor = vec4(0.0);
    }
#endif
}
