#version 330 core

layout(location = 0) in vec3 a_Position;
layout(location = 1) in vec2 a_TexCoord;

uniform mat4 u_MVP;
uniform mat4 u_Jitter;

out vec2 v_TexCoord;
out float v_Alpha;
flat out int v_Face;

void main() {
    vec2 offset = (vec2(gl_InstanceID % 8, gl_InstanceID / 8) / 8.0 - 0.5) / 64.0;
    gl_Position = u_MVP * vec4(a_Position, 1.0) + u_Jitter * vec4(offset, 0.0, 0.0);
    v_TexCoord = a_TexCoord;
    v_Alpha = floor(255.0 / float(gl_InstanceID + 1)) / 255.0;
    v_Face = gl_VertexID / 4;
}
