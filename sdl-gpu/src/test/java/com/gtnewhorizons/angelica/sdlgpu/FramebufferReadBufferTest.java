package com.gtnewhorizons.angelica.sdlgpu;

import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;

class FramebufferReadBufferTest {
    @Test
    void disabledColorReadPreservesDestinationAndFramebufferSelection() {
        final SDLGPURenderBackend backend = new SDLGPURenderBackend();
        final int framebuffer = backend.genFramebuffers();
        final ByteBuffer pixels = BufferUtils.createByteBuffer(Integer.BYTES);
        final int sentinel = 0x12345678;
        pixels.putInt(0, sentinel);
        try {
            backend.bindFramebuffer(GL30.GL_READ_FRAMEBUFFER, framebuffer);
            backend.readBuffer(GL11.GL_NONE);
            assertDisabledRead(backend, pixels, sentinel);

            backend.namedFramebufferReadBuffer(framebuffer, GL30.GL_COLOR_ATTACHMENT1);
            assertEquals(GL30.GL_COLOR_ATTACHMENT1, backend.getInteger(GL11.GL_READ_BUFFER));
            backend.namedFramebufferReadBuffer(0, GL11.GL_NONE);
            assertEquals(GL30.GL_COLOR_ATTACHMENT1, backend.getInteger(GL11.GL_READ_BUFFER));

            backend.bindFramebuffer(GL30.GL_READ_FRAMEBUFFER, 0);
            assertDisabledRead(backend, pixels, sentinel);
            backend.readBuffer(GL11.GL_BACK);
            assertEquals(GL11.GL_BACK, backend.getInteger(GL11.GL_READ_BUFFER));

            backend.namedFramebufferReadBuffer(framebuffer, GL11.GL_NONE);
            backend.bindFramebuffer(GL30.GL_READ_FRAMEBUFFER, framebuffer);
            assertDisabledRead(backend, pixels, sentinel);
        } finally {
            backend.bindFramebuffer(GL30.GL_READ_FRAMEBUFFER, 0);
            backend.readBuffer(GL11.GL_BACK);
            backend.deleteFramebuffers(framebuffer);
        }
    }

    private static void assertDisabledRead(SDLGPURenderBackend backend, ByteBuffer pixels, int expected) {
        assertEquals(GL11.GL_NONE, backend.getInteger(GL11.GL_READ_BUFFER));
        backend.readPixels(0, 0, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
        assertEquals(GL11.GL_INVALID_OPERATION, backend.getError());
        assertEquals(expected, pixels.getInt(0));
        assertEquals(GL11.GL_NO_ERROR, backend.getError());
    }
}
