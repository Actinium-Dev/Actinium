package com.gtnewhorizons.angelica.sdlgpu;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.glsm.GlslTransformUtils;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL40;
import org.lwjgl.system.MemoryStack;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

class NativeMultiDrawTest extends MipSamplingFixture {
    enum Draw {
        ARRAYS, ELEMENTS_BASE_VERTEX, ARRAYS_INDIRECT, PADDED_ARRAYS_INDIRECT, CLIENT_ARRAYS_INDIRECT,
        ELEMENTS_INDIRECT, PADDED_ELEMENTS_INDIRECT
    }

    @ParameterizedTest
    @EnumSource(Draw.class)
    void emptyCommandsKeepTheirDrawNumberAndSingleDrawStartsAtZero(Draw draw) {
        colorTarget();
        backend.bufferData(GL15.GL_ARRAY_BUFFER, new float[]{-1, -1, 1, -1, -1, 3, 0, -1, 2, -1, 0, 3}, GL15.GL_STATIC_DRAW);
        boolean parameters = SDLGPUGate.device().hasShaderDrawParameters();
        boolean indirect = draw != Draw.ARRAYS && draw != Draw.ELEMENTS_BASE_VERTEX;
        int program = backend.createProgram();
        String header = parameters && indirect ? "#version 460 core\n"
            : "#version 430 core\n" + (parameters ? "#extension GL_ARB_shader_draw_parameters : require\n" : "");
        String values = parameters ? (indirect ? "gl_DrawID, gl_BaseInstance, gl_BaseVertex"
            : "gl_DrawIDARB, gl_BaseInstanceARB, gl_BaseVertexARB") : "0, 0, 0";
        String body = """
            layout(location=0) in vec2 position;
            uniform int actinium_drawParameters;
            flat out vec4 result;
            void main() {
                gl_Position = vec4(position, 0, 1);
                result = vec4(%s, gl_InstanceID + actinium_drawParameters);
            }
            """.formatted(values);
        String vertex = header + body;
        ShaderManager.clearPrewarmCache();
        try {
            if (draw == Draw.ARRAYS_INDIRECT) ShaderManager.prewarmSpirv(vertex, GL20.GL_VERTEX_SHADER);
            if (draw == Draw.ELEMENTS_BASE_VERTEX)
                ShaderManager.prewarmSpirv(vertex, GlslTransformUtils.parseFullQuiet(body), header.length(), GL20.GL_VERTEX_SHADER);
            attach(program, GL20.GL_VERTEX_SHADER, vertex);
        } finally {
            ShaderManager.clearPrewarmCache();
        }
        attach(program, GL20.GL_FRAGMENT_SHADER, """
            #version 430 core
            flat in vec4 result;
            layout(location=0) out vec4 color;
            void main() { color = result; }
            """);
        use(program);
        assertEquals(1, backend.getProgrami(program, GL20.GL_ACTIVE_UNIFORMS));
        backend.uniform1i(backend.getUniformLocation(program, "actinium_drawParameters"), 1);
        int ebo = backend.genBuffers();
        int commands = backend.genBuffers();
        try (var stack = MemoryStack.stackPush()) {
            backend.bindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, ebo);
            backend.bufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, new int[]{0, 1, 2}, GL15.GL_STATIC_DRAW);
            backend.bindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, commands);
            switch (draw) {
                case ARRAYS -> backend.multiDrawArrays(GL11.GL_TRIANGLES, stack.ints(0, 0, 3), stack.ints(3, 0, 3));
                case ELEMENTS_BASE_VERTEX -> backend.multiDrawElementsBaseVertex(GL11.GL_TRIANGLES,
                    MemoryUtilities.memAddress(stack.ints(3, 0, 3)), GL11.GL_UNSIGNED_INT, stack.pointers(0L, 0L, 0L).address(),
                    3, MemoryUtilities.memAddress(stack.ints(0, 0, 3)));
                case ARRAYS_INDIRECT, PADDED_ARRAYS_INDIRECT, CLIENT_ARRAYS_INDIRECT -> {
                    boolean padded = draw == Draw.PADDED_ARRAYS_INDIRECT;
                    int[] data = padded ? new int[]{0, 3, 1, 0, 4, 0, 3, 0, 3, 0, 0, 3, 2, 3, 7}
                        : new int[]{0, 3, 1, 0, 4, 3, 0, 3, 0, 3, 2, 3, 7};
                    long offset = Integer.BYTES;
                    if (draw == Draw.CLIENT_ARRAYS_INDIRECT) {
                        backend.bindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, 0);
                        offset += MemoryUtilities.memAddress(stack.ints(data));
                    } else {
                        backend.bufferData(GL40.GL_DRAW_INDIRECT_BUFFER, data, GL15.GL_STATIC_DRAW);
                    }
                    backend.multiDrawArraysIndirect(GL11.GL_TRIANGLES, offset, 3, padded ? 5 * Integer.BYTES : 0);
                }
                case ELEMENTS_INDIRECT, PADDED_ELEMENTS_INDIRECT -> {
                    boolean padded = draw == Draw.PADDED_ELEMENTS_INDIRECT;
                    int[] data = padded ? new int[]{0, 3, 1, 0, 0, 4, 0, 0, 1, 0, 0, 0, 0, 3, 2, 0, 3, 7}
                        : new int[]{0, 3, 1, 0, 0, 4, 0, 1, 0, 0, 0, 3, 2, 0, 3, 7};
                    backend.bufferData(GL40.GL_DRAW_INDIRECT_BUFFER, data, GL15.GL_STATIC_DRAW);
                    backend.multiDrawElementsIndirect(GL11.GL_TRIANGLES, GL11.GL_UNSIGNED_INT, Integer.BYTES,
                        3, padded ? 6 * Integer.BYTES : 0);
                }
            }
            boolean indexed = draw == Draw.ELEMENTS_BASE_VERTEX || draw == Draw.ELEMENTS_INDIRECT || draw == Draw.PADDED_ELEMENTS_INDIRECT;
            int firstInstance = parameters && indirect ? 4 : 0;
            assertPixels(0, firstInstance, 0, 1, parameters ? 2 : 0, parameters && indirect ? 7 : 0,
                parameters && indexed ? 3 : 0, indirect ? 2 : 1);
            backend.drawArraysInstanced(GL11.GL_TRIANGLES, 3, 3, 1);
            assertPixels(0, firstInstance, 0, 1, 0, 0, 0, 1);
            backend.drawElementsBaseVertex(GL11.GL_TRIANGLES, 3, GL11.GL_UNSIGNED_INT, 0, 3);
            assertPixels(0, firstInstance, 0, 1, 0, 0, parameters ? 3 : 0, 1);
            backend.drawArrays(GL11.GL_TRIANGLES, 3, 3);
            assertPixels(0, firstInstance, 0, 1, 0, 0, 0, 1);
            if (draw == Draw.ARRAYS_INDIRECT) {
                backend.multiDrawArraysIndirect(GL11.GL_TRIANGLES, 1, 3, 0);
                assertEquals(GL11.GL_INVALID_VALUE, backend.getError());
                backend.multiDrawArraysIndirect(GL11.GL_TRIANGLES, Integer.BYTES, 3, 18);
                assertEquals(GL11.GL_INVALID_VALUE, backend.getError());
                backend.multiDrawArraysIndirect(GL11.GL_TRIANGLES, 2 * Integer.BYTES, 3, 0);
                assertEquals(GL11.GL_INVALID_OPERATION, backend.getError());
            } else if (draw == Draw.CLIENT_ARRAYS_INDIRECT) {
                backend.multiDrawArraysIndirect(GL11.GL_TRIANGLES, 0, 1, 0);
                assertEquals(GL11.GL_INVALID_OPERATION, backend.getError());
            } else if (draw == Draw.PADDED_ELEMENTS_INDIRECT) {
                backend.multiDrawElementsIndirect(GL11.GL_TRIANGLES, GL11.GL_UNSIGNED_INT, Integer.BYTES, 3, 22);
                assertEquals(GL11.GL_INVALID_VALUE, backend.getError());
                backend.multiDrawElementsIndirect(GL11.GL_TRIANGLES, GL11.GL_UNSIGNED_INT, Integer.BYTES, 3, 28);
                assertEquals(GL11.GL_INVALID_OPERATION, backend.getError());
            }
        } finally {
            backend.deleteBuffers(commands);
            backend.deleteBuffers(ebo);
        }
    }

    private void assertPixels(float... expected) {
        var pixels = BufferUtils.createFloatBuffer(8);
        backend.readPixels(0, 0, 2, 1, GL11.GL_RGBA, GL11.GL_FLOAT, pixels);
        float[] actual = new float[8];
        pixels.rewind().get(actual);
        assertArrayEquals(expected, actual);
    }
}
