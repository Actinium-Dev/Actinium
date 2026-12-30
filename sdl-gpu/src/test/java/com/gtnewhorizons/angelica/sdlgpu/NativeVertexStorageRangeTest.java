package com.gtnewhorizons.angelica.sdlgpu;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.glsm.backend.VertexWriteReplaySetup;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL44;
import org.lwjgl.system.MemoryStack;

import java.util.function.IntSupplier;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.lwjgl.opengl.GL43.GL_SHADER_STORAGE_BUFFER;

class NativeVertexStorageRangeTest extends MipSamplingFixture {
    private static final String WRITE = """
        int first = _vg_index.x == 0 ? 0 : int(indices[_vg_index.y / 4]);
        int index = 2 * _vg_parameters.y;
        dst[index] = src[0] + 10 * src.length() + first;
        dst[index + 1] = dst.length() + _vg_draw.y;
        """;

    private int replay(String body) {
        return replay(body, "", "vec4(1.0)");
    }

    private int replay(String body, String declaration, String expression) {
        return replay(body, declaration, expression, "");
    }

    private int replay(String body, String declaration, String expression, String computeDeclaration) {
        colorTarget();
        int replay = backend.createProgram();
        attach(replay, GL43.GL_COMPUTE_SHADER, """
            #version 430 core
            layout(local_size_x=64) in;
            layout(std430,binding=3) coherent readonly buffer Source { int src[]; };
            layout(std430,binding=4) coherent buffer Destination { int dst[]; };
            layout(std430,binding=20) readonly buffer Indices { uint indices[]; };
            uniform ivec4 _vg_draw;
            uniform ivec2 _vg_parameters;
            uniform ivec3 _vg_index;
            uniform int _vg_invocationBase;
            %s
            void main() {
                if (int(gl_GlobalInvocationID.x) + _vg_invocationBase != 0 || _vg_draw.y <= 0) return;
            """.formatted(computeDeclaration) + body + "}");
        use(replay);
        int graphics = sampledProgram(Stage.FRAGMENT, declaration, expression);
        backend.setVertexWriteReplay(graphics, new VertexWriteReplaySetup(replay, new String[0], new int[0],
            new IntSupplier[0], 0, new String[0], new int[0], new IntSupplier[0], new IntSupplier[0], 16, 4, 20));
        return graphics;
    }

    private int storage() {
        int buffer = backend.genBuffers();
        backend.bindBuffer(GL_SHADER_STORAGE_BUFFER, buffer);
        var bytes = BufferUtils.createByteBuffer(8 * Integer.BYTES);
        bytes.asIntBuffer().put(new int[]{1, 2, 3, 4, 5, 6, 7, 8});
        backend.bufferStorage(GL_SHADER_STORAGE_BUFFER, bytes.remaining(), GL44.GL_DYNAMIC_STORAGE_BIT);
        backend.bufferSubData(GL_SHADER_STORAGE_BUFFER, 0, bytes);
        return buffer;
    }

    private void assertStorage(int buffer, int... expected) {
        backend.memoryBarrier(GL43.GL_SHADER_STORAGE_BARRIER_BIT);
        backend.bindBuffer(GL_SHADER_STORAGE_BUFFER, buffer);
        var bytes = BufferUtils.createByteBuffer(expected.length * Integer.BYTES);
        backend.getBufferSubData(GL_SHADER_STORAGE_BUFFER, 0, bytes);
        int[] actual = new int[expected.length];
        bytes.rewind().asIntBuffer().get(actual);
        assertArrayEquals(expected, actual);
        assertEquals(GL11.GL_NO_ERROR, backend.getError());
    }

    @Test
    void replayCapturesTheTextureBufferViewForEachDraw() {
        int graphics = replay("dst[_vg_draw.y - 1] = texelFetch(tableData, 1).r + 10 * textureSize(tableData);",
            "", "vec4(1.0)", "uniform isamplerBuffer tableData;");
        int source = storage();
        int destination = storage();
        int texture = backend.genTextures();
        try {
            backend.bindBufferBase(GL_SHADER_STORAGE_BUFFER, 4, destination);
            backend.bindTexture(GL31.GL_TEXTURE_BUFFER, texture);
            backend.texBuffer(GL31.GL_TEXTURE_BUFFER, GL30.GL_R32I, source);
            backend.drawArrays(GL11.GL_POINTS, 0, 1);
            backend.texBuffer(GL31.GL_TEXTURE_BUFFER, GL30.GL_RG32I, source);
            backend.drawArrays(GL11.GL_POINTS, 0, 2);
            assertStorage(destination, 82, 43, 3, 4, 5, 6, 7, 8);
        } finally {
            backend.setVertexWriteReplay(graphics, null);
            backend.deleteTextures(texture);
            backend.deleteBuffers(destination);
            backend.deleteBuffers(source);
        }
    }

    @Test
    void aStorageBarrierMakesReplayedWritesVisibleToTheNextFragment() {
        int graphics = replay("dst[0] += src[1];",
            "layout(std430,binding=4) readonly buffer Data { int values[]; };",
            "vec4(values[0], values[1], values[2], values[3])");
        int source = storage();
        int destination = storage();
        try {
            backend.bindBufferBase(GL_SHADER_STORAGE_BUFFER, 3, source);
            backend.bindBufferBase(GL_SHADER_STORAGE_BUFFER, 4, destination);
            backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
            backend.memoryBarrier(GL43.GL_SHADER_STORAGE_BARRIER_BIT);
            assertSample(Stage.FRAGMENT, 3, 2, 3, 4);
            assertStorage(destination, 5, 2, 3, 4, 5, 6, 7, 8);
        } finally {
            backend.setVertexWriteReplay(graphics, null);
            backend.deleteBuffers(destination);
            backend.deleteBuffers(source);
        }
    }

    @Test
    void eachDrawUsesItsOwnReadAndWriteRangesBeforeRebinding() {
        int graphics = replay(WRITE);
        int source = storage();
        int destination = storage();
        try {
            backend.bindBufferBase(GL_SHADER_STORAGE_BUFFER, 3, source);
            backend.bindBufferBase(GL_SHADER_STORAGE_BUFFER, 4, destination);
            backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
            backend.bindBufferRange(GL_SHADER_STORAGE_BUFFER, 3, source, 16, 9);
            backend.bindBufferRange(GL_SHADER_STORAGE_BUFFER, 4, destination, 16, 8);
            backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
            backend.bindBufferRange(GL_SHADER_STORAGE_BUFFER, 3, source, 8, 16);
            backend.bindBufferRange(GL_SHADER_STORAGE_BUFFER, 4, destination, 4, 12);
            backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
            backend.bindBufferBase(GL_SHADER_STORAGE_BUFFER, 3, source);
            backend.bindBufferBase(GL_SHADER_STORAGE_BUFFER, 4, destination);
            assertStorage(destination, 81, 43, 6, 4, 25, 5, 7, 8);
        } finally {
            backend.setVertexWriteReplay(graphics, null);
            backend.deleteBuffers(destination);
            backend.deleteBuffers(source);
        }
    }

    @Test
    void replayKeepsTheReadLengthOfEachDrawAfterRebinding() {
        int graphics = replay("dst[_vg_draw.y - 1] = src.length();");
        int source = storage();
        int destination = storage();
        int tiny = backend.genBuffers();
        try {
            backend.bindBuffer(GL_SHADER_STORAGE_BUFFER, tiny);
            backend.bufferData(GL_SHADER_STORAGE_BUFFER, 3L, GL15.GL_DYNAMIC_DRAW);
            backend.bindBufferBase(GL_SHADER_STORAGE_BUFFER, 4, destination);
            backend.bindBufferBase(GL_SHADER_STORAGE_BUFFER, 3, tiny);
            backend.drawArrays(GL11.GL_POINTS, 0, 1);
            backend.bindBufferBase(GL_SHADER_STORAGE_BUFFER, 3, source);
            backend.drawArrays(GL11.GL_POINTS, 0, 2);
            backend.bindBufferRange(GL_SHADER_STORAGE_BUFFER, 3, source, 4, 1);
            backend.drawArrays(GL11.GL_POINTS, 0, 3);
            assertStorage(destination, 0, 8, 0, 4, 5, 6, 7, 8);
        } finally {
            backend.setVertexWriteReplay(graphics, null);
            backend.deleteBuffers(tiny);
            backend.deleteBuffers(destination);
            backend.deleteBuffers(source);
        }
    }

    @Test
    void aMissingReadRangeLeavesTheDestinationIntactAndAllowsTheNextReplay() {
        int graphics = replay(WRITE);
        int source = storage();
        int destination = storage();
        try {
            backend.bindBufferRange(GL_SHADER_STORAGE_BUFFER, 3, source, 1L << 36, 8);
            backend.bindBufferRange(GL_SHADER_STORAGE_BUFFER, 4, destination, 8, 8);
            backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
            assertEquals(GL11.GL_INVALID_OPERATION, backend.getError());
            backend.bindBufferRange(GL_SHADER_STORAGE_BUFFER, 3, source, 16, 8);
            backend.bindBufferRange(GL_SHADER_STORAGE_BUFFER, 4, destination, 16, 8);
            backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
            assertStorage(destination, 1, 2, 3, 4, 25, 5, 7, 8);
        } finally {
            backend.setVertexWriteReplay(graphics, null);
            backend.deleteBuffers(destination);
            backend.deleteBuffers(source);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void indexedMultiDrawKeepsAllCommandsAndUsesItsPrivateIndexBinding(boolean indirect) {
        int graphics = replay(WRITE);
        int source = storage();
        int destination = storage();
        int indices = backend.genBuffers();
        int commands = backend.genBuffers();
        try (var stack = MemoryStack.stackPush()) {
            backend.bindBufferRange(GL_SHADER_STORAGE_BUFFER, 3, source, 4, 8);
            backend.bindBufferRange(GL_SHADER_STORAGE_BUFFER, 4, destination, 8, 16);
            backend.bindBufferRange(GL_SHADER_STORAGE_BUFFER, 20, source, 1L << 36, 8);
            backend.bindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, indices);
            backend.bufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, new int[]{2, 0, 1, 0, 1, 2}, GL15.GL_STATIC_DRAW);
            if (indirect) {
                backend.bindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, commands);
                backend.bufferData(GL40.GL_DRAW_INDIRECT_BUFFER, new int[]{3, 1, 0, 0, 0, 3, 1, 3, 0, 0}, GL15.GL_STATIC_DRAW);
                backend.multiDrawElementsIndirect(GL11.GL_TRIANGLES, GL11.GL_UNSIGNED_INT, 0, 2, 0);
            } else {
                backend.multiDrawElementsBaseVertex(GL11.GL_TRIANGLES, MemoryUtilities.memAddress(stack.ints(3, 3)),
                    GL11.GL_UNSIGNED_INT, stack.pointers(0L, 12L).address(), 2, MemoryUtilities.memAddress(stack.ints(0, 0)));
            }
            assertStorage(destination, 1, 2, 24, 7, 22, 7, 7, 8);
        } finally {
            backend.setVertexWriteReplay(graphics, null);
            backend.deleteBuffers(commands);
            backend.deleteBuffers(indices);
            backend.deleteBuffers(destination);
            backend.deleteBuffers(source);
        }
    }

    @Test
    void overlappingReplayBlocksShareDataAndKeepTheirDeclaredLengths() {
        int graphics = replay("""
            dst[0] = src[0] + 10;
            memoryBarrierBuffer();
            dst[1] = src[1] + src.length() + dst.length();
            """);
        int buffer = storage();
        try {
            backend.bindBufferRange(GL_SHADER_STORAGE_BUFFER, 3, buffer, 4, 16);
            backend.bindBufferRange(GL_SHADER_STORAGE_BUFFER, 4, buffer, 8, 12);
            backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
            assertEquals(buffer, backend.getIndexedBufferBinding(GL_SHADER_STORAGE_BUFFER, 4));
            assertEquals(8, backend.getInteger64Indexed(GL43.GL_SHADER_STORAGE_BUFFER_START, 4));
            assertStorage(buffer, 1, 2, 12, 19, 5, 6, 7, 8);
        } finally {
            backend.setVertexWriteReplay(graphics, null);
            backend.deleteBuffers(buffer);
        }
    }
}
