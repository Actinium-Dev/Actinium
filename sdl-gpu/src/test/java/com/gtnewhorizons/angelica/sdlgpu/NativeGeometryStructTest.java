package com.gtnewhorizons.angelica.sdlgpu;

import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL40;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

class NativeGeometryStructTest extends MipSamplingFixture {
    private static final String TYPES = """
        #version 460 core
        const int count = 1 + 1;
        struct SampleData { vec3 vector; float weight; };
        struct Payload { float tag; SampleData samples[count]; mat2x3 basis; vec2 scales[count]; float gain; };
        """;

    @Test
    void vertexStructFeedsAnEvaluationShaderWithoutAControlStage() {
        colorTarget();
        int program = backend.createProgram();
        attach(program, GL20.GL_VERTEX_SHADER, """
            #version 460 core
            layout(location=0) in vec2 position;
            struct Payload { vec4 color; };
            out Payload v;
            void main() {
                gl_Position = vec4(position, 0, 1);
                v = Payload(vec4(position * .5 + .5, gl_VertexID, 1));
            }
            """);
        attach(program, GL40.GL_TESS_EVALUATION_SHADER, """
            #version 460 core
            layout(triangles) in;
            struct Payload { vec4 color; };
            in Payload v[];
            out Payload evaluated;
            void main() {
                vec3 w = gl_TessCoord;
                gl_Position = w.x * gl_in[0].gl_Position + w.y * gl_in[1].gl_Position + w.z * gl_in[2].gl_Position;
                evaluated.color = w.x * v[0].color + w.y * v[1].color + w.z * v[2].color;
            }
            """);
        attach(program, GL20.GL_FRAGMENT_SHADER, """
            #version 460 core
            struct Payload { vec4 color; };
            in Payload evaluated;
            layout(location=0) out vec4 color;
            void main() { color = evaluated.color; }
            """);
        use(program);
        backend.drawArrays(GL40.GL_PATCHES, 0, 3);
        assertPixels(.25f, .5f, .625f, 1, .75f, .5f, .875f, 1);
    }

    @Test
    void inlineVertexAndGeometryStructsRetainNestedRasterMembers() {
        colorTarget();
        int program = backend.createProgram();
        attach(program, GL20.GL_VERTEX_SHADER, """
            #version 460 core
            #extension GL_EXT_shader_explicit_arithmetic_types_float32 : require
            layout(location=0) in vec2 position;
            out struct Payload { f32vec2 uv; float32_t index; } value;
            void main() {
                gl_Position = vec4(position, 0, 1);
                value = Payload(position * .5 + .5, float(gl_VertexID));
            }
            """);
        attach(program, GL32.GL_GEOMETRY_SHADER, """
            #version 460 core
            layout(triangles) in;
            layout(triangle_strip, max_vertices=3) out;
            in struct Payload { vec2 uv; float index; } value[];
            const int count = 2;
            out struct Frame { Payload pair[count]; } frame;
            void main() {
                for (int i = 0; i < 3; ++i) {
                    gl_Position = gl_in[i].gl_Position;
                    frame.pair[0] = value[i];
                    frame.pair[1] = value[2];
                    EmitVertex();
                }
            }
            """);
        attach(program, GL20.GL_FRAGMENT_SHADER, """
            #version 460 core
            struct Payload { vec2 uv; float index; };
            struct Frame { Payload pair[2]; };
            in Frame frame;
            layout(location=0) out vec4 color;
            void main() { color = vec4(frame.pair[0].uv, frame.pair[0].index, frame.pair[1].index); }
            """);
        use(program);
        backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
        assertPixels(.25f, .5f, .625f, 2, .75f, .5f, .875f, 2);
    }

    @Test
    void nestedStructsSurviveVertexAndPatchBlocksThroughGeometry() {
        colorTarget();
        int program = backend.createProgram();
        attach(program, GL20.GL_VERTEX_SHADER, TYPES + """
            layout(location=0) in vec2 position;
            out Data { Payload value; float bias; } vertex;
            void main() {
                gl_Position = vec4(position, 0, 1);
                vertex.value.tag = float(gl_VertexID);
                vertex.value.samples[0] = SampleData(vec3(position * .5 + .5, 1), 2);
                vertex.value.samples[1] = SampleData(vec3(3, 4, 5), 6);
                vertex.value.basis = mat2x3(7);
                vertex.value.scales = vec2[count](vec2(8), vec2(9));
                vertex.value.gain = 10;
                vertex.bias = 11;
            }
            """);
        attach(program, GL40.GL_TESS_CONTROL_SHADER, TYPES + """
            layout(vertices=3) out;
            in Data { Payload value; float bias; } vertices[];
            out Payload local[];
            patch out Frame { SampleData offset; } frame;
            struct Scratch { vec2 xy; };
            out Scratch scratch[];
            void main() {
                int i = gl_InvocationID;
                gl_out[gl_InvocationID].gl_Position = gl_in[i].gl_Position;
                local[gl_InvocationID] = vertices[i].value;
                scratch[gl_InvocationID].xy = vec2(vertices[i].bias, vertices[i].value.tag);
                gl_TessLevelOuter[i] = 1;
                barrier();
                if (i == 1) {
                    gl_TessLevelInner[0] = 1;
                    frame.offset = SampleData(vec3(scratch[2].xy, 1), local[0].samples[1].weight);
                }
            }
            """);
        attach(program, GL40.GL_TESS_EVALUATION_SHADER, TYPES + """
            layout(triangles) in;
            in Payload local[];
            patch in Frame { SampleData offset; } patchData;
            out Result { Payload value; float sum; } result;
            void main() {
                vec3 w = gl_TessCoord;
                gl_Position = w.x * gl_in[0].gl_Position + w.y * gl_in[1].gl_Position + w.z * gl_in[2].gl_Position;
                result.value = local[1];
                result.value.samples[0].vector = w.x * local[0].samples[0].vector
                    + w.y * local[1].samples[0].vector + w.z * local[2].samples[0].vector;
                result.sum = patchData.offset.vector.x + patchData.offset.vector.y + patchData.offset.weight;
            }
            """);
        attach(program, GL32.GL_GEOMETRY_SHADER, TYPES + """
            layout(triangles) in;
            layout(triangle_strip, max_vertices=3) out;
            in Result { Payload value; float sum; } vertices[];
            out Raster { SampleData value; float extra; } result;
            void main() {
                for (int i = 0; i < 3; ++i) {
                    Payload s = vertices[i].value;
                    gl_Position = gl_in[i].gl_Position;
                    result.value = s.samples[0];
                    result.value.vector.z = s.tag + s.samples[1].vector.z + s.basis[1].y + s.scales[1].x + s.gain;
                    result.extra = vertices[i].sum;
                    EmitVertex();
                }
            }
            """);
        attach(program, GL20.GL_FRAGMENT_SHADER, TYPES + """
            in Raster { SampleData value; float extra; } result;
            layout(location=0) out vec4 color;
            void main() { color = vec4(result.value.vector, result.extra * result.value.weight); }
            """);
        use(program);
        backend.drawArrays(GL40.GL_PATCHES, 0, 3);
        assertPixels(.25f, .5f, 32, 38, .75f, .5f, 32, 38);
    }

    private void assertPixels(float... expected) {
        var pixels = BufferUtils.createFloatBuffer(8);
        backend.readPixels(0, 0, 2, 1, GL11.GL_RGBA, GL11.GL_FLOAT, pixels);
        float[] actual = new float[8];
        pixels.rewind().get(actual);
        assertArrayEquals(expected, actual, 1e-5f);
    }
}
