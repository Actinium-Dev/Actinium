// Distribute a subpixel offset across neighboring fragments. A fixed phase keeps still
// cameras stable and separates overlapping sheets. Each fragment reads one binary texel.
vec4 _sample_cutout_glass(sampler2D atlas, vec2 uv, float phase) {
    vec2 p = uv * vec2(textureSize(atlas, 0));
    vec2 width = fwidth(p);
    // Leave magnified axes untouched, including the long axis of an oblique pane.
    // A two-texel cap undersamples distant panes and lets entire columns miss a narrow edge.
    vec2 span = min(width, vec2(4.0)) * smoothstep(vec2(0.65), vec2(1.25), width);
    vec2 offset = fract(mat2(0.75487767, 0.56984029, -0.56984029, 0.75487767)
            * gl_FragCoord.xy + phase) - 0.5;
    // The mesher admits only aligned 16-texel tiles and 2x2 CTM sheets.
    ivec2 tile = ivec2(p) & ivec2(~15);
    ivec2 samplePos = clamp(ivec2(floor(p + offset * span)), tile, tile + 15);
    return texelFetch(atlas, samplePos, 0);
}
