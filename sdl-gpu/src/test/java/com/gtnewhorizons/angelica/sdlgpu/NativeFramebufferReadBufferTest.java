package com.gtnewhorizons.angelica.sdlgpu;

import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;

class NativeFramebufferReadBufferTest extends MipSamplingFixture {
    @Test
    void disabledColorReadPreservesPixelPackBuffer() {
        attachColorAndDepth();
        final int pbo = backend.genBuffers();
        final int target = GL21.GL_PIXEL_PACK_BUFFER;
        final ByteBuffer expected = BufferUtils.createByteBuffer(8);
        expected.putLong(0, 0x1122334455667788L);
        backend.bindBuffer(target, pbo);
        try {
            backend.bufferData(target, expected, GL15.GL_DYNAMIC_READ);
            backend.readBuffer(GL11.GL_NONE);
            backend.readPixels(0, 0, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, 4L);
            assertEquals(GL11.GL_INVALID_OPERATION, backend.getError());

            final ByteBuffer actual = BufferUtils.createByteBuffer(expected.capacity());
            backend.getBufferSubData(target, 0, actual);
            actual.flip();
            assertEquals(expected, actual);
        } finally {
            backend.bindBuffer(target, 0);
            backend.deleteBuffers(pbo);
        }
    }

    @Test
    void disabledColorReadSkipsColorBlitAndCopyWhileDepthBlits() {
        final int source = backend.getInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        final int destination = backend.genFramebuffers();
        try {
            attachColorAndDepth();
            backend.clearColor(1, 0, 0, 1);
            backend.clearDepth(.25);
            backend.clear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);

            backend.bindFramebuffer(GL30.GL_FRAMEBUFFER, destination);
            final int destinationColor = attachColorAndDepth();
            backend.clearColor(0, 0, 1, 1);
            backend.clearDepth(.75);
            backend.clear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);

            backend.bindFramebuffer(GL30.GL_READ_FRAMEBUFFER, source);
            backend.readBuffer(GL11.GL_NONE);
            backend.blitFramebuffer(0, 0, 2, 1, 0, 0, 2, 1, GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT, GL11.GL_NEAREST);
            assertEquals(GL11.GL_NO_ERROR, backend.getError());

            backend.bindTexture(TARGET, destinationColor);
            backend.copyTexSubImage2D(TARGET, 0, 0, 0, 0, 0, 2, 1);
            assertEquals(GL11.GL_INVALID_OPERATION, backend.getError());
            backend.copyTexImage2D(TARGET, 0, GL11.GL_RGBA8, 0, 0, 2, 1, 0);
            assertEquals(GL11.GL_INVALID_OPERATION, backend.getError());

            backend.bindFramebuffer(GL30.GL_READ_FRAMEBUFFER, destination);
            final ByteBuffer color = BufferUtils.createByteBuffer(4);
            backend.readPixels(0, 0, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, color);
            assertEquals(0, Byte.toUnsignedInt(color.get(0)));
            assertEquals(255, Byte.toUnsignedInt(color.get(2)));

            backend.readBuffer(GL11.GL_NONE);
            final FloatBuffer depth = BufferUtils.createFloatBuffer(1);
            backend.readPixels(0, 0, 1, 1, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, depth);
            assertEquals(GL11.GL_NO_ERROR, backend.getError());
            assertEquals(.25f, depth.get(0), .0001f);
        } finally {
            backend.bindFramebuffer(GL30.GL_FRAMEBUFFER, source);
            backend.deleteFramebuffers(destination);
        }
    }

    private int attachColorAndDepth() {
        final int color = texture(TARGET);
        backend.texImage2D(TARGET, 0, GL11.GL_RGBA8, 2, 1, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
        backend.framebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, TARGET, color, 0);
        final int depth = texture(TARGET);
        backend.texStorage2D(TARGET, 1, GL30.GL_DEPTH_COMPONENT32F, 2, 1);
        backend.framebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, TARGET, depth, 0);
        return color;
    }
}
