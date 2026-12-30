package com.gtnewhorizons.angelica.sdlgpu;

import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NativeShaderNameTest extends MipSamplingFixture {
    @Test
    void internalLookingNamesDoNotExposeUndeclaredUniforms() {
        int program = sampledProgram(Stage.FRAGMENT, """
            uniform bool actinium_renamed_try;
            uniform bvec2 actinium_renamed_bitand[2];
            uniform float actinium_sampler_renamed;
            """, "vec4(actinium_renamed_try, actinium_renamed_bitand[1], actinium_sampler_renamed)");
        for (String name : new String[]{"try", "bitand[1]", "sampler"}) {
            assertEquals(-1, backend.getUniformLocation(program, name), name);
        }
        Set<String> names = new HashSet<>();
        for (int i = 0; i < backend.getProgrami(program, GL20.GL_ACTIVE_UNIFORMS); i++) {
            names.add(backend.getActiveUniform(program, i, 96, null));
        }
        assertEquals(Set.of("actinium_renamed_try", "actinium_renamed_bitand[0]", "actinium_sampler_renamed"), names);
        for (String name : names) assertTrue(backend.getUniformLocation(program, name) >= 0, name);
    }

    @Test
    void userNamesAndRenamedFieldsKeepDistinctValuesAcrossLinks() {
        colorTarget();
        int program = sampledProgram(Stage.FRAGMENT, """
            struct Values { bool try; bool actinium_renamed_try; };
            uniform Values data[2];
            uniform int sampler;
            uniform int actinium_sampler_renamed;
            uniform int actinium_escaped_actinium_sampler_renamed;
            """, "vec4(data[1].try, data[1].actinium_renamed_try, sampler, "
                + "actinium_sampler_renamed + 10 * actinium_escaped_actinium_sampler_renamed)");
        for (int i = 1; i <= 2; i++) {
            if (i > 1) {
                backend.linkProgram(program);
                backend.useProgram(program);
            }
            backend.uniform1i(backend.getUniformLocation(program, "data[1].try"), i - 1);
            backend.uniform1i(backend.getUniformLocation(program, "data[1].actinium_renamed_try"), 2 - i);
            backend.uniform1i(backend.getUniformLocation(program, "sampler"), i);
            backend.uniform1i(backend.getUniformLocation(program, "actinium_sampler_renamed"), i + 1);
            backend.uniform1i(backend.getUniformLocation(program, "actinium_escaped_actinium_sampler_renamed"), i + 2);
            assertSample(Stage.FRAGMENT, i - 1, 2 - i, i, (i + 1) + 10 * (i + 2));
        }
    }

    @Test
    void vertexBindingsAndUniformBlocksUseTheNamesSuppliedByThePack() {
        int program = backend.createProgram();
        attach(program, GL20.GL_VERTEX_SHADER, """
            #version 430 core
            in vec2 try;
            in vec2 actinium_renamed_try;
            layout(std140) uniform bitand { vec4 offset; };
            void main() { gl_Position=vec4(try + actinium_renamed_try, 0, 1) + offset; }
            """);
        attach(program, GL20.GL_FRAGMENT_SHADER, """
            #version 430 core
            layout(location=0) out vec4 color;
            void main() { color=vec4(1); }
            """);
        backend.bindAttribLocation(program, 4, "try");
        backend.bindAttribLocation(program, 6, "actinium_renamed_try");
        use(program);
        assertEquals(4, backend.getAttribLocation(program, "try"));
        assertEquals(6, backend.getAttribLocation(program, "actinium_renamed_try"));
        var info = BufferUtils.createIntBuffer(3).position(1);
        var names = new HashSet<String>();
        for (int i = 0; i < 2; i++) {
            names.add(backend.getActiveAttrib(program, i, 64, info));
            assertEquals(1, info.get(1));
            assertEquals(GL20.GL_FLOAT_VEC2, info.get(2));
        }
        assertEquals(Set.of("try", "actinium_renamed_try"), names);
        assertEquals("actinium_renamed_try".length() + 1, backend.getProgrami(program, GL20.GL_ACTIVE_ATTRIBUTE_MAX_LENGTH));
        assertTrue(backend.getUniformBlockIndex(program, "bitand") >= 0);
        assertEquals(-1, backend.getUniformBlockIndex(program, "actinium_renamed_bitand"));
    }

    @Test
    void binaryNamesUseTheCurrentPositionAndFirstTerminator() {
        int program = sampledProgram(Stage.FRAGMENT, """
            uniform int sampler[1];
            uniform float actinium_renamed_sampler[2];
            uniform bool bitand[2];
            layout(std140) uniform Paint { vec4 tint; };
            """, "vec4(sampler[0], actinium_renamed_sampler[0], actinium_renamed_sampler[1], bitand[1]) + tint");
        for (String name : new String[]{"sampler", "actinium_renamed_sampler[1]", "bitand[1]"}) {
            int location = backend.getUniformLocation(program, name);
            assertTrue(location >= 0, name);
            var bytes = terminated(name);
            assertEquals(location, backend.getUniformLocation(program, bytes));
            assertEquals(1, bytes.position());
            bytes.limit(bytes.limit() - 2);
            assertEquals(location, backend.getUniformLocation(program, bytes));
        }
        assertEquals(backend.getAttribLocation(program, "position"), backend.getAttribLocation(program, terminated("position")));
        assertEquals(backend.getUniformBlockIndex(program, "Paint"), backend.getUniformBlockIndex(program, terminated("Paint")));
        assertEquals(GL11.GL_NO_ERROR, backend.getError());
    }

    private static ByteBuffer terminated(String name) {
        return BufferUtils.createByteBuffer(name.length() + 3).put((byte) 1).put(name.getBytes(StandardCharsets.US_ASCII))
            .put((byte) 0).put((byte) 2).flip().position(1);
    }

    @Test
    void activeUniformResultsRespectOutputPositions() {
        int program = sampledProgram(Stage.FRAGMENT, "uniform vec4 tint[2];", "tint[1]");
        var info = BufferUtils.createIntBuffer(3).position(1);
        assertEquals("tint[0]", backend.getActiveUniform(program, 0, 64, info));
        assertEquals(2, info.get(1));
        assertEquals(GL20.GL_FLOAT_VEC4, info.get(2));
        var length = BufferUtils.createIntBuffer(2).position(1);
        var size = BufferUtils.createIntBuffer(2).position(1);
        var type = BufferUtils.createIntBuffer(2).position(1);
        var name = BufferUtils.createByteBuffer(16).position(1);
        backend.getActiveUniform(program, 0, length, size, type, name);
        assertEquals("tint[0]".length(), length.get(1));
        assertEquals(2, size.get(1));
        assertEquals(GL20.GL_FLOAT_VEC4, type.get(1));
        assertEquals(backend.getUniformLocation(program, "tint"), backend.getUniformLocation(program, name));
    }
}
