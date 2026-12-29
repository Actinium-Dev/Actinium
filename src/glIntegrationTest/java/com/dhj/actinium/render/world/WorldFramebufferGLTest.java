package com.dhj.actinium.render.world;

import com.dhj.actinium.api.render.interop.OpenGlFrame;
import com.dhj.actinium.api.render.terrain.SolidTerrainPass;
import com.dhj.actinium.api.render.terrain.SolidTerrainPass.Attachment;
import com.dhj.actinium.api.render.terrain.SolidTerrainPass.ColorAttachment;
import com.dhj.actinium.api.render.upscaling.SolidTerrainSession;
import com.dhj.actinium.api.render.world.RenderSize;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import it.unimi.dsi.fastutil.ints.IntSets;
import net.coderbot.iris.celeritas.CeleritasTerrainPipeline;
import net.coderbot.iris.celeritas.IrisTerrainPass;
import net.coderbot.iris.rendertarget.IRenderTargetExt;
import net.coderbot.iris.rendertarget.RenderTargets;
import net.coderbot.iris.shaderpack.ProgramSet;
import net.coderbot.iris.shaderpack.ShaderPack;
import net.coderbot.iris.shaderpack.ShaderProperties;
import net.coderbot.iris.shaderpack.include.AbsolutePackPath;
import net.minecraft.client.shader.Framebuffer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.mockito.ArgumentCaptor;
import org.mockito.MockMakers;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class WorldFramebufferGLTest extends GLStateManagerIntegrationFixture {
    private static final RenderSize INPUT = new RenderSize(3, 2);
    private static final RenderSize OUTPUT = new RenderSize(7, 5);
    private static final int NATIVE_STENCIL = 0x35;
    private static final int[] RED = {255, 0, 0, 255};
    private static final int[] BLUE = {0, 0, 255, 255};
    private static final int[] GREEN = {0, 255, 0, 255};

    @BeforeAll
    static void configureGlsm() {
        installDefaultGlsmConfig();
        GLStateManager.markSplashComplete("WorldFramebufferGLTest");
    }

    @BeforeEach
    void initializeGlsmContext() {
        GLStateManager.bindDisplayContext(new Object(), context);
        GLStateManager.recreateDefaultVertexArray();
    }

    @Test
    void samplesSceneTexturesAndRestoresDepthStencilAndCallbackState() {
        try (NativeTarget main = new NativeTarget(OUTPUT); WorldFramebuffer frame = new WorldFramebuffer()) {
            int program = linkProbeProgram();
            int vao = GLSMVertexInput.glGenVertexArrays();
            int callbackVao = GLSMVertexInput.glGenVertexArrays();
            try {
                primeMain(main);
                frame.begin(main, INPUT);
                assertEquals(INPUT, frame.source().size());
                assertEquals(INPUT, frame.source().textureSize());
                assertEquals(OUTPUT, frame.output().size());
                assertEquals(frame.target().framebufferObject, GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING));
                assertViewport(INPUT);
                paintWorld();

                GLSMPrograms.glUseProgram(program);
                GLSMVertexInput.glBindVertexArray(vao);
                bindTexture(GL13.GL_TEXTURE1, main.framebufferTexture);
                bindTexture(GL13.GL_TEXTURE2, main.depthTexture);
                GLSMBlend.enableBlend();
                GLSMBlend.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
                GLSMDepthStencilAlpha.enableDepthTest();
                GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_GEQUAL);
                GLSMDepthStencilAlpha.glDepthMask(false);
                GLSMRasterizer.enableScissorTest();
                GLSMRasterizer.glScissor(0, 0, 1, 1);

                frame.present(gl -> {
                    assertEquals(gl.outputFramebuffer(), GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING));
                    assertEquals(gl.outputFramebuffer(), GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING));
                    assertEquals(main.framebufferTexture, gl.outputColorTexture());
                    assertNotEquals(gl.outputColorTexture(), gl.sourceColorTexture());
                    assertNotEquals(main.depthTexture, gl.sourceDepthTexture());
                    assertEquals(GL11.GL_NONE, GL30.glGetFramebufferAttachmentParameteri(GL30.GL_FRAMEBUFFER,
                            GL30.GL_DEPTH_ATTACHMENT, GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE));
                    assertViewport(OUTPUT);

                    GLSMVertexInput.glBindVertexArray(callbackVao);
                    bindTexture(GL13.GL_TEXTURE1, gl.sourceColorTexture());
                    bindTexture(GL13.GL_TEXTURE2, gl.sourceDepthTexture());
                    GL20.glUniform1i(GL20.glGetUniformLocation(program, "sceneColor"), 1);
                    GL20.glUniform1i(GL20.glGetUniformLocation(program, "sceneDepth"), 2);
                    GLSMBlend.disableBlend();
                    GLSMBlend.glBlendFunc(GL11.GL_ONE, GL11.GL_ZERO);
                    GLSMDepthStencilAlpha.disableDepthTest();
                    GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_ALWAYS);
                    GLSMDepthStencilAlpha.glDepthMask(true);
                    GLSMRasterizer.disableScissorTest();
                    GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
                    GLSMPrograms.glUseProgram(0);
                    GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
                    GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, frame.target().framebufferObject);
                    GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, 0);
                    GLSMRasterizer.glViewport(1, 1, 1, 1);
                });

                assertNativeOutput(main);
                assertEquals(program, GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM));
                assertEquals(vao, GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING));
                assertEquals(GL13.GL_TEXTURE2, GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE));
                assertEquals(main.depthTexture, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
                GLSMTextures.glActiveTexture(GL13.GL_TEXTURE1);
                assertEquals(main.framebufferTexture, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
                assertTrue(GL11.glIsEnabled(GL11.GL_BLEND));
                assertEquals(GL11.GL_SRC_ALPHA, GL11.glGetInteger(GL11.GL_BLEND_SRC));
                assertTrue(GL11.glIsEnabled(GL11.GL_DEPTH_TEST));
                assertEquals(GL11.GL_GEQUAL, GL11.glGetInteger(GL11.GL_DEPTH_FUNC));
                assertFalse(GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK));
                assertTrue(GL11.glIsEnabled(GL11.GL_SCISSOR_TEST));
                assertArrayEquals(BLUE, readColor(6, 4));
                assertMainDepthAndStencil();
                assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            } finally {
                GLSMPrograms.glUseProgram(0);
                GLSMPrograms.glDeleteProgram(program);
                GLSMVertexInput.glBindVertexArray(0);
                GLSMVertexInput.glDeleteVertexArrays(vao);
                GLSMVertexInput.glDeleteVertexArrays(callbackVao);
                bindTexture(GL13.GL_TEXTURE2, 0);
                bindTexture(GL13.GL_TEXTURE1, 0);
                GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
                GLSMBlend.disableBlend();
                GLSMDepthStencilAlpha.glDepthMask(true);
                GLSMDepthStencilAlpha.disableDepthTest();
                GLSMRasterizer.disableScissorTest();
            }
        }
    }

    @Test
    void nativeGenerationCopiesTheWholeSceneDespiteScissor() {
        try (NativeTarget main = new NativeTarget(OUTPUT); WorldFramebuffer frame = new WorldFramebuffer()) {
            primeMain(main);
            clearColor(BLUE);
            frame.begin(main, OUTPUT);
            paintWorld();
            frame.present(gl -> {
                GLSMRasterizer.enableScissorTest();
                GLSMRasterizer.glScissor(0, 0, 1, 1);
                frame.copyColor();
            });
            assertNativeOutput(main);
            assertArrayEquals(RED, readColor(6, 4));
            assertFalse(GL11.glIsEnabled(GL11.GL_SCISSOR_TEST));
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        }
    }

    @Test
    void failedCallbackRestoresOriginalColorAndDepthBeforeRethrowing() {
        try (NativeTarget main = new NativeTarget(OUTPUT); WorldFramebuffer frame = new WorldFramebuffer()) {
            primeMain(main);
            frame.begin(main, INPUT);
            paintWorld();
            var failure = new IllegalStateException("upscaler failed after writing color");
            assertSame(failure, assertThrows(IllegalStateException.class, () -> frame.present(gl -> {
                clearColor(GREEN);
                GLSMRasterizer.glViewport(1, 1, 1, 1);
                GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
                throw failure;
            })));
            assertNativeOutput(main);
            assertArrayEquals(RED, readColor(6, 4));
            assertMainDepthAndStencil();
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            frame.begin(main, INPUT);
            frame.abort();
            assertNativeOutput(main);
        }
    }

    @Test
    void reusesStableAttachmentsAndReplacesOutputOnSameNameVersionAndResize() {
        try (NativeTarget main = new NativeTarget(OUTPUT); WorldFramebuffer frame = new WorldFramebuffer()) {
            OpenGlFrame first = collectFrame(frame, main, INPUT);
            assertEquals(first, collectFrame(frame, main, INPUT));

            main.redefineColor();
            OpenGlFrame next = collectFrame(frame, main, INPUT);
            assertEquals(first.outputColorTexture(), next.outputColorTexture());
            assertNotEquals(first.outputFramebuffer(), next.outputFramebuffer());
            assertFalse(GL30.glIsFramebuffer(first.outputFramebuffer()));

            frame.begin(main, INPUT);
            int renderedSource = frame.target().framebufferTexture;
            RenderSize resized = new RenderSize(9, 7);
            main.rebuild(resized);
            frame.present(gl -> {
                assertEquals(renderedSource, gl.sourceColorTexture());
                assertEquals(main.framebufferTexture, gl.outputColorTexture());
                assertNotEquals(next.outputFramebuffer(), gl.outputFramebuffer());
                assertEquals(resized, frame.output().size());
                assertViewport(resized);
                clearColor(GREEN);
            });
            assertNativeOutput(main);
            assertArrayEquals(GREEN, readColor(8, 6));

            OpenGlFrame last = collectFrame(frame, main, new RenderSize(2, 2));
            assertNotEquals(renderedSource, last.sourceColorTexture());
            frame.close();
            int probe = GLSMTextures.glGenTextures();
            try {
                assertFalse(GL11.glIsTexture(last.sourceColorTexture()));
                assertFalse(GL11.glIsTexture(last.sourceDepthTexture()));
            } finally {
                GLSMTextures.glDeleteTextures(probe);
            }
            assertFalse(GL30.glIsFramebuffer(last.outputFramebuffer()));
            assertTrue(GL11.glIsTexture(main.framebufferTexture));
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        }
    }

    private enum SolidCase { ACCEPT, DECLINE, BEFORE_ERROR, DRAW_ERROR, AFTER_ERROR, DRAW_ERROR_FATAL_AFTER }

    private static void disturbSolidState() {
        GLSMPrograms.glUseProgram(0);
        GLSMVertexInput.glBindVertexArray(0);
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
        GLSMRasterizer.enableScissorTest();
        GLSMRasterizer.glScissor(0, 0, 0, 0);
    }

    @ParameterizedTest
    @EnumSource(SolidCase.class)
    void solidCallbacksRestoreBindingsAndOnlyPublishAddonWrites(SolidCase scenario) {
        RenderSystem.initializeGlslCapabilityForTesting(150);
        RenderSystem.initializeFormatFallbackSupportForTesting(GL.getCapabilities().OpenGL31, GL.getCapabilities().OpenGL30);
        var pack = new ProgramSet(AbsolutePackPath.fromAbsolutePath("/"), path -> switch (path.getPathString()) {
            case "/gbuffers_terrain.vsh" -> "void main() {}";
            case "/gbuffers_terrain.fsh" -> "/* DRAWBUFFERS:02 */\nvoid main() {}";
            default -> null;
        }, ShaderProperties.empty(), mock(ShaderPack.class, withSettings().mockMaker(MockMakers.SUBCLASS)));
        try (NativeTarget scene = new NativeTarget(INPUT); NativeTarget addon = new NativeTarget(INPUT)) {
            RenderTargets targets = new RenderTargets(scene, pack.getPackDirectives());
            int program = linkProbeProgram();
            int vao = GLSMVertexInput.glGenVertexArrays();
            int buffer = GLSMBuffers.glGenBuffers();
            try {
                var pipeline = new CeleritasTerrainPipeline(null, null, null, null, null,
                    pack.getGbuffersTerrain(), Optional.empty(), Optional.empty(), Optional.empty(),
                    null, null, null, null, targets, IntSets.singleton(2), IntSets.EMPTY_SET, null);
                var info = pipeline.getPassInfo(IrisTerrainPass.GBUFFER_SOLID);
                var fbo = info.framebuffer();
                int replacement = targets.get(0).getAltTexture();
                fbo.replaceColorAttachment(targets.get(0).getMainTexture(), replacement);
                primeMain(scene);
                paintWorld();
                WorldFramebuffer.bindNative(addon, true);
                clearColor(RED);
                assertTrue(fbo.isComplete());
                clearColor(RED);
                GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, scene.framebufferObject);
                GLSMPrograms.glUseProgram(program);
                bindTexture(GL13.GL_TEXTURE1, scene.framebufferTexture);
                bindTexture(GL13.GL_TEXTURE2, scene.depthTexture);
                GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
                GL20.glUniform1i(GL20.glGetUniformLocation(program, "sceneColor"), 1);
                GL20.glUniform1i(GL20.glGetUniformLocation(program, "sceneDepth"), 2);
                GLSMDepthStencilAlpha.disableDepthTest();
                GLSMBlend.disableBlend();
                GLSMRasterizer.glViewport(0, 0, INPUT.width(), INPUT.height());
                GLSMVertexInput.glBindVertexArray(vao);
                GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, buffer);
                SolidTerrainSession session = mock(SolidTerrainSession.class, withSettings().mockMaker(MockMakers.PROXY));
                boolean accepted = scenario != SolidCase.DECLINE && scenario != SolidCase.BEFORE_ERROR;
                boolean drawFails = scenario == SolidCase.DRAW_ERROR || scenario == SolidCase.DRAW_ERROR_FATAL_AFTER;
                StackOverflowError fatal = new StackOverflowError("after");
                when(session.beforeSolid(any())).thenAnswer(call -> {
                    GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, addon.framebufferObject);
                    if (accepted) return true;
                    disturbSolidState();
                    if (scenario == SolidCase.BEFORE_ERROR) throw new IllegalStateException("before");
                    return false;
                });
                doAnswer(call -> {
                    SolidTerrainPass pass = call.getArgument(0);
                    GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, pass.framebuffer());
                    if (call.<Boolean>getArgument(1) && scenario != SolidCase.AFTER_ERROR) {
                        GLSMFramebuffer.glBlitFramebuffer(0, 0, INPUT.width(), INPUT.height(),
                            0, 0, INPUT.width(), INPUT.height(), GL11.GL_COLOR_BUFFER_BIT, GL11.GL_NEAREST);
                    }
                    disturbSolidState();
                    if (scenario == SolidCase.DRAW_ERROR_FATAL_AFTER) throw fatal;
                    if (scenario == SolidCase.AFTER_ERROR) throw new IllegalStateException("after");
                    return null;
                }).when(session).afterSolid(any(), anyBoolean());

                IllegalStateException failure = new IllegalStateException("draw");
                Runnable render = () -> {
                    var draw = SolidTerrainDraw.begin(session, "test", info);
                    boolean completed = false;
                    try {
                        if (accepted) assertNotNull(draw);
                        else assertNull(draw);
                        assertEquals(accepted ? addon.framebufferObject : fbo.getId(),
                            GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING));
                        assertEquals(program, GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM));
                        assertEquals(vao, GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING));
                        assertEquals(buffer, GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING));
                        assertFalse(GL11.glIsEnabled(GL11.GL_SCISSOR_TEST));
                        if (drawFails) throw failure;
                        if (accepted) {
                            GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
                        } else {
                            clearColor(GREEN);
                        }
                        completed = true;
                    } finally {
                        if (draw != null) draw.finish(completed);
                    }
                };
                if (scenario == SolidCase.DRAW_ERROR_FATAL_AFTER) {
                    assertSame(fatal, assertThrows(StackOverflowError.class, render::run));
                } else if (drawFails) {
                    assertSame(failure, assertThrows(IllegalStateException.class, render::run));
                } else {
                    render.run();
                }
                var snapshot = ArgumentCaptor.forClass(SolidTerrainPass.class);
                verify(session).beforeSolid(snapshot.capture());
                var pass = snapshot.getValue();
                assertEquals("test", pass.shaderPack());
                assertEquals("gbuffers_terrain", pass.program());
                assertEquals(fbo.getId(), pass.framebuffer());
                assertEquals(List.of(new ColorAttachment(0, new Attachment(replacement, GL11.GL_RGBA8, INPUT)),
                    new ColorAttachment(2, new Attachment(targets.get(2).getAltTexture(), GL11.GL_RGBA8, INPUT))), pass.colors());
                assertEquals(new Attachment(scene.depthTexture, GL30.GL_DEPTH24_STENCIL8, INPUT), pass.depth());
                if (accepted) verify(session).afterSolid(same(pass), eq(!drawFails));
                else verify(session, never()).afterSolid(any(), anyBoolean());
                assertEquals(fbo.getId(), GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING));
                assertEquals(scene.framebufferObject, GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING));
                assertEquals(program, GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM));
                assertEquals(vao, GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING));
                assertEquals(buffer, GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING));
                assertFalse(GL11.glIsEnabled(GL11.GL_SCISSOR_TEST));
                fbo.bindAsReadBuffer();
                assertArrayEquals(switch (scenario) {
                    case ACCEPT -> BLUE;
                    case DECLINE, BEFORE_ERROR -> GREEN;
                    case DRAW_ERROR, AFTER_ERROR, DRAW_ERROR_FATAL_AFTER -> RED;
                }, readColor(0, 0));

                if (scenario == SolidCase.ACCEPT) {
                    SolidTerrainSession next = mock(SolidTerrainSession.class, withSettings().mockMaker(MockMakers.PROXY));
                    GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, addon.framebufferObject);
                    assertNull(SolidTerrainDraw.begin(next, "test", info));
                    verifyNoInteractions(next);

                    fbo.addDepthAttachment(addon.depthTexture);
                    assertTrue(fbo.isComplete());
                    assertNull(SolidTerrainDraw.begin(next, "test", info));
                    verify(next).beforeSolid(snapshot.capture());
                    assertEquals(addon.depthTexture, snapshot.getValue().depth().texture());
                    assertEquals(scene.depthTexture, pass.depth().texture());
                }
            } finally {
                GLSMPrograms.glUseProgram(0);
                GLSMPrograms.glDeleteProgram(program);
                GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
                GLSMBuffers.glDeleteBuffers(buffer);
                GLSMVertexInput.glBindVertexArray(0);
                GLSMVertexInput.glDeleteVertexArrays(vao);
                bindTexture(GL13.GL_TEXTURE2, 0);
                bindTexture(GL13.GL_TEXTURE1, 0);
                GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
                targets.destroy();
            }
        }
    }

    private static OpenGlFrame collectFrame(WorldFramebuffer frame, NativeTarget main, RenderSize input) {
        frame.begin(main, input);
        OpenGlFrame[] result = new OpenGlFrame[1];
        frame.present(gl -> {
            assertEquals(GL30.GL_FRAMEBUFFER_COMPLETE, GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER));
            assertEquals(gl.outputColorTexture(), GL30.glGetFramebufferAttachmentParameteri(GL30.GL_FRAMEBUFFER,
                    GL30.GL_COLOR_ATTACHMENT0, GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME));
            clearColor(GREEN);
            result[0] = gl;
        });
        return result[0];
    }

    private static void primeMain(NativeTarget main) {
        WorldFramebuffer.bindNative(main, true);
        GLSMRasterizer.disableScissorTest();
        GLSMBlend.glColorMask(true, true, true, true);
        GLSMDepthStencilAlpha.glDepthMask(true);
        GLSMDepthStencilAlpha.glStencilMask(-1);
        GLSMDepthStencilAlpha.glClearDepth(1.0);
        GLSMDepthStencilAlpha.glClearStencil(NATIVE_STENCIL);
        GLSMFramebuffer.glClear(GL11.GL_DEPTH_BUFFER_BIT | GL11.GL_STENCIL_BUFFER_BIT);
    }

    private static void paintWorld() {
        clearColor(RED);
        GLSMDepthStencilAlpha.glClearDepth(0.75);
        GLSMFramebuffer.glClear(GL11.GL_DEPTH_BUFFER_BIT);
        GLSMRasterizer.enableScissorTest();
        GLSMRasterizer.glScissor(0, 0, 1, INPUT.height());
        GLSMDepthStencilAlpha.glClearDepth(0.25);
        GLSMFramebuffer.glClear(GL11.GL_DEPTH_BUFFER_BIT);
        GLSMRasterizer.disableScissorTest();
    }

    private static void clearColor(int[] rgba) {
        GLSMBlend.glClearColor(rgba[0] / 255f, rgba[1] / 255f, rgba[2] / 255f, rgba[3] / 255f);
        GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT);
    }

    private static void bindTexture(int unit, int texture) {
        GLSMTextures.glActiveTexture(unit);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
    }

    private static void assertNativeOutput(NativeTarget main) {
        assertEquals(main.framebufferObject, GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING));
        assertEquals(main.framebufferObject, GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING));
        assertViewport(new RenderSize(main.framebufferWidth, main.framebufferHeight));
    }

    private static void assertViewport(RenderSize size) {
        int[] viewport = new int[4];
        GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);
        assertArrayEquals(new int[]{0, 0, size.width(), size.height()}, viewport);
    }

    private static int[] readColor(int x, int y) {
        ByteBuffer rgba = BufferUtils.createByteBuffer(4);
        GL11.glReadPixels(x, y, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, rgba);
        return new int[]{rgba.get(0) & 255, rgba.get(1) & 255, rgba.get(2) & 255, rgba.get(3) & 255};
    }

    private static void assertMainDepthAndStencil() {
        FloatBuffer depth = BufferUtils.createFloatBuffer(OUTPUT.width());
        ByteBuffer stencil = BufferUtils.createByteBuffer(OUTPUT.width());
        GL11.glReadPixels(0, 4, OUTPUT.width(), 1, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, depth);
        GL11.glReadPixels(0, 4, OUTPUT.width(), 1, GL11.GL_STENCIL_INDEX, GL11.GL_UNSIGNED_BYTE, stencil);
        for (int x = 0; x < OUTPUT.width(); x++) {
            assertEquals(x < 2 ? 0.25f : 0.75f, depth.get(x), 1e-5f, "depth at x=" + x);
            assertEquals(NATIVE_STENCIL, stencil.get(x) & 255, "stencil at x=" + x);
        }
    }

    private static int linkProbeProgram() {
        int vertex = compileShader(GL20.GL_VERTEX_SHADER, """
                #version 150
                void main() {
                    vec2 pos = vec2(gl_VertexID == 1 ? 3.0 : -1.0, gl_VertexID == 2 ? 3.0 : -1.0);
                    gl_Position = vec4(pos, 0.0, 1.0);
                }
                """);
        int fragment = compileShader(GL20.GL_FRAGMENT_SHADER, """
                #version 150
                uniform sampler2D sceneColor;
                uniform sampler2D sceneDepth;
                out vec4 color;
                void main() {
                    bool matches = all(equal(textureSize(sceneColor, 0), ivec2(3, 2)))
                                && all(equal(textureSize(sceneDepth, 0), textureSize(sceneColor, 0)))
                                && texelFetch(sceneColor, ivec2(2, 1), 0).r == 1.0
                                && abs(texelFetch(sceneDepth, ivec2(0, 1), 0).r - 0.25) < 0.001
                                && abs(texelFetch(sceneDepth, ivec2(2, 1), 0).r - 0.75) < 0.001;
                    color = matches ? vec4(0, 0, 1, 1) : vec4(1, 0, 1, 1);
                }
                """);
        int program = GL20.glCreateProgram();
        GL20.glAttachShader(program, vertex);
        GL20.glAttachShader(program, fragment);
        GL20.glLinkProgram(program);
        GL20.glDeleteShader(vertex);
        GL20.glDeleteShader(fragment);
        assertEquals(GL11.GL_TRUE, GL20.glGetProgrami(program, GL20.GL_LINK_STATUS),
                () -> GL20.glGetProgramInfoLog(program));
        return program;
    }

    private static int compileShader(int type, String source) {
        int shader = GL20.glCreateShader(type);
        GL20.glShaderSource(shader, source);
        GL20.glCompileShader(shader);
        assertEquals(GL11.GL_TRUE, GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS),
                () -> GL20.glGetShaderInfoLog(shader));
        return shader;
    }

    static final class NativeTarget extends Framebuffer implements IRenderTargetExt, AutoCloseable {
        private int depthTexture;
        private int colorVersion;
        private int depthVersion;

        NativeTarget(RenderSize size) {
            super(size.width(), size.height(), true);
            rebuild(size);
        }

        @Override
        public void createBindFramebuffer(int width, int height) {
            framebufferWidth = framebufferTextureWidth = width;
            framebufferHeight = framebufferTextureHeight = height;
        }

        void rebuild(RenderSize size) {
            int oldFramebuffer = framebufferObject;
            int oldColor = framebufferTexture;
            int oldDepth = depthTexture;
            createBindFramebuffer(size.width(), size.height());
            framebufferTexture = GLSMTextures.glGenTextures();
            redefineColor();
            depthTexture = GLSMTextures.glGenTextures();
            defineTexture(depthTexture, GL30.GL_DEPTH24_STENCIL8, GL30.GL_DEPTH_STENCIL, GL30.GL_UNSIGNED_INT_24_8);
            depthVersion++;
            framebufferObject = GLSMFramebuffer.glGenFramebuffers();
            WorldFramebuffer.bindNative(this, true);
            attach(GL30.GL_COLOR_ATTACHMENT0, framebufferTexture);
            attach(GL30.GL_DEPTH_ATTACHMENT, depthTexture);
            attach(GL30.GL_STENCIL_ATTACHMENT, depthTexture);
            assertEquals(GL30.GL_FRAMEBUFFER_COMPLETE, GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER));
            delete(oldFramebuffer, oldColor, oldDepth);
        }

        private void redefineColor() {
            defineTexture(framebufferTexture, GL11.GL_RGBA8, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE);
            colorVersion++;
        }

        private void defineTexture(int texture, int internalFormat, int format, int type) {
            bindTexture(GL13.GL_TEXTURE0, texture);
            GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
            GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
            GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, internalFormat, framebufferWidth, framebufferHeight,
                    0, format, type, (ByteBuffer) null);
        }

        private static void attach(int attachment, int texture) {
            GLSMFramebuffer.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, attachment, GL11.GL_TEXTURE_2D, texture, 0);
        }

        @Override
        public int iris$getDepthTextureId() {
            return depthTexture;
        }

        @Override
        public int iris$getDepthBufferVersion() {
            return depthVersion;
        }

        @Override
        public int iris$getColorBufferVersion() {
            return colorVersion;
        }

        @Override
        public void close() {
            delete(framebufferObject, framebufferTexture, depthTexture);
        }

        private static void delete(int framebuffer, int color, int depth) {
            if (framebuffer > 0) GLSMFramebuffer.glDeleteFramebuffers(framebuffer);
            if (color > 0) GLSMTextures.glDeleteTextures(color);
            if (depth > 0) GLSMTextures.glDeleteTextures(depth);
        }
    }
}
