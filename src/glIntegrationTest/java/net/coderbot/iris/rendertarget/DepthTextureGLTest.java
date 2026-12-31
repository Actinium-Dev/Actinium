package net.coderbot.iris.rendertarget;

import com.gtnewhorizons.angelica.glsm.DeferredTextureBinding;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import net.coderbot.iris.gl.texture.DepthBufferFormat;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mockStatic;

class DepthTextureGLTest extends GLStateManagerIntegrationFixture {
    @BeforeAll
    static void initializeGlsm() {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        GLStateManager.markSplashComplete("DepthTextureGLTest");
    }

    @Test
    void successfulSetupRestoresThePendingMaterialBinding() {
        int material = GLSMTextures.glGenTextures();
        DeferredTextureBinding.defer(material);
        DepthTexture depth = null;
        try {
            depth = new DepthTexture(8, 6, DepthBufferFormat.DEPTH24);
            assertTrue(GL11.glIsTexture(depth.getTextureId()));
            assertEquals(material, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
            assertEquals(material, GLSMTextures.getBoundTextureForServerState());
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            if (depth != null) depth.destroy();
            GLSMTextures.glDeleteTextures(material);
        }
    }

    @Test
    void resizeFailureReleasesTheTextureCreatedByBinding() {
        assertSetupFailure(new OutOfMemoryError("Depth image allocation failed"), true);
    }

    @Test
    void filterFailureReleasesTheAllocatedDepthImage() {
        assertSetupFailure(new IllegalStateException("Depth filtering failed"), false);
    }

    private static void assertSetupFailure(Throwable failure, boolean failResize) {
        int previous = GLSMTextures.glGenTextures();
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, previous);
        GLSMTextures.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 8);
        GLSMTextures.glPixelStorei(GL11.GL_UNPACK_SKIP_ROWS, 1);
        int[] created = {0};
        try {
            try (var render = mockStatic(RenderSystem.class)) {
                render.when(() -> RenderSystem.createTexture(GL11.GL_TEXTURE_2D)).thenAnswer(call -> {
                    int id = (int) call.callRealMethod();
                    // Creation without direct state access binds the texture before returning.
                    if (failResize) GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, id);
                    created[0] = id;
                    return id;
                });
                render.when(() -> RenderSystem.texImage2D(anyInt(), anyInt(), anyInt(), anyInt(), anyInt(),
                    anyInt(), anyInt(), anyInt(), anyInt(), isNull())).thenAnswer(call -> {
                        call.callRealMethod();
                        assertTrue(GL11.glIsTexture(created[0]));
                        if (failResize) throw failure;
                        return null;
                    });
                render.when(() -> RenderSystem.texParameteri(anyInt(), anyInt(), anyInt(), anyInt())).thenThrow(failure);
                assertSame(failure, assertThrows(Throwable.class, () -> new DepthTexture(8, 6, DepthBufferFormat.DEPTH24)));
            }

            // GLSM drains pending texture deletions when another name is requested.
            int next = GLSMTextures.glGenTextures();
            try {
                int bound = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
                boolean live = GL11.glIsTexture(created[0]);
                System.out.printf("[IrisDepthTextureSetup] stage=%s id=%d live=%s previous=%d bound=%d unpack=%d,%d%n",
                    failResize ? "resize" : "filter", created[0], live, previous, bound,
                    GL11.glGetInteger(GL11.GL_UNPACK_ALIGNMENT), GL11.glGetInteger(GL11.GL_UNPACK_SKIP_ROWS));
                assertFalse(live, "Incomplete depth texture is still allocated");
                assertTrue(GL11.glIsTexture(previous));
                assertEquals(previous, bound);
                assertEquals(previous, GLSMTextures.getBoundTextureForServerState());
                assertEquals(8, GL11.glGetInteger(GL11.GL_UNPACK_ALIGNMENT));
                assertEquals(1, GL11.glGetInteger(GL11.GL_UNPACK_SKIP_ROWS));
                assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            } finally {
                GLSMTextures.glDeleteTextures(next);
            }
        } finally {
            GLSMTextures.glPixelStorei(GL11.GL_UNPACK_SKIP_ROWS, 0);
            GLSMTextures.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 4);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
            GLSMTextures.glDeleteTextures(previous);
            if (GL11.glIsTexture(created[0])) GLSMTextures.glDeleteTextures(created[0]);
        }
    }
}
