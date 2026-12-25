#version 130

uniform sampler2D sceneDepth;
in vec3 currentPosition;
in vec3 previousPosition;
out vec2 motion;

void main() {
    float depth = texelFetch(sceneDepth, ivec2(gl_FragCoord.xy), 0).r;
    // Allow four 24-bit depth steps for differences between batched and immediate transforms.
    if (depth >= 1.0 || abs(depth - gl_FragCoord.z) > 4.0 / 16777215.0) discard;
    if (previousPosition.z <= 0.0 || currentPosition.z <= 0.0) discard;
    vec2 delta = previousPosition.xy / previousPosition.z - currentPosition.xy / currentPosition.z;
    vec2 pixels = delta * (0.5 * vec2(textureSize(sceneDepth, 0)));
    if (any(isnan(pixels)) || any(greaterThan(abs(pixels), vec2(65504.0)))) discard;
    motion = pixels;
}
