#version 130

uniform int mode;
uniform sampler2D firstImage;
uniform sampler2D secondImage;
out vec2 motion;

void main() {
    ivec2 pixel = ivec2(gl_FragCoord.xy);
    vec2 sampleValue = texelFetch(firstImage, pixel, 0).rg;
    if (mode == 1) {
        // Only the opaque hand writes depth between the two snapshots.
        if (texelFetch(secondImage, pixel, 0).r == sampleValue.r) discard;
        motion = vec2(0.0);
    } else {
        if (mode == 2 && texelFetch(secondImage, pixel, 0).r <= 0.0) discard;
        motion = sampleValue;
    }
}
