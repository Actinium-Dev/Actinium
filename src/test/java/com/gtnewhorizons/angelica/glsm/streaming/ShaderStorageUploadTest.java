package com.gtnewhorizons.angelica.glsm.streaming;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ShaderStorageUploadTest extends StubRenderBackend {
    private final ByteArrayOutputStream uploaded = new ByteArrayOutputStream();
    private long zeroOffset;
    private long zeroLength;

    @Override
    public void bufferSubData(int target, long offset, ByteBuffer data) {
        assertEquals(uploaded.size(), offset);
        byte[] bytes = new byte[data.remaining()];
        data.get(bytes);
        uploaded.write(bytes, 0, bytes.length);
    }

    @Override
    public void clearBufferSubData(int target, int internalFormat, long offset, long size, int format, int type, ByteBuffer data) {
        assertEquals(0, data.get(data.position()));
        zeroOffset = offset;
        zeroLength = size;
    }

    @Test
    void initializesAChunkedFileAndClearsTheEntireWideTail() throws IOException {
        long capacity = 1L << 32;
        byte[] seed = new byte[1024 * 1024 + 5];
        Arrays.fill(seed, (byte) 0x79);
        try (var input = new DataInputStream(new ByteArrayInputStream(seed))) {
            initializeShaderStorage(capacity, seed.length, input);
        }
        assertArrayEquals(Arrays.copyOf(seed, seed.length + 3), uploaded.toByteArray());
        assertEquals(uploaded.size(), zeroOffset);
        assertEquals(capacity, zeroOffset + zeroLength);
    }

    @Test
    void clearsAnUnseededBufferWithoutAllocatingAHostMirror() throws IOException {
        long capacity = 1L << 32;
        initializeShaderStorage(capacity, 0, null);
        assertEquals(0, uploaded.size());
        assertEquals(0, zeroOffset);
        assertEquals(capacity, zeroLength);
    }

    @Test
    void rejectsFilesWhoseLengthChangedAfterOpening() {
        byte[] seed = {1, 2, 3, 4, 5};
        for (int length : new int[]{seed.length - 1, seed.length + 1}) {
            assertThrows(IOException.class, () -> {
                try (var input = new DataInputStream(new ByteArrayInputStream(seed))) {
                    initializeShaderStorage(16, length, input);
                }
            });
        }
    }
}
