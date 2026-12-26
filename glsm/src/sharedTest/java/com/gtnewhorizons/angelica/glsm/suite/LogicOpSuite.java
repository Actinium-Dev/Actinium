package com.gtnewhorizons.angelica.glsm.suite;

import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.backend.RenderBackend;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL40;
import org.lwjgl.system.MemoryStack;

import java.util.stream.Stream;

import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.lwjgl.system.MemoryUtil.memAddress;

/** Compares native and emulated logic operations against RGBA channel bits read from the framebuffer. */
public interface LogicOpSuite {
    int SRC = 0x3399E680;
    int DST = 0x3CA5F05A;

    static Stream<Arguments> operations() {
        return Stream.of(
            Arguments.of("CLEAR", GL11.GL_CLEAR, 0),
            Arguments.of("AND", GL11.GL_AND, SRC & DST),
            Arguments.of("AND_REVERSE", GL11.GL_AND_REVERSE, SRC & ~DST),
            Arguments.of("COPY", GL11.GL_COPY, SRC),
            Arguments.of("AND_INVERTED", GL11.GL_AND_INVERTED, ~SRC & DST),
            Arguments.of("NOOP", GL11.GL_NOOP, DST),
            Arguments.of("XOR", GL11.GL_XOR, SRC ^ DST),
            Arguments.of("OR", GL11.GL_OR, SRC | DST),
            Arguments.of("NOR", GL11.GL_NOR, ~(SRC | DST)),
            Arguments.of("EQUIV", GL11.GL_EQUIV, ~(SRC ^ DST)),
            Arguments.of("INVERT", GL11.GL_INVERT, ~DST),
            Arguments.of("OR_REVERSE", GL11.GL_OR_REVERSE, SRC | ~DST),
            Arguments.of("COPY_INVERTED", GL11.GL_COPY_INVERTED, ~SRC),
            Arguments.of("OR_INVERTED", GL11.GL_OR_INVERTED, ~SRC | DST),
            Arguments.of("NAND", GL11.GL_NAND, ~(SRC & DST)),
            Arguments.of("SET", GL11.GL_SET, -1));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("operations")
    default void eachOperationCombinesSourceAndDestinationBits(String name, int opcode, int expected) {
        RenderBackend gl = RENDER_BACKEND;
        try (BackendDraw target = new BackendDraw()) {
            target.prepare(DST);
            gl.enable(GL11.GL_COLOR_LOGIC_OP);
            gl.logicOp(opcode);
            assertTrue(gl.getBoolean(GL11.GL_COLOR_LOGIC_OP));
            assertEquals(opcode, gl.getInteger(GL11.GL_LOGIC_OP_MODE));
            target.draw(SRC);
            target.assertPixels(expected, expected);
        }
    }

    @Test
    default void colorBufferStackRestoresLogicOperationInCacheAndBackend() {
        assertTrue(GLStateManager.isCachingEnabled());
        int mode = GLStateManager.glGetInteger(GL11.GL_LOGIC_OP_MODE);
        boolean enabled = GLStateManager.glIsEnabled(GL11.GL_COLOR_LOGIC_OP);
        GLStateManager.glPushAttrib(GL11.GL_COLOR_BUFFER_BIT);
        try {
            GLStateManager.glEnable(GL11.GL_COLOR_LOGIC_OP);
            GLStateManager.glLogicOp(GL11.GL_XOR);
            assertTrue(GLStateManager.glIsEnabled(GL11.GL_COLOR_LOGIC_OP));
            assertTrue(RENDER_BACKEND.getBoolean(GL11.GL_COLOR_LOGIC_OP));
            assertEquals(GL11.GL_XOR, GLStateManager.glGetInteger(GL11.GL_LOGIC_OP_MODE));
            assertEquals(GL11.GL_XOR, RENDER_BACKEND.getInteger(GL11.GL_LOGIC_OP_MODE));
        } finally {
            GLStateManager.glPopAttrib();
        }
        assertEquals(mode, GLStateManager.glGetInteger(GL11.GL_LOGIC_OP_MODE));
        assertEquals(mode, RENDER_BACKEND.getInteger(GL11.GL_LOGIC_OP_MODE));
        assertEquals(enabled, GLStateManager.glIsEnabled(GL11.GL_COLOR_LOGIC_OP));
        assertEquals(enabled, RENDER_BACKEND.getBoolean(GL11.GL_COLOR_LOGIC_OP));
    }

    @Test
    default void eachDrawReadsThePreviousWriteAndHonorsTheColorMask() {
        RenderBackend gl = RENDER_BACKEND;
        try (BackendDraw target = new BackendDraw()) {
            target.prepare(DST);
            gl.enable(GL11.GL_COLOR_LOGIC_OP);
            gl.logicOp(GL11.GL_XOR);
            target.draw(SRC);
            gl.enable(GL11.GL_SCISSOR_TEST);
            gl.scissor(0, 0, 1, 1);
            gl.colorMask(true, false, true, false);
            int second = 0x55AA0FF1;
            target.draw(second);
            target.assertPixels(DST ^ SRC ^ (second & 0xFF00FF00), DST ^ SRC);
        }
    }

    enum MultiDraw { ARRAYS, ELEMENTS, INDIRECT, INDIRECT_PADDED }

    @ParameterizedTest
    @EnumSource(MultiDraw.class)
    default void eachSubdrawReadsThePreviousResult(MultiDraw kind) {
        RenderBackend gl = RENDER_BACKEND;
        if ((kind == MultiDraw.INDIRECT || kind == MultiDraw.INDIRECT_PADDED) && gl.isOpenGL()) {
            assumeTrue(GL.getCapabilities().OpenGL43 || GL.getCapabilities().GL_ARB_multi_draw_indirect);
        }
        try (BackendDraw target = new BackendDraw()) {
            target.prepare(DST);
            target.setTint(SRC);
            gl.enable(GL11.GL_COLOR_LOGIC_OP);
            gl.logicOp(GL11.GL_AND_REVERSE);
            if (kind == MultiDraw.ARRAYS) {
                gl.multiDrawArrays(GL11.GL_TRIANGLES, new int[]{0, 0}, new int[]{3, 3});
            } else {
                drawIndexedTwice(gl, kind);
            }
            // Two applications of src & ~dst yield src & dst, distinct from both the clear and a single draw.
            target.assertPixels(SRC & DST, SRC & DST);
        }
    }

    private static void drawIndexedTwice(RenderBackend gl, MultiDraw kind) {
        int indices = gl.genBuffers();
        try {
            gl.bindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, indices);
            gl.bufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, new int[]{0, 1, 2}, GL15.GL_STATIC_DRAW);
            if (kind == MultiDraw.ELEMENTS) {
                try (MemoryStack stack = MemoryStack.stackPush()) {
                    gl.multiDrawElementsBaseVertex(GL11.GL_TRIANGLES, memAddress(stack.ints(3, 3)),
                        GL11.GL_UNSIGNED_INT, memAddress(stack.pointers(0L, 0L)), 2, memAddress(stack.ints(0, 0)));
                }
            } else {
                int commands = gl.genBuffers();
                try {
                    gl.bindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, commands);
                    boolean padded = kind == MultiDraw.INDIRECT_PADDED;
                    int[] data = padded
                        ? new int[]{0, 3, 1, 0, 0, 0, 0, 3, 1, 0, 0, 0}
                        : new int[]{3, 1, 0, 0, 0, 3, 1, 0, 0, 0};
                    gl.bufferData(GL40.GL_DRAW_INDIRECT_BUFFER, data, GL15.GL_STATIC_DRAW);
                    gl.multiDrawElementsIndirect(GL11.GL_TRIANGLES, GL11.GL_UNSIGNED_INT,
                        padded ? Integer.BYTES : 0, 2, padded ? 6 * Integer.BYTES : 0);
                } finally {
                    gl.deleteBuffers(commands);
                }
            }
        } finally {
            gl.deleteBuffers(indices);
        }
    }

    @Test
    default void floatingPointAttachmentsKeepTheSourceColor() {
        try (BackendDraw target = new BackendDraw()) {
            target.prepare(DST, GL30.GL_RGBA32F);
            RENDER_BACKEND.enable(GL11.GL_COLOR_LOGIC_OP);
            RENDER_BACKEND.logicOp(GL11.GL_XOR);
            target.draw(SRC);
            target.assertPixels(SRC, SRC);
        }
    }

    @Test
    default void blendingResumesWhenLogicOperationsAreDisabled() {
        RenderBackend gl = RENDER_BACKEND;
        try (BackendDraw target = new BackendDraw()) {
            target.prepare(DST);
            gl.enable(GL11.GL_BLEND);
            gl.blendFunc(GL11.GL_ONE, GL11.GL_ONE);
            gl.enable(GL11.GL_COLOR_LOGIC_OP);
            gl.logicOp(GL11.GL_COPY);
            target.draw(SRC);
            target.assertPixels(SRC, SRC);
            gl.logicOp(GL11.GL_CLEAR);
            target.draw(SRC);
            gl.disable(GL11.GL_COLOR_LOGIC_OP);
            target.draw(0x01020304);
            target.draw(0x04030201);
            target.assertPixels(0x05050505, 0x05050505);
        }
    }
}
