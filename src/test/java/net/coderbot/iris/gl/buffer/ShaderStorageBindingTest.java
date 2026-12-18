package net.coderbot.iris.gl.buffer;

import it.unimi.dsi.fastutil.ints.Int2ObjectArrayMap;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertThrows;

class ShaderStorageBindingTest {
    @Test
    void checksSparseIndicesAgainstTheDeviceBindingCount() {
        var buffers = new Int2ObjectArrayMap<ShaderStorageInfo>();
        var info = new ShaderStorageInfo(16, false, 1, 1);
        buffers.put(7, info);
        ShaderStorageBufferHolder.checkBindings(buffers, 8);
        buffers.put(8, info);
        assertThrows(IllegalStateException.class, () -> ShaderStorageBufferHolder.checkBindings(buffers, 8));
        buffers.put(12, info);
        ShaderStorageBufferHolder.checkBindings(buffers, 13);
        assertThrows(IllegalStateException.class, () -> ShaderStorageBufferHolder.checkBindings(buffers, 12));
    }
}
