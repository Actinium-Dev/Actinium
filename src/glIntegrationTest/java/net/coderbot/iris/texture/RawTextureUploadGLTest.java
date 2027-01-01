package net.coderbot.iris.texture;

import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureResources;
import com.gtnewhorizons.angelica.glsm.debug.capture.TextureAllocations;
import com.gtnewhorizons.angelica.glsm.texture.TextureTargets;
import net.coderbot.iris.gl.texture.GlTexture;
import net.coderbot.iris.gl.texture.TextureType;
import net.coderbot.iris.shaderpack.texture.TextureFilteringData;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mockStatic;

class RawTextureUploadGLTest extends GLStateManagerIntegrationFixture {
    @BeforeAll
    static void initializeGlsm() {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        GLStateManager.markSplashComplete("RawTextureUploadGLTest");
    }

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
            previous.delete();
        }
    }

    @ParameterizedTest
    @EnumSource(TextureType.class)
    void uploadFailureRestoresEachTargetAndDeletesTheIncompleteTexture(TextureType target) {
        int type = target.getGlType();
        var failure = new OutOfMemoryError("Image allocation failed");
        try (var allocations = mockStatic(TextureAllocations.class)) {
            allocations.when(() -> TextureAllocations.boundImage(anyString(), eq(type), anyInt(), anyInt(),
                anyInt(), anyInt(), anyInt())).thenAnswer(call -> {
                    assertEquals(1, GL11.glGetInteger(GL11.GL_UNPACK_ALIGNMENT));
                    assertEquals(0, GL11.glGetInteger(GL11.GL_UNPACK_SKIP_ROWS));
                    throw failure;
                });
            assertSetupFailure(target, failure);
        }
    }

    @Test
    void filterFailureAfterUploadReleasesTheTexture() {
        var failure = new IllegalStateException("Filter setup failed");
        try (var render = mockStatic(RenderSystem.class)) {
            render.when(() -> RenderSystem.texImage2D(anyInt(), anyInt(), anyInt(), anyInt(), anyInt(),
                anyInt(), anyInt(), anyInt(), anyInt(), any())).thenCallRealMethod();
            render.when(() -> RenderSystem.texParameteri(anyInt(), anyInt(), anyInt(), anyInt())).thenThrow(failure);
            assertSetupFailure(TextureType.TEXTURE_2D, failure);
        }
    }

    private static void assertSetupFailure(TextureType target, Throwable failure) {
        int type = target.getGlType();
        int previous = GLSMTextures.glGenTextures();
        int[] created = {0};
        GLSMTextures.glBindTexture(type, previous);
        GLSMTextures.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 8);
        GLSMTextures.glPixelStorei(GL11.GL_UNPACK_SKIP_ROWS, 1);
        try {
            try (var capture = mockStatic(CaptureResources.class)) {
                capture.when(() -> CaptureResources.created(eq("texture"), anyInt())).thenAnswer(call -> {
                    created[0] = call.getArgument(1);
                    return created[0];
                });
                int height = target == TextureType.TEXTURE_1D ? 0 : 1;
                int depth = target == TextureType.TEXTURE_3D ? 1 : 0;
                assertSame(failure, assertThrows(Throwable.class, () -> new GlTexture(target, 1, height, depth,
                    GL11.GL_RGBA8, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, new byte[4], new TextureFilteringData(false, true))));
            }
            // GLSM drains pending texture deletions when another name is requested.
            int next = GLSMTextures.glGenTextures();
            try {
                int bound = GL11.glGetInteger(TextureTargets.bindingQuery(type));
                boolean live = GL11.glIsTexture(created[0]);
                System.out.printf("[IrisRawTextureSetup] target=%s error=%s id=%d live=%s previous=%d bound=%d unpack=%d,%d%n",
                    target, failure.getMessage(), created[0], live, previous, bound,
                    GL11.glGetInteger(GL11.GL_UNPACK_ALIGNMENT), GL11.glGetInteger(GL11.GL_UNPACK_SKIP_ROWS));
                assertTrue(created[0] > 0);
                assertFalse(live, "Incomplete texture is still allocated");
                assertTrue(GL11.glIsTexture(previous));
                assertEquals(previous, bound);
                assertEquals(previous, GLSMTextures.getBoundTextureForTarget(type));
                assertEquals(8, GL11.glGetInteger(GL11.GL_UNPACK_ALIGNMENT));
                assertEquals(1, GL11.glGetInteger(GL11.GL_UNPACK_SKIP_ROWS));
                assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            } finally {
                GLSMTextures.glDeleteTextures(next);
            }
        } finally {
            GLSMTextures.glPixelStorei(GL11.GL_UNPACK_SKIP_ROWS, 0);
            GLSMTextures.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 4);
            GLSMTextures.glBindTexture(type, 0);
            GLSMTextures.glDeleteTextures(previous);
            if (GL11.glIsTexture(created[0])) GLSMTextures.glDeleteTextures(created[0]);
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
        int previous = GLSMTextures.glGenTextures();
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, previous);
        GlTexture texture = null;
        try {
            texture = new GlTexture(TextureType.TEXTURE_2D, 3, 2, 0, GL30.GL_RGB16F,
                GL11.GL_RGB, GL30.GL_HALF_FLOAT, pixels.array(), new TextureFilteringData(false, true));
            assertEquals(previous, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
            assertEquals(previous, GLSMTextures.getBoundTextureForServerState());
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
            if (texture != null) texture.delete();
            GLSMTextures.glDeleteTextures(previous);
            GLSMTextures.glPixelStorei(GL11.GL_UNPACK_SKIP_ROWS, 0);
            GLSMTextures.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 4);
        }
    }
}
