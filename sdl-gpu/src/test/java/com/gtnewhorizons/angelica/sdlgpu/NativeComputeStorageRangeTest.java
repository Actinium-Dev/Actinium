package com.gtnewhorizons.angelica.sdlgpu;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL44;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.opengl.GL43.GL_SHADER_STORAGE_BUFFER;

class NativeComputeStorageRangeTest extends MipSamplingFixture {
    private static final int SLOT = 3;
    private static final int[] INITIAL = {1, 2, 3, 4, 5, 6, 7, 8};

    enum Dispatch { DIRECT, INDIRECT, BATCH }

    private int storage(int target) {
        int id = backend.genBuffers();
        backend.bindBuffer(target, id);
        ByteBuffer bytes = BufferUtils.createByteBuffer(INITIAL.length * Integer.BYTES);
        bytes.asIntBuffer().put(INITIAL);
        backend.bufferStorage(target, bytes.remaining(), GL44.GL_DYNAMIC_STORAGE_BIT);
        backend.bufferSubData(target, 0, bytes);
        return id;
    }

    private void assertContents(int buffer, int... expected) {
        backend.bindBuffer(GL_SHADER_STORAGE_BUFFER, buffer);
        ByteBuffer bytes = BufferUtils.createByteBuffer(expected.length * Integer.BYTES);
        backend.getBufferSubData(GL_SHADER_STORAGE_BUFFER, 0, bytes);
        int[] actual = new int[expected.length];
        bytes.rewind().asIntBuffer().get(actual);
        assertArrayEquals(expected, actual);
    }

    private void writer() {
        int program = backend.createProgram();
        attach(program, GL43.GL_COMPUTE_SHADER, """
            #version 430 core
            layout(local_size_x=1) in;
            layout(std430, binding=3) buffer Data { int values[]; };
            void main() { atomicAdd(values[0], 10); values[1] = values.length(); }
            """);
        use(program);
    }

    @ParameterizedTest
    @EnumSource(Dispatch.class)
    void writesOnlyTheActiveRangeAndRestoresTheBinding(Dispatch dispatch) {
        int buffer = storage(GL_SHADER_STORAGE_BUFFER);
        int commands = backend.genBuffers();
        try {
            writer();
            if (dispatch == Dispatch.INDIRECT) {
                backend.bindBuffer(GL43.GL_DISPATCH_INDIRECT_BUFFER, commands);
                backend.bufferData(GL43.GL_DISPATCH_INDIRECT_BUFFER, new int[]{0, 1, 1, 1}, GL15.GL_STATIC_DRAW);
            }
            if (dispatch == Dispatch.BATCH) backend.beginComputeDispatchBatch();
            try {
                for (int start : new int[]{16, 4}) {
                    backend.bindBufferRange(GL_SHADER_STORAGE_BUFFER, SLOT, buffer, start, 12);
                    if (dispatch == Dispatch.INDIRECT) backend.dispatchComputeIndirect(Integer.BYTES);
                    else backend.dispatchCompute(1, 1, 1);
                    assertEquals(buffer, backend.getIndexedBufferBinding(GL_SHADER_STORAGE_BUFFER, SLOT));
                    assertEquals(start, backend.getInteger64Indexed(GL43.GL_SHADER_STORAGE_BUFFER_START, SLOT));
                    assertEquals(12, backend.getInteger64Indexed(GL43.GL_SHADER_STORAGE_BUFFER_SIZE, SLOT));
                }
            } finally {
                if (dispatch == Dispatch.BATCH) backend.endComputeDispatchBatch();
            }
            backend.memoryBarrier(GL43.GL_SHADER_STORAGE_BARRIER_BIT);
            assertContents(buffer, 1, 12, 3, 4, 15, 3, 7, 8);
            assertEquals(GL11.GL_NO_ERROR, backend.getError());
        } finally {
            backend.deleteBuffers(commands);
            backend.deleteBuffers(buffer);
        }
    }

    @Test
    void voxelizationRejectsMissingRangeDataAndReleasesTheFailedBatch() {
        int buffer = storage(GL_SHADER_STORAGE_BUFFER);
        int vertices = storage(GL_SHADER_STORAGE_BUFFER);
        try {
            writer();
            backend.bindBufferBase(GL_SHADER_STORAGE_BUFFER, 16, vertices);
            backend.bindBufferRange(GL_SHADER_STORAGE_BUFFER, SLOT, buffer, 1L << 36, 8);
            long invalid = backend.beginVoxelizationBatch(16);
            if (invalid != 0) backend.endVoxelizationBatch(invalid);
            assertEquals(0, invalid);
            assertEquals(GL11.GL_INVALID_OPERATION, backend.getError());
            assertContents(buffer, INITIAL);

            backend.bindBufferRange(GL_SHADER_STORAGE_BUFFER, SLOT, buffer, 8, 12);
            long pass = backend.beginVoxelizationBatch(16);
            assertTrue(pass != 0);
            try {
                backend.voxelizeRegion(pass, false, 0, 0, 0, 0, 1, 1);
            } finally {
                backend.endVoxelizationBatch(pass);
            }
            backend.memoryBarrier(GL42.GL_BUFFER_UPDATE_BARRIER_BIT);
            assertContents(buffer, 1, 2, 13, 3, 5, 6, 7, 8);
            assertEquals(GL11.GL_NO_ERROR, backend.getError());
        } finally {
            backend.deleteBuffers(vertices);
            backend.deleteBuffers(buffer);
        }
    }

    private void assertRange(int slot, int buffer, long offset, long size) {
        assertEquals(buffer, backend.getIndexedBufferBinding(GL_SHADER_STORAGE_BUFFER, slot));
        assertEquals(offset, backend.getInteger64Indexed(GL43.GL_SHADER_STORAGE_BUFFER_START, slot));
        assertEquals(size, backend.getInteger64Indexed(GL43.GL_SHADER_STORAGE_BUFFER_SIZE, slot));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void voxelizationKeepsPackRangesWhenChangingTerrainPages(boolean overlapping) {
        int source = storage(GL_SHADER_STORAGE_BUFFER);
        int target = overlapping ? source : storage(GL_SHADER_STORAGE_BUFFER);
        int vertices = storage(GL_SHADER_STORAGE_BUFFER);
        int nextVertices = backend.genBuffers();
        int ranges = backend.genBuffers();
        try {
            int program = backend.createProgram();
            attach(program, GL43.GL_COMPUTE_SHADER, """
                #version 430 core
                layout(local_size_x=64) in;
                layout(std430,binding=2) coherent readonly buffer Source { int src[]; };
                layout(std430,binding=3) coherent buffer Destination { int dst[]; };
                layout(std430,binding=16) readonly buffer Vertices { int vertex[]; };
                layout(std430,binding=17) readonly buffer Ranges { uvec2 ranges[]; };
                uniform int _vg_rangeBase;
                uniform int _vg_vertexTotal;
                void main() {
                    if (gl_GlobalInvocationID.x >= uint(_vg_vertexTotal)) return;
                    int offset = 2 * _vg_rangeBase;
                    dst[offset] = src[0] + vertex[ranges[_vg_rangeBase].x];
                    memoryBarrierBuffer();
                    dst[offset + 1] = src[offset + 1] + src.length() + dst.length();
                }
                """);
            use(program);
            backend.bindBufferRange(GL_SHADER_STORAGE_BUFFER, 2, source, 4, 20);
            backend.bindBufferRange(GL_SHADER_STORAGE_BUFFER, SLOT, target, 8, 16);
            backend.bindBufferBase(GL_SHADER_STORAGE_BUFFER, 16, nextVertices);
            backend.bufferData(GL_SHADER_STORAGE_BUFFER, new int[]{23}, GL15.GL_STATIC_DRAW);
            backend.bindBufferBase(GL_SHADER_STORAGE_BUFFER, 17, ranges);
            backend.bufferData(GL_SHADER_STORAGE_BUFFER, new int[]{1, 0, 0, 0}, GL15.GL_STATIC_DRAW);
            backend.bindBufferBase(GL_SHADER_STORAGE_BUFFER, 16, vertices);
            long pass = backend.beginVoxelizationBatch(16);
            assertTrue(pass != 0);
            try {
                backend.voxelizeRegion(pass, false, 0, 0, 0, 0, 1, 1);
                backend.bindBufferBase(GL_SHADER_STORAGE_BUFFER, 16, nextVertices);
                assertRange(2, source, 4, 20);
                assertRange(SLOT, target, 8, 16);
                backend.voxelizeRegion(pass, true, 0, 0, 0, 1, 1, 1);
            } finally {
                backend.endVoxelizationBatch(pass);
            }
            backend.memoryBarrier(GL42.GL_BUFFER_UPDATE_BARRIER_BIT);
            assertRange(2, source, 4, 20);
            assertRange(SLOT, target, 8, 16);
            if (overlapping) {
                assertContents(target, 1, 2, 4, 13, 25, 34, 7, 8);
            } else {
                assertContents(target, 1, 2, 4, 12, 25, 14, 7, 8);
                assertContents(source, INITIAL);
            }
            assertEquals(GL11.GL_NO_ERROR, backend.getError());
        } finally {
            backend.deleteBuffers(ranges);
            backend.deleteBuffers(nextVertices);
            backend.deleteBuffers(vertices);
            if (!overlapping) backend.deleteBuffers(target);
            backend.deleteBuffers(source);
        }
    }

    @Test
    void storageBarriersOrderDirectAndIndirectDispatchesInOneBatch() {
        int buffer = storage(GL_SHADER_STORAGE_BUFFER);
        int commands = backend.genBuffers();
        try {
            backend.bindBufferBase(GL_SHADER_STORAGE_BUFFER, SLOT, buffer);
            backend.bindBuffer(GL43.GL_DISPATCH_INDIRECT_BUFFER, commands);
            backend.bufferData(GL43.GL_DISPATCH_INDIRECT_BUFFER, new int[]{1, 1, 1}, GL15.GL_STATIC_DRAW);
            int program = backend.createProgram();
            attach(program, GL43.GL_COMPUTE_SHADER, """
                #version 430 core
                layout(local_size_x=1) in;
                layout(std430, binding=3) coherent buffer Data { int value; };
                uniform int digit;
                void main() { value = value * 10 + digit; }
                """);
            use(program);
            int digit = backend.getUniformLocation(program, "digit");
            backend.beginComputeDispatchBatch();
            try {
                backend.uniform1i(digit, 2);
                backend.dispatchCompute(1, 1, 1);
                backend.memoryBarrier(GL43.GL_SHADER_STORAGE_BARRIER_BIT);
                backend.uniform1i(digit, 3);
                backend.dispatchCompute(1, 1, 1);
                backend.memoryBarrier(GL43.GL_SHADER_STORAGE_BARRIER_BIT | GL42.GL_COMMAND_BARRIER_BIT);
                backend.uniform1i(digit, 4);
                backend.dispatchComputeIndirect(0);
                backend.memoryBarrier(GL43.GL_SHADER_STORAGE_BARRIER_BIT | GL42.GL_COMMAND_BARRIER_BIT);
                backend.uniform1i(digit, 5);
                backend.dispatchComputeIndirect(0);
                backend.memoryBarrier(GL43.GL_SHADER_STORAGE_BARRIER_BIT);
                backend.uniform1i(digit, 6);
                backend.dispatchCompute(1, 1, 1);
            } finally {
                backend.endComputeDispatchBatch();
            }
            backend.memoryBarrier(GL42.GL_BUFFER_UPDATE_BARRIER_BIT);
            assertContents(buffer, 123456, 2, 3, 4, 5, 6, 7, 8);
            assertEquals(GL11.GL_NO_ERROR, backend.getError());
        } finally {
            backend.deleteBuffers(commands);
            backend.deleteBuffers(buffer);
        }
    }

    @Test
    void aCommandBarrierPublishesWorkgroupCountsBeforeBindingTheIndirectBuffer() {
        int result = storage(GL_SHADER_STORAGE_BUFFER);
        int commands = backend.genBuffers();
        try {
            backend.bindBufferBase(GL_SHADER_STORAGE_BUFFER, SLOT, commands);
            backend.bufferData(GL_SHADER_STORAGE_BUFFER, new int[]{0, 1, 1, 1}, GL15.GL_DYNAMIC_COPY);
            int program = backend.createProgram();
            attach(program, GL43.GL_COMPUTE_SHADER, """
                #version 430 core
                layout(local_size_x=1) in;
                layout(std430, binding=3) buffer Data { int values[]; };
                uniform bool generate;
                void main() {
                    if (generate) values[1] = 2;
                    else values[gl_GlobalInvocationID.x] += 10;
                }
                """);
            use(program);
            int generate = backend.getUniformLocation(program, "generate");
            backend.beginComputeDispatchBatch();
            try {
                backend.uniform1i(generate, 1);
                backend.dispatchCompute(1, 1, 1);
                backend.memoryBarrier(GL42.GL_COMMAND_BARRIER_BIT);
                backend.bindBuffer(GL43.GL_DISPATCH_INDIRECT_BUFFER, commands);
                backend.bindBufferBase(GL_SHADER_STORAGE_BUFFER, SLOT, result);
                backend.uniform1i(generate, 0);
                backend.dispatchComputeIndirect(Integer.BYTES);
            } finally {
                backend.endComputeDispatchBatch();
            }
            backend.memoryBarrier(GL42.GL_BUFFER_UPDATE_BARRIER_BIT);
            assertEquals(result, backend.getIndexedBufferBinding(GL_SHADER_STORAGE_BUFFER, SLOT));
            assertContents(result, 11, 12, 3, 4, 5, 6, 7, 8);
            assertEquals(GL11.GL_NO_ERROR, backend.getError());
        } finally {
            backend.deleteBuffers(commands);
            backend.deleteBuffers(result);
        }
    }

    @Test
    void switchingBetweenBaseAndRangeInOneBatchPreservesCommandOrder() {
        int buffer = storage(GL_SHADER_STORAGE_BUFFER);
        try {
            int program = backend.createProgram();
            attach(program, GL43.GL_COMPUTE_SHADER, """
                #version 430 core
                layout(local_size_x=1) in;
                layout(std430, binding=3) buffer Data { int values[]; };
                void main() { values[0] = values[0] * 10 + values.length(); }
                """);
            use(program);
            backend.beginComputeDispatchBatch();
            try {
                backend.bindBufferBase(GL_SHADER_STORAGE_BUFFER, SLOT, buffer);
                backend.dispatchCompute(1, 1, 1);
                backend.bindBufferRange(GL_SHADER_STORAGE_BUFFER, SLOT, buffer, 0, 8);
                backend.dispatchCompute(1, 1, 1);
                backend.bindBufferBase(GL_SHADER_STORAGE_BUFFER, SLOT, buffer);
                backend.dispatchCompute(1, 1, 1);
            } finally {
                backend.endComputeDispatchBatch();
            }
            backend.memoryBarrier(GL43.GL_SHADER_STORAGE_BARRIER_BIT);
            assertContents(buffer, 1828, 2, 3, 4, 5, 6, 7, 8);
            assertEquals(GL11.GL_NO_ERROR, backend.getError());
        } finally {
            backend.deleteBuffers(buffer);
        }
    }

    @Test
    void overlappingViewsShareWritesButRetainIndependentArrayLengths() {
        int buffer = storage(GL_SHADER_STORAGE_BUFFER);
        try {
            backend.bindBufferRange(GL_SHADER_STORAGE_BUFFER, 2, buffer, 4, 16);
            backend.bindBufferRange(GL_SHADER_STORAGE_BUFFER, SLOT, buffer, 8, 12);
            int program = backend.createProgram();
            attach(program, GL43.GL_COMPUTE_SHADER, """
                #version 430 core
                layout(local_size_x=1) in;
                layout(std430, binding=2) coherent readonly buffer Source { int src[]; };
                layout(std430, binding=3) coherent buffer Destination { int dst[]; };
                void main() {
                    dst[0] = src[0] + 10;
                    memoryBarrierBuffer();
                    dst[1] = src[1] + src.length();
                    dst[2] = dst.length();
                }
                """);
            use(program);
            backend.dispatchCompute(1, 1, 1);
            backend.memoryBarrier(GL43.GL_SHADER_STORAGE_BARRIER_BIT);
            assertContents(buffer, 1, 2, 12, 16, 3, 6, 7, 8);
            assertEquals(GL11.GL_NO_ERROR, backend.getError());
        } finally {
            backend.deleteBuffers(buffer);
        }
    }

    @Test
    void oversizedBindingUsesOnlyTheBytesRemainingInTheStore() {
        int buffer = storage(GL_SHADER_STORAGE_BUFFER);
        try {
            sampledProgram(Stage.COMPUTE, "layout(std430,binding=3) readonly buffer Data { int values[]; };",
                "vec4(float(values[0]),float(values[1]),float(values.length()),float(values[0]+values[1]))");
            backend.bindBufferRange(GL_SHADER_STORAGE_BUFFER, SLOT, buffer, 16, 9);
            assertSample(Stage.COMPUTE, 5, 6, 2, 11);
            backend.bindBufferRange(GL_SHADER_STORAGE_BUFFER, SLOT, buffer, 16, 15);
            assertSample(Stage.COMPUTE, 5, 6, 3, 11);
            backend.bindBufferRange(GL_SHADER_STORAGE_BUFFER, SLOT, buffer, 16, Long.MAX_VALUE);
            assertSample(Stage.COMPUTE, 5, 6, 4, 11);
            assertEquals(Long.MAX_VALUE, backend.getInteger64Indexed(GL43.GL_SHADER_STORAGE_BUFFER_SIZE, SLOT));
            backend.bindBufferBase(GL_SHADER_STORAGE_BUFFER, SLOT, buffer);
            assertSample(Stage.COMPUTE, 1, 2, 8, 3);
        } finally {
            backend.deleteBuffers(buffer);
        }
    }

    @Test
    void rangeWithNoBackingBytesSkipsTheDispatchAndReportsTheFailure() {
        int buffer = storage(GL_SHADER_STORAGE_BUFFER);
        try {
            writer();
            backend.bindBufferRange(GL_SHADER_STORAGE_BUFFER, SLOT, buffer, 1L << 36, 12);
            assertEquals(GL11.GL_NO_ERROR, backend.getError());
            backend.dispatchCompute(1, 1, 1);
            assertEquals(GL11.GL_INVALID_OPERATION, backend.getError());
            assertContents(buffer, INITIAL);
        } finally {
            backend.deleteBuffers(buffer);
        }
    }

    @Test
    void cpuResidentUniformBufferCanBackAComputeRange() {
        int buffer = storage(GL31.GL_UNIFORM_BUFFER);
        try {
            writer();
            backend.bindBufferRange(GL_SHADER_STORAGE_BUFFER, SLOT, buffer, 12, 8);
            backend.dispatchCompute(1, 1, 1);
            backend.memoryBarrier(GL43.GL_SHADER_STORAGE_BARRIER_BIT);
            assertContents(buffer, 1, 2, 3, 14, 2, 6, 7, 8);
        } finally {
            backend.deleteBuffers(buffer);
        }
    }

    @Test
    void writesUpdateOnlyTheOverlappingPartOfAPersistentReadMapping() {
        int buffer = backend.genBuffers();
        int access = GL30.GL_MAP_READ_BIT | GL30.GL_MAP_WRITE_BIT | GL44.GL_MAP_PERSISTENT_BIT;
        try {
            writer();
            backend.bindBufferRange(GL_SHADER_STORAGE_BUFFER, SLOT, buffer, 16, 9);
            ByteBuffer bytes = BufferUtils.createByteBuffer(INITIAL.length * Integer.BYTES);
            bytes.asIntBuffer().put(INITIAL);
            backend.bufferStorage(GL_SHADER_STORAGE_BUFFER, bytes, access);
            ByteBuffer mapping = backend.mapBufferRange(GL_SHADER_STORAGE_BUFFER, 12, 8, access);
            assertNotNull(mapping);
            mapping.putInt(0, 40);
            mapping.putInt(4, 50);
            backend.onPersistentBufferWrite(buffer, 0, mapping.remaining());
            backend.dispatchCompute(1, 1, 1);
            backend.memoryBarrier(GL44.GL_CLIENT_MAPPED_BUFFER_BARRIER_BIT);
            assertEquals(40, mapping.getInt(0));
            assertEquals(60, mapping.getInt(4));
            assertTrue(backend.unmapBuffer(GL_SHADER_STORAGE_BUFFER));
            assertContents(buffer, 1, 2, 3, 40, 60, 2, 7, 8);
        } finally {
            backend.deleteBuffers(buffer);
        }
    }

    @Test
    void aBaseBindingObservesWritesThroughAnOverlappingRange() {
        int buffer = storage(GL_SHADER_STORAGE_BUFFER);
        try {
            backend.bindBufferBase(GL_SHADER_STORAGE_BUFFER, 2, buffer);
            backend.bindBufferRange(GL_SHADER_STORAGE_BUFFER, SLOT, buffer, 16, 9);
            int program = backend.createProgram();
            attach(program, GL43.GL_COMPUTE_SHADER, """
                #version 430 core
                layout(local_size_x=1) in;
                layout(std430, binding=2) coherent readonly buffer Source { int src[]; };
                layout(std430, binding=3) coherent buffer Destination { int dst[]; };
                void main() {
                    dst[0] = src[1] + src.length();
                    memoryBarrierBuffer();
                    dst[1] = src[4] + dst.length();
                }
                """);
            use(program);
            backend.dispatchCompute(1, 1, 1);
            backend.memoryBarrier(GL43.GL_SHADER_STORAGE_BARRIER_BIT);
            assertContents(buffer, 1, 2, 3, 4, 10, 12, 7, 8);
            assertEquals(GL11.GL_NO_ERROR, backend.getError());
        } finally {
            backend.deleteBuffers(buffer);
        }
    }
}
