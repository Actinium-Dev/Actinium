#version 130

uniform sampler2D sceneDepth;
out vec2 motion;
out float coverage;
out float handDepth;

void main() {
    handDepth = texelFetch(sceneDepth, ivec2(gl_FragCoord.xy), 0).r;
    coverage = handDepth < 1.0 ? 1.0 : 0.0;
    motion = vec2(0.0);
}
