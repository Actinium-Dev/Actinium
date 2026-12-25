#version 130

in vec4 rasterClip;
in vec3 stableClip;
in vec3 previousClip;
uniform vec2 extraJitter;

out vec3 currentPosition;
out vec3 previousPosition;

void main() {
    gl_Position = rasterClip;
    gl_Position.xy += extraJitter * gl_Position.w;
    currentPosition = stableClip;
    previousPosition = previousClip;
}
