package com.dhj.actinium.compat.thaumicaugmentation;

import com.dhj.actinium.render.RenderWorldRecursionGuard;
import com.dhj.actinium.render.iris.WorldRenderRecovery;
import com.gtnewhorizons.angelica.api.world.WorldDrawStage;
import com.gtnewhorizons.angelica.glsm.GLSMAttribStack;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import it.unimi.dsi.fastutil.ints.IntSets;
import net.coderbot.iris.gl.framebuffer.GlFramebuffer;
import net.coderbot.iris.gl.texture.DepthBufferFormat;
import net.coderbot.iris.rendertarget.DepthTexture;
import net.coderbot.iris.rendertarget.RenderTargets;
import net.coderbot.iris.shaderpack.PackDirectivesFixtures;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class ThaumicShaderTilesGLTest extends GLStateManagerIntegrationFixture {
    @BeforeAll
    static void initializeGlsm() {
        installDefaultGlsmConfig();
        GLStateManager.bindDisplayContext(new Object(), context);
        var caps = GL.getCapabilities();
        RenderSystem.initializeGlslCapabilityForTesting(caps.OpenGL30 ? 130 : 120);
        RenderSystem.initializeFormatFallbackSupportForTesting(caps.OpenGL31, caps.OpenGL30);
    }

    @BeforeEach
    void enterMainView() {
        RenderWorldRecursionGuard.enter();
    }

    @AfterEach
    void exitView() {
        RenderWorldRecursionGuard.exit();
    }

    @Test
    void passOneTilesSurviveUntilTheNextSolidPassAndDrawOnlyOnce() {
        List<String> queue = new ArrayList<>();
        List<List<String>> draws = new ArrayList<>();
        ThaumicShaderTiles tiles = new ThaumicShaderTiles(() -> {
            draws.add(List.copyOf(queue));
            queue.clear();
        }, () -> false);
        try {
            assertTrue(tiles.enqueue(List.of(queue), () -> fail(), false));
            queue.add("obelisk");
            tiles.draw(1, 0.5f);
            RenderWorldRecursionGuard.exit();
            RenderWorldRecursionGuard.enter();
            assertTrue(draws.isEmpty());
            assertTrue(tiles.enqueue(List.of(queue), () -> fail(), false));
            queue.add("glass");
            tiles.draw(0, 0.75f);
            tiles.draw(0, 0.25f);
            assertEquals(List.of(List.of("obelisk", "glass")), draws);
            assertFalse(WorldDrawStage.hasDrawers());
        } finally {
            tiles.discard();
        }
    }

    @ParameterizedTest
    @EnumSource(value = DepthBufferFormat.class, names = {"DEPTH24", "DEPTH24_STENCIL8"})
    void deferredTilesWriteSceneColorAndOpaqueDepth(DepthBufferFormat format) {
        var depth = new DepthTexture(2, 1, format);
        var directives = PackDirectivesFixtures.colortex0And1();
        var targets = new RenderTargets(2, 1, depth.getTextureId(), 0, format,
            directives.getRenderTargetDirectives().getRenderTargetSettings(), directives);
        var packed = targets.createGbufferFramebuffer(IntSets.EMPTY_SET, new int[]{1});
        var scene = targets.createGbufferFramebuffer(IntSets.singleton(0), new int[]{0});
        int program = GL20.glCreateProgram();
        int vao = GL30.glGenVertexArrays();
        List<String> queue = new ArrayList<>();
        ThaumicShaderTiles tiles = new ThaumicShaderTiles(() -> {
            assertTrue(GLStateManager.isForeignDraw());
            assertEquals(scene.getId(), GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING));
            assertEquals(GL11.GL_NONE, GL11.glGetInteger(GL20.GL_DRAW_BUFFER1));
            GLSMPrograms.glUseProgram(program);
            GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
            queue.clear();
        }, () -> true);
        GLSMAttribStack.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS);
        try {
            attachShader(program, GL20.GL_VERTEX_SHADER, """
                #version 130
                void main() {
                    gl_Position = vec4(gl_VertexID == 1 ? 3.0 : -1.0, gl_VertexID == 2 ? 3.0 : -1.0, 0.0, 1.0);
                }
                """);
            attachShader(program, GL20.GL_FRAGMENT_SHADER, """
                #version 130
                out vec4 color;
                void main() { color = vec4(1, 0, 0, 1); }
                """);
            GL20.glLinkProgram(program);
            assertEquals(GL11.GL_TRUE, GL20.glGetProgrami(program, GL20.GL_LINK_STATUS), GL20.glGetProgramInfoLog(program));
            GLSMVertexInput.glBindVertexArray(vao);
            GLSMRasterizer.glViewport(0, 0, 2, 1);
            GLSMEnable.glDisable(GL11.GL_BLEND);
            GLSMDepthStencilAlpha.glDepthMask(true);
            packed.bind();
            GL30.glClearBufferfv(GL11.GL_COLOR, 0, new float[]{0, 1, 0, 1});
            scene.bind();
            GL30.glClearBufferfv(GL11.GL_COLOR, 0, new float[]{0, 0, 1, 1});
            GL30.glClearBufferfv(GL11.GL_DEPTH, 0, new float[]{1});
            GLSMRasterizer.glScissor(0, 0, 1, 1);
            GLSMRasterizer.enableScissorTest();
            GL30.glClearBufferfv(GL11.GL_DEPTH, 0, new float[]{0.25f});
            GLSMRasterizer.disableScissorTest();
            targets.copyPreHandDepth();
            targets.copyPreTranslucentDepth();
            scene.bindAsReadBuffer();
            GLSMEnable.glDisable(GL11.GL_DEPTH_TEST);
            GLSMDepthStencilAlpha.glDepthMask(false);
            packed.bindAsDrawBuffer();
            assertTrue(tiles.enqueue(List.of(queue), () -> fail(), false));
            queue.add("glass");
            tiles.draw(0, 0);
            assertEquals(List.of("glass"), queue);
            tiles.drawDeferred(() -> scene, targets::refreshPreTranslucentDepth);
            tiles.drawDeferred(() -> fail("repeated translucent prelude"), () -> fail("repeated depth copy"));
            assertTrue(queue.isEmpty());
            assertFalse(GLStateManager.isForeignDraw());
            assertFalse(GL11.glIsEnabled(GL11.GL_DEPTH_TEST));
            assertFalse(GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK));
            assertEquals(packed.getId(), GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING));
            assertEquals(scene.getId(), GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING));
            assertEquals(0x0000ff, pixel(0), "opaque occluder");
            assertEquals(0xff0000, pixel(1), "visible tile");
            packed.bindAsReadBuffer();
            assertEquals(0x00ff00, pixel(1), "packed material");
            assertDepth(targets.getDepthTextureNoTranslucents(), 0.25f, 0.5f);
            assertDepth(targets.getDepthTextureNoHand(), 0.25f, 1.0f);
            scene.bind();
            GLSMDepthStencilAlpha.glDepthMask(true);
            GL30.glClearBufferfv(GL11.GL_DEPTH, 0, new float[]{0.1f});
            targets.copyPreTranslucentDepth();
            assertDepth(targets.getDepthTextureNoTranslucents(), 0.25f, 0.5f);
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            tiles.discard();
            GLSMAttribStack.glPopAttrib();
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            GLSMVertexInput.glBindVertexArray(0);
            GL30.glDeleteVertexArrays(vao);
            GL20.glDeleteProgram(program);
            targets.destroy();
            depth.destroy();
        }
    }

    private static void assertDepth(DepthTexture texture, float occluder, float glass) {
        var probe = new GlFramebuffer();
        try {
            probe.addDepthAttachment(texture.getTextureId());
            probe.noDrawBuffers();
            probe.noReadBuffer();
            probe.bindAsReadBuffer();
            var values = BufferUtils.createFloatBuffer(2);
            GLSMFramebuffer.glReadPixels(0, 0, 2, 1, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, values);
            assertEquals(occluder, values.get(0), 0.0001f);
            assertEquals(glass, values.get(1), 0.0001f);
        } finally {
            probe.destroy();
        }
    }

    private static void attachShader(int program, int type, String source) {
        int shader = GL20.glCreateShader(type);
        try {
            GL20.glShaderSource(shader, source);
            GL20.glCompileShader(shader);
            assertEquals(GL11.GL_TRUE, GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS), GL20.glGetShaderInfoLog(shader));
            GL20.glAttachShader(program, shader);
        } finally {
            GL20.glDeleteShader(shader);
        }
    }

    private static int pixel(int x) {
        var color = BufferUtils.createByteBuffer(4);
        GL11.glReadPixels(x, 0, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, color);
        return (color.get(0) & 255) << 16 | (color.get(1) & 255) << 8 | (color.get(2) & 255);
    }

    @Test
    void failedTargetCreationRestoresBindingsAndDiscardsTheQueue() {
        int fbo = GL30.glGenFramebuffers();
        var failure = new IllegalStateException("incomplete framebuffer");
        var tiles = new ThaumicShaderTiles(() -> fail(), () -> true);
        var queue = new ArrayList<>(List.of("glass"));
        try {
            assertTrue(tiles.enqueue(List.of(queue), () -> assertTrue(queue.isEmpty()), false));
            tiles.draw(0, 0);
            assertSame(failure, assertThrows(IllegalStateException.class, () -> tiles.drawDeferred(() -> {
                GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo);
                throw failure;
            }, () -> fail("failed draw published depth"))));
            assertEquals(0, GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING));
            assertEquals(0, GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING));
            assertFalse(GLStateManager.isForeignDraw());
            assertFalse(WorldDrawStage.hasDrawers());
            assertTrue(queue.isEmpty());
        } finally {
            tiles.discard();
            GLSMFramebuffer.glDeleteFramebuffers(fbo);
        }
    }

    @Test
    void interruptedTileRestoresOuterStateAndDoesNotReplay() {
        RuntimeException failure = new IllegalStateException("shader tile");
        List<String> queue = new ArrayList<>();
        ThaumicShaderTiles tiles = new ThaumicShaderTiles(() -> {
            assertEquals(0, GLSMTextures.getActiveTextureUnit());
            GLSMMatrices.glPushMatrix();
            GLSMDepthStencilAlpha.glDepthMask(false);
            GLSMPrograms.glUseProgram(0);
            throw failure;
        }, () -> false);
        int previousUnit = GLSMTextures.getActiveTextureUnit();
        boolean previousMask = GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK);
        int previousProgram = GLSMPrograms.getActiveProgram();
        int program = GL20.glCreateProgram();
        int shader = GL20.glCreateShader(GL20.GL_FRAGMENT_SHADER);
        int depth = WorldRenderRecovery.modelViewDepth();
        try {
            GL20.glShaderSource(shader, "#version 120\nvoid main() { gl_FragColor = vec4(1.0); }");
            GL20.glCompileShader(shader);
            GL20.glAttachShader(program, shader);
            GL20.glLinkProgram(program);
            assertEquals(GL11.GL_TRUE, GL20.glGetProgrami(program, GL20.GL_LINK_STATUS), GL20.glGetProgramInfoLog(program));
            GLSMPrograms.glUseProgram(program);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE1);
            GLSMDepthStencilAlpha.glDepthMask(true);
            assertTrue(tiles.enqueue(List.of(queue), () -> assertTrue(queue.isEmpty()), false));
            queue.add("glass");
            assertSame(failure, assertThrows(IllegalStateException.class, () -> tiles.draw(0, 0)));
            assertEquals(depth, WorldRenderRecovery.modelViewDepth());
            assertEquals(1, GLSMTextures.getActiveTextureUnit());
            assertEquals(program, GLSMPrograms.getActiveProgram());
            assertEquals(program, GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM));
            assertTrue(GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK));
            assertTrue(queue.isEmpty());
            assertFalse(WorldDrawStage.hasDrawers(0));
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            tiles.discard();
            GLSMPrograms.glUseProgram(previousProgram);
            GL20.glDeleteShader(shader);
            GL20.glDeleteProgram(program);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + previousUnit);
            GLSMDepthStencilAlpha.glDepthMask(previousMask);
        }
    }
}
