#version 460 core
uniform sampler2D sourceStencil;
uniform ivec4 selection;

void main() {
    ivec2 position = ivec2(gl_FragCoord.xy) << selection.x;
    int stencil = int(round(texelFetch(sourceStencil, position, 0).r * 255.0));
    if ((stencil & selection.y) == 0) discard;
}
