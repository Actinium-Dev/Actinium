#version 130

uniform sampler2D scene;
uniform sampler2D completeFrame;
uniform bool restoreAlpha;
out vec4 color;

void main() {
    ivec2 pixel = ivec2(gl_FragCoord.xy);
    vec4 background = texelFetch(scene, pixel, 0);
    if (restoreAlpha) {
        color = background;
        return;
    }
    vec4 result = texelFetch(completeFrame, pixel, 0);
    float alpha = clamp(result.a, 0.0, 1.0);
    vec3 contribution = result.rgb - background.rgb * (1.0 - alpha);
    // Multiplication, inversion and additive effects need enough coverage for each premultiplied
    // channel to lie in [0, alpha]. The smallest such alpha keeps the interpolated world visible.
    float error = alpha == 0.0 ? 0.0 : 1.0 / 255.0;
    if (any(lessThan(contribution, vec3(-error))) || any(greaterThan(contribution, vec3(alpha + error)))) {
        vec3 delta = result.rgb - background.rgb;
        vec3 darker = -delta / max(background.rgb, vec3(1e-6));
        vec3 brighter = delta / max(1.0 - background.rgb, vec3(1e-6));
        vec3 required = max(darker, brighter);
        alpha = clamp(max(required.r, max(required.g, required.b)), alpha, 1.0);
        contribution = result.rgb - background.rgb * (1.0 - alpha);
    }
    color = vec4(clamp(contribution, vec3(0.0), vec3(alpha)), alpha);
}
