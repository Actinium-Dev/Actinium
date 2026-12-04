#version 460 core
uniform sampler2D encoded;
layout(location = 0) out uint stencil;
void main() {
    stencil = uint(round(texelFetch(encoded, ivec2(gl_FragCoord.xy), 0).r * 255.0));
}
