#version 130

uniform sampler2D sceneDepth;
uniform sampler2D opaqueDepth;
uniform sampler2D sceneColor;
uniform sampler2D opaqueColor;
uniform bool compareColor;

out float reactivity;
out float transparency;

void main() {
    ivec2 pixel = ivec2(gl_FragCoord.xy);
    float z = texelFetch(sceneDepth, pixel, 0).r;
    float before = texelFetch(opaqueDepth, pixel, 0).r;
    float changedDepth = z == before ? 0.0 : 1.0;
    reactivity = changedDepth;
    transparency = changedDepth;
    if (compareColor) {
        vec4 base = texelFetch(opaqueColor, pixel, 0);
        vec4 scene = texelFetch(sceneColor, pixel, 0);
        vec3 delta = scene.rgb - base.rgb;
        vec3 difference = abs(delta);
        reactivity = max(reactivity, max(max(difference.r, difference.g), difference.b));

        // A normalized foreground can only brighten a channel by alpha * (1 - base)
        // or darken it by alpha * base. Both bounds also apply when depth writes are off.
        vec3 range = mix(base.rgb, 1.0 - base.rgb, greaterThan(delta, vec3(0.0)));
        vec3 coverage = difference / max(range, vec3(1.0 / 65535.0));
        transparency = max(transparency, max(max(coverage.r, coverage.g), coverage.b));
        if (scene.a != base.a && scene.a < 1.0) {
            transparency = max(transparency, scene.a);
        }
    }
}
