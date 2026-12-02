#version 330 core

in vec2 v_TexCoord;
in float v_Alpha;
flat in int v_Face;

uniform sampler2D u_Texture0;
uniform sampler2D u_Texture1;
uniform sampler2D u_Texture2;
uniform sampler2D u_Texture3;
uniform sampler2D u_Texture4;
uniform sampler2D u_Texture5;

out vec4 fragColor;

void main() {
    vec4 color;
    switch (v_Face) {
        case 0: color = texture(u_Texture0, v_TexCoord); break;
        case 1: color = texture(u_Texture1, v_TexCoord); break;
        case 2: color = texture(u_Texture2, v_TexCoord); break;
        case 3: color = texture(u_Texture3, v_TexCoord); break;
        case 4: color = texture(u_Texture4, v_TexCoord); break;
        default: color = texture(u_Texture5, v_TexCoord); break;
    }
    fragColor = vec4(color.rgb, v_Alpha);
}
