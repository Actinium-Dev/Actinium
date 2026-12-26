package com.gtnewhorizons.angelica.glsm.suite;

import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.backend.RenderBackend;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;

import java.nio.IntBuffer;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Exercises the same public state and transfer operations on the active graphics device. */
public interface BackendStateSuite {
    @Test
    default void generatedNamesStayWithinTheRequestedSlice() {
        checkNames(RENDER_BACKEND::genTextures, RENDER_BACKEND::deleteTextures);
        checkNames(RENDER_BACKEND::genQueries, RENDER_BACKEND::deleteQueries);
    }

    private static void checkNames(Consumer<IntBuffer> generate, IntConsumer delete) {
        IntBuffer ids = BufferUtils.createIntBuffer(4).put(0, -1).put(3, -2);
        ids.position(1).limit(3);
        generate.accept(ids);
        try {
            assertEquals(1, ids.position());
            assertEquals(3, ids.limit());
            assertNotEquals(0, ids.get(1));
            assertNotEquals(0, ids.get(2));
            assertNotEquals(ids.get(1), ids.get(2));
            assertEquals(-1, ids.get(0));
            assertEquals(-2, ids.duplicate().clear().get(3));
        } finally {
            delete.accept(ids.get(1));
            delete.accept(ids.get(2));
        }
    }

    @Test
    default void typedUploadsAndReadbacksUseByteOffsetsAndPreservePositions() {
        RenderBackend gl = RENDER_BACKEND;
        int target = GL31.GL_UNIFORM_BUFFER;
        int buffer = gl.genBuffers();
        try {
            gl.bindBuffer(target, buffer);
            var data = BufferUtils.createDoubleBuffer(4).put(new double[]{-1, 0.25, 0.5, -2});
            data.position(1).limit(3);
            gl.bufferData(target, data, GL15.GL_DYNAMIC_DRAW);
            var update = BufferUtils.createFloatBuffer(4).put(new float[]{-3, 3.5f, 4.5f, -4});
            update.position(1).limit(3);
            gl.bufferSubData(target, Double.BYTES, update);
            var first = BufferUtils.createDoubleBuffer(1);
            gl.getBufferSubData(target, 0, first);
            assertEquals(data.get(1), first.get(0));
            var result = BufferUtils.createFloatBuffer(4).put(0, -5).put(3, -6);
            result.position(1).limit(3);
            gl.getBufferSubData(target, Double.BYTES, result);
            assertEquals(1, data.position());
            assertEquals(1, update.position());
            assertEquals(1, result.position());
            assertEquals(update, result);
            assertEquals(-5f, result.get(0));
            assertEquals(-6f, result.duplicate().clear().get(3));
        } finally {
            gl.deleteBuffers(buffer);
        }
    }

    @Test
    default void uniformRangesAreQueryableAtTheLastBinding() {
        checkRange(GL31.GL_UNIFORM_BUFFER, GL31.GL_UNIFORM_BUFFER_BINDING,
            GL31.GL_UNIFORM_BUFFER_START, GL31.GL_UNIFORM_BUFFER_SIZE, GL31.GL_UNIFORM_BUFFER_OFFSET_ALIGNMENT,
            RENDER_BACKEND.getInteger(GL31.GL_MAX_UNIFORM_BUFFER_BINDINGS) - 1);
    }

    @Test
    default void storageRangesIncludeBackendReservedBindings() {
        assumeTrue(!RENDER_BACKEND.isOpenGL() || GL.getCapabilities().OpenGL43 || GL.getCapabilities().GL_ARB_shader_storage_buffer_object);
        checkRange(GL43.GL_SHADER_STORAGE_BUFFER, GL43.GL_SHADER_STORAGE_BUFFER_BINDING,
            GL43.GL_SHADER_STORAGE_BUFFER_START, GL43.GL_SHADER_STORAGE_BUFFER_SIZE, GL43.GL_SHADER_STORAGE_BUFFER_OFFSET_ALIGNMENT,
            RENDER_BACKEND.getShaderStorageBindingLimit() - 1);
    }

    private static void checkRange(int target, int binding, int start, int size, int alignment, int index) {
        RenderBackend gl = RENDER_BACKEND;
        int offset = gl.getInteger(alignment);
        assertTrue(offset > 0);
        assertTrue(index >= 0);
        int buffer = gl.genBuffers();
        try {
            gl.bindBuffer(target, buffer);
            gl.bufferData(target, offset + 64L, GL15.GL_DYNAMIC_DRAW);
            gl.bindBufferRange(target, index, buffer, offset, 64);
            assertEquals(buffer, gl.getInteger(binding));
            assertEquals(buffer, gl.getIndexedBufferBinding(target, index));
            assertEquals(buffer, gl.getIntegerIndexed(binding, index));
            assertEquals(offset, gl.getInteger64Indexed(start, index));
            assertEquals(64, gl.getIntegerIndexed(size, index));
            gl.bindBufferBase(target, index, buffer);
            assertEquals(0, gl.getIntegerIndexed(start, index));
            gl.bindBufferRange(target, index, 0, offset, 64);
            assertEquals(0, gl.getIntegerIndexed(binding, index));
            assertEquals(0, gl.getInteger64Indexed(start, index));
            assertEquals(0, gl.getInteger64Indexed(size, index));
            gl.bindBufferRange(target, index, buffer, offset, 32);
        } finally {
            gl.deleteBuffers(buffer);
        }
        assertEquals(0, gl.getInteger(binding));
        assertEquals(0, gl.getIntegerIndexed(binding, index));
        assertEquals(0, gl.getInteger64Indexed(start, index));
        assertEquals(0, gl.getInteger64Indexed(size, index));
        assertEquals(GL11.GL_NO_ERROR, gl.getError());
    }

    @Test
    default void imageQueriesTrackChangesToTheSameTextureView() {
        RenderBackend gl = RENDER_BACKEND;
        assumeTrue(!gl.isOpenGL() || GL.getCapabilities().OpenGL42);
        int texture = gl.genTextures();
        int unit = 1;
        try {
            gl.bindTexture(GL30.GL_TEXTURE_2D_ARRAY, texture);
            gl.texStorage3D(GL30.GL_TEXTURE_2D_ARRAY, 2, GL30.GL_R32F, 4, 4, 2);
            GLStateManager.glBindImageTexture(unit, texture, 0, true, 0, GL15.GL_READ_ONLY, GL30.GL_R32F);
            checkIndexed(GL42.GL_IMAGE_BINDING_NAME, unit, texture);
            checkIndexed(GL42.GL_IMAGE_BINDING_LAYERED, unit, GL11.GL_TRUE);
            checkIndexed(GL42.GL_IMAGE_BINDING_ACCESS, unit, GL15.GL_READ_ONLY);
            GLStateManager.glBindImageTexture(unit, texture, 1, false, 1, GL15.GL_WRITE_ONLY, GL30.GL_R32F);
            checkIndexed(GL42.GL_IMAGE_BINDING_NAME, unit, texture);
            checkIndexed(GL42.GL_IMAGE_BINDING_LEVEL, unit, 1);
            checkIndexed(GL42.GL_IMAGE_BINDING_LAYERED, unit, GL11.GL_FALSE);
            checkIndexed(GL42.GL_IMAGE_BINDING_LAYER, unit, 1);
            checkIndexed(GL42.GL_IMAGE_BINDING_ACCESS, unit, GL15.GL_WRITE_ONLY);
            checkIndexed(GL42.GL_IMAGE_BINDING_FORMAT, unit, GL30.GL_R32F);
            assertEquals(GL11.GL_NO_ERROR, GLStateManager.glGetError());
        } finally {
            GLStateManager.glBindImageTexture(unit, 0, 0, false, 0, GL15.GL_READ_ONLY, GL30.GL_R8);
            gl.deleteTextures(texture);
        }
        checkIndexed(GL42.GL_IMAGE_BINDING_NAME, unit, 0);
    }

    private static void checkIndexed(int pname, int index, int expected) {
        assertEquals(expected, GLStateManager.glGetIntegeri(pname, index));
        assertEquals(expected, RENDER_BACKEND.getIntegerIndexed(pname, index));
    }

    @Test
    default void indexedBlendChangesOnlyTheSelectedDrawBuffer() {
        RenderBackend gl = RENDER_BACKEND;
        gl.disable(GL11.GL_BLEND);
        try {
            gl.enablei(GL11.GL_BLEND, 1);
            assertEquals(GL11.GL_FALSE, gl.getIntegerIndexed(GL11.GL_BLEND, 0));
            assertEquals(GL11.GL_TRUE, gl.getIntegerIndexed(GL11.GL_BLEND, 1));
            gl.disablei(GL11.GL_BLEND, 1);
            assertEquals(GL11.GL_FALSE, gl.getIntegerIndexed(GL11.GL_BLEND, 1));
        } finally {
            gl.disable(GL11.GL_BLEND);
        }
    }

    @Test
    default void polygonOffsetSurvivesDisablingTheFillMode() {
        RenderBackend gl = RENDER_BACKEND;
        try {
            gl.enable(GL11.GL_POLYGON_OFFSET_FILL);
            gl.polygonOffset(-0.75f, 8f);
            assertTrue(gl.getBoolean(GL11.GL_POLYGON_OFFSET_FILL));
            gl.disable(GL11.GL_POLYGON_OFFSET_FILL);
            assertFalse(gl.getBoolean(GL11.GL_POLYGON_OFFSET_FILL));
            assertEquals(-0.75f, gl.getFloat(GL11.GL_POLYGON_OFFSET_FACTOR));
            assertEquals(8f, gl.getFloat(GL11.GL_POLYGON_OFFSET_UNITS));
        } finally {
            gl.disable(GL11.GL_POLYGON_OFFSET_FILL);
            gl.polygonOffset(0, 0);
        }
    }

    @Test
    default void polygonOffsetChangesDepthOnlyWhileEnabled() {
        RenderBackend gl = RENDER_BACKEND;
        assumeTrue(!gl.isOpenGL() || GL.getCapabilities().OpenGL42 || GL.getCapabilities().GL_ARB_texture_storage);
        int depth = gl.genTextures();
        try (BackendDraw target = new BackendDraw()) {
            target.prepare(0);
            gl.bindTexture(GL11.GL_TEXTURE_2D, depth);
            gl.texStorage2D(GL11.GL_TEXTURE_2D, 1, GL14.GL_DEPTH_COMPONENT24, 2, 1);
            gl.framebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, GL11.GL_TEXTURE_2D, depth, 0);
            gl.enable(GL11.GL_DEPTH_TEST);
            gl.clearDepth(1);
            gl.clear(GL11.GL_DEPTH_BUFFER_BIT);
            gl.polygonOffset(0, 8);
            gl.enable(GL11.GL_POLYGON_OFFSET_FILL);
            target.draw(-1);
            gl.disable(GL11.GL_POLYGON_OFFSET_FILL);
            gl.enable(GL11.GL_SCISSOR_TEST);
            gl.scissor(0, 0, 1, 1);
            target.draw(-1);
            var samples = BufferUtils.createFloatBuffer(4).put(0, -1).put(3, -2).position(1).limit(3);
            gl.readPixels(0, 0, 2, 1, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, samples);
            assertEquals(1, samples.position());
            assertEquals(-1f, samples.get(0));
            assertEquals(-2f, samples.duplicate().clear().get(3));
            assertEquals(0.5f, samples.get(1), Math.ulp(0.5f));
            assertTrue(samples.get(2) > samples.get(1) && samples.get(2) < 1f, "positive bias must increase depth");
            assertEquals(GL11.GL_NO_ERROR, gl.getError());
        } finally {
            gl.disable(GL11.GL_POLYGON_OFFSET_FILL);
            gl.disable(GL11.GL_DEPTH_TEST);
            gl.polygonOffset(0, 0);
            gl.deleteTextures(depth);
        }
    }

    @Test
    default void pixelBufferOffsetsComposeWithPixelStoreAndPreserveAdjacentWords() {
        RenderBackend gl = RENDER_BACKEND;
        int unpack = gl.genBuffers();
        int pack = gl.genBuffers();
        int texture = gl.genTextures();
        try {
            int target = GL11.GL_TEXTURE_2D;
            gl.bindTexture(target, texture);
            gl.bindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, unpack);
            assertEquals(unpack, gl.getInteger(GL21.GL_PIXEL_UNPACK_BUFFER_BINDING));
            int[] pixels = {-1, -2, 0x10203040, 0xAABBCCDD};
            gl.bufferData(GL21.GL_PIXEL_UNPACK_BUFFER, pixels, GL15.GL_STATIC_DRAW);
            gl.pixelStorei(GL11.GL_UNPACK_SKIP_PIXELS, 1);
            gl.texImage2D(target, 0, GL11.GL_RGBA8, 2, 1, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (long) Integer.BYTES);
            gl.bindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
            gl.bindBuffer(GL21.GL_PIXEL_PACK_BUFFER, pack);
            assertEquals(pack, gl.getInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING));
            int[] initial = {11, 22, 33, 44, 55};
            gl.bufferData(GL21.GL_PIXEL_PACK_BUFFER, initial, GL15.GL_DYNAMIC_READ);
            gl.pixelStorei(GL11.GL_PACK_SKIP_PIXELS, 1);
            gl.getTexImage(target, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (long) Integer.BYTES);
            IntBuffer result = BufferUtils.createIntBuffer(initial.length);
            gl.getBufferSubData(GL21.GL_PIXEL_PACK_BUFFER, 0, result);
            assertEquals(initial[0], result.get(0));
            assertEquals(initial[1], result.get(1));
            assertEquals(pixels[2], result.get(2));
            assertEquals(pixels[3], result.get(3));
            assertEquals(initial[4], result.get(4));
            assertEquals(GL11.GL_NO_ERROR, gl.getError());
        } finally {
            gl.pixelStorei(GL11.GL_UNPACK_SKIP_PIXELS, 0);
            gl.pixelStorei(GL11.GL_PACK_SKIP_PIXELS, 0);
            gl.deleteBuffers(pack);
            gl.deleteBuffers(unpack);
            gl.deleteTextures(texture);
        }
        assertEquals(0, gl.getInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING));
        assertEquals(0, gl.getInteger(GL21.GL_PIXEL_UNPACK_BUFFER_BINDING));
    }

    @Test
    default void textureTransfersRespectTheSelectedTexels() {
        RenderBackend gl = RENDER_BACKEND;
        int target = GL11.GL_TEXTURE_2D;
        int texture = gl.genTextures();
        try {
            gl.bindTexture(target, texture);
            IntBuffer texels = BufferUtils.createIntBuffer(4).put(new int[]{0, 0x8033CC99, 0xFF0088CC, 0});
            texels.position(1).limit(3);
            gl.texImage2D(target, 0, GL11.GL_RGBA8, 2, 1, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, texels);
            IntBuffer patch = BufferUtils.createIntBuffer(2).put(1, 0xF00FAA55).position(1);
            gl.texSubImage2D(target, 0, 1, 0, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, patch);
            IntBuffer result = BufferUtils.createIntBuffer(4).put(0, -1).put(3, -2).position(1).limit(3);
            gl.getTexImage(target, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, result);
            assertEquals(1, texels.position());
            assertEquals(1, patch.position());
            assertEquals(1, result.position());
            assertEquals(-1, result.get(0));
            assertEquals(texels.get(1), result.get(1));
            assertEquals(patch.get(1), result.get(2));
            assertEquals(-2, result.duplicate().clear().get(3));
        } finally {
            gl.deleteTextures(texture);
        }
    }
}
