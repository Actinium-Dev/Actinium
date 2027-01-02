package com.gtnewhorizons.angelica.sdlgpu;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;

class NativeRgbAlphaTest extends MipSamplingFixture {
    private void attachColor(int texture, int level) {
        backend.framebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, TARGET, texture, level);
    }

    // Reading the RGB image directly would synthesize alpha during pixel packing.
    private void sample(int texture, String expression, float... expected) {
        colorTarget();
        backend.bindTexture(TARGET, texture);
        sampledProgram(Stage.FRAGMENT, "uniform sampler2D src;", expression);
        assertSample(Stage.FRAGMENT, expected);
    }

    @ParameterizedTest
    @ValueSource(ints = {GL11.GL_RGB, GL11.GL_RGB8, GL11.GL_RGB16, GL30.GL_RGB16F, GL30.GL_RGB32F,
        GL30.GL_RGB9_E5, GL31.GL_RGB8_SNORM, GL31.GL_RGB16_SNORM})
    void uploadDiscardsClientAlphaWithoutChangingTheSource(int format) {
        int id = texture(TARGET);
        ByteBuffer pixels = BufferUtils.createByteBuffer(4);
        pixels.put(0, (byte) 255).put(3, (byte) 63);
        backend.texImage2D(TARGET, 0, format, 1, 1, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
        assertEquals(63, pixels.get(3));
        assertEquals(0, backend.getTexLevelParameteri(TARGET, 0, GL11.GL_TEXTURE_ALPHA_SIZE));
        sample(id, "texelFetch(src, ivec2(0), 0)", 1, 0, 0, 1);
    }

    @Test
    void bgraPixelBufferUploadAndSubImageClearKeepBothTexelsOpaque() {
        int id = texture(TARGET);
        backend.texStorage2D(TARGET, 1, GL11.GL_RGB8, 2, 1);
        int pbo = backend.genBuffers();
        try {
            ByteBuffer bytes = BufferUtils.createByteBuffer(8);
            bytes.put(4, (byte) 255);
            backend.bindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, pbo);
            backend.bufferData(GL21.GL_PIXEL_UNPACK_BUFFER, bytes, GL15.GL_STATIC_DRAW);
            backend.texSubImage2D(TARGET, 0, 0, 0, 1, 1, GL12.GL_BGRA, GL11.GL_UNSIGNED_BYTE, 4L);
        } finally {
            backend.bindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
            backend.deleteBuffers(pbo);
        }
        backend.clearTexSubImage(id, 0, 1, 0, 0, 1, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE,
            BufferUtils.createByteBuffer(4).put(1, (byte) 255));
        sample(id, "vec4(texelFetch(src, ivec2(0), 0).ba, texelFetch(src, ivec2(1, 0), 0).ga)", 1, 1, 1, 1);
    }

    @ParameterizedTest
    @ValueSource(ints = {GL11.GL_RGB8, GL30.GL_RGB16F})
    void drawAfterFormatChangeUsesOpaqueDestinationAlpha(int format) {
        int id = texture(TARGET);
        backend.texImage2D(TARGET, 0, GL11.GL_RGBA8, 2, 1, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
        attachColor(id, 0);
        sampledProgram(Stage.FRAGMENT, "", "vec4(1, 0, 0, 0)");
        backend.enable(GL11.GL_BLEND);
        try {
            backend.blendFunc(GL11.GL_DST_ALPHA, GL11.GL_ZERO);
            backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
            backend.texImage2D(TARGET, 0, format, 2, 1, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
            assertEquals(0, backend.getFramebufferAttachmentParameteri(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0,
                GL30.GL_FRAMEBUFFER_ATTACHMENT_ALPHA_SIZE));
            backend.clearColor(0, 0, 0, 0);
            backend.clear(GL11.GL_COLOR_BUFFER_BIT);
            backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
        } finally {
            backend.disable(GL11.GL_BLEND);
            backend.blendFunc(GL11.GL_ONE, GL11.GL_ZERO);
        }
        sample(id, "texelFetch(src, ivec2(0), 0)", 1, 0, 0, 1);
    }

    @ParameterizedTest
    @ValueSource(ints = {GL11.GL_RGB8, GL30.GL_RGB16F})
    void mipDrawKeepsAlphaAfterTextureClear(int format) {
        int id = texture(TARGET);
        backend.texStorage2D(TARGET, 2, format, 4, 2);
        backend.clearTexImage(id, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE);
        attachColor(id, 1);
        sampledProgram(Stage.FRAGMENT, "", "vec4(0, 1, 0, 0)");
        backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
        sample(id, "texelFetch(src, ivec2(0), 1)", 0, 1, 0, 1);
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2})
    void directAndScaledBlitsRestoreAlphaOnlyOnTheDestination(int width) {
        int source = texture(TARGET);
        backend.texStorage2D(TARGET, 1, GL11.GL_RGBA8, 1, 1);
        attachColor(source, 0);
        backend.clearColor(1, 0, 0, 0);
        backend.clear(GL11.GL_COLOR_BUFFER_BIT);
        int dst = texture(TARGET);
        backend.texStorage2D(TARGET, 1, GL11.GL_RGB8, 3, 1);
        int draw = backend.genFramebuffers();
        try {
            backend.bindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, draw);
            backend.framebufferTexture2D(GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, TARGET, dst, 0);
            backend.blitFramebuffer(0, 0, 1, 1, 1, 0, 1 + width, 1, GL11.GL_COLOR_BUFFER_BIT, GL11.GL_NEAREST);
        } finally {
            backend.bindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, backend.getInteger(GL30.GL_READ_FRAMEBUFFER_BINDING));
            backend.deleteFramebuffers(draw);
        }
        sample(dst, "vec4(texelFetch(src, ivec2(0), 0).ra, texelFetch(src, ivec2(" + width + ", 0), 0).ra)", 0, 1, 1, 1);
        sample(source, "texelFetch(src, ivec2(0), 0)", 1, 0, 0, 0);
    }

    @Test
    void outOfFrameCopyKeepsTheCopiedAndUntouchedTexelsOpaque() {
        backend.onFrameEnd();
        int dst;
        try {
            int source = texture(TARGET);
            backend.texImage2D(TARGET, 0, GL11.GL_RGBA8, 1, 1, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE,
                BufferUtils.createByteBuffer(4).put(0, (byte) 255));
            attachColor(source, 0);
            dst = texture(TARGET);
            backend.texStorage2D(TARGET, 1, GL11.GL_RGB8, 2, 1);
            backend.copyTexSubImage2D(TARGET, 0, 1, 0, 0, 0, 1, 1);
        } finally {
            backend.onFrameBegin();
        }
        sample(dst, "vec4(texelFetch(src, ivec2(0), 0).ra, texelFetch(src, ivec2(1, 0), 0).ra)", 0, 1, 1, 1);
    }
}
