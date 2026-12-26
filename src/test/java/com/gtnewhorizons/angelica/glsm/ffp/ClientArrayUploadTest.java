package com.gtnewhorizons.angelica.glsm.ffp;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClientArrayUploadTest {
    private final ClientArrayUpload upload = new ClientArrayUpload();
    private final VAOManager.Attrib[] attribs = new VAOManager.Attrib[VAOManager.MAX_ATTRIBS];

    private static VAOManager.Attrib field(ByteBuffer data, int offset, int size, int type, int stride) {
        final VAOManager.Attrib a = new VAOManager.Attrib();
        a.enabled = true;
        a.clientPointer = data.duplicate().position(data.position() + offset);
        a.size = size;
        a.type = type;
        a.stride = stride;
        a.bindingStride = stride != 0 ? stride : VAOManager.Attrib.DERIVED_STRIDE;
        return a;
    }

    @Test
    void interleavedFieldsFetchTheOriginalBytesEvenWhenTheBaseSlotComesLast() {
        final int stride = 28;
        final int first = 2;
        final int count = 4;
        final ByteBuffer data = ByteBuffer.allocateDirect(8 + 10 * stride);
        for (int i = 0; i < data.capacity(); i++) data.put(i, (byte) (i + 1));
        data.position(8);
        attribs[0] = field(data, 24, 3, GL11.GL_BYTE, stride);
        attribs[1] = field(data, 20, 4, GL11.GL_UNSIGNED_BYTE, stride);
        attribs[2] = field(data, 12, 2, GL11.GL_FLOAT, stride);
        attribs[3] = field(data, 0, 3, GL11.GL_FLOAT, stride);

        upload.plan(attribs, first, count, false);

        final int end = (first + count) * stride;
        assertEquals(end - 1, upload.totalBytes, "the last vertex ends with one padding byte");
        assertEquals(end, upload.requiredBytes);
        assertEquals(upload.totalBytes, upload.lengths[3]);
        final ByteBuffer stream = ByteBuffer.allocate(upload.requiredBytes);
        for (int i = 0; i < 4; i++) {
            final ByteBuffer source = attribs[i].clientPointer;
            if (i != 3) assertEquals(0, upload.lengths[i]);
            stream.put(upload.offsets[i], source, source.position(), upload.lengths[i]);
        }
        for (int i = 0; i < 4; i++) {
            final VAOManager.Attrib a = attribs[i];
            final int width = a.size * a.typeSizeBytes();
            for (int vertex = first; vertex < first + count; vertex++) {
                final int relative = vertex * stride;
                assertEquals(a.clientPointer.slice(a.clientPointer.position() + relative, width),
                    stream.slice(upload.offsets[i] + relative, width), "attribute " + i + ", vertex " + vertex);
            }
        }
    }

    @Test
    void halfFloatsCanStartAtATwoByteOffset() {
        final ByteBuffer data = ByteBuffer.allocateDirect(64);
        attribs[0] = field(data, 0, 1, GL11.GL_SHORT, 8);
        attribs[1] = field(data, 2, 3, GL30.GL_HALF_FLOAT, 8);
        upload.plan(attribs, 0, 8, false);
        assertEquals(data.remaining(), upload.lengths[0]);
        assertEquals(2, upload.offsets[1]);
        assertEquals(0, upload.lengths[1]);
    }

    @Test
    void differentVertexRatesKeepSeparateUploadsEvenInOneAllocation() {
        final ByteBuffer data = ByteBuffer.allocateDirect(128);
        attribs[0] = field(data, 0, 3, GL11.GL_FLOAT, 16);
        attribs[1] = field(data, 12, 4, GL11.GL_UNSIGNED_BYTE, 32);
        upload.plan(attribs, 0, 4, false);
        assertIndependent(60, 100);

        attribs[1] = field(data, 12, 4, GL11.GL_UNSIGNED_BYTE, 16);
        attribs[1].divisor = 1;
        upload.plan(attribs, 0, 4, false);
        assertIndependent(60, 52);
    }

    @Test
    void replanningDropsDisabledAndBufferBackedSlotsAndUploadsTheRemainingField() {
        final ByteBuffer data = ByteBuffer.allocateDirect(128);
        attribs[0] = field(data, 0, 3, GL11.GL_FLOAT, 16);
        attribs[1] = field(data, 12, 4, GL11.GL_UNSIGNED_BYTE, 16);
        upload.plan(attribs, 0, 4, false);
        assertEquals(64, upload.lengths[0]);
        assertEquals(0, upload.lengths[1]);

        attribs[0].enabled = false;
        attribs[2] = new VAOManager.Attrib();
        attribs[2].enabled = true;
        attribs[2].vboId = 1;
        upload.plan(attribs, 0, 4, false);
        assertEquals(-1, upload.offsets[0]);
        assertEquals(-1, upload.offsets[2]);
        assertEquals(0, upload.offsets[1]);
        assertEquals(52, upload.lengths[1]);
        assertEquals(upload.lengths[1], upload.totalBytes);
        assertEquals(56, upload.requiredBytes);
    }

    @Test
    void fullAndIndexedDrawsRetainBothCapturedRanges() {
        final ByteBuffer data = ByteBuffer.allocateDirect(128);
        attribs[0] = field(data, 0, 3, GL11.GL_FLOAT, 16);
        attribs[1] = field(data, 12, 4, GL11.GL_UNSIGNED_BYTE, 16);
        upload.plan(attribs, 0, -1, false);
        assertIndependent(data.remaining(), attribs[1].clientPointer.remaining());
        upload.plan(attribs, 0, 3, true);
        assertIndependent(data.remaining(), attribs[1].clientPointer.remaining());
    }

    @Test
    void unrelatedOrTruncatedViewsKeepTheirOwnUploadBounds() {
        final ByteBuffer data = ByteBuffer.allocateDirect(64);
        attribs[0] = field(data, 0, 3, GL11.GL_FLOAT, 16);
        attribs[1] = field(ByteBuffer.allocateDirect(64), 12, 4, GL11.GL_UNSIGNED_BYTE, 16);
        upload.plan(attribs, 0, 4, false);
        assertIndependent(60, 52);

        attribs[1] = field(data, 12, 4, GL11.GL_UNSIGNED_BYTE, 16);
        attribs[1].clientPointer.limit(63);
        upload.plan(attribs, 0, 4, false);
        assertIndependent(60, 51);

        attribs[0].clientPointer.limit(63);
        upload.plan(attribs, 0, 4, false);
        assertIndependent(60, 51);

        upload.plan(attribs, Integer.MAX_VALUE, 4, false);
        assertIndependent(63, 51);
    }

    private void assertIndependent(int firstLength, int secondLength) {
        assertEquals(firstLength, upload.lengths[0]);
        assertEquals(secondLength, upload.lengths[1]);
        assertEquals(firstLength + secondLength, upload.totalBytes);
        assertTrue(upload.offsets[1] >= upload.offsets[0] + firstLength);
        assertEquals(0, upload.offsets[1] % Double.BYTES);
    }
}
