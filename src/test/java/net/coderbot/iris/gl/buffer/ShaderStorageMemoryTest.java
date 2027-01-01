package net.coderbot.iris.gl.buffer;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ShaderStorageMemoryTest {
    @Test
    void checksScaledBytesBeforeAllocation() {
        var relative = new ShaderStorageInfo(64, true, 0.5f, 1f);
        long requested = relative.allocationBytes(16385, 8192);
        assertEquals(1L << 32, requested);
        ShaderStorageBufferHolder.checkAvailableMemory(requested, requested);
        assertThrows(RuntimeException.class,
            () -> ShaderStorageBufferHolder.checkAvailableMemory(requested, requested - 1));
    }

    @Test
    void checksTheFullBlockLimitForFixedAndRelativeStorage() {
        long limit = 1L << 32;
        var fixed = new ShaderStorageInfo(limit, false, 1, 1);
        var relative = new ShaderStorageInfo(limit / 2, true, 1, 1);
        ShaderStorageBuffer.checkBlockSize(3, fixed.allocationBytes(5, 7), limit);
        ShaderStorageBuffer.checkBlockSize(3, relative.allocationBytes(2, 1), limit);
        assertThrows(IllegalArgumentException.class,
            () -> ShaderStorageBuffer.checkBlockSize(3, fixed.allocationBytes(5, 7), limit - 1));
        assertThrows(IllegalArgumentException.class,
            () -> ShaderStorageBuffer.checkBlockSize(3, relative.allocationBytes(3, 1), limit));
    }

    @Test
    void usesAtLeastOnePixelPerAxisAndPreservesWideExtents() {
        var info = new ShaderStorageInfo(8, true, 0.25f, 0.5f);
        assertEquals(8, info.allocationBytes(1, 1));
        assertEquals(24, info.allocationBytes(2, 7));
        var wide = new ShaderStorageInfo(1, true, 65536f, 1f);
        assertEquals(1L << 32, wide.allocationBytes(65536, 1));
        assertThrows(IllegalArgumentException.class, () -> wide.allocationBytes(0, 1));
        assertThrows(IllegalArgumentException.class, () -> wide.allocationBytes(1, -1));
    }

    @Test
    void rejectsOverflowInEachExtentTheAreaAndTheByteCount() {
        var extent = new ShaderStorageInfo(1, true, Float.MAX_VALUE, 1);
        var area = new ShaderStorageInfo(1, true, 65536f, 65536f);
        var bytes = new ShaderStorageInfo(Long.MAX_VALUE, true, 1, 1);
        assertThrows(ArithmeticException.class, () -> extent.allocationBytes(2, 1));
        assertThrows(ArithmeticException.class, () -> area.allocationBytes(65536, 65536));
        assertThrows(ArithmeticException.class, () -> bytes.allocationBytes(1, 2));
    }
}
