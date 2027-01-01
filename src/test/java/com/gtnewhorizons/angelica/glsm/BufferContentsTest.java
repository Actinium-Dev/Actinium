package com.gtnewhorizons.angelica.glsm;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAddress0;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BufferContentsTest {

    private static final int FULL = BufferContents.MAX_BYTES / BufferContents.MAX_BUFFER_BYTES;

    private final ByteBuffer data = ByteBuffer.allocateDirect(BufferContents.MAX_BUFFER_BYTES + 1);

    @AfterEach
    void forgetAll() {
        for (int buffer = 1; buffer <= FULL + 1; buffer++) BufferContents.onDelete(buffer);
    }

    private void store(int buffer, int size) {
        data.put(size - 1, (byte) buffer);
        BufferContents.store(buffer, memAddress0(data), size, true);
    }

    private static boolean isKept(int buffer) {
        final ByteBuffer last = ByteBuffer.allocateDirect(1);
        if (!BufferContents.read(buffer, BufferContents.MAX_BUFFER_BYTES - 1L, last)) return false;
        assertEquals((byte) buffer, last.get(0));
        return true;
    }

    @Test
    void theLeastRecentlyReadCopyMakesRoom() {
        for (int buffer = 1; buffer <= FULL; buffer++) store(buffer, BufferContents.MAX_BUFFER_BYTES);
        assertTrue(isKept(1));
        store(FULL + 1, BufferContents.MAX_BUFFER_BYTES);
        assertFalse(isKept(2));
        assertTrue(isKept(1));
        for (int buffer = 3; buffer <= FULL + 1; buffer++) assertTrue(isKept(buffer), "buffer " + buffer);
    }

    @Test
    void aBufferThatTheGpuWritesGetsNoCopyUntilItsDelete() {
        BufferContents.onGpuWritable(1);
        store(1, BufferContents.MAX_BUFFER_BYTES);
        assertFalse(isKept(1));
        BufferContents.onDelete(1);
        store(1, BufferContents.MAX_BUFFER_BYTES);
        assertTrue(isKept(1));
    }

    @Test
    void aBufferThatGrewTooLargeLosesItsCopy() {
        store(1, BufferContents.MAX_BUFFER_BYTES);
        store(1, BufferContents.MAX_BUFFER_BYTES + 1);
        assertFalse(isKept(1));
    }

    @Test
    void partialWritesHonorTheRangeAndTheReadDestination() {
        data.putInt(0, 0x12345678);
        BufferContents.specify(1, 4, false, memAddress0(data), true);
        data.putShort(0, (short) 0xabcd);
        BufferContents.write(1, 1, memAddress0(data), 2);
        BufferContents.write(1, 3, memAddress0(data), 2);
        final ByteBuffer read = ByteBuffer.allocateDirect(6);
        read.position(1).limit(5);
        assertTrue(BufferContents.read(1, 0, read));
        assertEquals(1, read.position());
        assertEquals(0x12abcd78, read.getInt(1));
        assertNull(BufferContents.copy(1, Long.MAX_VALUE, 2));
        assertNull(BufferContents.copy(1, 1, Long.MAX_VALUE));
    }

    @Test
    void immutableStorageRejectsReplacementUntilItsNameIsReused() {
        data.putInt(0, 42);
        BufferContents.specify(1, 4, true, memAddress0(data), false);
        data.putInt(0, 77);
        BufferContents.write(1, 0, memAddress0(data), 4);
        BufferContents.specify(1, 8, false, memAddress0(data), true);
        final ByteBuffer read = ByteBuffer.allocateDirect(4);
        assertTrue(BufferContents.read(1, 0, read));
        assertEquals(42, read.getInt(0));
        assertEquals(4, BufferContents.size(1));
        BufferContents.onDelete(1);
        BufferContents.specify(1, 8, false, memAddress0(data), true);
        assertTrue(BufferContents.read(1, 0, read));
        assertEquals(77, read.getInt(0));
        assertEquals(8, BufferContents.size(1));
    }
}
