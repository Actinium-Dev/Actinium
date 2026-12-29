package com.gtnewhorizons.angelica.sdlgpu;

import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;

import static org.junit.jupiter.api.Assertions.assertEquals;

class NativePackedIntegerTextureTest extends MipSamplingFixture {
    private static final int PACKED = GL30.GL_COLOR_ATTACHMENT0;
    private static final int WIDE = GL30.GL_COLOR_ATTACHMENT1;

    private int attachColor(int slot, int format) {
        int id = texture(TARGET);
        backend.texStorage2D(TARGET, 1, format, 2, 1);
        backend.framebufferTexture2D(GL30.GL_FRAMEBUFFER, slot, TARGET, id, 0);
        assertEquals(GL11.GL_UNSIGNED_INT, backend.getFramebufferAttachmentParameteri(
            GL30.GL_FRAMEBUFFER, slot, GL30.GL_FRAMEBUFFER_ATTACHMENT_COMPONENT_TYPE));
        return id;
    }

    private void assertPixel(int slot, int x, int... expected) {
        var pixel = BufferUtils.createIntBuffer(4);
        backend.readBuffer(slot);
        backend.readPixels(x, 0, 1, 1, GL30.GL_RGBA_INTEGER, GL11.GL_UNSIGNED_INT, pixel);
        assertEquals(GL11.GL_NO_ERROR, backend.getError());
        for (int i = 0; i < 4; ++i) assertEquals(expected[i], pixel.get(i), "channel " + i);
    }

    @Test
    void copyIntoAnUnattachedPackedTextureSaturatesOnlyCopiedPixels() {
        attachColor(WIDE, GL30.GL_RGBA16UI);
        backend.drawBuffers(WIDE);
        backend.clearColor(2024, 3073, 988, 17);
        backend.clear(GL11.GL_COLOR_BUFFER_BIT);
        int dst = texture(TARGET);
        backend.texStorage2D(TARGET, 1, GL33.GL_RGB10_A2UI, 2, 1);
        backend.textureSubImage2D(dst, 0, 0, 0, 1, 1, GL30.GL_RGBA_INTEGER, GL11.GL_UNSIGNED_BYTE,
            BufferUtils.createByteBuffer(4).put(new byte[] {4, 8, 0, 1}).flip());
        backend.readBuffer(WIDE);
        backend.copyTexSubImage2D(TARGET, 0, 1, 0, 0, 0, 1, 1);
        backend.framebufferTexture2D(GL30.GL_FRAMEBUFFER, PACKED, TARGET, dst, 0);
        assertPixel(PACKED, 1, 1023, 1023, 988, 3);
        assertPixel(PACKED, 0, 4, 8, 0, 1);
        assertPixel(WIDE, 0, 2024, 3073, 988, 17);
    }

    @Test
    void blitConvertsIntegerWidthsAndKeepsTheOriginalSamplingRectangleWhenScissored() {
        int wide = attachColor(WIDE, GL30.GL_RGBA16UI);
        attachColor(PACKED, GL33.GL_RGB10_A2UI);
        backend.drawBuffers(WIDE);
        backend.clearColor(2024, 3073, 988, 17);
        backend.clear(GL11.GL_COLOR_BUFFER_BIT);
        backend.textureSubImage2D(wide, 0, 1, 0, 1, 1, GL30.GL_RGBA_INTEGER, GL11.GL_UNSIGNED_SHORT,
            BufferUtils.createByteBuffer(8).putShort((short) 4).putShort((short) 8).putShort((short) 0).putShort((short) 1).flip());
        backend.drawBuffers(PACKED);
        backend.readBuffer(WIDE);
        backend.blitFramebuffer(0, 0, 2, 1, 0, 0, 2, 1, GL11.GL_COLOR_BUFFER_BIT, GL11.GL_NEAREST);
        assertPixel(PACKED, 0, 1023, 1023, 988, 3);
        assertPixel(PACKED, 1, 4, 8, 0, 1);

        backend.clearColor(63, 11, 7, 2);
        backend.clear(GL11.GL_COLOR_BUFFER_BIT);
        backend.readBuffer(WIDE);
        backend.enable(GL11.GL_SCISSOR_TEST);
        backend.scissor(0, 0, 1, 1);
        try {
            backend.blitFramebuffer(0, 0, 2, 1, 2, 0, 0, 1, GL11.GL_COLOR_BUFFER_BIT, GL11.GL_NEAREST);
        } finally {
            backend.disable(GL11.GL_SCISSOR_TEST);
        }
        assertPixel(PACKED, 0, 4, 8, 0, 1);
        assertPixel(PACKED, 1, 63, 11, 7, 2);
        backend.readBuffer(WIDE);
        backend.blitFramebuffer(0, 0, 1, 1, 0, 0, 2, 1, GL11.GL_COLOR_BUFFER_BIT, GL11.GL_NEAREST);
        assertPixel(PACKED, 0, 1023, 1023, 988, 3);
        assertPixel(PACKED, 1, 1023, 1023, 988, 3);
        int narrow = GL30.GL_COLOR_ATTACHMENT2;
        attachColor(narrow, GL30.GL_RGBA8UI);
        backend.drawBuffers(narrow);
        backend.readBuffer(PACKED);
        backend.blitFramebuffer(0, 0, 2, 1, 0, 0, 2, 1, GL11.GL_COLOR_BUFFER_BIT, GL11.GL_NEAREST);
        assertPixel(narrow, 0, 255, 255, 255, 3);
    }

    @Test
    void integerCopyAllowsSignedConversionsWhileInvalidBlitsLeaveAllTargetsUntouched() {
        int signed = texture(TARGET);
        backend.texStorage2D(TARGET, 1, GL30.GL_RGBA32I, 2, 1);
        backend.textureSubImage2D(signed, 0, 0, 0, 1, 1, GL30.GL_RGBA_INTEGER, GL11.GL_INT,
            BufferUtils.createByteBuffer(16).putInt(-1).putInt(3073).putInt(988).putInt(-3).flip());
        int signedSlot = GL30.GL_COLOR_ATTACHMENT2;
        backend.framebufferTexture2D(GL30.GL_FRAMEBUFFER, signedSlot, TARGET, signed, 0);
        attachColor(PACKED, GL33.GL_RGB10_A2UI);
        backend.readBuffer(signedSlot);
        backend.copyTexSubImage2D(TARGET, 0, 0, 0, 0, 0, 1, 1);
        assertPixel(PACKED, 0, 0, 1023, 988, 0);

        int narrow = texture(TARGET);
        backend.texStorage2D(TARGET, 1, GL30.GL_RGBA8I, 2, 1);
        backend.copyTextureSubImage2D(narrow, TARGET, 0, 0, 0, 0, 0, 1, 1);
        var result = BufferUtils.createByteBuffer(8);
        backend.getTextureImage(narrow, 0, GL30.GL_RGBA_INTEGER, GL11.GL_BYTE, result);
        assertEquals(0, result.get(0));
        assertEquals(127, result.get(1));
        assertEquals(127, result.get(2));
        assertEquals(0, result.get(3));

        attachColor(WIDE, GL30.GL_RGBA16UI);
        backend.drawBuffers(WIDE);
        backend.clearColor(27, 1632, 8, 32);
        backend.clear(GL11.GL_COLOR_BUFFER_BIT);
        backend.readBuffer(PACKED);
        backend.blitFramebuffer(0, 0, 1, 1, 0, 0, 2, 1, GL11.GL_COLOR_BUFFER_BIT, GL11.GL_LINEAR);
        assertEquals(GL11.GL_INVALID_OPERATION, backend.getError());
        backend.drawBuffers(new int[]{WIDE, signedSlot});
        backend.blitFramebuffer(0, 0, 1, 1, 0, 0, 2, 1, GL11.GL_COLOR_BUFFER_BIT, GL11.GL_NEAREST);
        assertEquals(GL11.GL_INVALID_OPERATION, backend.getError());
        assertPixel(WIDE, 0, 27, 1632, 8, 32);
        assertPixel(signedSlot, 0, 0, 3073, 988, 0);
    }

    @Test
    void copyUsesTheReadMipAndRejectsNormalizedAndIntegerMixingBeforeRedefinition() {
        int red = texture(TARGET);
        backend.texStorage2D(TARGET, 2, GL30.GL_R32UI, 4, 2);
        backend.textureSubImage2D(red, 1, 0, 0, 2, 1, GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_INT,
            BufferUtils.createByteBuffer(8).putInt(0xffffffff).putInt(633).flip());
        backend.framebufferTexture2D(GL30.GL_FRAMEBUFFER, WIDE, TARGET, red, 1);
        backend.readBuffer(WIDE);
        int dst = texture(TARGET);
        backend.copyTexImage2D(TARGET, 0, GL33.GL_RGB10_A2UI, 0, 0, 2, 1, 0);
        backend.framebufferTexture2D(GL30.GL_FRAMEBUFFER, PACKED, TARGET, dst, 0);
        assertPixel(PACKED, 0, 1023, 0, 0, 1);
        assertPixel(PACKED, 1, 633, 0, 0, 1);

        int normalized = texture(TARGET);
        backend.texStorage2D(TARGET, 1, GL11.GL_RGBA8, 2, 1);
        backend.copyTexSubImage2D(TARGET, 0, 0, 0, 0, 0, 1, 1);
        assertEquals(GL11.GL_INVALID_OPERATION, backend.getError());
        backend.framebufferTexture2D(GL30.GL_FRAMEBUFFER, WIDE, TARGET, normalized, 0);
        backend.readBuffer(WIDE);
        backend.bindTexture(TARGET, dst);
        backend.copyTexImage2D(TARGET, 0, GL33.GL_RGB10_A2UI, 0, 0, 1, 1, 0);
        assertEquals(GL11.GL_INVALID_OPERATION, backend.getError());
        assertPixel(PACKED, 1, 633, 0, 0, 1);
    }

    @Test
    void packedBlitReadsTheAttachedMipOfTheSameTexture() {
        int id = texture(TARGET);
        backend.texStorage2D(TARGET, 2, GL33.GL_RGB10_A2UI, 2, 2);
        backend.textureSubImage2D(id, 1, 0, 0, 1, 1, GL30.GL_RGBA_INTEGER, GL12.GL_UNSIGNED_INT_2_10_10_10_REV,
            BufferUtils.createByteBuffer(4).putInt(985 | (453 << 10) | (7 << 20) | (2 << 30)).flip());
        backend.framebufferTexture2D(GL30.GL_FRAMEBUFFER, PACKED, TARGET, id, 0);
        backend.framebufferTexture2D(GL30.GL_FRAMEBUFFER, WIDE, TARGET, id, 1);
        backend.drawBuffers(PACKED);
        backend.readBuffer(WIDE);
        backend.blitFramebuffer(0, 0, 1, 1, 0, 2, 2, 0, GL11.GL_COLOR_BUFFER_BIT, GL11.GL_NEAREST);
        assertPixel(PACKED, 0, 985, 453, 7, 2);
        assertPixel(PACKED, 1, 985, 453, 7, 2);
        assertPixel(WIDE, 0, 985, 453, 7, 2);
    }

    @Test
    void clearsRespectLogicalBitsAfterReorderingAttachments() {
        attachColor(PACKED, GL33.GL_RGB10_A2UI);
        attachColor(WIDE, GL30.GL_RGBA16UI);
        assertEquals(10, backend.getFramebufferAttachmentParameteri(
            GL30.GL_FRAMEBUFFER, PACKED, GL30.GL_FRAMEBUFFER_ATTACHMENT_RED_SIZE));
        assertEquals(2, backend.getFramebufferAttachmentParameteri(
            GL30.GL_FRAMEBUFFER, PACKED, GL30.GL_FRAMEBUFFER_ATTACHMENT_ALPHA_SIZE));
        backend.drawBuffers(new int[]{WIDE, PACKED});
        backend.clearColor(2048, 512, -200, 19);
        backend.clear(GL11.GL_COLOR_BUFFER_BIT);
        assertPixel(WIDE, 0, 2048, 512, 0, 19);
        assertPixel(PACKED, 0, 1023, 512, 0, 3);
        backend.drawBuffers(new int[]{PACKED, WIDE});
        backend.scissor(1, 0, 1, 1);
        backend.enable(GL11.GL_SCISSOR_TEST);
        backend.colorMaski(0, true, false, true, true);
        try {
            backend.clearColor(7, 2000, 1024, 12);
            backend.clear(GL11.GL_COLOR_BUFFER_BIT);
            assertPixel(PACKED, 0, 1023, 512, 0, 3);
            assertPixel(PACKED, 1, 7, 512, 1023, 3);
            assertPixel(WIDE, 1, 7, 2000, 1024, 12);
        } finally {
            backend.disable(GL11.GL_SCISSOR_TEST);
            backend.colorMask(true, true, true, true);
        }
    }

    @Test
    void fragmentOutputsClampOnlyPackedDrawSlotsAcrossEarlyReturns() {
        attachColor(PACKED, GL33.GL_RGB10_A2UI);
        attachColor(WIDE, GL30.GL_RGBA16UI);
        int program = backend.createProgram();
        attach(program, GL20.GL_VERTEX_SHADER, """
            #version 430 core
            layout(location = 0) in vec2 position;
            void main() { gl_Position = vec4(position, 0, 1); }
            """);
        attach(program, GL20.GL_FRAGMENT_SHADER, """
            #version 430 core
            layout(location = 0) out uvec4 outputs[2];
            void main() {
                outputs[0] = uvec4(3000, 512, 0xffffffffu, 6);
                outputs[1] = uvec4(1024, 64, 1337, 7);
                if (gl_FragCoord.x < 1) return;
                outputs[1].g = 313;
            }
            """);
        use(program);
        backend.drawBuffers(new int[]{WIDE, PACKED});
        backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
        assertPixel(PACKED, 0, 1023, 64, 1023, 3);
        assertPixel(PACKED, 1, 1023, 313, 1023, 3);
        assertPixel(WIDE, 0, 3000, 512, 65535, 6);
        backend.drawBuffers(new int[]{PACKED, WIDE});
        backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
        assertPixel(PACKED, 0, 1023, 512, 1023, 3);
        assertPixel(WIDE, 1, 1024, 313, 1337, 7);
        backend.drawBuffers(WIDE);
        backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
        assertPixel(WIDE, 1, 3000, 512, 65535, 6);
    }

    @Test
    void imageStoreAndTexelFetchPreserveIntegerChannels() {
        int packed = attachColor(PACKED, GL33.GL_RGB10_A2UI);
        int wide = attachColor(WIDE, GL30.GL_RGBA16UI);
        int program = backend.createProgram();
        attach(program, GL43.GL_COMPUTE_SHADER, """
            #version 430 core
            layout(local_size_x=1) in;
            layout(binding=0, rgb10_a2ui) writeonly uniform uimage2D dst;
            layout(binding=1, rgba16ui) writeonly uniform uimage2D wide;
            void save(writeonly uimage2D target, uvec4 value) {
                imageStore(target, ivec2(1, 0), value);
            }
            void main() {
                uvec4 value = uvec4(32767, 512, 1000, 17);
                imageStore(dst, ivec2(0), value);
                imageStore(wide, ivec2(0), value);
                save(dst, value.yxwz);
                save(wide, value.yxwz);
            }
            """);
        use(program);
        backend.bindImageTexture(0, packed, 0, false, 0, GL15.GL_WRITE_ONLY, GL33.GL_RGB10_A2UI);
        backend.bindImageTexture(1, wide, 0, false, 0, GL15.GL_WRITE_ONLY, GL30.GL_RGBA16UI);
        try {
            backend.dispatchCompute(1, 1, 1);
            backend.memoryBarrier(GL42.GL_FRAMEBUFFER_BARRIER_BIT | GL42.GL_TEXTURE_FETCH_BARRIER_BIT | GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT);
            assertPixel(PACKED, 0, 1023, 512, 1000, 3);
            assertPixel(WIDE, 0, 32767, 512, 1000, 17);
            assertPixel(PACKED, 1, 512, 1023, 17, 3);
            assertPixel(WIDE, 1, 512, 32767, 17, 1000);
            colorTarget();
            backend.readBuffer(GL30.GL_COLOR_ATTACHMENT0);
            backend.bindTexture(TARGET, packed);
            backend.bindImageTexture(0, packed, 0, false, 0, GL15.GL_READ_ONLY, GL33.GL_RGB10_A2UI);
            sampledProgram(Stage.FRAGMENT, "uniform usampler2D tex; layout(binding=0, rgb10_a2ui) readonly uniform uimage2D src;",
                "vec4(texelFetch(tex, ivec2(0), 0).rg, imageLoad(src, ivec2(0)).ba)");
            assertSample(Stage.FRAGMENT, 1023, 512, 1000, 3);
        } finally {
            backend.bindImageTexture(0, 0, 0, false, 0, GL15.GL_READ_ONLY, GL33.GL_RGB10_A2UI);
            backend.bindImageTexture(1, 0, 0, false, 0, GL15.GL_READ_ONLY, GL30.GL_RGBA16UI);
        }
    }

    @Test
    void imageLoadObservesTheSaturatedTexelAfterAnImageBarrier() {
        int texture = attachColor(PACKED, GL33.GL_RGB10_A2UI);
        int program = backend.createProgram();
        attach(program, GL43.GL_COMPUTE_SHADER, """
            #version 430 core
            layout(local_size_x=1) in;
            layout(binding=0, rgb10_a2ui) coherent uniform uimage2D img;
            void main() {
                imageStore(img, ivec2(0), uvec4(2048, 1000, 512, 8));
                memoryBarrierImage();
                uvec4 stored = imageLoad(img, ivec2(0));
                imageStore(img, ivec2(1, 0), uvec4(stored.r >> 1, stored.a + 2u, stored.g, 1u));
            }
            """);
        use(program);
        backend.bindImageTexture(0, texture, 0, false, 0, GL15.GL_READ_WRITE, GL33.GL_RGB10_A2UI);
        try {
            backend.dispatchCompute(1, 1, 1);
            backend.memoryBarrier(GL42.GL_FRAMEBUFFER_BARRIER_BIT);
            assertPixel(PACKED, 0, 1023, 1000, 512, 3);
            assertPixel(PACKED, 1, 511, 5, 1000, 1);
        } finally {
            backend.bindImageTexture(0, 0, 0, false, 0, GL15.GL_READ_ONLY, GL33.GL_RGB10_A2UI);
        }
    }

    @Test
    void convertsPackedAndScalarUploadsAndReadsPackedData() {
        int texture = attachColor(PACKED, GL33.GL_RGB10_A2UI);
        assertEquals(10, backend.getTextureLevelParameteri(texture, 0, GL11.GL_TEXTURE_BLUE_SIZE));
        assertEquals(2, backend.getTextureLevelParameteri(texture, 0, GL11.GL_TEXTURE_ALPHA_SIZE));
        int word = 301 | (2 << 10) | (888 << 20) | (2 << 30);
        backend.textureSubImage2D(texture, 0, 0, 0, 1, 1, GL30.GL_RGBA_INTEGER, GL12.GL_UNSIGNED_INT_2_10_10_10_REV,
            BufferUtils.createByteBuffer(4).putInt(word).flip());
        backend.textureSubImage2D(texture, 0, 1, 0, 1, 1, GL30.GL_RGBA_INTEGER, GL11.GL_UNSIGNED_INT,
            BufferUtils.createByteBuffer(16).putInt(1024).putInt(956).putInt(-1).putInt(4).flip());
        assertPixel(PACKED, 0, 301, 2, 888, 2);
        assertPixel(PACKED, 1, 1023, 956, 1023, 3);
        var data = BufferUtils.createByteBuffer(8);
        backend.getTextureImage(texture, 0, GL30.GL_RGBA_INTEGER, GL12.GL_UNSIGNED_INT_2_10_10_10_REV, data);
        assertEquals(GL11.GL_NO_ERROR, backend.getError());
        assertEquals(word, data.getInt(0));
        assertEquals(1023 | (956 << 10) | (1023 << 20) | (3 << 30), data.getInt(4));
        backend.clearTexSubImage(texture, 0, 1, 0, 0, 1, 1, 1, GL30.GL_RGBA_INTEGER, GL11.GL_UNSIGNED_SHORT,
            BufferUtils.createByteBuffer(8).putShort((short) 1000).putShort((short) -1).putShort((short) 17).putShort((short) 4).flip());
        assertPixel(PACKED, 0, 301, 2, 888, 2);
        assertPixel(PACKED, 1, 1000, 1023, 17, 3);
    }
}
