package com.gtnewhorizons.angelica.sdlgpu;

import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;
import org.lwjgl.system.MemoryStack;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

class NativeTessellationTest extends MipSamplingFixture {
    private static final int STORAGE = GL43.GL_SHADER_STORAGE_BUFFER;
    private static final String VERTEX = """
        #version 430 core
        layout(location=0) in vec2 position;
        out vec2 uv;
        void main() {
            gl_Position = vec4(position, 0, 1);
            uv = position * 0.5 + 0.5;
        }
        """;
    private static final String FRAGMENT = """
        #version 430 core
        in vec4 evaluated;
        layout(location=0) out vec4 color;
        void main() { color = evaluated; }
        """;

    @Test
    void invalidPatchSizePreservesPreviousDrawState() {
        GLStateManager.markSplashComplete("NativeTessellationTest");
        int original = backend.getInteger(GL40.GL_PATCH_VERTICES);
        int limit = backend.getInteger(GL40.GL_MAX_PATCH_VERTICES);
        try {
            GLSMDraws.glPatchParameteri(GL40.GL_PATCH_VERTICES, limit);
            GLSMDraws.glPatchParameteri(GL40.GL_PATCH_VERTICES, limit + 1);
            assertEquals(GL11.GL_INVALID_VALUE, GLSMQueries.glGetError());
            assertEquals(limit, backend.getInteger(GL40.GL_PATCH_VERTICES));
            assertEquals(GL11.GL_NO_ERROR, GLSMQueries.glGetError());
        } finally {
            GLSMDraws.glPatchParameteri(GL40.GL_PATCH_VERTICES, original);
        }
    }

    @Test
    void evaluationPreservesVertexImageStoresBeforeRasterization() {
        colorTarget();
        int program = backend.createProgram();
        attach(program, GL20.GL_VERTEX_SHADER, """
            #version 430 core
            layout(location = 0) in vec2 position;
            layout(binding = 0, r32i) uniform writeonly iimage2D marks;
            void main() {
                imageStore(marks, ivec2(gl_VertexID, 0), ivec4(int(position.x + 2.0)));
                gl_Position = vec4(position, 0, 1);
            }
            """);
        attach(program, GL40.GL_TESS_EVALUATION_SHADER, """
            #version 430 core
            layout(triangles, equal_spacing, ccw) in;
            out vec4 evaluated;
            void main() {
                vec3 w = gl_TessCoord;
                gl_Position = w.x * gl_in[0].gl_Position + w.y * gl_in[1].gl_Position + w.z * gl_in[2].gl_Position;
                evaluated = vec4(1);
            }
            """);
        attach(program, GL20.GL_FRAGMENT_SHADER, FRAGMENT);
        use(program);
        int image = backend.genTextures();
        try {
            backend.bindTexture(GL11.GL_TEXTURE_2D, image);
            backend.texStorage2D(GL11.GL_TEXTURE_2D, 1, GL30.GL_R32I, 3, 1);
            backend.bindImageTexture(0, image, 0, false, 0, GL15.GL_WRITE_ONLY, GL30.GL_R32I);
            backend.drawArrays(GL40.GL_PATCHES, 0, 3);
            backend.memoryBarrier(GL42.GL_TEXTURE_UPDATE_BARRIER_BIT);
            var marks = BufferUtils.createIntBuffer(3);
            backend.getTexImage(GL11.GL_TEXTURE_2D, 0, GL30.GL_RED_INTEGER, GL11.GL_INT, marks);
            int[] values = new int[3];
            marks.rewind().get(values);
            assertArrayEquals(new int[]{1, 5, 1}, values);
            assertPixels(1, 1, 1, 1, 1, 1, 1, 1);
        } finally {
            backend.bindImageTexture(0, 0, 0, false, 0, GL15.GL_WRITE_ONLY, GL30.GL_R32I);
            backend.deleteTextures(image);
        }
    }

    @Test
    void evaluationAloneInterpolatesThreeInputsAtDefaultLevels() {
        colorTarget();
        int program = backend.createProgram();
        attach(program, GL20.GL_VERTEX_SHADER, VERTEX);
        var header = new StringBuilder("#version 430 core\n");
        for (String macro : backend.shaderPackMacros()) header.append("#define ").append(macro).append('\n');
        if (backend.supportsTessellationShaders()) attach(program, GL40.GL_TESS_EVALUATION_SHADER, header + """
            #if defined(IRIS_VULKAN)
            #ifndef MC_GL_ARB_tessellation_shader
            #error Missing tessellation feature on the active Vulkan driver
            #endif
            #extension GL_ARB_tessellation_shader : require
            #endif
            layout(triangles, equal_spacing, ccw) in;
            in vec2 uv[];
            out vec4 evaluated;
            void main() {
                vec3 w = gl_TessCoord;
                gl_Position = w.x * gl_in[0].gl_Position + w.y * gl_in[1].gl_Position + w.z * gl_in[2].gl_Position;
                vec2 sampleUV = w.x * uv[0] + w.y * uv[1] + w.z * uv[2];
                evaluated = vec4(sampleUV, gl_PatchVerticesIn, gl_TessLevelOuter[2] + gl_TessLevelInner[0]);
            }
            """);
        attach(program, GL20.GL_FRAGMENT_SHADER, FRAGMENT);
        use(program);
        backend.drawArrays(GL40.GL_PATCHES, 0, 3);
        assertPixels(.25f, .5f, 3, 2, .75f, .5f, 3, 2);
    }

    @Test
    void quadDefaultsUseTheCurrentBufferPositionAndZeroOuterLevelDiscardsThePatch() {
        colorTarget();
        backend.clearColor(0, 0, 0, 0);
        backend.clear(GL11.GL_COLOR_BUFFER_BIT);
        backend.bufferData(GL15.GL_ARRAY_BUFFER, new float[]{-1,-1, 1,-1, -1,1, 1,1}, GL15.GL_STATIC_DRAW);
        int program = backend.createProgram();
        attach(program, GL20.GL_VERTEX_SHADER, VERTEX);
        attach(program, GL40.GL_TESS_EVALUATION_SHADER, """
            #version 430 core
            layout(quads, equal_spacing, ccw) in;
            out vec4 evaluated;
            void main() {
                vec4 a = mix(gl_in[0].gl_Position, gl_in[1].gl_Position, gl_TessCoord.x);
                vec4 b = mix(gl_in[2].gl_Position, gl_in[3].gl_Position, gl_TessCoord.x);
                gl_Position = mix(a, b, gl_TessCoord.y);
                evaluated = vec4(gl_TessLevelOuter[0] + 10.0 * gl_TessLevelOuter[1],
                                 gl_TessLevelOuter[2] + 10.0 * gl_TessLevelOuter[3],
                                 gl_TessLevelInner[0] + 10.0 * gl_TessLevelInner[1], gl_PatchVerticesIn);
            }
            """);
        attach(program, GL20.GL_FRAGMENT_SHADER, FRAGMENT);
        use(program);
        try (var stack = MemoryStack.stackPush()) {
            backend.patchParameteri(GL40.GL_PATCH_VERTICES, 4);
            try {
                var outer = stack.floats(0, 2, 3, 4, 5).position(1);
                var inner = stack.floats(0, 6, 7).position(1);
                backend.patchParameterfv(GL40.GL_PATCH_DEFAULT_OUTER_LEVEL, outer);
                backend.patchParameterfv(GL40.GL_PATCH_DEFAULT_INNER_LEVEL, inner);
                assertEquals(1, outer.position());
                assertEquals(1, inner.position());
                outer.put(4, 0);
                backend.viewport(0, 0, 1, 1);
                backend.drawArrays(GL40.GL_PATCHES, 0, 4);
                backend.patchParameterfv(GL40.GL_PATCH_DEFAULT_OUTER_LEVEL, outer);
                backend.viewport(1, 0, 1, 1);
                backend.drawArrays(GL40.GL_PATCHES, 0, 4);
                assertPixels(32, 54, 76, 4, 0, 0, 0, 0);
            } finally {
                backend.patchParameteri(GL40.GL_PATCH_VERTICES, 3);
                backend.patchParameterfv(GL40.GL_PATCH_DEFAULT_OUTER_LEVEL, stack.floats(1, 1, 1, 1));
                backend.patchParameterfv(GL40.GL_PATCH_DEFAULT_INNER_LEVEL, stack.floats(1, 1));
            }
        }
    }

    @Test
    void queriesUseTheLinkedLayoutEvenWhenAnotherProgramIsBound() {
        int quad = quadFromTriangle();
        int points = backend.createProgram();
        attach(points, GL20.GL_VERTEX_SHADER, VERTEX);
        attach(points, GL40.GL_TESS_EVALUATION_SHADER, """
            #version 430 core
            layout(triangles, fractional_odd_spacing, cw, point_mode) in;
            out vec4 evaluated;
            void main() { gl_Position = gl_in[0].gl_Position; evaluated = vec4(gl_TessCoord, 1); }
            """);
        attach(points, GL20.GL_FRAGMENT_SHADER, FRAGMENT);
        use(points);
        assertEquals(4, backend.getProgrami(quad, GL40.GL_TESS_CONTROL_OUTPUT_VERTICES));
        assertEquals(GL11.GL_QUADS, backend.getProgrami(quad, GL40.GL_TESS_GEN_MODE));
        assertEquals(GL11.GL_TRIANGLES, backend.getProgrami(points, GL40.GL_TESS_GEN_MODE));
        assertEquals(GL40.GL_FRACTIONAL_ODD, backend.getProgrami(points, GL40.GL_TESS_GEN_SPACING));
        assertEquals(GL11.GL_CW, backend.getProgrami(points, GL40.GL_TESS_GEN_VERTEX_ORDER));
        assertEquals(GL11.GL_TRUE, backend.getProgrami(points, GL40.GL_TESS_GEN_POINT_MODE));
        var size = BufferUtils.createIntBuffer(2).position(1);
        backend.getProgramiv(quad, GL40.GL_TESS_CONTROL_OUTPUT_VERTICES, size);
        assertEquals(4, size.get(1));
        backend.getProgramiv(points, GL40.GL_TESS_CONTROL_OUTPUT_VERTICES, size);
        assertEquals(GL11.GL_INVALID_OPERATION, backend.getError());
        assertEquals(4, size.get(1));
    }

    @Test
    void controlCanChangePatchSizeAndIdenticalProgramsKeepTheirOwnUniforms() {
        colorTarget();
        int first = quadFromTriangle();
        backend.uniform1f(backend.getUniformLocation(first, "gain"), 4.25f);
        quadFromTriangle();
        backend.viewport(0, 0, 1, 1);
        backend.drawArrays(GL40.GL_PATCHES, 0, 3);
        backend.useProgram(first);
        backend.viewport(1, 0, 1, 1);
        backend.drawArrays(GL40.GL_PATCHES, 0, 3);
        assertPixels(3, 4, 1.5f, 1.5f, 3, 4, 4.25f, 4.25f);
    }

    private int quadFromTriangle() {
        int program = backend.createProgram();
        attach(program, GL20.GL_VERTEX_SHADER, VERTEX);
        attach(program, GL40.GL_TESS_CONTROL_SHADER, """
            #version 430 core
            layout(vertices=4) out;
            uniform float gain = 1.5;
            in vec2 uv[];
            patch out vec2 control;
            void main() {
                vec2 corner = vec2(gl_InvocationID & 1, gl_InvocationID >> 1);
                vec2 position = mix(uv[0], vec2(uv[1].x, uv[2].y), corner);
                gl_out[gl_InvocationID].gl_Position = vec4(position - 1.0, 0, 1);
                gl_TessLevelOuter[gl_InvocationID] = 1.0;
                if (gl_InvocationID == 0) {
                    control = vec2(gl_PatchVerticesIn, gain);
                    gl_TessLevelInner[0] = 1.0;
                    gl_TessLevelInner[1] = 1.0;
                }
            }
            """);
        attach(program, GL40.GL_TESS_EVALUATION_SHADER, """
            #version 430 core
            layout(quads, equal_spacing, ccw) in;
            uniform float gain;
            patch in vec2 control;
            out vec4 evaluated;
            void main() {
                vec4 a = mix(gl_in[0].gl_Position, gl_in[1].gl_Position, gl_TessCoord.x);
                vec4 b = mix(gl_in[2].gl_Position, gl_in[3].gl_Position, gl_TessCoord.x);
                gl_Position = mix(a, b, gl_TessCoord.y);
                evaluated = vec4(control.x, gl_PatchVerticesIn, control.y, gain);
            }
            """);
        attach(program, GL20.GL_FRAGMENT_SHADER, FRAGMENT);
        use(program);
        return program;
    }

    @Test
    void controlOutputsDriveEvaluationAndGeometryWithoutReplacingUserStorageOrUniforms() {
        colorTarget();
        int program = backend.createProgram();
        attach(program, GL20.GL_VERTEX_SHADER, VERTEX);
        attach(program, GL40.GL_TESS_CONTROL_SHADER, """
            #version 430 core
            layout(vertices=3) out;
            layout(std430,binding=0) buffer Stats { uint counts[]; };
            layout(std430,binding=1) readonly buffer Rates { float rates[]; };
            uniform int row = 0;
            in vec2 uv[];
            out float weight[];
            patch out float total;
            void main() {
                gl_out[gl_InvocationID].gl_Position = gl_in[gl_InvocationID].gl_Position;
                weight[gl_InvocationID] = 1.0 + uv[gl_InvocationID].x + 2.0 * uv[gl_InvocationID].y;
                atomicAdd(counts[row], 1u);
                barrier();
                if (gl_InvocationID == 0) {
                    total = weight[0] + weight[1] + weight[2];
                    gl_TessLevelInner[0] = rates[row];
                    for (int i = 0; i < 3; ++i) gl_TessLevelOuter[i] = rates[row];
                }
            }
            """);
        attach(program, GL40.GL_TESS_EVALUATION_SHADER, """
            #version 430 core
            layout(triangles, equal_spacing, ccw) in;
            uniform float bias = 0.25;
            in float weight[];
            patch in float total;
            out vec4 data;
            void main() {
                vec3 w = gl_TessCoord;
                gl_Position = w.x * gl_in[0].gl_Position + w.y * gl_in[1].gl_Position + w.z * gl_in[2].gl_Position;
                data = vec4(total, weight[1] + bias, gl_TessLevelOuter[0], gl_PatchVerticesIn);
            }
            """);
        attach(program, GL32.GL_GEOMETRY_SHADER, """
            #version 430 core
            layout(triangles) in;
            layout(triangle_strip, max_vertices=3) out;
            layout(std430,binding=0) buffer Stats { uint counts[]; };
            uniform int row;
            in vec4 data[];
            out vec4 evaluated;
            void main() {
                atomicAdd(counts[2 + row], 1u);
                for (int i = 0; i < 3; ++i) {
                    evaluated = data[i];
                    gl_Position = gl_in[i].gl_Position;
                    EmitVertex();
                }
                EndPrimitive();
            }
            """);
        attach(program, GL20.GL_FRAGMENT_SHADER, FRAGMENT);
        use(program);
        int stats = backend.genBuffers();
        int rates = backend.genBuffers();
        try {
            backend.bindBufferBase(STORAGE, 0, stats);
            backend.bufferData(STORAGE, new int[5], GL15.GL_DYNAMIC_DRAW);
            backend.bindBufferBase(STORAGE, 1, rates);
            backend.bufferData(STORAGE, new float[]{1, 2}, GL15.GL_STATIC_DRAW);
            backend.viewport(0, 0, 1, 1);
            backend.drawArrays(GL40.GL_PATCHES, 0, 3);
            backend.uniform1i(backend.getUniformLocation(program, "row"), 1);
            backend.uniform1f(backend.getUniformLocation(program, "bias"), .75f);
            backend.viewport(1, 0, 1, 1);
            backend.drawArrays(GL40.GL_PATCHES, 0, 3);
            backend.memoryBarrier(GL43.GL_SHADER_STORAGE_BARRIER_BIT);

            int check = backend.createProgram();
            attach(check, GL43.GL_COMPUTE_SHADER, """
                #version 430 core
                layout(local_size_x=1) in;
                layout(std430,binding=0) buffer Stats { uint counts[]; };
                layout(std430,binding=1) readonly buffer Rates { float rates[]; };
                uniform int row = 0;
                void main() { counts[4] = counts[2] + uint(rates[row]); }
                """);
            use(check);
            backend.dispatchCompute(1, 1, 1);
            // The unit triangle produces one face. Level two joins six boundary segments to the center.
            assertStorage(stats, 3, 3, 1, 6, 2);
            assertPixels(9, 3.25f, 1, 3, 9, 3.75f, 2, 3);
        } finally {
            backend.bindBufferBase(STORAGE, 0, 0);
            backend.bindBufferBase(STORAGE, 1, 0);
            backend.deleteBuffers(stats);
            backend.deleteBuffers(rates);
        }
    }

    @Test
    void rebindsSharedBlocksAcrossTessellationAndRasterizationWithoutLosingBufferRanges() {
        colorTarget();
        int program = backend.createProgram();
        String common = """
            #version 430 core
            layout(std140, binding=2) uniform Factors { vec4 tint; } factors;
            layout(std140, binding=4) uniform Offset { vec4 offset; };
            uniform float gain;
            """;
        attach(program, GL20.GL_VERTEX_SHADER, common + """
            layout(location=0) in vec2 position;
            out float value;
            void main() {
                gl_Position = vec4(position, 0, 1);
                value = factors.tint.r * gain + offset.r;
            }
            """);
        attach(program, GL40.GL_TESS_CONTROL_SHADER, common + """
            layout(vertices=3) out;
            in float value[];
            out vec2 data[];
            void main() {
                gl_out[gl_InvocationID].gl_Position = gl_in[gl_InvocationID].gl_Position;
                data[gl_InvocationID] = vec2(value[gl_InvocationID], factors.tint.g * gain + offset.g);
                if (gl_InvocationID == 0) {
                    for (int i = 0; i < 3; ++i) gl_TessLevelOuter[i] = 1.0;
                    gl_TessLevelInner[0] = 1.0;
                }
            }
            """);
        attach(program, GL40.GL_TESS_EVALUATION_SHADER, common + """
            layout(triangles, equal_spacing, ccw) in;
            in vec2 data[];
            out vec3 evaluated;
            void main() {
                vec3 w = gl_TessCoord;
                gl_Position = w.x * gl_in[0].gl_Position + w.y * gl_in[1].gl_Position + w.z * gl_in[2].gl_Position;
                evaluated = vec3(data[0], factors.tint.b * gain + offset.b);
            }
            """);
        attach(program, GL20.GL_FRAGMENT_SHADER, common + """
            in vec3 evaluated;
            layout(location=0) out vec4 color;
            void main() { color = vec4(evaluated, factors.tint.a * gain + offset.a); }
            """);
        use(program);
        assertEquals(2, backend.getProgrami(program, GL31.GL_ACTIVE_UNIFORM_BLOCKS));
        int buffer = backend.genBuffers();
        try {
            float[] data = new float[132];
            for (int i = 0; i < 4; i++) {
                data[64 + i] = i + 1;
                data[128 + i] = i + 5;
            }
            backend.bindBuffer(GL31.GL_UNIFORM_BUFFER, buffer);
            backend.bufferData(GL31.GL_UNIFORM_BUFFER, data, GL15.GL_STATIC_DRAW);
            backend.bindBufferRange(GL31.GL_UNIFORM_BUFFER, 2, buffer, 256, 16);
            backend.bindBufferRange(GL31.GL_UNIFORM_BUFFER, 4, buffer, 512, 16);
            int gain = backend.getUniformLocation(program, "gain");
            backend.uniform1f(gain, 2);
            backend.viewport(0, 0, 1, 1);
            backend.drawArrays(GL40.GL_PATCHES, 0, 3);
            backend.uniformBlockBinding(program, backend.getUniformBlockIndex(program, "Factors"), 4);
            backend.uniformBlockBinding(program, backend.getUniformBlockIndex(program, "Offset"), 2);
            backend.uniform1f(gain, 3);
            backend.viewport(1, 0, 1, 1);
            backend.drawArrays(GL40.GL_PATCHES, 0, 3);
            assertPixels(7, 10, 13, 16, 16, 20, 24, 28);
        } finally {
            backend.bindBufferBase(GL31.GL_UNIFORM_BUFFER, 2, 0);
            backend.bindBufferBase(GL31.GL_UNIFORM_BUFFER, 4, 0);
            backend.deleteBuffers(buffer);
        }
    }

    @Test
    void repeatedAndDiscardedLevelsKeepDistinctPatchIdsAndCoordinates() {
        colorTarget();
        int program = backend.createProgram();
        attach(program, GL20.GL_VERTEX_SHADER, VERTEX);
        attach(program, GL40.GL_TESS_CONTROL_SHADER, """
            #version 430 core
            layout(vertices=3) out;
            layout(std430,binding=1) readonly buffer Levels { float rates[]; };
            void main() {
                gl_out[gl_InvocationID].gl_Position = gl_in[gl_InvocationID].gl_Position;
                if (gl_InvocationID == 0) {
                    float rate = rates[gl_PrimitiveID];
                    for (int i = 0; i < 3; ++i) gl_TessLevelOuter[i] = rate == 0 ? 0 : 1;
                    gl_TessLevelInner[0] = rate;
                }
            }
            """);
        attach(program, GL40.GL_TESS_EVALUATION_SHADER, """
            #version 430 core
            layout(triangles, equal_spacing, ccw) in;
            layout(std430,binding=0) buffer Results { uint vertices[]; };
            out vec4 evaluated;
            void main() {
                atomicAdd(vertices[gl_PrimitiveID], 1u);
                vec3 w = gl_TessCoord;
                gl_Position = w.x * gl_in[0].gl_Position + w.y * gl_in[1].gl_Position + w.z * gl_in[2].gl_Position;
                evaluated = vec4(gl_PrimitiveID, gl_TessLevelInner[0], 0, 1);
            }
            """);
        attach(program, GL20.GL_FRAGMENT_SHADER, FRAGMENT);
        use(program);
        int stats = backend.genBuffers();
        int rates = backend.genBuffers();
        int indices = backend.genBuffers();
        try {
            float[] levels = {1, 2, 1, 0, 2, 3, 4, 5, 1, 2, 0};
            int[] corners = new int[levels.length * 3];
            for (int i = 0; i < corners.length; i++) corners[i] = i % 3;
            backend.bindBufferBase(STORAGE, 0, stats);
            backend.bufferData(STORAGE, new int[levels.length], GL15.GL_DYNAMIC_DRAW);
            backend.bindBufferBase(STORAGE, 1, rates);
            backend.bufferData(STORAGE, levels, GL15.GL_STATIC_DRAW);
            backend.bindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, indices);
            backend.bufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, corners, GL15.GL_STATIC_DRAW);
            backend.drawElements(GL40.GL_PATCHES, corners.length, GL11.GL_UNSIGNED_INT, 0);
            // The three boundary vertices are shared by the concentric inner rings.
            assertStorage(stats, 3, 4, 3, 0, 4, 6, 10, 15, 3, 4, 0);
            assertPixels(9, 2, 0, 1, 9, 2, 0, 1);
        } finally {
            backend.bindBufferBase(STORAGE, 0, 0);
            backend.bindBufferBase(STORAGE, 1, 0);
            backend.deleteBuffers(stats);
            backend.deleteBuffers(rates);
            backend.deleteBuffers(indices);
        }
    }

    @Test
    void restartDropsPartialInputsAndPatchIdsStartOverForEachInstance() {
        colorTarget();
        int program = backend.createProgram();
        attach(program, GL20.GL_VERTEX_SHADER, """
            #version 430 core
            layout(location=0) in vec2 position;
            flat out ivec2 source;
            void main() {
                gl_Position = vec4(position, 0, 1);
                source = ivec2(gl_VertexID, gl_InstanceID);
            }
            """);
        attach(program, GL40.GL_TESS_EVALUATION_SHADER, """
            #version 430 core
            layout(triangles, equal_spacing, ccw) in;
            layout(std430,binding=2) buffer Records { uint masks[]; };
            flat in ivec2 source[];
            out vec4 evaluated;
            void main() {
                int slot = 2 * source[0].y + gl_PrimitiveID;
                uint order = uint(100 * source[0].x + 10 * source[1].x + source[2].x);
                atomicOr(masks[slot], order);
                vec3 w = gl_TessCoord;
                gl_Position = w.x * gl_in[0].gl_Position + w.y * gl_in[1].gl_Position + w.z * gl_in[2].gl_Position;
                evaluated = vec4(source[0], gl_PrimitiveID, 1);
            }
            """);
        attach(program, GL20.GL_FRAGMENT_SHADER, FRAGMENT);
        use(program);
        int records = backend.genBuffers();
        int indices = backend.genBuffers();
        try {
            backend.bindBufferBase(STORAGE, 2, records);
            backend.bufferData(STORAGE, new int[4], GL15.GL_DYNAMIC_DRAW);
            backend.bindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, indices);
            backend.bufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, new int[]{0, 2,0,1, 1,0, 77, 1,2,0}, GL15.GL_STATIC_DRAW);
            backend.primitiveRestartIndex(77);
            backend.enable(GL31.GL_PRIMITIVE_RESTART);
            backend.drawElementsInstanced(GL40.GL_PATCHES, 9, GL11.GL_UNSIGNED_INT, Integer.BYTES, 2);
            assertStorage(records, 201, 120, 201, 120);
        } finally {
            backend.disable(GL31.GL_PRIMITIVE_RESTART);
            backend.primitiveRestartIndex(0);
            backend.bindBufferBase(STORAGE, 2, 0);
            backend.deleteBuffers(indices);
            backend.deleteBuffers(records);
        }
    }

    private void assertStorage(int buffer, int... expected) {
        backend.memoryBarrier(GL42.GL_BUFFER_UPDATE_BARRIER_BIT);
        backend.bindBuffer(STORAGE, buffer);
        var words = BufferUtils.createIntBuffer(expected.length);
        backend.getBufferSubData(STORAGE, 0, words);
        int[] actual = new int[expected.length];
        words.rewind().get(actual);
        assertArrayEquals(expected, actual);
    }

    private void assertPixels(float... expected) {
        var pixels = BufferUtils.createFloatBuffer(8);
        backend.readPixels(0, 0, 2, 1, GL11.GL_RGBA, GL11.GL_FLOAT, pixels);
        float[] actual = new float[8];
        pixels.rewind().get(actual);
        assertArrayEquals(expected, actual, 1e-5f);
    }
}
