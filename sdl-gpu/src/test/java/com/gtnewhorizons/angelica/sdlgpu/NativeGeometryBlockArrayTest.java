package com.gtnewhorizons.angelica.sdlgpu;

import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL40;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

class NativeGeometryBlockArrayTest extends MipSamplingFixture {
    @Test
    void geometryReadsAnArrayOfBlocksForEachInputVertex() {
        colorTarget();
        int program = backend.createProgram();
        attach(program, GL20.GL_VERTEX_SHADER, """
            #version 460 core
            layout(location=0) in vec2 position;
            struct Payload { vec4 color; };
            const int count = 1 + 2;
            out Inputs { Payload state; float weights[2]; } data[count];
            void main() {
                gl_Position = vec4(position, 0, 1);
                for (int i = 0; i < count; ++i) {
                    data[i].state.color = vec4(position * .5 + .5, i + 1, gl_VertexID);
                    data[i].weights = float[2](i + 2, i + 3);
                }
            }
            """);
        attach(program, GL32.GL_GEOMETRY_SHADER, """
            #version 460 core
            layout(triangles) in;
            layout(triangle_strip, max_vertices=3) out;
            struct Payload { vec4 color; };
            in Inputs { Payload state; float weights[2]; } vertices[][3];
            out vec4 evaluated;
            void main() {
                for (int i = 0; i < 3; ++i) {
                    gl_Position = gl_in[i].gl_Position;
                    evaluated = vec4(vertices[i][i].state.color.xy, vertices[2][1].state.color.z,
                        vertices[i][2].weights[1] * vertices[i][0].weights[0]);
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
        backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
        assertPixels(.25f, .5f, 2, 10, .75f, .5f, 2, 10);
    }

    @Test
    void controlAndEvaluationPreserveDistinctVertexPatchAndMemberDimensions() {
        colorTarget();
        int program = backend.createProgram();
        attach(program, GL20.GL_VERTEX_SHADER, """
            #version 460 core
            layout(location=0) in vec2 position;
            layout(location=1) out VertexData { vec2 sampleUV; float weights[2]; } v[2];
            void main() {
                gl_Position = vec4(position, 0, 1);
                for (int j = 0; j < 2; ++j) {
                    v[j].sampleUV = position * .5 + .5 + j;
                    v[j].weights = float[2](gl_VertexID + j, gl_VertexID + j + 4);
                }
            }
            """);
        attach(program, GL40.GL_TESS_CONTROL_SHADER, """
            #version 460 core
            layout(vertices=3) out;
            layout(location=1) in VertexData { vec2 sampleUV; float weights[2]; } src[][2];
            out Varyings { vec2 uv; float pair[2]; } dst[][2];
            patch out Weights { float scale; } patchOut[2];
            void main() {
                int i = gl_InvocationID;
                gl_out[gl_InvocationID].gl_Position = gl_in[i].gl_Position;
                for (int j = 0; j < 2; ++j) {
                    dst[gl_InvocationID][j].uv = src[i][j].sampleUV;
                    dst[gl_InvocationID][j].pair = src[i][j].weights;
                }
                gl_TessLevelOuter[i] = 1;
                barrier();
                if (i == 1) {
                    gl_TessLevelInner[0] = 1;
                    patchOut[0].scale = dst[2][0].pair[1];
                    patchOut[1].scale = dst[2][1].pair[1];
                }
            }
            """);
        attach(program, GL40.GL_TESS_EVALUATION_SHADER, """
            #version 460 core
            layout(triangles) in;
            in Varyings { vec2 uv; float pair[2]; } vertices[][2];
            patch in Weights { float scale; } patchIn[2];
            layout(location=1) out Result { vec2 uv; float value; } result[2];
            void main() {
                vec3 w = gl_TessCoord;
                gl_Position = w.x * gl_in[0].gl_Position + w.y * gl_in[1].gl_Position + w.z * gl_in[2].gl_Position;
                for (int j = 0; j < 2; ++j) {
                    result[j].uv = w.x * vertices[0][j].uv + w.y * vertices[1][j].uv + w.z * vertices[2][j].uv;
                    result[j].value = vertices[1][j].pair[0] + patchIn[j].scale;
                }
            }
            """);
        attach(program, GL20.GL_FRAGMENT_SHADER, """
            #version 460 core
            layout(location=1) in Result { vec2 uv; float value; } inputData[2];
            layout(location=0) out vec4 color;
            void main() { color = vec4(inputData[0].uv.x, inputData[1].uv.y, inputData[0].value, inputData[1].value); }
            """);
        use(program);
        backend.drawArrays(GL40.GL_PATCHES, 0, 3);
        assertPixels(.25f, 1.5f, 7, 9, .75f, 1.5f, 7, 9);
    }

    @Test
    void evaluationAndGeometryKeepMultidimensionalBlocksAndRasterIndexExpressions() {
        colorTarget();
        int program = backend.createProgram();
        attach(program, GL20.GL_VERTEX_SHADER, """
            #version 460 core
            layout(location=0) in vec2 position;
            out Data { vec2 uv; } vertex[2];
            void main() {
                gl_Position = vec4(position, 0, 1);
                vertex[0].uv = position * .5 + .5;
                vertex[1].uv = position * .5 + 1.5;
            }
            """);
        attach(program, GL40.GL_TESS_EVALUATION_SHADER, """
            #version 460 core
            layout(triangles) in;
            in Data { vec2 uv; } vertex[][2];
            out Frames { vec2 uv; float gain; } frames[2][2];
            void main() {
                vec3 w = gl_TessCoord;
                gl_Position = w.x * gl_in[0].gl_Position + w.y * gl_in[1].gl_Position + w.z * gl_in[2].gl_Position;
                for (int i = 0; i < 2; ++i) for (int j = 0; j < 2; ++j) {
                    frames[i][j].uv = w.x * vertex[0][i].uv + w.y * vertex[1][i].uv + w.z * vertex[2][i].uv + j * 2;
                    frames[i][j].gain = i * 4 + j;
                }
            }
            """);
        attach(program, GL32.GL_GEOMETRY_SHADER, """
            #version 460 core
            layout(triangles) in;
            layout(triangle_strip, max_vertices=3) out;
            in Frames { vec2 uv; float gain; } src[][2][2];
            out Result { vec2 uv[2]; float gain; flat int idx; } dest[2];
            void main() {
                for (int i = 0; i < 3; ++i) {
                    gl_Position = gl_in[i].gl_Position;
                    for (int j = 0; j < 2; ++j) {
                        dest[j].uv = vec2[2](src[i][j][0].uv, src[i][j][1].uv);
                        dest[j].gain = src[i][j][1].gain;
                        dest[j].idx = 1 - j;
                    }
                    EmitVertex();
                }
            }
            """);
        attach(program, GL20.GL_FRAGMENT_SHADER, """
            #version 460 core
            in Result { vec2 uv[2]; float gain; flat int idx; } result[2];
            layout(location=0) out vec4 color;
            float localValue(float result) { return result; }
            void main() {
                int last = (result).length() - 1;
                color = vec4((result[(result[0]).idx]).uv[0].x, result[0].uv[last].y,
                             result[last].gain, result[0].gain + localValue(2));
            }
            """);
        use(program);
        backend.drawArrays(GL40.GL_PATCHES, 0, 3);
        assertPixels(1.25f, 2.5f, 5, 3, 1.75f, 2.5f, 5, 3);
    }

    private void assertPixels(float... expected) {
        var pixels = BufferUtils.createFloatBuffer(8);
        backend.readPixels(0, 0, 2, 1, GL11.GL_RGBA, GL11.GL_FLOAT, pixels);
        float[] actual = new float[8];
        pixels.rewind().get(actual);
        assertArrayEquals(expected, actual, 1e-5f);
    }
}
