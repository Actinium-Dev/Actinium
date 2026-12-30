package com.gtnewhorizons.angelica.sdlgpu;

import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NativeShaderNameTest extends MipSamplingFixture {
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
