package com.gtnewhorizons.angelica.glsm.backend;

import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL43;
import org.mockito.ArgumentCaptor;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.mockStatic;

class Lwjgl2BufferClearTest {
    @Test
    void passesAFullZeroElementForNullClearsAndKeepsExplicitData() {
        final int target = GL15.GL_ARRAY_BUFFER;
        final int internalFormat = GL30.GL_RGBA32UI;
        final int format = GL30.GL_RGBA_INTEGER;
        final int type = GL11.GL_UNSIGNED_INT;
        final int elementSize = 4 * Integer.BYTES;
        final var explicit = BufferUtils.createByteBuffer(elementSize).putInt(0, 17);
        final var backend = new Lwjgl2GLRenderBackend();

        try (var gl = mockStatic(GL43.class)) {
            backend.clearBufferData(target, internalFormat, format, type, null);
            backend.clearBufferSubData(target, internalFormat, elementSize, elementSize, format, type, null);

            final var full = ArgumentCaptor.forClass(ByteBuffer.class);
            final var partial = ArgumentCaptor.forClass(ByteBuffer.class);
            gl.verify(() -> GL43.glClearBufferData(eq(target), eq(internalFormat), eq(format), eq(type),
                    full.capture()));
            gl.verify(() -> GL43.glClearBufferSubData(eq(target), eq(internalFormat), eq((long) elementSize),
                    eq((long) elementSize), eq(format), eq(type), partial.capture()));
            for (var element : new ByteBuffer[]{full.getValue(), partial.getValue()}) {
                assertNotNull(element);
                assertTrue(element.isDirect());
                final byte[] bytes = new byte[elementSize];
                element.duplicate().get(bytes);
                assertArrayEquals(new byte[elementSize], bytes);
            }

            backend.clearBufferData(target, internalFormat, format, type, explicit);
            backend.clearBufferSubData(target, internalFormat, elementSize, elementSize, format, type, explicit);
            gl.verify(() -> GL43.glClearBufferData(eq(target), eq(internalFormat), eq(format), eq(type),
                    same(explicit)));
            gl.verify(() -> GL43.glClearBufferSubData(eq(target), eq(internalFormat), eq((long) elementSize),
                    eq((long) elementSize), eq(format), eq(type), same(explicit)));
        }
    }
}
