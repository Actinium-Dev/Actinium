package com.gtnewhorizons.angelica.glsm.streaming;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class SoftwareVertexBatchTest {
    @Test
    void indexedRecordsResolveCurrentHandlesAndDynamicFallbacksWithoutChangingRetainedHeaders() {
        final SoftwareVertexBatch ordinary = new SoftwareVertexBatch(4096);
        final SoftwareVertexBatch encoded = new SoftwareVertexBatch(4096);
        final ByteBuffer records = MemoryUtilities.memAlloc(3 * SoftwareVertexCommandLayout.STRIDE);
        final int[] packed = vertices(6, 37);
        final int[] registered = vertices(3, 11);
        final Object key = new Object();
        final Matrix4f pose = new Matrix4f().translation(1, 2, 3);
        final Matrix4f texture = new Matrix4f().translation(0.125F, 0.25F, 0);
        try {
            final int ordinaryHandle = ordinary.register(new Object(), registered, 3);
            final int encodedHandle = encoded.register(key, registered, 3);
            final int[] references = new int[6];
            references[5] = encodedHandle;
            references[3] = ~0;
            final long address = MemoryUtilities.memAddress0(records);
            SoftwareVertexCommandLayout.write(address, 5, 0, 3, true, pose, -1, 0, texture, true);
            SoftwareVertexCommandLayout.write(address + SoftwareVertexCommandLayout.STRIDE,
                3, 3, 4, true, pose, -1, 0, texture, true);
            SoftwareVertexCommandLayout.write(address + 2L * SoftwareVertexCommandLayout.STRIDE,
                4 * 8, 7, 2, false, pose, -1, 0, texture, true);
            ordinary.begin(9, 3);
            ordinary.addStatic(ordinaryHandle, pose, -1, 0, texture, true);
            ordinary.addDynamic(packed, 0, 4, pose, -1, 0, texture, true);
            ordinary.addDynamic(packed, 4, 2, pose, -1, 0, texture, true);
            ordinary.finish();
            encoded.begin(9, 3);
            encoded.addEncoded(records, 3, references, packed, 0, 6);
            encoded.finish();
            assertEquals(ordinary.commands(), encoded.commands());
            assertEquals(ordinary.tiles(), encoded.tiles());
            assertEquals(ordinary.dynamicData(), encoded.dynamicData());
            assertEquals(5, records.getInt(0));
            assertEquals(3, records.getInt(SoftwareVertexCommandLayout.STRIDE));
            assertEquals(SoftwareVertexCommandLayout.STATIC,
                records.getInt(SoftwareVertexCommandLayout.STRIDE + 12) & SoftwareVertexCommandLayout.STATIC);

            encoded.invalidate(key);
            encoded.endFrame();
            references[5] = encoded.register(key, vertices(3, 73), 3);
            assertNotEquals(encodedHandle, references[5]);
            encoded.begin(9, 3);
            encoded.addEncoded(records, 3, references, packed, 0, 6);
            encoded.finish();
            assertEquals(ordinary.commands(), encoded.commands());
            assertEquals(73, encoded.staticData().getInt(0));
            assertEquals(5, records.getInt(0));
        } finally {
            MemoryUtilities.memFree(records);
            ordinary.destroy();
            encoded.destroy();
        }
    }

    @Test
    void finalRecordsMatchOrdinaryCommandsAndRebaseBorrowedRangesAfterExistingOutput() {
        final SoftwareVertexBatch ordinary = new SoftwareVertexBatch(4096);
        final SoftwareVertexBatch encoded = new SoftwareVertexBatch(4096);
        final ByteBuffer records = MemoryUtilities.memAlloc(2 * SoftwareVertexCommandLayout.STRIDE);
        final int[] source = vertices(3, 17);
        final int[] dynamic = vertices(8, 53);
        final Matrix4f pose = new Matrix4f().translate(1, 2, 3).rotateXYZ(.2F, -.3F, .4F).scale(.7F, 1.3F, -.8F);
        final Matrix4f texture = new Matrix4f().translate(.125F, .25F, 0).scale(.5F, .75F, 1);
        try {
            final int ordinaryHandle = ordinary.register(new Object(), source, 3);
            final int encodedHandle = encoded.register(new Object(), source, 3);
            ordinary.begin(9, 3);
            encoded.begin(9, 3);
            ordinary.addDynamic(dynamic, 1, 2, pose, -1, 0, null, false);
            encoded.addDynamic(dynamic, 1, 2, pose, -1, 0, null, false);
            ordinary.addStatic(ordinaryHandle, pose, 0xA47F91B3, 0x00D00090, texture, true);
            ordinary.addDynamic(dynamic, 2, 4, pose, -1, 0, null, false);
            SoftwareVertexCommandLayout.write(MemoryUtilities.memAddress(records), encodedHandle, 0, 3, true,
                pose, 0xA47F91B3, 0x00D00090, texture, true);
            SoftwareVertexCommandLayout.write(MemoryUtilities.memAddress(records) + SoftwareVertexCommandLayout.STRIDE,
                2 * 8, 3, 4, false, pose, -1, 0, null, false);
            pose.zero();
            texture.zero();
            assertEquals(2, encoded.addEncoded(records, 2, dynamic, 2, 4));
            ordinary.finish();
            encoded.finish();
            assertEquals(ordinary.dynamicData(), encoded.dynamicData());
            assertEquals(ordinary.tiles(), encoded.tiles());
            final ByteBuffer expected = ordinary.commands();
            final ByteBuffer actual = encoded.commands();
            for (int command = 0; command < 3; command++) {
                final int start = command * SoftwareVertexCommandLayout.STRIDE;
                final boolean hasTexture = (expected.getInt(start + 12) & SoftwareVertexCommandLayout.TEXTURE) != 0;
                for (int field = 0; field < SoftwareVertexCommandLayout.STRIDE; field += Integer.BYTES) {
                    if (!hasTexture && field >= 64 && field < 88) continue;
                    assertEquals(expected.getInt(start + field), actual.getInt(start + field), "command=" + command + " byte=" + field);
                }
            }
            assertEquals(encodedHandle, records.getInt(0));
            assertEquals(2 * 8, records.getInt(SoftwareVertexCommandLayout.STRIDE));
        } finally {
            MemoryUtilities.memFree(records);
            ordinary.destroy();
            encoded.destroy();
        }
    }

    @Test
    void sourceChangesUploadOnlyNewRangesAndCachedRegistrationsStayClean() {
        final SoftwareVertexBatch batch = new SoftwareVertexBatch(32 * SoftwareVertexBatch.SOURCE_STRIDE);
        final Object key = new Object();
        try {
            final int handle = batch.register(key, vertices(2, 17), 2);
            batch.register(new Object(), vertices(3, 41), 3);
            assertEquals(1, batch.sourceDirtyCount());
            assertEquals(0, batch.sourceDirtyOffsets()[0]);
            assertEquals(5 * SoftwareVertexBatch.SOURCE_STRIDE, batch.sourceDirtyLengths()[0]);
            batch.sourcesUploaded();
            assertEquals(handle, batch.register(key, vertices(2, 99), 2));
            assertEquals(0, batch.sourceDirtyCount());
            batch.register(new Object(), vertices(1, 73), 1);
            assertEquals(1, batch.sourceDirtyCount());
            assertEquals(5 * SoftwareVertexBatch.SOURCE_STRIDE, batch.sourceDirtyOffsets()[0]);
            assertEquals(SoftwareVertexBatch.SOURCE_STRIDE, batch.sourceDirtyLengths()[0]);
            assertEquals(17, batch.staticData().getInt(0));
        } finally {
            batch.destroy();
        }
    }

    @Test
    void retiredRangesBecomeReusableTogetherAfterFrameCompletion() {
        final SoftwareVertexBatch batch = new SoftwareVertexBatch(8 * SoftwareVertexBatch.OUTPUT_STRIDE);
        final Object first = new Object();
        final Object second = new Object();
        final Object replacement = new Object();
        try {
            batch.register(first, vertices(3, 11), 3);
            batch.register(second, vertices(2, 29), 2);
            final int retained = batch.register(new Object(), vertices(3, 53), 3);
            batch.sourcesUploaded();
            batch.invalidate(first);
            batch.invalidate(second);
            assertEquals(0, batch.register(replacement, vertices(5, 97), 5));
            assertEquals(11, batch.staticData().getInt(0));
            batch.endFrame();
            final int recycled = batch.register(replacement, vertices(5, 97), 5);
            assertNotEquals(0, recycled);
            assertEquals(1, batch.sourceDirtyCount());
            assertEquals(0, batch.sourceDirtyOffsets()[0]);
            assertEquals(5 * SoftwareVertexBatch.SOURCE_STRIDE, batch.sourceDirtyLengths()[0]);
            final Matrix4f pose = new Matrix4f();
            batch.begin(8, 2);
            batch.addStatic(recycled, pose, -1, 0, null, true);
            batch.addStatic(retained, pose, -1, 0, null, true);
            batch.finish();
            assertEquals(0, batch.commands().getInt(0));
            assertEquals(5 * SoftwareVertexBatch.SOURCE_STRIDE / Integer.BYTES,
                batch.commands().getInt(SoftwareVertexBatch.COMMAND_STRIDE));
            assertEquals(53, batch.staticData().getInt(5 * SoftwareVertexBatch.SOURCE_STRIDE));
        } finally {
            batch.destroy();
        }
    }

    private static int[] vertices(int count, int seed) {
        final int[] vertices = new int[count * SoftwareVertexBatch.SOURCE_STRIDE / Integer.BYTES];
        for (int word = 0; word < vertices.length; word++) vertices[word] = seed + word;
        return vertices;
    }
}
