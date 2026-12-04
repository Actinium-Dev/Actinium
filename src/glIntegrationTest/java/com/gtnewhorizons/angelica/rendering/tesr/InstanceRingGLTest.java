package com.gtnewhorizons.angelica.rendering.tesr;

import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.ffp.CubeInstancedAttribs;
import com.gtnewhorizons.angelica.glsm.ffp.InstancedAttribs;
import com.gtnewhorizons.angelica.glsm.streaming.PersistentStreamingBuffer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL15;

import java.nio.ByteBuffer;
import java.util.stream.IntStream;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memPutInt;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class InstanceRingGLTest extends GLStateManagerIntegrationFixture {
    private boolean previousStorageSupport;

    @BeforeEach
    void initializeState() {
        installDefaultGlsmConfig();
        GLStateManager.markSplashComplete("InstanceRingGLTest");
        GLStateManager.bindDisplayContext(new Object(), context);
        previousStorageSupport = RenderSystem.supportsBufferStorage();
        final var capabilities = GL.getCapabilities();
        RenderSystem.setBufferStorageSupportForTesting(capabilities.OpenGL44 || capabilities.GL_ARB_buffer_storage);
    }

    @AfterEach
    void restoreCapabilities() {
        RenderSystem.setBufferStorageSupportForTesting(previousStorageSupport);
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
    }

    static IntStream instanceStrides() {
        return IntStream.of(InstancedAttribs.STRIDE, CubeInstancedAttribs.STRIDE);
    }

    @ParameterizedTest
    @MethodSource("instanceStrides")
    void directWritesAndStagedUploadsProduceTheSameGpuBytes(int stride) {
        assumeTrue(RenderSystem.supportsBufferStorage());
        final PersistentStreamingBuffer buffer = PersistentStreamingBuffer.createOrNull(stride * 16, false);
        assertNotNull(buffer);
        try {
            final int bytes = stride * 2;
            final ByteBuffer staged = BufferUtils.createByteBuffer(bytes);
            final long offset = buffer.reserve(bytes, stride);
            assertTrue(offset >= 0);
            final long address = buffer.address(offset);
            for (int i = 0; i < bytes; i += Integer.BYTES) {
                final int value = Integer.rotateLeft(i * 37 + stride, i & 31);
                staged.putInt(i, value);
                memPutInt(address + i, value);
            }
            buffer.commit(offset, bytes);
            final int stagedIndex = buffer.upload(staged, stride);
            assertTrue(stagedIndex >= 0);
            assertNotEquals(offset, (long) stagedIndex * stride);
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, buffer.getBufferId());
            final ByteBuffer directResult = BufferUtils.createByteBuffer(bytes);
            final ByteBuffer stagedResult = BufferUtils.createByteBuffer(bytes);
            GLSMBuffers.glGetBufferSubData(GL15.GL_ARRAY_BUFFER, offset, directResult);
            GLSMBuffers.glGetBufferSubData(GL15.GL_ARRAY_BUFFER, (long) stagedIndex * stride, stagedResult);
            assertEquals(staged, directResult);
            assertEquals(staged, stagedResult);
            buffer.endFrame();
        } finally {
            buffer.destroy();
        }
    }

    @Test
    void onlyCommittedRangesCanBeReusedAndFrameEndExpiresAnUnfinishedWrite() {
        assumeTrue(RenderSystem.supportsBufferStorage());
        final InstanceRing ring = new InstanceRing();
        try {
            final long address = ring.reserve(InstancedAttribs.STRIDE, InstancedAttribs.STRIDE);
            assertNotEquals(0, address);
            assertEquals(-1, ring.keptUploadsEpoch());
            final float[] matrix = {2, 0, 0, 0, 0, 3, 0, 0, 0, 0, 4, 0, 5, 6, 7, 1};
            InstancedAttribs.writeHead(address, matrix, 0, 0x12345678, 0x23456789, 0x123456789ABCL);
            InstancedAttribs.writeLightmap(address + InstancedAttribs.OFFSET_LIGHTMAP, 0x00F000A0);
            final long offset = ring.commit();
            final int epoch = ring.keptUploadsEpoch();
            assertTrue(epoch >= 0);
            assertThrows(IllegalStateException.class, ring::commit);
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, ring.bufferId());
            final ByteBuffer result = BufferUtils.createByteBuffer(InstancedAttribs.STRIDE);
            GLSMBuffers.glGetBufferSubData(GL15.GL_ARRAY_BUFFER, offset, result);
            assertEquals(matrix[0], result.getFloat(0));
            assertEquals(matrix[12], result.getFloat(12));
            assertEquals(matrix[13], result.getFloat(28));
            assertEquals(matrix[14], result.getFloat(44));
            assertEquals(0x12345678, result.getInt(InstancedAttribs.OFFSET_COLOR));
            assertEquals(0x23456789, result.getInt(InstancedAttribs.OFFSET_OVERLAY));
            assertEquals(0x123456789ABCL, result.getLong(InstancedAttribs.OFFSET_ENTITY));
            assertEquals(0xA0, result.getFloat(InstancedAttribs.OFFSET_LIGHTMAP));
            assertEquals(0xF0, result.getFloat(InstancedAttribs.OFFSET_LIGHTMAP + Float.BYTES));
            ring.endFrame();
            assertNotEquals(epoch, ring.keptUploadsEpoch());

            assertNotEquals(0, ring.reserve(InstancedAttribs.STRIDE, InstancedAttribs.STRIDE));
            assertEquals(-1, ring.keptUploadsEpoch());
            ring.endFrame();
            assertThrows(IllegalStateException.class, ring::commit);
            assertEquals(-1, ring.keptUploadsEpoch());
            assertNotEquals(0, ring.reserve(InstancedAttribs.STRIDE, InstancedAttribs.STRIDE));
            ring.commit();
            assertTrue(ring.keptUploadsEpoch() >= 0);
        } finally {
            ring.delete();
        }
    }

    @Test
    void unavailablePersistentStorageKeepsTheOrphanUploadPath() {
        RenderSystem.setBufferStorageSupportForTesting(false);
        final InstanceRing ring = new InstanceRing();
        try {
            final ByteBuffer data = BufferUtils.createByteBuffer(InstancedAttribs.STRIDE);
            for (int i = 0; i < data.capacity(); i++) data.put(i, (byte) (i * 13));
            assertEquals(0, ring.reserve(data.remaining(), InstancedAttribs.STRIDE));
            assertThrows(IllegalStateException.class, ring::commit);
            final long offset = ring.upload(data, InstancedAttribs.STRIDE);
            assertEquals(-1, ring.keptUploadsEpoch());
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, ring.bufferId());
            final ByteBuffer result = BufferUtils.createByteBuffer(data.remaining());
            GLSMBuffers.glGetBufferSubData(GL15.GL_ARRAY_BUFFER, offset, result);
            assertEquals(data, result);
        } finally {
            ring.delete();
        }
    }
}
