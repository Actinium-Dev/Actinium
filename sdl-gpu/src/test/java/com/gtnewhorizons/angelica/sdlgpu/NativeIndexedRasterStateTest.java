package com.gtnewhorizons.angelica.sdlgpu;

import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;

class NativeIndexedRasterStateTest extends MipSamplingFixture {
    @Test
    void indexedStateControlsMrtDrawAndMaskedClear() {
        final int firstSlot = GL30.GL_COLOR_ATTACHMENT1;
        final int secondSlot = GL30.GL_COLOR_ATTACHMENT0;
        attachTexture(firstSlot, GL11.GL_RGBA8);
        attachTexture(secondSlot, GL11.GL_RGBA8);
        attachTexture(GL30.GL_DEPTH_ATTACHMENT, GL14.GL_DEPTH_COMPONENT24);
        backend.drawBuffers(new int[] {firstSlot, secondSlot});
        assertEquals(GL30.GL_FRAMEBUFFER_COMPLETE, backend.checkFramebufferStatus(GL30.GL_FRAMEBUFFER));

        backend.colorMask(true, true, true, true);
        backend.clearColor(.25f, .5f, .125f, .75f);
        backend.clearDepth(.5);
        backend.clear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);

        final int program = backend.createProgram();
        attach(program, GL20.GL_VERTEX_SHADER, """
            #version 430 core
            layout(location = 0) in vec2 position;
            void main() { gl_Position = vec4(position, 0, 1); }
            """);
        attach(program, GL20.GL_FRAGMENT_SHADER, """
            #version 430 core
            layout(location = 0) out vec4 first;
            layout(location = 1) out vec4 second;
            void main() { first = vec4(.125, .25, .125, .25); second = first; }
            """);
        use(program);

        backend.viewportIndexed(0, 0, 0, 2, 1);
        backend.scissorIndexed(0, 1, 0, 1, 1);
        backend.enablei(GL11.GL_SCISSOR_TEST, 0);
        backend.enable(GL11.GL_DEPTH_TEST);
        backend.enable(GL11.GL_BLEND);
        backend.blendFuncSeparate(GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ZERO);
        backend.blendEquationSeparate(GL14.GL_FUNC_ADD, GL14.GL_FUNC_ADD);
        backend.blendEquationSeparatei(1, GL14.GL_FUNC_REVERSE_SUBTRACT, GL14.GL_FUNC_ADD);
        backend.colorMaski(0, true, false, true, true);
        backend.colorMaski(1, false, true, true, false);

        backend.depthRangeIndexed(0, .75, 1);
        backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
        assertPixel(firstSlot, 1, .25f, .5f, .125f, .75f);
        assertPixel(secondSlot, 1, .25f, .5f, .125f, .75f);

        backend.depthRangeIndexed(0, .25, .5);
        backend.viewportIndexed(0, 0, 0, 1, 1);
        backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
        assertPixel(firstSlot, 1, .25f, .5f, .125f, .75f);
        assertPixel(secondSlot, 1, .25f, .5f, .125f, .75f);

        backend.viewportIndexed(0, 0, 0, 2, 1);
        backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
        assertPixel(firstSlot, 0, .25f, .5f, .125f, .75f);
        assertPixel(secondSlot, 0, .25f, .5f, .125f, .75f);
        assertPixel(firstSlot, 1, .375f, .5f, .25f, .25f);
        assertPixel(secondSlot, 1, .25f, .25f, 0f, .75f);

        backend.clearColor(.75f, .125f, .5f, 1);
        backend.clear(GL11.GL_COLOR_BUFFER_BIT);
        assertPixel(firstSlot, 1, .75f, .5f, .5f, 1f);
        assertPixel(secondSlot, 1, .25f, .125f, .5f, .75f);

        backend.scissorIndexed(0, 0, 0, 1, 1);
        backend.blendEquationSeparatei(1, GL14.GL_FUNC_ADD, GL14.GL_FUNC_ADD);
        backend.colorMaski(1, true, false, false, true);
        backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
        assertPixel(firstSlot, 0, .375f, .5f, .25f, .25f);
        assertPixel(secondSlot, 0, .375f, .5f, .125f, .25f);
    }

    private void attachTexture(int attachment, int format) {
        final int texture = texture(TARGET);
        backend.texStorage2D(TARGET, 1, format, 2, 1);
        backend.framebufferTexture2D(GL30.GL_FRAMEBUFFER, attachment, TARGET, texture, 0);
    }

    private void assertPixel(int attachment, int x, float... expected) {
        final ByteBuffer pixels = BufferUtils.createByteBuffer(4);
        backend.readBuffer(attachment);
        backend.readPixels(x, 0, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
        for (int i = 0; i < expected.length; i++) {
            assertEquals(expected[i], Byte.toUnsignedInt(pixels.get(i)) / 255f, 1.5f / 255f,
                "attachment " + (attachment - GL30.GL_COLOR_ATTACHMENT0) + " pixel " + x + " channel " + i);
        }
    }
}
