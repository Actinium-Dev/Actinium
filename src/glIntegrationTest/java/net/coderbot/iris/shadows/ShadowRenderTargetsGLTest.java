package net.coderbot.iris.shadows;

import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureResources;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import net.coderbot.iris.pipeline.WorldRenderingPipeline;
import net.coderbot.iris.shaderpack.ConstDirectiveParser;
import net.coderbot.iris.shaderpack.DispatchingDirectiveHolder;
import net.coderbot.iris.shaderpack.PackShadowDirectives;
import net.coderbot.iris.shaderpack.ShaderProperties;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.mockito.MockMakers;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.withSettings;

class ShadowRenderTargetsGLTest extends GLStateManagerIntegrationFixture {
    @BeforeAll
    static void initializeGlsm() {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        GLStateManager.markSplashComplete("ShadowRenderTargetsGLTest");
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 2})
    void failedLoadReleasesShadowAttachments(int resolution) {
        var settings = new PackShadowDirectives(ShaderProperties.empty());
        var directives = new DispatchingDirectiveHolder();
        settings.acceptDirectives(directives);
        ConstDirectiveParser.findDirectives("const int shadowMapResolution = " + resolution + ";")
            .forEach(directives::processDirective);
        var pipeline = mock(WorldRenderingPipeline.class, withSettings().mockMaker(MockMakers.PROXY));
        var textures = new IntArrayList();
        var framebuffers = new IntArrayList();
        var previous = new ShadowRenderTargets(pipeline, 2, settings);
        try {
            try (var capture = mockStatic(CaptureResources.class)) {
                capture.when(() -> CaptureResources.created(anyString(), anyInt())).thenAnswer(call -> {
                    String type = call.getArgument(0);
                    int id = call.getArgument(1);
                    if (type.equals("texture")) textures.add(id);
                    if (type.equals("framebuffer")) {
                        framebuffers.add(id);
                        removeColorStorage(textures);
                    }
                    return id;
                });
                var failure = assertThrows(RuntimeException.class,
                    () -> new ShadowRenderTargets(pipeline, settings.getResolution(), settings));
                if (resolution == 0) {
                    assertInstanceOf(IllegalArgumentException.class, failure);
                    assertTrue(textures.isEmpty(), "Invalid resolution must fail before allocating storage");
                } else {
                    assertInstanceOf(IllegalStateException.class, failure);
                    assertFalse(framebuffers.isEmpty());
                    assertFalse(textures.isEmpty());
                }
                assertEquals(0, failure.getSuppressed().length);
            }
            int next = GLSMTextures.glGenTextures();
            try {
                System.out.printf("[IrisShadowCleanup] resolution=%d textures=%s framebuffers=%s%n", resolution, textures, framebuffers);
                for (int id : framebuffers) assertFalse(GL30.glIsFramebuffer(id), "Leaked framebuffer " + id);
                for (int id : textures) assertFalse(GL11.glIsTexture(id), "Leaked texture " + id);
                assertTrue(previous.getDepthSourceFb().isComplete());
                assertTrue(GL11.glIsTexture(previous.getDepthTexture().getTextureId()));
            } finally {
                GLSMTextures.glDeleteTextures(next);
            }
        } finally {
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            previous.destroy();
        }
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    // Force a genuinely incomplete attachment without requesting a large texture.
    private static void removeColorStorage(IntArrayList textures) {
        int previous = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        try {
            for (int id : textures) {
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, id);
                if (GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_RED_SIZE) > 0) {
                    GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, 0, 0, 0, GL11.GL_RGBA,
                        GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
                }
            }
        } finally {
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, previous);
        }
    }
}
