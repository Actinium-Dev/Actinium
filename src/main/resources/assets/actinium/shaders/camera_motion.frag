#version 130

uniform sampler2D sceneDepth;
uniform mat4 currentClip;
uniform mat4 previousClip;
uniform mat4 previousSkyClip;
out vec2 motion;

void main() {
    vec2 size = vec2(textureSize(sceneDepth, 0));
    float depth = texelFetch(sceneDepth, ivec2(gl_FragCoord.xy), 0).r;
    vec4 clip = vec4(gl_FragCoord.xy * (2.0 / size) - 1.0, depth * 2.0 - 1.0, 1.0);
    vec4 now = currentClip * clip;
    vec4 last = (depth == 1.0 ? previousSkyClip : previousClip) * clip;
    if (last.w <= 0.0 || now.w <= 0.0) {
        motion = vec2(0.0);
        return;
    }
    // A point crossing the eye plane can exceed the finite range of RG16F.
    vec2 delta = (last.xy / last.w - now.xy / now.w) * (size * 0.5);
    motion = clamp(delta, vec2(-65504.0), vec2(65504.0));
}
