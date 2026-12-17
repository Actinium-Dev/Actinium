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
}
