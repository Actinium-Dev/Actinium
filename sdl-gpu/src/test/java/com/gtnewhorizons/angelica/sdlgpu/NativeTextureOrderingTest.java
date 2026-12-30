package com.gtnewhorizons.angelica.sdlgpu;

import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.backend.VertexWriteReplaySetup;
import com.gtnewhorizons.angelica.sdlgpu.resource.TransferThread;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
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

    @Test
    void computeWritesOnlyTheSelectedVolumeMipAndVoxel() {
        int texture = texture(GL12.GL_TEXTURE_3D);
        backend.texStorage3D(GL12.GL_TEXTURE_3D, 2, GL11.GL_RGBA8, 2, 1, 4);
        backend.texSubImage3D(GL12.GL_TEXTURE_3D, 0, 0, 0, 0, 2, 1, 4, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE,
            pixels(RED, WHITE, 0, RED, WHITE, RED, 0, RED));
        backend.texSubImage3D(GL12.GL_TEXTURE_3D, 1, 0, 0, 0, 1, 1, 2, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels(RED, 0));
        int program = backend.createProgram();
        attach(program, GL43.GL_COMPUTE_SHADER, """
            #version 430 core
            layout(local_size_x = 1) in;
            layout(binding = 0, rgba8) writeonly uniform image3D dst;
            void main() { imageStore(dst, ivec3(0, 0, 1), vec4(1.0)); }
            """);
        use(program);
        backend.bindImageTexture(0, texture, 1, true, 0, GL15.GL_WRITE_ONLY, GL11.GL_RGBA8);
        try {
            backend.dispatchCompute(1, 1, 1);
            backend.memoryBarrier(GL42.GL_TEXTURE_UPDATE_BARRIER_BIT);
        } finally {
            backend.bindImageTexture(0, 0, 0, false, 0, GL15.GL_WRITE_ONLY, GL11.GL_RGBA8);
        }
        assertPixels(texture, 0, RED, WHITE, 0, RED, WHITE, RED, 0, RED);
        assertPixels(texture, 1, RED, WHITE);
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
        } finally {
            backend.bindImageTexture(0, 0, 0, false, 0, GL15.GL_READ_ONLY, GL11.GL_RGBA8);
            backend.bindImageTexture(1, 0, 0, false, 0, GL15.GL_READ_ONLY, GL11.GL_RGBA8);
        }
    }

    private int replayProgram(int image, int sampled, String samplerType, int unit) {
        return replayProgram(image, sampled, samplerType, unit, false);
    }

    private int replayProgram(int image, int sampled, String samplerType, int unit, boolean renamedArray) {
        String name = renamedArray ? "bitand[0]" : "src";
        int twin = backend.createProgram();
        attach(twin, GL43.GL_COMPUTE_SHADER, """
            #version 430 core
            layout(local_size_x = 64) in;
            uniform %s %s;
            layout(binding = 0, rgba8) writeonly uniform image2D dst;
            uniform ivec4 _vg_draw;
            uniform int _vg_invocationBase;
            void main() {
                if (_vg_invocationBase + int(gl_GlobalInvocationID.x) == 0)
                    imageStore(dst, ivec2(_vg_draw.x, 0), vec4(texelFetch(%s, ivec2(0), 0)));
            }
            """.formatted(samplerType, renamedArray ? "bitand[1]" : name, name));
        use(twin);
        int graphics = sampledProgram(Stage.FRAGMENT, "", "vec4(1.0)");
        backend.setVertexWriteReplay(graphics, new VertexWriteReplaySetup(twin, new String[0], new int[0],
            new IntSupplier[] {() -> image}, 1, new String[] {name}, new int[] {unit},
            new IntSupplier[] {() -> sampled}, new IntSupplier[1], 0, 0, 0));
        return graphics;
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void pendingVertexReplaySamplesBeforeTheStagingUpload(boolean renamedArray) {
        int output = colorTexture(0, 0);
        int buffer = backend.genBuffers();
        try {
            mapUnpackBuffer(buffer);
            int image = colorTexture(0, 0);
            int sampled = colorTexture(RED, RED);
            int graphics = replayProgram(image, sampled, "sampler2D", -1, renamedArray);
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

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aliasedReplaySamplersCanMoveIndependentlyBetweenQueuedDraws(boolean movedToStorage) {
        colorTarget();
        int image = colorTexture(0, 0);
        backend.activeTexture(GL13.GL_TEXTURE1);
        colorTexture(RED, RED);
        backend.activeTexture(GL13.GL_TEXTURE2);
        colorTexture(WHITE, WHITE);
        backend.activeTexture(GL13.GL_TEXTURE0);
        colorTexture(RED, RED);
        String name = movedToStorage ? "fetched" : "bitand[0]";
        String samplers = "uniform sampler2D " + (movedToStorage ? name : "bitand[1]") + ";\nuniform sampler2D src;\n";
        String sample = "vec4(1.0 - textureLod(src, vec2(.5), 0).g, texelFetch(" + name + ", ivec2(0), 0).gb, 1)";
        StringBuilder declarations = new StringBuilder(samplers);
        StringBuilder channels = new StringBuilder(sample);
        if (movedToStorage) {
            // Leave only the texelFetch input eligible for a read-only storage slot.
            for (int i = 0; i < 15; i++) {
                declarations.append("uniform sampler2D filtered").append(i).append(";\n");
                channels.append("+ textureLod(filtered").append(i).append(",vec2(.5),0).g");
            }
        }
        int twin = backend.createProgram();
        attach(twin, GL43.GL_COMPUTE_SHADER, """
            #version 430 core
            layout(local_size_x = 64) in;
            layout(binding = 0, rgba8) writeonly uniform image2D dst;
            uniform ivec4 _vg_draw;
            uniform int _vg_invocationBase;
            %s
            void main() {
                if (_vg_invocationBase + int(gl_GlobalInvocationID.x) == 0)
                    imageStore(dst, ivec2(_vg_draw.x / 3, 0), %s);
            }
            """.formatted(declarations, channels));
        use(twin);
        int graphics = sampledProgram(Stage.FRAGMENT, samplers, sample);
        backend.setVertexWriteReplay(graphics, new VertexWriteReplaySetup(twin, new String[0], new int[0],
            new IntSupplier[]{() -> image}, 1, new String[]{"src", name}, new int[]{1, 1},
            new IntSupplier[2], new IntSupplier[2], 0, 0, 0));
        try {
            backend.bufferData(GL15.GL_ARRAY_BUFFER, new float[]{-1,-1, 3,-1, -1,3, -1,-1, 3,-1, -1,3}, GL15.GL_STATIC_DRAW);
            int second = backend.getUniformLocation(graphics, name);
            backend.uniform1i(backend.getUniformLocation(graphics, "src"), 1);
            backend.uniform1i(second, 1);
            backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
            backend.uniform1iv(second, BufferUtils.createIntBuffer(1).put(0, 2));
            backend.drawArrays(GL11.GL_TRIANGLES, 3, 3);
            backend.memoryBarrier(GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT);
            assertPixels(image, 0, RED, WHITE);
            assertEquals(GL11.GL_NO_ERROR, backend.getError());
        } finally {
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
