package com.gtnewhorizons.angelica.sdlgpu;

import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL40;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

class NativeGeometryAliasesTest extends MipSamplingFixture {
    private static final String EXTENSIONS = """
        #version 460 core
        #extension GL_EXT_shader_explicit_arithmetic_types_float32 : require
        #extension GL_EXT_shader_explicit_arithmetic_types_int32 : require
        """;

    @Test
    void aliasesAndCoreTypesLinkAcrossStagesWithDifferentExtensions() {
        colorTarget();
        int program = backend.createProgram();
        attach(program, GL20.GL_VERTEX_SHADER, EXTENSIONS + """
            layout(location=0) in f32vec2 position;
            out f32vec4 tint;
            out Frame { f32mat2x2 basis; f32mat2x3 projection; flat i32vec2 id; flat uint32_t scale; } frame;
            void main() {
                gl_Position = vec4(position, 0, 1);
                tint = vec4(position * .5 + .5, 3, 4);
                frame.basis = mat2(2);
                frame.projection = mat2x3(4);
                frame.id = ivec2(gl_VertexID, -1);
                frame.scale = 3u;
            }
            """);
        attach(program, GL40.GL_TESS_EVALUATION_SHADER, """
            #version 460 core
            layout(triangles) in;
            in vec4 tint[];
            in Frame { mat2 basis; mat2x3 projection; flat ivec2 id; flat uint scale; } inputFrame[];
            out vec2 uv;
            flat out int material;
            flat out uvec2 weights;
            out float brightness;
            void main() {
                vec3 w = gl_TessCoord;
                gl_Position = w.x * gl_in[0].gl_Position + w.y * gl_in[1].gl_Position + w.z * gl_in[2].gl_Position;
                uv = (w.x * tint[0] + w.y * tint[1] + w.z * tint[2]).xy;
                material = inputFrame[1].id.x - inputFrame[2].id.y;
                weights = uvec2(inputFrame[0].scale, inputFrame[2].id.x);
                brightness = inputFrame[1].basis[1].y * inputFrame[2].projection[0].x;
            }
            """);
        attach(program, GL32.GL_GEOMETRY_SHADER, EXTENSIONS + """
            layout(triangles) in;
            layout(triangle_strip, max_vertices=3) out;
            in f32vec2 uv[];
            flat in int32_t material[];
            flat in u32vec2 weights[];
            in float32_t brightness[];
            out f32vec4 evaluated;
            void main() {
                for (int i = 0; i < 3; ++i) {
                    gl_Position = gl_in[i].gl_Position;
                    evaluated = vec4(uv[i], brightness[i] + material[i], weights[i].x * weights[i].y);
                    EmitVertex();
                }
            }
            """);
        attach(program, GL20.GL_FRAGMENT_SHADER, """
            #version 460 core
            in vec4 evaluated;
            layout(location=0) out vec4 color;
            void main() { color = evaluated; }
            """);
        use(program);
        backend.drawArrays(GL40.GL_PATCHES, 0, 3);
        var pixels = BufferUtils.createFloatBuffer(8);
        backend.readPixels(0, 0, 2, 1, GL11.GL_RGBA, GL11.GL_FLOAT, pixels);
        float[] actual = new float[8];
        pixels.rewind().get(actual);
        assertArrayEquals(new float[]{.25f, .5f, 10, 6, .75f, .5f, 10, 6}, actual, 1e-5f);
    }
}
