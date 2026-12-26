package com.gtnewhorizons.angelica.sdlgpu;

import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.backend.VertexWriteReplaySetup;
import com.gtnewhorizons.angelica.sdlgpu.resource.TransferThread;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.function.IntSupplier;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_TEXTUREUSAGE_COMPUTE_STORAGE_WRITE;

class NativeTextureOrderingTest extends MipSamplingFixture {
    private static final int RED = 0xFF0000FF;
    private static final int WHITE = 0xFFFFFFFF;

    private static ByteBuffer pixels(int... values) {
        ByteBuffer data = BufferUtils.createByteBuffer(values.length * Integer.BYTES);
        data.asIntBuffer().put(values);
        return data;
    }

    private int colorTexture(int first, int second) {
        int texture = texture(TARGET);
        backend.texImage2D(TARGET, 0, GL11.GL_RGBA8, 2, 1, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels(first, second));
        return texture;
    }

    private void attachColor(int texture, int level) {
        backend.framebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, TARGET, texture, level);
    }

    private void clearRed(int texture) {
        attachColor(texture, 0);
        backend.clearColor(1, 0, 0, 1);
        backend.clear(GL11.GL_COLOR_BUFFER_BIT);
    }

    private void assertPixels(int texture, int level, int... expected) {
        ByteBuffer result = BufferUtils.createByteBuffer(expected.length * Integer.BYTES);
        backend.getTextureImage(texture, level, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, result);
        int[] actual = new int[expected.length];
        result.asIntBuffer().get(actual);
        assertArrayEquals(expected, actual);
    }

    @Test
    void typedSubImagesNormalizeEachComponentIntoRgba8() {
        int texture = GLSMTextures.glGenTextures();
        try {
            GLSMTextures.glBindTexture(TARGET, texture);
            GLSMTextures.glTexImage2D(TARGET, 0, GL11.GL_RGBA8, 2, 1, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels(0, 0));
            var floats = BufferUtils.createFloatBuffer(5);
            floats.put(0f).put(1.5f).put(0.5f).put(-1f).put(0.25f).flip().position(1);
            GLSMTextures.glTexSubImage2D(TARGET, 0, 0, 0, 1, 1, GL11.GL_RGBA, GL11.GL_FLOAT, floats);
            var shorts = BufferUtils.createShortBuffer(4);
            shorts.put((short) 0xffff).put((short) 0).put((short) 0x3333).put((short) 0xcccc).flip();
            GLSMTextures.glTexSubImage2D(TARGET, 0, 1, 0, 1, 1, GL12.GL_BGRA, GL11.GL_UNSIGNED_SHORT, shorts);

            ByteBuffer result = BufferUtils.createByteBuffer(8).order(ByteOrder.BIG_ENDIAN);
            backend.getTextureImage(texture, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, result);
            assertEquals(0xff800040, result.getInt(0));
            assertEquals(0x3300ffcc, result.getInt(4));
            assertEquals(1, floats.position());
        } finally {
            GLSMTextures.glBindTexture(TARGET, 0);
            GLSMTextures.glDeleteTextures(texture);
        }
    }

    @Test
    void arrayLayerOffsetsIgnoreTrailingClientPixels() {
        int target = GL30.GL_TEXTURE_2D_ARRAY;
        int texture = texture(target);
        ByteBuffer input = pixels(0, RED, WHITE, 0, 0).position(Integer.BYTES);
        backend.texImage3D(target, 0, GL11.GL_RGBA8, 1, 1, 2, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, input);
        assertPixels(texture, 0, RED, WHITE);
        assertEquals(Integer.BYTES, input.position());
        assertEquals(16, input.remaining());
        input.limit(input.position() + 7);
        assertThrows(IllegalArgumentException.class, () -> backend.texSubImage3D(target, 0, 0, 0, 0,
            1, 1, 2, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, input));
    }

    @Test
    void onlyZeroOffsetAllocatesStorageWithoutAnUnpackBuffer() {
        int texture = texture(GL11.GL_TEXTURE_1D);
        backend.texImage1D(GL11.GL_TEXTURE_1D, 0, GL11.GL_RGBA8, 1, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, 0L);
        backend.texSubImage1D(GL11.GL_TEXTURE_1D, 0, 0, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels(RED));
        assertThrows(IllegalStateException.class, () -> backend.texImage1D(GL11.GL_TEXTURE_1D, 0,
            GL11.GL_RGBA8, 2, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, 4L));
        assertThrows(IllegalStateException.class, () -> backend.texSubImage1D(GL11.GL_TEXTURE_1D, 0,
            0, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, 4L));
        assertPixels(texture, 0, RED);
    }

    private void mapUnpackBuffer(int buffer) {
        // A large write starts the transfer thread while retaining a CPU copy for unpack reads.
        int size = 128 * 1024;
        backend.bindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, buffer);
        backend.bufferData(GL21.GL_PIXEL_UNPACK_BUFFER, size, GL15.GL_STREAM_DRAW);
        ByteBuffer data = backend.mapBufferRange(GL21.GL_PIXEL_UNPACK_BUFFER, 0, size,
            GL30.GL_MAP_WRITE_BIT | GL30.GL_MAP_INVALIDATE_BUFFER_BIT);
        data.putInt(0, RED).putInt(4, RED).putInt(8, WHITE);
        assertTrue(backend.unmapBuffer(GL21.GL_PIXEL_UNPACK_BUFFER));
    }

    private enum Upload { PBO, STAGING }

    private void replaceFirstPixel(int texture, Upload upload) {
        backend.bindTexture(TARGET, texture);
        if (upload == Upload.PBO) {
            backend.texSubImage2D(TARGET, 0, 0, 0, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, 8L);
        } else {
            var staging = backend.beginTextureStaging(0, 0, 0, 1, 1);
            staging.buffer().putInt(0, WHITE);
            assertTrue(backend.commitTextureStaging(staging));
        }
    }

    @ParameterizedTest @EnumSource(Upload.class)
    void transfersStayOrderedAroundSamplingAndClearingUnattachedTextures(Upload upload) {
        int output = colorTexture(0, 0);
        int buffer = backend.genBuffers();
        try {
            mapUnpackBuffer(buffer);
            int cleared = colorTexture(RED, RED);
            int sampled = texture(TARGET);
            long before = TransferThread.currentSeq();
            backend.texImage2D(TARGET, 0, GL11.GL_RGBA8, 2, 1, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, 0L);
            assertTrue(TransferThread.currentSeq() > before);
            attachColor(output, 0);
            int program = sampledProgram(Stage.FRAGMENT, "uniform sampler2D src;", "texelFetch(src, ivec2(0), 0)");
            backend.uniform1i(backend.getUniformLocation(program, "src"), 0);
            backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
            backend.clearTexImage(cleared, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE);
            replaceFirstPixel(sampled, upload);
            replaceFirstPixel(cleared, upload);
            backend.bindTexture(TARGET, sampled);
            backend.enable(GL11.GL_SCISSOR_TEST);
            try {
                backend.scissor(1, 0, 1, 1);
                backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
            } finally {
                backend.disable(GL11.GL_SCISSOR_TEST);
            }
            assertPixels(output, 0, RED, WHITE);
            assertPixels(sampled, 0, WHITE, RED);
            assertPixels(cleared, 0, WHITE, 0);

            before = TransferThread.currentSeq();
            replaceFirstPixel(sampled, upload);
            assertTrue(TransferThread.currentSeq() > before);
        } finally {
            backend.bindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
            backend.deleteBuffers(buffer);
        }
    }

    @Test
    void cachedVolumeUploadFollowsTheDrawAndTheClear() {
        int output = colorTexture(0, 0);
        int buffer = backend.genBuffers();
        try {
            mapUnpackBuffer(buffer);
            int source = texture(GL12.GL_TEXTURE_3D);
            backend.texImage3D(GL12.GL_TEXTURE_3D, 0, GL11.GL_RGBA8, 1, 1, 2, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, 0L);
            attachColor(output, 0);
            int program = sampledProgram(Stage.VERTEX, "uniform sampler3D src;", "texelFetch(src, ivec3(0, 0, 1), 0)");
            backend.uniform1i(backend.getUniformLocation(program, "src"), 0);
            backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
            backend.clearTexImage(source, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE);
            backend.texSubImage3D(GL12.GL_TEXTURE_3D, 0, 0, 0, 1, 1, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, 8L);
            assertPixels(output, 0, RED, RED);
            assertPixels(source, 0, 0, WHITE);
        } finally {
            backend.bindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
            backend.deleteBuffers(buffer);
        }
    }

    @Test
    void oneDimensionalBufferOffsetsAndClientWritesPreserveNeighborsAndMips() {
        int id = texture(GL11.GL_TEXTURE_1D);
        int buffer = backend.genBuffers();
        try {
            backend.bindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, buffer);
            backend.bufferData(GL21.GL_PIXEL_UNPACK_BUFFER, pixels(0, RED, WHITE, 0, RED, WHITE), GL15.GL_STREAM_DRAW);
            backend.texImage1D(GL11.GL_TEXTURE_1D, 0, GL11.GL_RGBA8, 4, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, 4L);
            backend.texSubImage1D(GL11.GL_TEXTURE_1D, 0, 2, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, 20L);
        } finally {
            backend.bindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
            backend.deleteBuffers(buffer);
        }
        backend.texSubImage1D(GL11.GL_TEXTURE_1D, 0, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels(0));
        backend.texImage1D(GL11.GL_TEXTURE_1D, 1, GL11.GL_RGBA8, 2, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels(WHITE, RED));
        assertPixels(id, 0, RED, 0, WHITE, RED);
        assertPixels(id, 1, WHITE, RED);
    }

    @Test
    void uploadReadsBufferUpdatesMadeAfterUnmapping() {
        int texture = texture(GL11.GL_TEXTURE_1D);
        int buffer = backend.genBuffers();
        try {
            backend.bindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, buffer);
            backend.bufferData(GL21.GL_PIXEL_UNPACK_BUFFER, 8L, GL15.GL_STREAM_DRAW);
            ByteBuffer mapped = backend.mapBufferRange(GL21.GL_PIXEL_UNPACK_BUFFER, 0, 8,
                GL30.GL_MAP_WRITE_BIT | GL30.GL_MAP_INVALIDATE_BUFFER_BIT);
            mapped.putInt(0, WHITE).putInt(4, RED);
            assertTrue(backend.unmapBuffer(GL21.GL_PIXEL_UNPACK_BUFFER));
            backend.texImage1D(GL11.GL_TEXTURE_1D, 0, GL11.GL_RGBA8, 2, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, 0L);
            backend.bufferSubData(GL21.GL_PIXEL_UNPACK_BUFFER, 4, pixels(0));
            backend.texSubImage1D(GL11.GL_TEXTURE_1D, 0, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, 4L);
        } finally {
            backend.bindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
            backend.deleteBuffers(buffer);
        }
        assertPixels(texture, 0, WHITE, 0);
    }

    @Test
    void nonzeroClearReplacesQueuedWritesAtTheSelectedMip() {
        int texture = texture(TARGET);
        backend.texStorage2D(TARGET, 2, GL11.GL_RGBA8, 4, 2);
        backend.texSubImage2D(TARGET, 0, 0, 0, 4, 2, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE,
            pixels(RED, RED, RED, RED, RED, RED, RED, RED));
        attachColor(texture, 1);
        backend.clearColor(1, 0, 0, 1);
        backend.clear(GL11.GL_COLOR_BUFFER_BIT);
        backend.texSubImage2D(TARGET, 1, 0, 0, 2, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels(WHITE, RED));

        ByteBuffer clear = pixels(0, 0x40302010, WHITE).position(4).limit(8);
        GLSMTextures.glClearTexImage(texture, 1, GL12.GL_BGRA, GL11.GL_UNSIGNED_BYTE, clear);
        backend.texSubImage2D(TARGET, 1, 1, 0, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels(WHITE));

        assertPixels(texture, 1, 0x40102030, WHITE);
        assertPixels(texture, 0, RED, RED, RED, RED, RED, RED, RED, RED);
        assertEquals(4, clear.position());
        assertEquals(8, clear.limit());
    }

    @Test
    void packedVolumeUploadUsesThePboRangeAndUnpackByteOrder() {
        int texture = texture(GL12.GL_TEXTURE_3D);
        int buffer = backend.genBuffers();
        try {
            backend.bindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, buffer);
            ByteBuffer data = BufferUtils.createByteBuffer(22).order(ByteOrder.BIG_ENDIAN);
            data.putShort(12, (short) 0xf05a).putShort(20, (short) 0x01f3);
            backend.bufferData(GL21.GL_PIXEL_UNPACK_BUFFER, data, GL15.GL_STREAM_DRAW);
            backend.pixelStorei(GL12.GL_UNPACK_IMAGE_HEIGHT, 2);
            backend.pixelStorei(GL12.GL_UNPACK_SKIP_IMAGES, 1);
            backend.pixelStorei(GL11.GL_UNPACK_SWAP_BYTES, 1);
            backend.texImage3D(GL12.GL_TEXTURE_3D, 0, GL11.GL_RGBA8, 1, 1, 2, 0, GL11.GL_RGBA, GL12.GL_UNSIGNED_SHORT_4_4_4_4, 4L);
            assertThrows(IllegalArgumentException.class, () -> backend.texSubImage3D(GL12.GL_TEXTURE_3D, 0,
                0, 0, 0, 1, 1, 2, GL11.GL_RGBA, GL12.GL_UNSIGNED_SHORT_4_4_4_4, 5L));
            assertThrows(IllegalArgumentException.class, () -> backend.texSubImage3D(GL12.GL_TEXTURE_3D, 0,
                0, 0, 0, 1, 1, 2, GL11.GL_RGBA, GL12.GL_UNSIGNED_SHORT_4_4_4_4, 0x1_0000_0004L));
        } finally {
            backend.pixelStorei(GL11.GL_UNPACK_SWAP_BYTES, 0);
            backend.pixelStorei(GL12.GL_UNPACK_SKIP_IMAGES, 0);
            backend.pixelStorei(GL12.GL_UNPACK_IMAGE_HEIGHT, 0);
            backend.bindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
            backend.deleteBuffers(buffer);
        }
        assertPixels(texture, 0, 0xaa5500ff, 0x33ff1100);
    }

    @Test
    void clearingArrayFromZeroRgbPreservesTheImplicitAlphaInEveryLayer() {
        int texture = texture(GL30.GL_TEXTURE_2D_ARRAY);
        backend.texStorage3D(GL30.GL_TEXTURE_2D_ARRAY, 1, GL11.GL_RGBA8, 1, 1, 2);
        ByteBuffer rgb = BufferUtils.createByteBuffer(3).put(new byte[3]).flip();
        backend.clearTexImage(texture, 0, GL11.GL_RGB, GL11.GL_UNSIGNED_BYTE, rgb);
        assertPixels(texture, 0, 0xff000000, 0xff000000);
        backend.clearTexImage(texture, 0, GL11.GL_RGB, GL11.GL_UNSIGNED_BYTE);
        assertPixels(texture, 0, 0, 0);

        backend.clearTexImage(texture, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels(WHITE));
        backend.clearTexSubImage(texture, 0, 0, 0, 1, 1, 1, 1, GL11.GL_ALPHA, GL11.GL_UNSIGNED_BYTE, null);
        assertPixels(texture, 0, WHITE, 0);
        backend.clearTexImage(texture, 0, GL11.GL_ALPHA, GL11.GL_UNSIGNED_BYTE);
        assertPixels(texture, 0, 0, 0);
    }

    @Test
    void invalidTextureClearsLatchTheFirstErrorAndPreservePixels() {
        int texture = colorTexture(RED, WHITE);
        GLSMTextures.glClearTexImage(texture, 0, GL11.GL_RGBA, GL12.GL_UNSIGNED_SHORT_5_6_5, pixels(0));
        GLSMTextures.glClearTexImage(texture, 0, GL11.GL_NONE, GL11.GL_UNSIGNED_BYTE, null);
        assertEquals(GL11.GL_INVALID_OPERATION, GLSMQueries.glGetError());
        assertEquals(GL11.GL_NO_ERROR, GLSMQueries.glGetError());

        GLSMTextures.glClearTexImage(texture, 0, GL11.GL_NONE, GL11.GL_UNSIGNED_BYTE, null);
        assertEquals(GL11.GL_INVALID_ENUM, GLSMQueries.glGetError());
        backend.clearTexSubImage(texture, 0, 0, 0, 0, 1, 1, 1, GL30.GL_RGBA_INTEGER, GL11.GL_UNSIGNED_BYTE, pixels(0));
        assertEquals(GL11.GL_INVALID_OPERATION, GLSMQueries.glGetError());
        assertEquals(GL11.GL_NO_ERROR, GLSMQueries.glGetError());
        assertPixels(texture, 0, RED, WHITE);
    }

    @Test
    void integerAlphaClearsAndUploadsLeaveRgbZero() {
        int texture = texture(GL12.GL_TEXTURE_3D);
        backend.texStorage3D(GL12.GL_TEXTURE_3D, 2, GL30.GL_RGBA8UI, 2, 2, 4);
        ByteBuffer alpha = BufferUtils.createByteBuffer(1).put(0, (byte) 1);
        backend.clearTexImage(texture, 1, GL30.GL_ALPHA_INTEGER, GL11.GL_UNSIGNED_BYTE, alpha);
        alpha.put(0, (byte) 37);
        backend.texSubImage3D(GL12.GL_TEXTURE_3D, 1, 0, 0, 1, 1, 1, 1, GL30.GL_ALPHA_INTEGER, GL11.GL_UNSIGNED_BYTE, alpha);

        ByteBuffer result = BufferUtils.createByteBuffer(8);
        backend.getTextureImage(texture, 1, GL30.GL_RGBA_INTEGER, GL11.GL_UNSIGNED_BYTE, result);
        byte[] actual = new byte[8];
        result.get(0, actual);
        assertArrayEquals(new byte[]{0, 0, 0, 1, 0, 0, 0, 37}, actual);
    }

    @ParameterizedTest
    @CsvSource({"true, 0", "false, 0", "true, 1", "false, 1"})
    void volumeAndSliceStoresKeepBothPixels(boolean volumeFirst, int volumeLayer) {
        int texture = texture(GL12.GL_TEXTURE_3D);
        backend.texStorage3D(GL12.GL_TEXTURE_3D, 2, GL30.GL_RGBA8UI, 4, 2, 4);
        int[] input = {0x10203040, 0x50607080, 0x11223344, 0x55667788};
        int volumeUnit = volumeFirst ? 0 : 1;
        int sliceUnit = 1 - volumeUnit;
        String volume = "layout(binding=" + volumeUnit + ", rgba8ui) writeonly uniform uimage3D volumeDst;\n";
        String slice = "layout(binding=" + sliceUnit + ", rgba8ui) writeonly uniform uimage2D sliceDst;\n";
        String writeVolume = "imageStore(volumeDst, ivec3(0, 0, " + volumeLayer + "), uvec4(255, 0, 0, 255));\n";
        String writeSlice = "imageStore(sliceDst, ivec2(1, 0), uvec4(255));\n";
        int program = backend.createProgram();
        attach(program, GL43.GL_COMPUTE_SHADER, "#version 430 core\nlayout(local_size_x=1) in;\n"
            + (volumeFirst ? volume + slice : slice + volume) + "void main() {\n"
            + (volumeFirst ? writeVolume + writeSlice : writeSlice + writeVolume) + "}");
        use(program);
        try {
            for (int sliceLayer : new int[]{1, 0, 1}) {
                backend.texSubImage3D(GL12.GL_TEXTURE_3D, 1, 0, 0, 0, 2, 1, 2, GL30.GL_RGBA_INTEGER, GL11.GL_UNSIGNED_BYTE, pixels(input));
                for (int unit = 0; unit < 2; unit++) {
                    backend.bindImageTexture(unit, texture, 1, unit == volumeUnit, unit == sliceUnit ? sliceLayer : 0,
                        GL15.GL_WRITE_ONLY, GL30.GL_RGBA8UI);
                }
                backend.dispatchCompute(1, 1, 1);
                backend.memoryBarrier(GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT | GL42.GL_TEXTURE_UPDATE_BARRIER_BIT);
                int[] expected = input.clone();
                expected[2 * volumeLayer] = RED;
                expected[2 * sliceLayer + 1] = WHITE;
                assertIntegerMip(texture, expected);
            }
        } finally {
            for (int unit = 0; unit < 2; unit++) backend.bindImageTexture(unit, 0, 0, false, 0, GL15.GL_WRITE_ONLY, GL30.GL_RGBA8UI);
        }
    }

    @Test
    void sharedVolumeStoresPreserveSliceSizeAndMultipleWrites() {
        int texture = texture(GL12.GL_TEXTURE_3D);
        backend.texStorage3D(GL12.GL_TEXTURE_3D, 1, GL30.GL_R32F, 3, 1, 2);
        backend.clearTexImage(texture, 0, GL11.GL_RED, GL11.GL_FLOAT);
        int program = backend.createProgram();
        attach(program, GL43.GL_COMPUTE_SHADER, """
            #version 430 core
            layout(local_size_x=1) in;
            layout(binding=0, r32f) writeonly uniform image2D sliceDst;
            layout(binding=1, r32f) writeonly uniform image3D volumeDst;
            void main() {
                imageStore(sliceDst, ivec2(0), vec4(0.25));
                imageStore(volumeDst, ivec3(1, 0, 1), vec4(0.5));
                imageStore(sliceDst, imageSize(sliceDst) - 1, vec4(0.75));
            }
            """);
        use(program);
        backend.bindImageTexture(0, texture, 0, false, 1, GL15.GL_WRITE_ONLY, GL30.GL_R32F);
        backend.bindImageTexture(1, texture, 0, true, 0, GL15.GL_WRITE_ONLY, GL30.GL_R32F);
        try {
            backend.dispatchCompute(1, 1, 1);
            backend.memoryBarrier(GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT | GL42.GL_TEXTURE_UPDATE_BARRIER_BIT);
        } finally {
            for (int unit = 0; unit < 2; unit++) backend.bindImageTexture(unit, 0, 0, false, 0, GL15.GL_WRITE_ONLY, GL30.GL_R32F);
        }
        ByteBuffer result = BufferUtils.createByteBuffer(6 * Float.BYTES);
        backend.getTextureImage(texture, 0, GL11.GL_RED, GL11.GL_FLOAT, result);
        float[] actual = new float[6];
        result.asFloatBuffer().get(actual);
        assertArrayEquals(new float[]{0, 0, 0, 0.25f, 0.5f, 0.75f}, actual);
    }

    @Test
    void overlappingReadWriteSliceRejectsDispatchBeforeEitherStore() {
        int texture = texture(GL12.GL_TEXTURE_3D);
        backend.texStorage3D(GL12.GL_TEXTURE_3D, 2, GL30.GL_RGBA8UI, 4, 2, 4);
        int[] input = {0x10203040, 0x50607080, 0x11223344, 0x55667788};
        backend.texSubImage3D(GL12.GL_TEXTURE_3D, 1, 0, 0, 0, 2, 1, 2, GL30.GL_RGBA_INTEGER, GL11.GL_UNSIGNED_BYTE, pixels(input));
        int program = backend.createProgram();
        attach(program, GL43.GL_COMPUTE_SHADER, """
            #version 430 core
            layout(local_size_x=1) in;
            layout(binding=0, rgba8ui) writeonly uniform uimage3D volumeDst;
            layout(binding=1, rgba8ui) uniform uimage2D sliceDst;
            void main() {
                imageStore(volumeDst, ivec3(0), uvec4(255, 0, 0, 255));
                imageStore(sliceDst, ivec2(1, 0), imageLoad(sliceDst, ivec2(0)));
            }
            """);
        use(program);
        backend.bindImageTexture(0, texture, 1, true, 0, GL15.GL_WRITE_ONLY, GL30.GL_RGBA8UI);
        backend.bindImageTexture(1, texture, 1, false, 1, GL15.GL_READ_WRITE, GL30.GL_RGBA8UI);
        try {
            backend.dispatchCompute(1, 1, 1);
            backend.memoryBarrier(GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT | GL42.GL_TEXTURE_UPDATE_BARRIER_BIT);
            assertIntegerMip(texture, input);
            backend.bindImageTexture(0, texture, 0, true, 0, GL15.GL_WRITE_ONLY, GL30.GL_RGBA8UI);
            backend.dispatchCompute(1, 1, 1);
            backend.memoryBarrier(GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT | GL42.GL_TEXTURE_UPDATE_BARRIER_BIT);
            assertIntegerMip(texture, input[0], input[1], input[2], input[2]);
        } finally {
            for (int unit = 0; unit < 2; unit++) backend.bindImageTexture(unit, 0, 0, false, 0, GL15.GL_WRITE_ONLY, GL30.GL_RGBA8UI);
        }
    }

    private void assertIntegerMip(int texture, int... expected) {
        ByteBuffer result = BufferUtils.createByteBuffer(expected.length * Integer.BYTES);
        backend.getTextureImage(texture, 1, GL30.GL_RGBA_INTEGER, GL11.GL_UNSIGNED_BYTE, result);
        int[] actual = new int[expected.length];
        result.asIntBuffer().get(actual);
        assertArrayEquals(expected, actual);
    }

    @Test
    void volumeImageWritesPreserveTheOtherSliceAndMip() {
        int texture = texture(GL12.GL_TEXTURE_3D);
        backend.texStorage3D(GL12.GL_TEXTURE_3D, 3, GL30.GL_RGBA8UI, 2, 2, 4);
        backend.clearTexImage(texture, 2, GL30.GL_RGBA_INTEGER, GL11.GL_UNSIGNED_BYTE, pixels(WHITE));
        backend.clearTexImage(texture, 1, GL30.GL_RGBA_INTEGER, GL11.GL_UNSIGNED_BYTE, pixels(RED));
        int program = backend.createProgram();
        attach(program, GL43.GL_COMPUTE_SHADER, """
            #version 430 core
            layout(local_size_x = 1) in;
            layout(binding = 0, rgba8ui) writeonly uniform uimage3D dst;
            void main() { imageStore(dst, ivec3(0, 0, 1), uvec4(0, 255, 0, 255)); }
            """);
        use(program);
        backend.bindImageTexture(0, texture, 1, true, 0, GL15.GL_WRITE_ONLY, GL30.GL_RGBA8UI);
        try {
            backend.dispatchCompute(1, 1, 1);
            backend.memoryBarrier(GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT | GL42.GL_TEXTURE_UPDATE_BARRIER_BIT);
        } finally {
            backend.bindImageTexture(0, 0, 0, false, 0, GL15.GL_WRITE_ONLY, GL30.GL_RGBA8UI);
        }

        ByteBuffer result = BufferUtils.createByteBuffer(8);
        backend.getTextureImage(texture, 1, GL30.GL_RGBA_INTEGER, GL11.GL_UNSIGNED_BYTE, result);
        assertEquals(RED, result.getInt(0));
        assertEquals(0xff00ff00, result.getInt(4));
        backend.clearTexImage(texture, 1, GL30.GL_RGBA_INTEGER, GL11.GL_UNSIGNED_BYTE, null);
        backend.getTextureImage(texture, 1, GL30.GL_RGBA_INTEGER, GL11.GL_UNSIGNED_BYTE, result);
        assertEquals(0L, result.getLong(0));
        backend.getTextureImage(texture, 2, GL30.GL_RGBA_INTEGER, GL11.GL_UNSIGNED_BYTE, result);
        assertEquals(WHITE, result.getInt(0));
    }

    @Test
    void volumeBufferOffsetsHonorSliceSpacingAndCheckTheLastByte() {
        int id = texture(GL12.GL_TEXTURE_3D);
        int buffer = backend.genBuffers();
        try {
            backend.bindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, buffer);
            backend.bufferData(GL21.GL_PIXEL_UNPACK_BUFFER, pixels(0, WHITE, 0, 0, 0, RED, WHITE, 0, 0, WHITE, RED), GL15.GL_STREAM_DRAW);
            backend.pixelStorei(GL12.GL_UNPACK_IMAGE_HEIGHT, 2);
            backend.pixelStorei(GL12.GL_UNPACK_SKIP_IMAGES, 1);
            backend.texImage3D(GL12.GL_TEXTURE_3D, 0, GL11.GL_RGBA8, 2, 1, 2, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, 4L);
            assertThrows(IllegalArgumentException.class, () -> backend.texSubImage3D(GL12.GL_TEXTURE_3D,
                0, 0, 0, 0, 2, 1, 2, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, 5L));
            backend.pixelStorei(GL12.GL_UNPACK_SKIP_IMAGES, 0);
            backend.texSubImage3D(GL12.GL_TEXTURE_3D, 0, 1, 0, 1, 1, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, 4L);
        } finally {
            backend.pixelStorei(GL12.GL_UNPACK_IMAGE_HEIGHT, 0);
            backend.pixelStorei(GL12.GL_UNPACK_SKIP_IMAGES, 0);
            backend.bindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
            backend.deleteBuffers(buffer);
        }
        backend.texImage3D(GL12.GL_TEXTURE_3D, 1, GL11.GL_RGBA8, 1, 1, 1, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels(RED));
        assertPixels(id, 0, RED, WHITE, WHITE, WHITE);
        assertPixels(id, 1, RED);
    }

    private enum Write { SUB_IMAGE, STAGING, CLEAR_IMAGE, CLEAR_SUB_IMAGE, COMPUTE_STORE }

    @ParameterizedTest @EnumSource(Write.class)
    void laterTextureWritePreservesOnlyTheUncoveredClear(Write write) {
        int texture = colorTexture(0, 0);
        clearRed(texture);
        switch (write) {
            case SUB_IMAGE -> backend.texSubImage2D(TARGET, 0, 0, 0, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels(WHITE));
            case STAGING -> {
                var staging = backend.beginTextureStaging(0, 0, 0, 1, 1);
                staging.buffer().putInt(0, WHITE);
                assertTrue(backend.commitTextureStaging(staging));
            }
            case CLEAR_IMAGE -> backend.clearTexImage(texture, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE);
            case CLEAR_SUB_IMAGE -> backend.clearTexSubImage(texture, 0, 0, 0, 0, 1, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels(WHITE));
            case COMPUTE_STORE -> {
                int program = backend.createProgram();
                attach(program, GL43.GL_COMPUTE_SHADER, """
                    #version 430 core
                    layout(local_size_x = 1) in;
                    layout(binding = 0, rgba8) writeonly uniform image2D dst;
                    void main() { imageStore(dst, ivec2(0), vec4(1.0)); }
                    """);
                use(program);
                backend.bindImageTexture(0, texture, 0, false, 0, GL15.GL_WRITE_ONLY, GL11.GL_RGBA8);
                try {
                    backend.dispatchCompute(1, 1, 1);
                    backend.memoryBarrier(GL42.GL_TEXTURE_UPDATE_BARRIER_BIT);
                } finally {
                    backend.bindImageTexture(0, 0, 0, false, 0, GL15.GL_WRITE_ONLY, GL11.GL_RGBA8);
                }
            }
        }
        if (write == Write.CLEAR_IMAGE) assertPixels(texture, 0, 0, 0);
        else assertPixels(texture, 0, WHITE, RED);
    }

    @Test
    void promotedAttachmentLoadsUploadedTexelsOutsideTheScissor() {
        int texture = colorTexture(WHITE, WHITE);
        var resources = backend.getResourceManager();
        long initial = resources.getTextureHandle(texture);
        long promoted = resources.ensureTextureUsage(texture, SDL_GPU_TEXTUREUSAGE_COMPUTE_STORAGE_WRITE);
        assertNotEquals(initial, promoted);
        attachColor(texture, 0);
        sampledProgram(Stage.FRAGMENT, "", "vec4(1, 0, 0, 1)");
        backend.enable(GL11.GL_SCISSOR_TEST);
        try {
            backend.scissor(0, 0, 1, 1);
            backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
        } finally {
            backend.disable(GL11.GL_SCISSOR_TEST);
        }
        assertPixels(texture, 0, RED, WHITE);
    }

    @Test
    void promotionTransfersTheClearAndKeepsTheAttachedMipSize() {
        int texture = texture(TARGET);
        backend.texParameteri(TARGET, GL12.GL_TEXTURE_MAX_LEVEL, 1);
        backend.texImage2D(TARGET, 0, GL11.GL_RGBA8, 4, 2, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
        clearRed(texture);
        attachColor(texture, 1);
        var resources = backend.getResourceManager();
        long original = resources.getTextureHandle(texture);
        long promoted = resources.ensureTextureUsage(texture, SDL_GPU_TEXTUREUSAGE_COMPUTE_STORAGE_WRITE);
        assertNotEquals(original, promoted);
        backend.texParameteri(TARGET, GL12.GL_TEXTURE_MAX_LEVEL, 2);
        backend.texImage2D(TARGET, 2, GL11.GL_RGBA8, 1, 1, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
        assertNotEquals(promoted, resources.getTextureHandle(texture));
        var fbo = resources.getFbo(backend.getInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING));
        assertEquals(2, fbo.width);
        assertEquals(1, fbo.height);
        backend.generateTextureMipmap(texture);
        assertPixels(texture, 1, RED, RED);
    }

    @ParameterizedTest @EnumSource(Stage.class)
    void samplerSeesTheClearOnAnotherTexture(Stage stage) {
        int output = colorTexture(0, 0);
        int source = colorTexture(WHITE, WHITE);
        clearRed(source);
        attachColor(output, 0);
        texture(GL30.GL_TEXTURE_2D_ARRAY);
        backend.texImage3D(GL30.GL_TEXTURE_2D_ARRAY, 0, GL11.GL_RGBA8, 1, 1, 1, 0,
            GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels(WHITE));
        sampledProgram(stage, "uniform sampler2D src;", "texelFetch(src, ivec2(0), 0)");
        assertSample(stage, 1f, 0f, 0f, 1f);
    }

    @Test
    void fragmentImageLoadFollowsClearsAndRebinding() {
        // Release a read-back volume so the first storage copies can reuse its allocation.
        int volume = backend.genTextures();
        try {
            backend.bindTexture(GL12.GL_TEXTURE_3D, volume);
            backend.texImage3D(GL12.GL_TEXTURE_3D, 0, GL11.GL_RGBA8, 1, 1, 2, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels(WHITE, RED));
            assertPixels(volume, 0, WHITE, RED);
        } finally {
            backend.deleteTextures(volume);
        }

        int output = colorTexture(0, 0);
        int first = colorTexture(WHITE, WHITE);
        int second = colorTexture(0, 0);
        clearRed(first);
        attachColor(second, 0);
        backend.clearColor(0, 1, 0, 1);
        backend.clear(GL11.GL_COLOR_BUFFER_BIT);
        attachColor(output, 0);
        int program = sampledProgram(Stage.FRAGMENT, "layout(rgba8, binding=1) readonly uniform image2D src;",
            "imageLoad(src, ivec2(1, 0))");
        try {
            backend.bindImageTexture(1, second, 0, false, 0, GL15.GL_READ_ONLY, GL11.GL_RGBA8);
            backend.bindImageTexture(0, first, 0, false, 0, GL15.GL_READ_ONLY, GL11.GL_RGBA8);
            assertSample(Stage.FRAGMENT, 0f, 1f, 0f, 1f);
            backend.uniform1i(backend.getUniformLocation(program, "src"), 0);
            assertSample(Stage.FRAGMENT, 1f, 0f, 0f, 1f);
            backend.bindImageTexture(0, second, 0, false, 0, GL15.GL_READ_ONLY, GL11.GL_RGBA8);
            assertSample(Stage.FRAGMENT, 0f, 1f, 0f, 1f);
            assertPixels(first, 0, RED, RED);
            clearRed(second);
            attachColor(output, 0);
            assertSample(Stage.FRAGMENT, 1f, 0f, 0f, 1f);
        } finally {
            backend.bindImageTexture(0, 0, 0, false, 0, GL15.GL_READ_ONLY, GL11.GL_RGBA8);
            backend.bindImageTexture(1, 0, 0, false, 0, GL15.GL_READ_ONLY, GL11.GL_RGBA8);
        }
    }

    private int replayProgram(int image, int sampled, String samplerType, int unit) {
        int twin = backend.createProgram();
        attach(twin, GL43.GL_COMPUTE_SHADER, """
            #version 430 core
            layout(local_size_x = 64) in;
            uniform %s src;
            layout(binding = 0, rgba8) writeonly uniform image2D dst;
            uniform ivec4 _vg_draw;
            uniform int _vg_invocationBase;
            void main() {
                if (_vg_invocationBase + int(gl_GlobalInvocationID.x) == 0)
                    imageStore(dst, ivec2(_vg_draw.x, 0), vec4(texelFetch(src, ivec2(0), 0)));
            }
            """.formatted(samplerType));
        use(twin);
        int graphics = sampledProgram(Stage.FRAGMENT, "", "vec4(1.0)");
        backend.setVertexWriteReplay(graphics, new VertexWriteReplaySetup(twin, new String[0], new int[0],
            new IntSupplier[] {() -> image}, 1, new String[] {"src"}, new int[] {unit},
            new IntSupplier[] {() -> sampled}, new IntSupplier[1], 0, 0, 0));
        return graphics;
    }

    @Test
    void pendingVertexReplaySamplesBeforeTheStagingUpload() {
        int output = colorTexture(0, 0);
        int buffer = backend.genBuffers();
        try {
            mapUnpackBuffer(buffer);
            int image = colorTexture(0, 0);
            int sampled = colorTexture(RED, RED);
            int graphics = replayProgram(image, sampled, "sampler2D", -1);
            try {
                attachColor(output, 0);
                backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
                replaceFirstPixel(sampled, Upload.STAGING);
                assertPixels(image, 0, RED, 0);
                assertPixels(sampled, 0, WHITE, RED);
            } finally {
                backend.setVertexWriteReplay(graphics, null);
            }
        } finally {
            backend.bindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
            backend.deleteBuffers(buffer);
        }
    }

    @Test
    void attachingAnIntegerSamplerReplaysTheDrawBeforeReplacingTheHandle() {
        int output = colorTexture(0, 0);
        int image = colorTexture(0, 0);
        int sampled = texture(TARGET);
        backend.texImage2D(TARGET, 0, GL30.GL_R32UI, 1, 1, 0, GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_INT, pixels(1));
        int graphics = replayProgram(image, sampled, "usampler2D", -1);
        try {
            attachColor(output, 0);
            backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
            var resources = backend.getResourceManager();
            long original = resources.getTextureHandle(sampled);
            attachColor(sampled, 0);
            long promoted = resources.getTextureHandle(sampled);
            assertNotEquals(original, promoted);
            assertTrue(resources.isTextureContentDefined(promoted));
            assertPixels(image, 0, RED, 0);
        } finally {
            backend.setVertexWriteReplay(graphics, null);
        }
    }

    private enum ReplayClear { BEFORE_DRAW, BEFORE_SAMPLE, AFTER_DRAW, SCISSORED, SAMPLER }

    @ParameterizedTest @EnumSource(ReplayClear.class)
    void vertexReplayUsesTheImageAndSamplerAtDrawTime(ReplayClear clear) {
        int output = colorTexture(0, 0);
        int image = colorTexture(0, 0);
        int sampled = colorTexture(WHITE, WHITE);
        int graphics = replayProgram(image, sampled, "sampler2D", -1);
        try {
            if (clear == ReplayClear.BEFORE_DRAW || clear == ReplayClear.BEFORE_SAMPLE) clearRed(image);
            attachColor(clear == ReplayClear.SCISSORED ? image : output, 0);
            backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
            switch (clear) {
                case BEFORE_DRAW -> assertPixels(image, 0, WHITE, RED);
                case BEFORE_SAMPLE -> {
                    int reader = sampledProgram(Stage.FRAGMENT, "uniform sampler2D imageTexture;",
                        "texelFetch(imageTexture, ivec2(0), 0)");
                    backend.uniform1i(backend.getUniformLocation(reader, "imageTexture"), 0);
                    backend.bindTexture(TARGET, image);
                    assertSample(Stage.FRAGMENT, 1f, 1f, 1f, 1f);
                    assertPixels(image, 0, WHITE, RED);
                }
                case AFTER_DRAW, SCISSORED, SAMPLER -> {
                    if (clear == ReplayClear.SCISSORED) {
                        backend.enable(GL11.GL_SCISSOR_TEST);
                        backend.scissor(0, 0, 1, 1);
                    }
                    clearRed(clear == ReplayClear.SAMPLER ? sampled : image);
                    backend.memoryBarrier(GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT);
                    if (clear == ReplayClear.SAMPLER) assertPixels(image, 0, WHITE, 0);
                    else assertPixels(image, 0, RED, clear == ReplayClear.SCISSORED ? WHITE : RED);
                }
            }
        } finally {
            backend.disable(GL11.GL_SCISSOR_TEST);
            backend.setVertexWriteReplay(graphics, null);
        }
    }

    @Test
    void vertexReplayRestoresOnlyTheTextureTargetItSampled() {
        int output = colorTexture(0, 0);
        int image = colorTexture(0, 0);
        int captured = colorTexture(RED, RED);
        int current = colorTexture(WHITE, WHITE);
        int array = texture(GL30.GL_TEXTURE_2D_ARRAY);
        backend.texImage3D(GL30.GL_TEXTURE_2D_ARRAY, 0, GL11.GL_RGBA8, 1, 1, 1, 0,
            GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels(WHITE));
        int graphics = replayProgram(image, captured, "sampler2D", 0);
        try {
            attachColor(output, 0);
            backend.bindTexture(TARGET, captured);
            backend.bindTexture(GL30.GL_TEXTURE_2D_ARRAY, array);
            backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
            backend.bindTexture(TARGET, current);
            backend.memoryBarrier(GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT);
            assertPixels(image, 0, RED, 0);
            assertEquals(current, backend.getInteger(GL11.GL_TEXTURE_BINDING_2D));
            assertEquals(array, backend.getInteger(GL30.GL_TEXTURE_BINDING_2D_ARRAY));
        } finally {
            backend.setVertexWriteReplay(graphics, null);
        }
    }
}
