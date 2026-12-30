package com.gtnewhorizons.angelica.sdlgpu;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL44;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.opengl.GL43.GL_SHADER_STORAGE_BUFFER;

class NativeStorageLengthTest extends MipSamplingFixture {
    enum Source { MUTABLE_SIZE, MUTABLE_DATA, IMMUTABLE_SIZE, IMMUTABLE_DATA, NAMED_SIZE, NAMED_DATA, INVALIDATE, TAIL }

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3})
    void smallStoresRetainTheirLogicalSizeAndContents(int bytes) {
        int storage = backend.genBuffers();
        try {
            backend.bindBuffer(GL_SHADER_STORAGE_BUFFER, storage);
            var input = BufferUtils.createByteBuffer(bytes);
            while (input.hasRemaining()) input.put((byte) input.remaining());
            backend.bufferStorage(GL_SHADER_STORAGE_BUFFER, input.flip(), 0);
            assertEquals(input.remaining(), backend.getBoundBufferSize(GL_SHADER_STORAGE_BUFFER));
            var actual = BufferUtils.createByteBuffer(bytes);
            backend.getBufferSubData(GL_SHADER_STORAGE_BUFFER, 0, actual);
            assertEquals(input, actual.rewind());
        } finally {
            backend.deleteBuffers(storage);
        }
    }

    @ParameterizedTest
    @EnumSource(Source.class)
    void runtimeArraysSeeOnlyTheAllocatedBytes(Source source) {
        int storage = backend.genBuffers();
        try {
            colorTarget();
            backend.bindBufferBase(GL_SHADER_STORAGE_BUFFER, 3, storage);
            var data = BufferUtils.createByteBuffer(7 * Integer.BYTES + (source == Source.TAIL ? 3 : 0));
            data.asIntBuffer().put(new int[]{-1, 11, 12, 13, 14, 15, 16});
            data.position(Integer.BYTES);
            switch (source) {
                case MUTABLE_SIZE -> {
                    backend.bufferData(GL_SHADER_STORAGE_BUFFER, data.remaining(), GL15.GL_DYNAMIC_DRAW);
                    backend.bufferSubData(GL_SHADER_STORAGE_BUFFER, 0, data);
                }
                case MUTABLE_DATA, TAIL -> backend.bufferData(GL_SHADER_STORAGE_BUFFER, data, GL15.GL_DYNAMIC_DRAW);
                case IMMUTABLE_SIZE -> {
                    backend.bufferStorage(GL_SHADER_STORAGE_BUFFER, data.remaining(), GL44.GL_DYNAMIC_STORAGE_BIT);
                    backend.bufferSubData(GL_SHADER_STORAGE_BUFFER, 0, data);
                }
                case IMMUTABLE_DATA -> backend.bufferStorage(GL_SHADER_STORAGE_BUFFER, data, 0);
                case NAMED_SIZE -> {
                    backend.namedBufferData(storage, data.remaining(), GL15.GL_DYNAMIC_DRAW);
                    backend.namedBufferSubData(storage, 0, data);
                }
                case NAMED_DATA -> {
                    backend.bufferData(GL_SHADER_STORAGE_BUFFER, 64, GL15.GL_DYNAMIC_DRAW);
                    backend.namedBufferData(storage, data, GL15.GL_DYNAMIC_DRAW);
                }
                case INVALIDATE -> {
                    backend.bufferData(GL_SHADER_STORAGE_BUFFER, data.remaining(), GL15.GL_DYNAMIC_DRAW);
                    var mapping = backend.mapBufferRange(GL_SHADER_STORAGE_BUFFER, 0, data.remaining(),
                        GL30.GL_MAP_WRITE_BIT | GL30.GL_MAP_INVALIDATE_BUFFER_BIT);
                    assertNotNull(mapping);
                    mapping.put(data.duplicate());
                    assertTrue(backend.unmapBuffer(GL_SHADER_STORAGE_BUFFER));
                }
            }
            assertEquals(data.remaining(), backend.getBoundBufferSize(GL_SHADER_STORAGE_BUFFER));
            for (Stage stage : Stage.values()) {
                sampledProgram(stage, "layout(std430,binding=3) readonly buffer Values { int header; int items[]; };",
                    "vec4(float(header), float(items[0]), float(items[4]), float(items.length()))");
                assertSample(stage, 11, 12, 16, 5);
            }
        } finally {
            backend.deleteBuffers(storage);
        }
    }
}
