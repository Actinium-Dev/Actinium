package com.gtnewhorizons.angelica.sdlgpu;

import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;

class NativeLogicOpTest extends MipSamplingFixture {
    @Test
    void logicOpInvertsUnormAndKeepsSignedAndIntegerOutputs() {
        final ByteBuffer destination = BufferUtils.createByteBuffer(8).putLong(0x5555555555555555L).flip();
        attachColor(0, GL11.GL_RGBA8, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, destination);
        attachColor(1, GL31.GL_RGBA8_SNORM, GL11.GL_RGBA, GL11.GL_BYTE, null);
        attachColor(2, GL30.GL_RGBA8UI, GL30.GL_RGBA_INTEGER, GL11.GL_UNSIGNED_BYTE, null);
        attachColor(3, GL30.GL_RGBA8I, GL30.GL_RGBA_INTEGER, GL11.GL_BYTE, null);
        backend.drawBuffers(BufferUtils.createIntBuffer(4).put(new int[]{
            GL30.GL_COLOR_ATTACHMENT0, GL30.GL_COLOR_ATTACHMENT1, GL30.GL_COLOR_ATTACHMENT2, GL30.GL_COLOR_ATTACHMENT3
        }).flip());
        assertEquals(GL30.GL_FRAMEBUFFER_COMPLETE, backend.checkFramebufferStatus(GL30.GL_FRAMEBUFFER));

        final int program = backend.createProgram();
        attach(program, GL20.GL_VERTEX_SHADER, """
            #version 430 core
            layout(location = 0) in vec2 position;
            void main() { gl_Position = vec4(position, 0, 1); }
            """);
        attach(program, GL20.GL_FRAGMENT_SHADER, """
            #version 430 core
            layout(location = 0) out vec4 unorm;
            layout(location = 1) out vec4 snorm;
            layout(location = 2) out uvec4 unsignedValue;
            layout(location = 3) out ivec4 signedValue;
            void main() {
                unorm = vec4(1);
                snorm = vec4(0.25, 0.5, 0.75, 1);
                unsignedValue = uvec4(7, 11, 13, 17);
                signedValue = ivec4(-19, 23, -29, 31);
            }
            """);
        use(program);
        backend.logicOp(GL11.GL_INVERT);
        backend.enable(GL11.GL_COLOR_LOGIC_OP);
        try {
            backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);

            final ByteBuffer pixel = BufferUtils.createByteBuffer(16);
            read(0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
            assertEquals(0xAA, Byte.toUnsignedInt(pixel.get(0)));
            read(1, GL11.GL_RGBA, GL11.GL_FLOAT, pixel);
            assertEquals(0.25f, pixel.getFloat(0), 1f / Byte.MAX_VALUE);
            assertEquals(0.75f, pixel.getFloat(2 * Float.BYTES), 1f / Byte.MAX_VALUE);
            read(2, GL30.GL_RGBA_INTEGER, GL11.GL_UNSIGNED_BYTE, pixel);
            assertEquals(7, Byte.toUnsignedInt(pixel.get(0)));
            assertEquals(17, Byte.toUnsignedInt(pixel.get(3)));
            read(3, GL30.GL_RGBA_INTEGER, GL11.GL_BYTE, pixel);
            assertEquals(-19, pixel.get(0));
            assertEquals(31, pixel.get(3));
        } finally {
            backend.disable(GL11.GL_COLOR_LOGIC_OP);
        }
    }

    private void attachColor(int location, int internalFormat, int format, int type, ByteBuffer initialData) {
        final int id = texture(TARGET);
        backend.texImage2D(TARGET, 0, internalFormat, 2, 1, 0, format, type, initialData);
        backend.framebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0 + location, TARGET, id, 0);
    }

    private void read(int location, int format, int type, ByteBuffer pixel) {
        backend.readBuffer(GL30.GL_COLOR_ATTACHMENT0 + location);
        backend.readPixels(0, 0, 1, 1, format, type, pixel.clear());
    }
}
