package net.coderbot.iris.texture;

import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import net.coderbot.iris.gl.texture.GlTexture;
import net.coderbot.iris.gl.texture.TextureType;
import net.coderbot.iris.shaderpack.texture.TextureFilteringData;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mockStatic;

class RawTextureUploadGLTest extends GLStateManagerIntegrationFixture {
    @Test
    void stagingFailureKeepsThePreviousTextureBound() {
        var filters = new TextureFilteringData(false, true);
        byte[] pixels = new byte[4];
        var previous = new GlTexture(TextureType.TEXTURE_2D, 1, 1, 0, GL11.GL_RGBA8, GL11.GL_RGBA,
            GL11.GL_UNSIGNED_BYTE, pixels, filters);
        int id = previous.getTextureId().getAsInt();
        try {
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, id);
            var failure = new OutOfMemoryError("Direct buffer allocation failed");
            try (var buffers = mockStatic(BufferUtils.class)) {
                buffers.when(() -> BufferUtils.createByteBuffer(pixels.length)).thenThrow(failure);
                assertSame(failure, assertThrows(OutOfMemoryError.class, () -> new GlTexture(
                    TextureType.TEXTURE_2D, 1, 1, 0, GL11.GL_RGBA8, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels, filters)));
            }
            assertTrue(GL11.glIsTexture(id));
            assertEquals(id, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
            previous.destroy();
        }
    }

    @Test
    void uploadsTightRgbHalfFloatRowsAndRestoresUnpackState() {
        ByteBuffer pixels = ByteBuffer.allocate(36).order(ByteOrder.nativeOrder());
        for (int x = 0; x < 3; x++) {
            pixels.putShort((short) 0x3c00).putShort((short) 0x3800).putShort((short) 0x3400);
        }
        for (int x = 0; x < 3; x++) {
            pixels.putShort((short) 0x3400).putShort((short) 0x3c00).putShort((short) 0x3800);
        }

        GLSMTextures.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 8);
        GLSMTextures.glPixelStorei(GL11.GL_UNPACK_SKIP_ROWS, 1);
        GlTexture texture = null;
        try {
            texture = new GlTexture(TextureType.TEXTURE_2D, 3, 2, 0, GL30.GL_RGB16F,
                GL11.GL_RGB, GL30.GL_HALF_FLOAT, pixels.array(), new TextureFilteringData(false, true));
            assertEquals(8, GL11.glGetInteger(GL11.GL_UNPACK_ALIGNMENT));
            assertEquals(1, GL11.glGetInteger(GL11.GL_UNPACK_SKIP_ROWS));

            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture.getTextureId().getAsInt());
            var readback = BufferUtils.createFloatBuffer(18);
            GL11.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGB, GL11.GL_FLOAT, readback);
            float[] rgb = new float[18];
            readback.get(rgb);
            assertArrayEquals(new float[] {
                1, 0.5f, 0.25f, 1, 0.5f, 0.25f, 1, 0.5f, 0.25f,
                0.25f, 1, 0.5f, 0.25f, 1, 0.5f, 0.25f, 1, 0.5f,
            }, rgb);
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            if (texture != null) texture.destroy();
            GLSMTextures.glPixelStorei(GL11.GL_UNPACK_SKIP_ROWS, 0);
            GLSMTextures.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 4);
        }
    }
}
