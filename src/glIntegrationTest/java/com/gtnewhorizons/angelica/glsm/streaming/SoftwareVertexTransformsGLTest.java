package com.gtnewhorizons.angelica.glsm.streaming;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.debug.GLSMPerfDebug.FenceSource;
import com.gtnewhorizons.angelica.rendering.tesr.TemplateBuffer;
import com.gtnewhorizons.angelica.rendering.tesr.VertexTransform;
import net.coderbot.batchedentityrendering.impl.BatchVertexFormats;
import org.joml.Matrix4f;
import org.joml.Runtime;
import org.joml.Vector3f;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL43;

import java.nio.ByteBuffer;
import java.util.Random;

import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Exercises production registration, collection, compute and GPU output against the software writer. */
class SoftwareVertexTransformsGLTest extends GLStateManagerIntegrationFixture {
    @BeforeEach
    void initializeState() {
        installDefaultGlsmConfig();
        GLStateManager.markSplashComplete("SoftwareVertexTransformsGLTest");
        GLStateManager.bindDisplayContext(new Object(), context);
        assumeTrue(GlSoftwareVertexTransformsImpl.isSupported(RENDER_BACKEND));
    }

    @Test
    void mixedStaticAndBorrowedSourcesMatchCompleteSoftwareOutputAndRestoreBindings() {
        final SoftwareVertexTransforms transforms = new GlSoftwareVertexTransformsImpl(RENDER_BACKEND);
        final int[] staticVertices = vertices(97);
        final int[] dynamicVertices = vertices(29);
        final Object geometry = new Object();
        final Matrix4f pose = new Matrix4f().translation(1.25f, -2.5f, 3.75f)
            .rotateXYZ(0.17f, -0.29f, 0.41f).scale(0.8f, 1.3f, 1.1f);
        final Matrix4f texture = new Matrix4f().translation(.125f, .25f, 0).scale(.5f, .75f, 1);
        final ByteBuffer expected = MemoryUtilities.memAlloc(126 * SoftwareVertexBatch.OUTPUT_STRIDE);
        final ByteBuffer actual = MemoryUtilities.memAlloc(expected.capacity());
        final int savedBuffer = GLSMBuffers.glGenBuffers();
        GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, savedBuffer);
        GLSMBuffers.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, 512L, GL15.GL_DYNAMIC_DRAW);
        GLSMBuffers.glBindBufferRange(GL43.GL_SHADER_STORAGE_BUFFER, 0, savedBuffer, 0, 256);
        final int previousProgram = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        try {
            final int registered = transforms.register(geometry, staticVertices, 97);
            assertNotEquals(0, registered);
            assertEquals(registered, transforms.register(geometry, staticVertices, 97));
            transforms.begin(126, 2);
            assertEquals(0, transforms.addStatic(registered, pose, 0xA47F91B3, 0x00D00090, texture, true));
            assertEquals(97, transforms.addDynamic(dynamicVertices, 0, 29, pose, -1, 0, null, false));
            final Vector3f scratch = new Vector3f();
            VertexTransform.writeInstance(expected, 0, BatchVertexFormats.POSITION_COLOR_TEXTURE_LIGHTF_NORMAL,
                new TemplateBuffer(staticVertices, 97, GL11.GL_POINTS), pose, scratch, 0xA47F91B3, 0x00D00090, texture);
            VertexTransform.writePackedVertices(expected, 97 * SoftwareVertexBatch.OUTPUT_STRIDE,
                BatchVertexFormats.POSITION_COLOR_TEXTURE_LIGHTF_NORMAL, dynamicVertices, 29, pose, scratch);
            dynamicVertices[0] = Float.floatToRawIntBits(10000f);
            transforms.prepare();
            assertEquals(savedBuffer, GLSMBuffers.getIndexedBufferBinding(GL43.GL_SHADER_STORAGE_BUFFER, 0));
            assertEquals(previousProgram, GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM));
            GLSMBuffers.glBindBuffer(GL31.GL_COPY_READ_BUFFER, transforms.bufferId());
            GL15.glGetBufferSubData(GL31.GL_COPY_READ_BUFFER, transforms.outputOffset(), actual);
            compare(expected, actual, 126);
        } finally {
            transforms.destroy();
            MemoryUtilities.memFree(expected);
            MemoryUtilities.memFree(actual);
            GLSMBuffers.glBindBuffer(GL31.GL_COPY_READ_BUFFER, 0);
            GLSMBuffers.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 0, 0);
            GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, 0);
            GLSMBuffers.glDeleteBuffers(savedBuffer);
            GLSMPrograms.glUseProgram(0);
        }
    }

    @Test
    void encodedCommandsKeepFinalAttributesAndCopyTheSpecifiedBorrowedRangeBeforeReturning() {
        final SoftwareVertexTransforms transforms = new GlSoftwareVertexTransformsImpl(RENDER_BACKEND);
        final int[] staticVertices = vertices(4);
        final int[] borrowed = vertices(9);
        final Matrix4f pose = new Matrix4f().translate(1.25F, -2.5F, 3.75F).rotateXYZ(.17F, -.29F, .41F).scale(.8F, 1.3F, 1.1F);
        final Matrix4f texture = new Matrix4f().translate(.125F, .25F, 0).scale(.5F, .75F, 1);
        final ByteBuffer expected = MemoryUtilities.memAlloc(7 * SoftwareVertexBatch.OUTPUT_STRIDE);
        final ByteBuffer actual = MemoryUtilities.memAlloc(expected.capacity());
        final ByteBuffer records = MemoryUtilities.memAlloc(2 * SoftwareVertexCommandLayout.STRIDE);
        try {
            final int handle = transforms.register(new Object(), staticVertices, 4);
            VertexTransform.writeInstance(expected, 0, BatchVertexFormats.POSITION_COLOR_TEXTURE_LIGHTF_NORMAL,
                new TemplateBuffer(staticVertices, 4, GL11.GL_POINTS), pose, new Vector3f(), 0xA47F91B3, 0x00D00090, texture);
            VertexTransform.writePackedVertices(expected, 4 * SoftwareVertexBatch.OUTPUT_STRIDE,
                BatchVertexFormats.POSITION_COLOR_TEXTURE_LIGHTF_NORMAL, borrowed, 2, 3, pose, new Vector3f());
            SoftwareVertexCommandLayout.write(MemoryUtilities.memAddress(records), handle, 0, 4, true,
                pose, 0xA47F91B3, 0x00D00090, texture, true);
            SoftwareVertexCommandLayout.write(MemoryUtilities.memAddress(records) + SoftwareVertexCommandLayout.STRIDE,
                2 * 8, 4, 3, false, pose, -1, 0, null, false);
            transforms.begin(7, 2);
            transforms.addEncoded(records, 2, borrowed, 2, 3);
            borrowed[2 * 8] = Float.floatToRawIntBits(10000);
            MemoryUtilities.memSet(MemoryUtilities.memAddress(records), 0, records.capacity());
            pose.zero();
            texture.zero();
            transforms.prepare();
            GLSMBuffers.glBindBuffer(GL31.GL_COPY_READ_BUFFER, transforms.bufferId());
            GL15.glGetBufferSubData(GL31.GL_COPY_READ_BUFFER, transforms.outputOffset(), actual);
            compare(expected, actual, 7);
        } finally {
            transforms.destroy();
            MemoryUtilities.memFree(records);
            MemoryUtilities.memFree(expected);
            MemoryUtilities.memFree(actual);
            GLSMBuffers.glBindBuffer(GL31.GL_COPY_READ_BUFFER, 0);
        }
    }

    @Test
    void sourceInvalidationAndSeveralPreparedRangesPreserveTheEncodedOutputs() {
        final SoftwareVertexTransforms transforms = new GlSoftwareVertexTransformsImpl(RENDER_BACKEND);
        final Object key = new Object();
        final int[] first = vertices(4);
        final int[] second = vertices(4);
        second[0] = Float.floatToRawIntBits(-7.0f);
        final Matrix4f pose = new Matrix4f();
        final ByteBuffer actual = MemoryUtilities.memAlloc(4 * SoftwareVertexBatch.OUTPUT_STRIDE);
        try {
            final int oldHandle = transforms.register(key, first, 4);
            transforms.begin(4, 1);
            transforms.addStatic(oldHandle, pose, -1, 0x00900070, null, true);
            transforms.prepare();
            final long oldOffset = transforms.outputOffset();
            final int oldEpoch = transforms.epoch();
            transforms.invalidate(key);
            final int newHandle = transforms.register(key, second, 4);
            assertNotEquals(oldHandle, newHandle);
            transforms.begin(4, 1);
            assertThrows(IllegalArgumentException.class, () -> transforms.addStatic(oldHandle, pose, -1, 0, null, true));
            transforms.addStatic(newHandle, pose, -1, 0x00900070, null, true);
            transforms.prepare();
            assertEquals(oldEpoch, transforms.epoch());
            GLSMBuffers.glBindBuffer(GL31.GL_COPY_READ_BUFFER, transforms.bufferId());
            GL15.glGetBufferSubData(GL31.GL_COPY_READ_BUFFER, oldOffset, actual);
            assertEquals(Float.intBitsToFloat(first[0]), actual.getFloat(0));
            GL15.glGetBufferSubData(GL31.GL_COPY_READ_BUFFER, transforms.outputOffset(), actual);
            assertEquals(-7.0f, actual.getFloat(0));
        } finally {
            transforms.destroy();
            MemoryUtilities.memFree(actual);
            GLSMBuffers.glBindBuffer(GL31.GL_COPY_READ_BUFFER, 0);
        }
    }

    @Test
    void manySmallPreparationsKeepEarlierOutputRangesAndEpochUntilTheFrameArenaIsFull() {
        final SoftwareVertexTransforms transforms = new GlSoftwareVertexTransformsImpl(RENDER_BACKEND);
        final int[] source = vertices(32);
        final Matrix4f pose = new Matrix4f();
        final ByteBuffer actual = MemoryUtilities.memAlloc(source.length / 8 * SoftwareVertexBatch.OUTPUT_STRIDE);
        try {
            final int handle = transforms.register(new Object(), source, 32);
            long firstOffset = -1;
            int firstEpoch = -1;
            for (int index = 0; index < 64; index++) {
                transforms.begin(32, 1);
                transforms.addStatic(handle, pose.translation(index, 0, 0), -1, 0, null, true);
                transforms.prepare();
                if (index == 0) {
                    firstOffset = transforms.outputOffset();
                    firstEpoch = transforms.epoch();
                } else {
                    assertEquals(firstEpoch, transforms.epoch());
                    assertNotEquals(firstOffset, transforms.outputOffset());
                }
            }
            GLSMBuffers.glBindBuffer(GL31.GL_COPY_READ_BUFFER, transforms.bufferId());
            GL15.glGetBufferSubData(GL31.GL_COPY_READ_BUFFER, firstOffset, actual);
            assertEquals(Float.intBitsToFloat(source[0]), actual.getFloat(0));
            GL15.glGetBufferSubData(GL31.GL_COPY_READ_BUFFER, transforms.outputOffset(), actual);
            assertEquals(Float.intBitsToFloat(source[0]) + 63, actual.getFloat(0));
        } finally {
            transforms.destroy();
            MemoryUtilities.memFree(actual);
            GLSMBuffers.glBindBuffer(GL31.GL_COPY_READ_BUFFER, 0);
        }
    }

    @Test
    void gpuOnlyRingKeepsBindingsAndUnfencedRangesWithoutPersistentStorage() {
        final boolean storage = RenderSystem.supportsBufferStorage();
        RenderSystem.setBufferStorageSupportForTesting(false);
        final int external = GLSMBuffers.glGenBuffers();
        final ByteBuffer pattern = MemoryUtilities.memAlloc(256);
        final ByteBuffer actual = MemoryUtilities.memAlloc(pattern.capacity());
        GlStreamingRing ring = null;
        try {
            for (int word = 0; word < pattern.capacity() / Integer.BYTES; word++) pattern.putInt(word * Integer.BYTES, word * 37 + 11);
            GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, external);
            GLSMBuffers.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, 512L, GL15.GL_DYNAMIC_COPY);
            GLSMBuffers.glBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0, pattern);
            GLSMBuffers.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, external);
            ring = GlStreamingRing.createGpuOnly(GL43.GL_SHADER_STORAGE_BUFFER, 512, FenceSource.ENTITY_INSTANCES);
            assertEquals(external, RENDER_BACKEND.getInteger(GL43.GL_SHADER_STORAGE_BUFFER_BINDING));
            assertEquals(external, RENDER_BACKEND.getInteger(GL31.GL_COPY_WRITE_BUFFER));
            assertNull(ring.mapped());
            assertEquals(0L, ring.address());
            GLSMBuffers.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, ring.bufferId());
            assertEquals(GL11.GL_FALSE, GL15.glGetBufferParameteri(GL31.GL_COPY_WRITE_BUFFER, GL15.GL_BUFFER_MAPPED));
            GLSMBuffers.glBindBuffer(GL31.GL_COPY_READ_BUFFER, external);
            final long first = ring.reserveUnfenced(pattern.capacity(), Integer.BYTES);
            RENDER_BACKEND.copyBufferSubData(GL31.GL_COPY_READ_BUFFER, GL31.GL_COPY_WRITE_BUFFER,
                0, first, pattern.capacity());
            final long second = ring.reserveUnfenced(pattern.capacity(), Integer.BYTES);
            RENDER_BACKEND.copyBufferSubData(GL31.GL_COPY_READ_BUFFER, GL31.GL_COPY_WRITE_BUFFER,
                0, second, pattern.capacity());
            assertNotEquals(first, second);
            assertEquals(-1L, ring.reserveUnfenced(Integer.BYTES, Integer.BYTES));
            assertEquals(0, ring.fencesIssued());
            assertEquals(0, ring.forcedReclaims());
            GL15.glGetBufferSubData(GL31.GL_COPY_WRITE_BUFFER, first, actual);
            assertEquals(pattern, actual);
            GL15.glGetBufferSubData(GL31.GL_COPY_WRITE_BUFFER, second, actual);
            assertEquals(pattern, actual);
            ring.endFrame();
            GL11.glFinish();
            assertEquals(0L, ring.reserveUnfenced(pattern.capacity(), Integer.BYTES));
            assertEquals(0, ring.forcedReclaims());
        } finally {
            if (ring != null) ring.destroy();
            RenderSystem.setBufferStorageSupportForTesting(storage);
            MemoryUtilities.memFree(pattern);
            MemoryUtilities.memFree(actual);
            GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, 0);
            GLSMBuffers.glBindBuffer(GL31.GL_COPY_READ_BUFFER, 0);
            GLSMBuffers.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, 0);
            GLSMBuffers.glDeleteBuffers(external);
        }
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    @Test
    void gpuOutputRingReusesCompletedFramesWithoutOrphaningItsStore() {
        final boolean storage = RenderSystem.supportsBufferStorage();
        RenderSystem.setBufferStorageSupportForTesting(false);
        final int external = GLSMBuffers.glGenBuffers();
        GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, external);
        GLSMBuffers.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, 512L, GL15.GL_DYNAMIC_COPY);
        GLSMBuffers.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, external);
        final SoftwareVertexTransforms transforms = new GlSoftwareVertexTransformsImpl(RENDER_BACKEND, 4096);
        final int[] source = vertices(32);
        final int bytes = 32 * SoftwareVertexBatch.OUTPUT_STRIDE;
        final ByteBuffer actual = MemoryUtilities.memAlloc(bytes);
        final Matrix4f pose = new Matrix4f();
        try {
            assertEquals(external, RENDER_BACKEND.getInteger(GL43.GL_SHADER_STORAGE_BUFFER_BINDING));
            assertEquals(external, RENDER_BACKEND.getInteger(GL31.GL_COPY_WRITE_BUFFER));
            final int handle = transforms.register(source, source, 32);
            for (int batch = 0; batch < 2; batch++) {
                transforms.begin(32, 1);
                transforms.addStatic(handle, pose.translation(batch, 0, 0), -1, 0, null, true);
                transforms.prepare();
            }
            final int buffer = transforms.bufferId();
            final int oldEpoch = transforms.epoch();
            final long next = transforms.outputOffset() + bytes;
            transforms.endFrame();
            assertNotEquals(oldEpoch, transforms.epoch());
            GL11.glFinish();
            transforms.begin(32, 1);
            transforms.addStatic(handle, pose.translation(80, 0, 0), -1, 0, null, true);
            transforms.prepare();
            final long first = transforms.outputOffset();
            final int epoch = transforms.epoch();
            assertEquals(next, first);
            assertEquals(buffer, transforms.bufferId());
            transforms.begin(32, 1);
            transforms.addStatic(handle, pose.translation(90, 0, 0), -1, 0, null, true);
            transforms.prepare();
            assertEquals(0L, transforms.outputOffset());
            assertEquals(buffer, transforms.bufferId());
            assertEquals(epoch, transforms.epoch());
            GLSMBuffers.glBindBuffer(GL31.GL_COPY_READ_BUFFER, buffer);
            GL15.glGetBufferSubData(GL31.GL_COPY_READ_BUFFER, first, actual);
            assertEquals(Float.intBitsToFloat(source[0]) + 80, actual.getFloat(0));
            GL15.glGetBufferSubData(GL31.GL_COPY_READ_BUFFER, transforms.outputOffset(), actual);
            assertEquals(Float.intBitsToFloat(source[0]) + 90, actual.getFloat(0));
        } finally {
            transforms.destroy();
            RenderSystem.setBufferStorageSupportForTesting(storage);
            MemoryUtilities.memFree(actual);
            GLSMBuffers.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, 0);
            GLSMBuffers.glBindBuffer(GL31.GL_COPY_READ_BUFFER, 0);
            GLSMBuffers.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, 0);
            GLSMBuffers.glDeleteBuffers(external);
        }
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    @Test
    void outputPressureKeepsEveryUnfencedFallbackRangeUntilFrameEnd() {
        final SoftwareVertexTransforms transforms = new GlSoftwareVertexTransformsImpl(RENDER_BACKEND, 4096);
        final int[] source = vertices(32);
        final int[] buffers = new int[7];
        final long[] offsets = new long[buffers.length];
        final ByteBuffer actual = MemoryUtilities.memAlloc(32 * SoftwareVertexBatch.OUTPUT_STRIDE);
        final Matrix4f pose = new Matrix4f();
        try {
            final int handle = transforms.register(source, source, 32);
            final int epoch = transforms.epoch();
            for (int batch = 0; batch < buffers.length; batch++) {
                transforms.begin(32, 1);
                transforms.addStatic(handle, pose.translation(batch, 0, 0), -1, 0, null, true);
                transforms.prepare();
                buffers[batch] = transforms.bufferId();
                offsets[batch] = transforms.outputOffset();
                assertEquals(epoch, transforms.epoch());
            }
            assertNotEquals(buffers[0], buffers[3]);
            assertNotEquals(buffers[3], buffers[6]);
            for (int batch = 0; batch < buffers.length; batch++) {
                GLSMBuffers.glBindBuffer(GL31.GL_COPY_READ_BUFFER, buffers[batch]);
                GL15.glGetBufferSubData(GL31.GL_COPY_READ_BUFFER, offsets[batch], actual);
                assertEquals(Float.intBitsToFloat(source[0]) + batch, actual.getFloat(0));
            }
            final long beforeRetirement = transforms.allocatedBytes();
            transforms.endFrame();
            assertNotEquals(epoch, transforms.epoch());
            assertEquals(beforeRetirement - 4096, transforms.allocatedBytes());
        } finally {
            transforms.destroy();
            MemoryUtilities.memFree(actual);
            GLSMBuffers.glBindBuffer(GL31.GL_COPY_READ_BUFFER, 0);
        }
    }

    @Test
    void templateWhoseRegistrationFailedUsesRetiredSourceCapacityOnTheNextFrame() {
        final SoftwareVertexTransforms transforms = new GlSoftwareVertexTransformsImpl(RENDER_BACKEND, 256);
        final Object full = new Object();
        final TemplateBuffer waiting = new TemplateBuffer(vertices(2), 2, GL11.GL_POINTS);
        final Matrix4f pose = new Matrix4f();
        final ByteBuffer actual = MemoryUtilities.memAlloc(2 * SoftwareVertexBatch.OUTPUT_STRIDE);
        try {
            assertNotEquals(0, transforms.register(full, vertices(8), 8));
            assertEquals(0, waiting.softwareSource(transforms));
            transforms.invalidate(full);
            final long generation = transforms.sourceAllocationGeneration();
            assertEquals(0, waiting.softwareSource(transforms));
            transforms.endFrame();
            assertNotEquals(generation, transforms.sourceAllocationGeneration());
            final int handle = waiting.softwareSource(transforms);
            assertNotEquals(0, handle);
            transforms.begin(2, 1);
            transforms.addStatic(handle, pose, -1, 0, null, true);
            transforms.prepare();
            GLSMBuffers.glBindBuffer(GL31.GL_COPY_READ_BUFFER, transforms.bufferId());
            GL15.glGetBufferSubData(GL31.GL_COPY_READ_BUFFER, transforms.outputOffset(), actual);
            assertEquals(Float.intBitsToFloat(waiting.data[0]), actual.getFloat(0));
        } finally {
            transforms.destroy();
            MemoryUtilities.memFree(actual);
            GLSMBuffers.glBindBuffer(GL31.GL_COPY_READ_BUFFER, 0);
        }
    }

    @Test
    void appendedPatchedAndGrownStaticStoragePreservePreviouslyRegisteredSources() {
        final SoftwareVertexTransforms transforms = new GlSoftwareVertexTransformsImpl(RENDER_BACKEND);
        final int[] first = vertices(4);
        final int[] large = vertices(160);
        final int[] replacement = vertices(4);
        first[0] = Float.floatToRawIntBits(11);
        large[0] = Float.floatToRawIntBits(23);
        replacement[0] = Float.floatToRawIntBits(47);
        final Object key = new Object();
        final Matrix4f pose = new Matrix4f();
        final ByteBuffer actual = MemoryUtilities.memAlloc(168 * SoftwareVertexBatch.OUTPUT_STRIDE);
        try {
            final int retained = transforms.register(key, first, 4);
            transforms.begin(4, 1);
            transforms.addStatic(retained, pose, -1, 0, null, true);
            transforms.prepare();
            final int grown = transforms.register(new Object(), large, 160);
            transforms.begin(164, 2);
            transforms.addStatic(retained, pose, -1, 0, null, true);
            transforms.addStatic(grown, pose, -1, 0, null, true);
            transforms.prepare();
            GLSMBuffers.glBindBuffer(GL31.GL_COPY_READ_BUFFER, transforms.bufferId());
            actual.limit(164 * SoftwareVertexBatch.OUTPUT_STRIDE);
            GL15.glGetBufferSubData(GL31.GL_COPY_READ_BUFFER, transforms.outputOffset(), actual);
            assertEquals(11, actual.getFloat(0));
            assertEquals(23, actual.getFloat(4 * SoftwareVertexBatch.OUTPUT_STRIDE));
            transforms.invalidate(key);
            transforms.endFrame();
            final int patched = transforms.register(new Object(), replacement, 4);
            transforms.begin(164, 2);
            transforms.addStatic(patched, pose, -1, 0, null, true);
            transforms.addStatic(grown, pose, -1, 0, null, true);
            transforms.prepare();
            GLSMBuffers.glBindBuffer(GL31.GL_COPY_READ_BUFFER, transforms.bufferId());
            GL15.glGetBufferSubData(GL31.GL_COPY_READ_BUFFER, transforms.outputOffset(), actual);
            assertEquals(47, actual.getFloat(0));
            assertEquals(23, actual.getFloat(4 * SoftwareVertexBatch.OUTPUT_STRIDE));
        } finally {
            transforms.destroy();
            MemoryUtilities.memFree(actual);
            GLSMBuffers.glBindBuffer(GL31.GL_COPY_READ_BUFFER, 0);
        }
    }

    @Test
    void normalBytesMatchJomlForEverySignedAxisAndRandomNonuniformTransforms() {
        verifyNormalBytes(normalVertices(1792), normalPoses());
    }

    @Test
    void zeroLengthUnderflowMatchesJavaSignedByteNarrowing() {
        verifyNormalBytes(signedAxisVertices(), new Matrix4f[] {
            new Matrix4f().scale(0x1.0p-75f), new Matrix4f().scale(-0x1.0p-75f)
        });
    }

    @Test
    void positiveSubnormalLengthMatchesJomlForBothDirectionSigns() {
        verifyNormalBytes(signedAxisVertices(), new Matrix4f[] {
            new Matrix4f().scale(0x1.0p-74f), new Matrix4f().scale(-0x1.0p-74f)
        });
    }

    @Test
    void tinyMixedDirectionsMatchEveryRoundedStageOfTheJomlLengthTree() {
        verifyNormalBytes(normalVertices(1792), tinyPoses());
    }

    private static Matrix4f[] tinyPoses() {
        return new Matrix4f[] {
            new Matrix4f().scale(0x1.8p-75f, -0x1.4p-74f, 0x1.cp-74f),
            new Matrix4f().scale(-0x1.8p-75f, 0x1.4p-74f, -0x1.cp-74f),
            new Matrix4f().rotateXYZ(.2f, -.3f, .4f).scale(0x1.0p-74f, -0x1.8p-74f, 0x1.4p-74f),
            new Matrix4f().scale(0x1.0p-70f, -0x1.8p-70f, 0x1.0p-71f),
            new Matrix4f().scale(0x1.0p-65f, 0x1.8p-65f, -0x1.4p-65f),
            new Matrix4f().scale(0x1.8p-64f, -0x1.4p-64f, 0x1.cp-64f),
            new Matrix4f().rotateXYZ(-.4f, .5f, -.2f).scale(0x1.8p-64f, -0x1.4p-64f, 0x1.cp-64f),
            new Matrix4f().scale(0, 0x1.0p-74f, 0)
        };
    }

    private static void verifyNormalBytes(int[] source, Matrix4f[] poses) {
        final int count = source.length / 8;
        final int vertices = count * poses.length;
        final SoftwareVertexTransforms transforms = new GlSoftwareVertexTransformsImpl(RENDER_BACKEND);
        final ByteBuffer expected = MemoryUtilities.memAlloc(vertices * SoftwareVertexBatch.OUTPUT_STRIDE);
        final ByteBuffer actual = MemoryUtilities.memAlloc(expected.capacity());
        final Vector3f scratch = new Vector3f();
        try {
            System.out.printf("software-normal-codec joml=%s fma=%s normals=%d poses=%d%n",
                Vector3f.class.getResource("Math.class"), Runtime.HAS_Math_fma, count, poses.length);
            final int handle = transforms.register(source, source, count);
            transforms.begin(vertices, poses.length);
            for (int index = 0; index < poses.length; index++) {
                if (index % 2 == 0) transforms.addStatic(handle, poses[index], -1, 0, null, true);
                else transforms.addDynamic(source, 0, count, poses[index], -1, 0, null, true);
                VertexTransform.writeInstance(expected, index * count * SoftwareVertexBatch.OUTPUT_STRIDE,
                    BatchVertexFormats.POSITION_COLOR_TEXTURE_LIGHTF_NORMAL,
                    new TemplateBuffer(source, count, GL11.GL_POINTS), poses[index], scratch, -1, 0, null);
            }
            transforms.prepare();
            GLSMBuffers.glBindBuffer(GL31.GL_COPY_READ_BUFFER, transforms.bufferId());
            GL15.glGetBufferSubData(GL31.GL_COPY_READ_BUFFER, transforms.outputOffset(), actual);
            compare(expected, actual, vertices);
        } finally {
            transforms.destroy();
            MemoryUtilities.memFree(expected);
            MemoryUtilities.memFree(actual);
            GLSMBuffers.glBindBuffer(GL31.GL_COPY_READ_BUFFER, 0);
        }
    }

    private static int[] signedAxisVertices() {
        final int[] normals = {0x00007F, 0x000081, 0x007F00, 0x008100, 0x7F0000, 0x810000};
        final int[] vertices = new int[normals.length * 8];
        for (int vertex = 0; vertex < normals.length; vertex++) {
            vertices[vertex * 8 + 5] = -1;
            vertices[vertex * 8 + 6] = normals[vertex];
        }
        return vertices;
    }

    private static int[] normalVertices(int count) {
        final int[] packed = new int[count * 8];
        final Random random = new Random(0x4E4F524D);
        for (int vertex = 0; vertex < count; vertex++) {
            packed[vertex * 8 + 5] = -1;
            packed[vertex * 8 + 6] = vertex < 768
                ? ((vertex / 3 - 128) & 255) << ((vertex % 3) * 8) : random.nextInt(1 << 24);
        }
        return packed;
    }

    private static Matrix4f[] normalPoses() {
        final Matrix4f[] poses = new Matrix4f[32];
        poses[0] = new Matrix4f().scale(.5f, .75f, 1);
        poses[1] = new Matrix4f();
        poses[2] = new Matrix4f().scale(.1f, -.2f, .3f);
        poses[3] = new Matrix4f().scale(0, .75f, -2);
        poses[4] = new Matrix4f().scale(0);
        poses[5] = new Matrix4f().scale(0x1.0p-12f, -0x1.0p-7f, 0x1.0p5f);
        final Random random = new Random(0x5343414C);
        for (int index = 6; index < poses.length; index++) {
            poses[index] = new Matrix4f().rotateXYZ(random.nextFloat() * 6 - 3,
                random.nextFloat() * 6 - 3, random.nextFloat() * 6 - 3)
                .scale(scale(random), scale(random), scale(random));
        }
        return poses;
    }

    private static float scale(Random random) {
        return Math.scalb((random.nextBoolean() ? 1 : -1) * (1 + random.nextFloat()), random.nextInt(21) - 10);
    }

    private static int[] vertices(int count) {
        final int[] vertices = new int[count * 8];
        for (int vertex = 0; vertex < count; vertex++) {
            final int base = vertex * 8;
            vertices[base] = Float.floatToRawIntBits((vertex % 7 - 3) * .13f);
            vertices[base + 1] = Float.floatToRawIntBits((vertex % 11 - 5) * .17f);
            vertices[base + 2] = Float.floatToRawIntBits((vertex % 5 - 2) * .19f);
            vertices[base + 3] = Float.floatToRawIntBits((vertex % 9) * .125f);
            vertices[base + 4] = Float.floatToRawIntBits((vertex % 13) * .0625f);
            vertices[base + 5] = 0xC78FA1B3 + vertex % 17;
            vertices[base + 6] = switch (vertex % 4) { case 0 -> 0x00007F; case 1 -> 0x007F00; case 2 -> 0x7F0000; default -> 0; };
            vertices[base + 7] = 0x00A000B0 + vertex % 19;
        }
        return vertices;
    }

    private static void compare(ByteBuffer expected, ByteBuffer actual, int vertices) {
        for (int vertex = 0; vertex < vertices; vertex++) {
            final int offset = vertex * SoftwareVertexBatch.OUTPUT_STRIDE;
            for (int component = 0; component < 9; component++) {
                final int index = offset + component * Integer.BYTES;
                if (component == 3 || component == 8) {
                    assertEquals(expected.getInt(index), actual.getInt(index), "vertex " + vertex + " field " + component);
                } else {
                    final float wanted = expected.getFloat(index);
                    final float tolerance = Math.max(Math.ulp(wanted), Float.MIN_NORMAL) * 2;
                    assertEquals(wanted, actual.getFloat(index), tolerance, "vertex " + vertex + " field " + component);
                }
            }
        }
    }
}
