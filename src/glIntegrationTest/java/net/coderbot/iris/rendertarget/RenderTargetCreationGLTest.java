package net.coderbot.iris.rendertarget;

import com.gtnewhorizons.angelica.glsm.DeferredTextureBinding;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import it.unimi.dsi.fastutil.ints.IntSets;
import net.coderbot.iris.gl.program.ProgramBuilder;
import net.coderbot.iris.gl.texture.DepthBufferFormat;
import net.coderbot.iris.pipeline.ClearPassCreator;
import net.coderbot.iris.samplers.IrisSamplers;
import net.coderbot.iris.shaderpack.PackDirectives;
import net.coderbot.iris.shaderpack.ProgramSet;
import net.coderbot.iris.shaderpack.ShaderPack;
import net.coderbot.iris.shaderpack.ShaderProperties;
import net.coderbot.iris.shaderpack.include.AbsolutePackPath;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.mockito.MockMakers;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.withSettings;

class RenderTargetCreationGLTest extends GLStateManagerIntegrationFixture {
    @BeforeAll
    static void initializeGlsm() {
        installDefaultGlsmConfig();
        var capabilities = GL.getCapabilities();
        RenderSystem.initializeFormatFallbackSupportForTesting(capabilities.OpenGL31, capabilities.OpenGL30);
    }

    @Test
    void onlyUsedTargetsExistAndAreCleared() {
        var pack = mock(ShaderPack.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        var programs = new ProgramSet(AbsolutePackPath.fromAbsolutePath("/"), path ->
            path.getPathString().equals("/composite.fsh") ? """
                const bool colortex9Clear = false;
                const bool colortex6Clear = false;
                const vec4 colortex6ClearColor = vec4(1.0, 0.0, 0.0, 1.0);
                """ : null,
            ShaderProperties.empty(), pack);
        var directives = programs.getPackDirectives();
        var format = DepthBufferFormat.DEPTH24;
        var depth = new DepthTexture(8, 4, format);
        var targets = new RenderTargets(depth, 8, 4, depth.getTextureId(), 0, format, directives);
        try {
            assertEquals(0, targets.getCreatedTargetCount());
            var read = targets.createGbufferFramebuffer(IntSets.EMPTY_SET, new int[]{2, 7});
            assertCreated(targets, Set.of(2, 7));
            try (var builder = ProgramBuilder.begin("lazy_targets",
                    "#version 330 core\nvoid main() { gl_Position = vec4(0.0); }", null, """
                    #version 330 core
                    uniform sampler2D colortex9;
                    uniform sampler2D gaux1;
                    uniform sampler2D colortex6;
                    out vec4 color;
                    void main() { color = texture(colortex9, vec2(0.5)) + texture(gaux1, vec2(0.5)); }
                    """, IrisSamplers.WORLD_RESERVED_TEXTURE_UNITS)) {
                IrisSamplers.addRenderTargetSamplers(builder, () -> IntSets.EMPTY_SET, targets, false, null);
            }
            var used = Set.of(2, 4, 7, 9);
            assertCreated(targets, used);
            assertCleared(targets, directives, true, used);
            assertCleared(targets, directives, false, Set.of(2, 4, 7));

            targets.onFullClear();
            depth.resize(4, 2, format);
            assertTrue(targets.resizeIfNeeded(depth, 1, depth.getTextureId(), 4, 2, format, directives));
            assertTrue(targets.isFullClearRequired());
            assertCreated(targets, used);
            for (int index : used) {
                assertEquals(4, targets.get(index).getWidth());
                assertEquals(2, targets.get(index).getHeight());
            }
            targets.onFullClear();
            var draw = targets.createGbufferFramebuffer(IntSets.EMPTY_SET, new int[]{2, 4, 7});
            draw.bindAsDrawBuffer();
            read.bindAsReadBuffer();
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, depth.getTextureId());
            GLSMRasterizer.enableScissorTest();
            GLSMRasterizer.glScissor(0, 0, 1, 1);
            var late = targets.getOrCreate(1);
            assertSame(late, targets.getOrCreate(1));
            assertEquals(depth.getTextureId(), GLSMTextures.getBoundTextureForServerState());
            assertEquals(depth.getTextureId(), GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
            assertEquals(draw.getId(), GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING));
            assertEquals(read.getId(), GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING));
            for (int i = 0; i < 3; i++) {
                assertEquals(GL30.GL_COLOR_ATTACHMENT0 + i, GL11.glGetInteger(GL20.GL_DRAW_BUFFER0 + i));
            }
            assertTrue(GLSMRasterizer.getScissorTest().isEnabled());
            assertBothTextures(late, 0xffffffff);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, depth.getTextureId());
            DeferredTextureBinding.defer(late.getAltTexture());
            var persistent = targets.getOrCreate(6);
            assertEquals(late.getAltTexture(), GLSMTextures.getBoundTextureForServerState());
            assertEquals(late.getAltTexture(), GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
            DeferredTextureBinding.consume();
            assertEquals(late.getAltTexture(), GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
            assertBothTextures(persistent, 0xff0000ff);
            assertCreated(targets, Set.of(1, 2, 4, 6, 7, 9));
            assertCleared(targets, directives, false, Set.of(1, 2, 4, 7));
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            GLSMRasterizer.disableScissorTest();
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
            targets.destroy();
            depth.destroy();
        }
    }

    private static void assertCreated(RenderTargets targets, Set<Integer> expected) {
        assertEquals(expected.size(), targets.getCreatedTargetCount());
        for (int i = 0; i < targets.getRenderTargetCount(); i++) {
            assertEquals(expected.contains(i), targets.get(i) != null, "colortex" + i);
        }
    }

    private static void assertCleared(RenderTargets targets, PackDirectives directives, boolean full, Set<Integer> expected) {
        var textures = new HashSet<Integer>();
        int maxDrawBuffers = GL11.glGetInteger(GL20.GL_MAX_DRAW_BUFFERS);
        for (var pass : ClearPassCreator.createClearPasses(targets, full, directives.getRenderTargetDirectives())) {
            for (int i = 0; i < maxDrawBuffers; i++) {
                textures.add(pass.getFramebuffer().getColorAttachment(i));
            }
        }
        textures.remove(0);
        var expectedTextures = new HashSet<Integer>();
        for (int index : expected) {
            expectedTextures.add(targets.get(index).getMainTexture());
            expectedTextures.add(targets.get(index).getAltTexture());
        }
        assertEquals(expectedTextures, textures);
    }

    private static void assertBothTextures(RenderTarget target, int color) {
        assertNotEquals(target.getMainTexture(), target.getAltTexture());
        for (int texture : new int[]{target.getMainTexture(), target.getAltTexture()}) {
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
            assertEquals(4, GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_WIDTH));
            assertEquals(2, GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_HEIGHT));
            var pixels = BufferUtils.createIntBuffer(4 * 2);
            GLSMTextures.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
            for (int i = 0; i < pixels.capacity(); i++) {
                assertEquals(color, pixels.get(i), "texture " + texture + ", texel " + i);
            }
        }
    }
}
