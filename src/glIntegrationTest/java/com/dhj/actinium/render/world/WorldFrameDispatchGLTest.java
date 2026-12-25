package com.dhj.actinium.render.world;

import com.dhj.actinium.api.render.framegeneration.FrameGenerationProvider;
import com.dhj.actinium.api.render.framegeneration.FrameGenerationSession;
import com.dhj.actinium.api.render.framegeneration.PresentationFrame;
import com.dhj.actinium.api.render.upscaling.CloseReason;
import com.dhj.actinium.api.render.upscaling.FramePlan;
import com.dhj.actinium.api.render.upscaling.HistoryResetReason;
import com.dhj.actinium.api.render.upscaling.ProjectionJitter;
import com.dhj.actinium.api.render.upscaling.RenderCapability;
import com.dhj.actinium.api.render.upscaling.TemporalSession;
import com.dhj.actinium.api.render.upscaling.UpscalingSession;
import com.dhj.actinium.api.render.upscaling.WorldRenderProvider;
import com.dhj.actinium.api.render.world.CameraMatrices;
import com.dhj.actinium.api.render.world.ColorSpace;
import com.dhj.actinium.api.render.world.FrameTiming;
import com.dhj.actinium.api.render.world.RenderSize;
import com.dhj.actinium.api.render.world.WorldRenderFrame;
import com.dhj.actinium.render.world.WorldFramebufferGLTest.NativeTarget;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import net.coderbot.iris.Iris;
import net.coderbot.iris.pipeline.PipelineManager;
import net.coderbot.iris.pipeline.WorldRenderingPipeline;
import net.coderbot.iris.rendertarget.ShaderFrame;
import org.joml.Matrix4f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;
import org.mockito.ArgumentCaptor;
import org.mockito.MockMakers;

import javax.imageio.ImageIO;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

/** Exercises the world, hand and UI callbacks against the same set of real texture attachments. */
class WorldFrameDispatchGLTest extends GLStateManagerIntegrationFixture {
    private static final RenderSize LOW = new RenderSize(3, 2);
    private static final RenderSize NATIVE = new RenderSize(7, 5);
    private static final ProjectionJitter OFFSET = new ProjectionJitter(0.25f, -0.125f);
    private static final float EPSILON = 1f / 255f;

    private final WorldRenderRegistrations<WorldRenderProvider> providers = new WorldRenderRegistrations<>();
    private final WorldRenderRegistrations<FrameGenerationProvider> generators = new WorldRenderRegistrations<>();
    private final WorldFrameDispatch.Environment environment = stub(WorldFrameDispatch.Environment.class);
    private final WorldFrameHistoryAccess history = stub(WorldFrameHistoryAccess.class);
    private final FrameGenerationSession generator = stub(FrameGenerationSession.class);
    private final FramePresentation display = stub(FramePresentation.class);
    private final FrameGenerationDispatch generation = new FrameGenerationDispatch(generators, environment, () -> display);
    private final WorldFrameDispatch world = new WorldFrameDispatch(providers, environment, WorldFramebuffer::new,
        history, generation);
    private final PresentationImages images = new PresentationImages();
    private NativeTarget main;

    @BeforeAll
    static void enableGlsm() {
        installDefaultGlsmConfig();
        GLStateManager.markSplashComplete("WorldFrameDispatchGLTest");
    }

    @BeforeEach
    void openDisplay() {
        GLStateManager.bindDisplayContext(new Object(), context);
        GLStateManager.recreateDefaultVertexArray();
        GLSMDepthStencilAlpha.glDepthMask(true);
        GLSMBlend.glColorMask(true, true, true, true);
        main = new NativeTarget(NATIVE);
        when(environment.nativeTarget()).thenReturn(main);
        when(environment.contextHandle()).thenReturn(context);
        when(environment.supports(any())).thenReturn(true);
        when(history.appliedJitter()).thenReturn(ProjectionJitter.ZERO);
        float[] identity = new Matrix4f().get(new float[16]);
        var origin = new CameraMatrices.Position(0, 0, 0);
        var camera = new CameraMatrices.Frame(identity, identity, identity, origin, origin, 0.1f, 256);
        when(history.camera()).thenReturn(new CameraMatrices(camera, null), new CameraMatrices(camera, camera));
        when(display.doubleBuffered()).thenReturn(true);
        when(display.saveState()).thenAnswer(call -> {
            var saved = new WorldFramebufferState();
            return (FramePresentation.State) saved::close;
        });
        when(display.capture(main)).thenAnswer(call -> {
            images.capture(main);
            return images.hudlessTexture();
        });
        doAnswer(call -> {
            images.endCapture();
            return null;
        }).when(display).endCapture();
        when(display.uiTexture(main)).thenAnswer(call -> images.uiTexture(main));
        when(generator.generate(any())).thenReturn(List.of());
        generators.register("generator", () -> generator);
        generators.activate("generator");
    }

    @AfterEach
    void closeDisplay() {
        generation.shutdown();
        world.shutdown();
        images.close();
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        main.close();
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    enum Mode { NATIVE, BYPASS, SPATIAL, TEMPORAL, NATIVE_TEMPORAL }

    @ParameterizedTest
    @EnumSource(Mode.class)
    void generatorReceivesTheWorldBeforeReconstructionAndNativeHandsBeforeHud(Mode mode) {
        boolean temporal = mode == Mode.TEMPORAL || mode == Mode.NATIVE_TEMPORAL;
        RenderSize input = mode == Mode.SPATIAL || mode == Mode.TEMPORAL ? LOW : NATIVE;
        UpscalingSession algorithm = temporal ? stub(TemporalSession.class) : stub(UpscalingSession.class);
        if (mode != Mode.NATIVE) {
            register(algorithm, mode == Mode.BYPASS ? FramePlan.bypass() : FramePlan.process(input));
        }
        if (algorithm instanceof TemporalSession session) {
            when(session.jitter(any(), any())).thenReturn(OFFSET);
            when(history.appliedJitter()).thenReturn(OFFSET);
        }
        doAnswer(call -> {
            color(0.5f);
            return null;
        }).when(algorithm).upscale(any());
        begin();
        color(0.25f);
        world.captureOpaque();
        color(0.75f);
        assertTrue(world.finish());
        world.end();
        var prepared = ArgumentCaptor.forClass(WorldRenderFrame.class);
        var order = inOrder(generator, algorithm);
        order.verify(generator).prepare(prepared.capture(), eq(new FrameTiming(0, 0, 0.5f)),
            eq(Set.of(HistoryResetReason.FIRST_FRAME)));
        WorldRenderFrame frame = prepared.getValue();
        assertEquals(input, frame.source().size());
        assertEquals(NATIVE, frame.output().size());
        assertEquals(temporal ? OFFSET : ProjectionJitter.ZERO, frame.appliedJitter());
        assertEquals(main.framebufferTexture, frame.openGl().outputColorTexture());
        assertEquals(0.75f, red(frame.openGl().sourceColorTexture()), EPSILON);
        var auxiliary = frame.temporalInputs();
        assertEquals(0.5f, red(auxiliary.reactiveMaskTexture()), EPSILON);
        assertEquals(2f / 3f, red(auxiliary.transparencyMaskTexture()), 2 * EPSILON);
        assertEquals(input, auxiliary.motionVectors().size());
        assertEquals(0f, red(auxiliary.motionVectors().texture()), EPSILON);
        boolean processed = mode != Mode.BYPASS && mode != Mode.NATIVE;
        if (processed) order.verify(algorithm).upscale(frame);
        else verify(algorithm, never()).upscale(any());

        assertTrue(generation.beginNativeHand(main));
        clearDepth(0.25);
        generation.endNativeHand(main);
        generation.capture(main);
        clearDepth(1);
        color(1f);
        generation.present(main);
        var complete = ArgumentCaptor.forClass(PresentationFrame.class);
        order.verify(generator).generate(complete.capture());
        var presented = complete.getValue();
        assertEquals(processed ? 0.5f : 0.75f, red(presented.hudlessTexture()), EPSILON);
        assertEquals(1f, red(presented.completeTexture()), EPSILON);
        assertEquals(1f, red(presented.transparentUiTexture()), EPSILON);
        assertNotNull(presented.nativeHand());
        assertEquals(0.25f, red(presented.nativeHand().depthTexture()), EPSILON);
        assertEquals(1f, red(presented.nativeHand().motionVectors().coverageMaskTexture()), EPSILON);
        verify(history, never()).commit();
        assertTrue(world.displayed());
        generation.displayed();
        verify(history).commit();
        order.verify(generator).displayed(presented.timing());
    }

    @ParameterizedTest
    @EnumSource(value = Mode.class, names = {"SPATIAL", "TEMPORAL"})
    void comparisonPreservesThreeNativeSizedImagesAndOnlyPreparesGenerationForTheDisplay(Mode mode,
            @TempDir Path root) throws IOException {
        ComparisonImagesGLTest.initializeTemporalClient(root, main);
        generators.deactivate();
        int exportFrame = mode == Mode.TEMPORAL ? 4 : 1;
        var nativeFrames = new ArrayList<Integer>();
        var live = comparisonSession(mode, ProjectionJitter.ZERO);
        var plain = comparisonSession(mode, OFFSET);
        var provider = register(live, FramePlan.process(LOW));
        when(provider.open()).thenReturn(live, plain);
        when(plain.plan(any())).thenReturn(FramePlan.process(LOW));
        doAnswer(call -> {
            color(nativeFrames.isEmpty() ? 0.25f : 0.5f);
            return null;
        }).when(plain).upscale(any());
        doAnswer(call -> {
            color(nativeFrames.isEmpty() ? 0.75f : 1f);
            return null;
        }).when(live).upscale(any());
        begin();
        assertTrue(world.finish());
        assertTrue(world.displayed());

        generators.activate("generator");
        Path screenshots = root.resolve("screenshots");
        boolean previousConsumers = GLSMHooks.consumersActive;
        var previousPending = GLSMHooks.pendingProgramSelection;
        try (var iris = mockStatic(Iris.class)) {
            var manager = new PipelineManager(dimension -> stub(WorldRenderingPipeline.class));
            iris.when(Iris::getPipelineManager).thenReturn(manager);
            manager.preparePipeline("overworld");
            WorldComparison.request();
            for (int displayed = 0; displayed < exportFrame; displayed++) {
                int frame = displayed + 1;
                WorldComparison.beginDisplayFrame();
                WorldComparison.render(providers.selection(), world, environment, () -> {
                    if (WorldComparison.nativeView()) {
                        nativeFrames.add(frame);
                        color(0f);
                        WorldComparison.nativeFinished();
                    } else if (WorldComparison.isAuxiliaryView()) {
                        ComparisonImagesGLTest.renderWorldPass(WorldFrameDispatchGLTest::drawAuxiliaryView);
                    } else {
                        verify(generator, times(frame - 1)).prepare(any(), any(), anySet());
                        begin();
                        color(0.75f);
                        assertTrue(world.finish());
                        world.end();
                    }
                });
                assertEquals(LOW, world.reconstructedInput());
                verify(plain, never()).close(any());
                generation.capture(main);
                generation.present(main);
                assertFalse(Files.exists(screenshots));
                assertTrue(world.displayed());
                generation.displayed();
                WorldComparison.displayed();
                if (frame < exportFrame) {
                    verify(plain, never()).close(any());
                    assertFalse(Files.exists(screenshots));
                }
            }
            assertEquals(List.of(exportFrame), nativeFrames);
            var prepared = ArgumentCaptor.forClass(WorldRenderFrame.class);
            var auxiliary = ArgumentCaptor.forClass(WorldRenderFrame.class);
            verify(generator, times(exportFrame)).prepare(prepared.capture(), any(), anySet());
            verify(generator, times(exportFrame)).displayed(any());
            verify(plain, times(exportFrame)).upscale(auxiliary.capture());
            if (mode == Mode.TEMPORAL) {
                CameraMatrices.Frame previous = null;
                for (var frame : auxiliary.getAllValues()) {
                    assertEquals(OFFSET, frame.appliedJitter());
                    assertSame(previous, frame.camera().previous());
                    previous = frame.camera().current();
                }
                assertNotSame(prepared.getValue().camera().current(), previous);
            }
            verify(plain).close(CloseReason.DEACTIVATED);
        } finally {
            try {
                WorldComparison.cancel(CloseReason.SHUTDOWN);
            } finally {
                GLSMHooks.pendingProgramSelection = previousPending;
                GLSMHooks.consumersActive = previousConsumers;
            }
        }
        verify(live, never()).close(any());
        Path group;
        try (var entries = Files.list(screenshots)) {
            var groups = entries.toList();
            assertEquals(1, groups.size());
            group = groups.get(0);
        }
        var nativeImage = ImageIO.read(group.resolve("native.png").toFile());
        var upscaled = ImageIO.read(group.resolve("upscaled.png").toFile());
        var shaded = ImageIO.read(group.resolve("shaded.png").toFile());
        for (var image : List.of(nativeImage, upscaled, shaded)) {
            assertEquals(NATIVE, new RenderSize(image.getWidth(), image.getHeight()));
        }
        assertEquals(0xff000000, nativeImage.getRGB(0, 0));
        assertEquals(0.5f, ((upscaled.getRGB(0, 0) >> 16) & 0xff) / 255f, EPSILON);
        assertEquals(0xffff0000, shaded.getRGB(0, 0));
    }

    private static UpscalingSession comparisonSession(Mode mode, ProjectionJitter jitter) {
        if (mode == Mode.SPATIAL) return stub(UpscalingSession.class);
        var session = stub(TemporalSession.class);
        when(session.jitter(any(), any())).thenReturn(jitter);
        return session;
    }

    private static void drawAuxiliaryView() {
        WorldRenderFrames.begin(0.5f);
        try {
            assertTrue(WorldRenderFrames.active());
            assertFalse(WorldRenderFrames.acceptsShaderInputs());
            var target = WorldRenderFrames.target();
            assertEquals(LOW, new RenderSize(target.framebufferWidth, target.framebufferHeight));
            WorldFrameHistory.captureCamera(0.5f);
            color(0.25f);
            WorldRenderFrames.finish();
        } finally {
            WorldRenderFrames.end();
        }
    }

    @Test
    void spatialUpscalingSeesPackJitterWithoutActivatingFrameGeneration() {
        generators.deactivate();
        var algorithm = stub(UpscalingSession.class);
        register(algorithm, FramePlan.process(LOW));
        begin();
        assertEquals(0, world.processShaderFrame(hdr(0)));
        assertTrue(world.finish());
        var captured = ArgumentCaptor.forClass(WorldRenderFrame.class);
        verify(algorithm).upscale(captured.capture());
        assertEquals(new ProjectionJitter(0.375f, -0.25f), captured.getValue().appliedJitter());
        verify(generator, never()).prepare(any(), any(), anySet());
    }

    @Test
    void acceptedHdrReconstructsOnceAndKeepsTheNativeFinalPixelsAndDepth() {
        var algorithm = stub(TemporalSession.class);
        var provider = register(algorithm, FramePlan.process(LOW));
        when(algorithm.jitter(any(), any())).thenReturn(ProjectionJitter.ZERO);
        when(provider.acceptsShaderScene(GL30.GL_RGBA16F, ColorSpace.LINEAR)).thenReturn(true);
        doAnswer(call -> {
            color(3f);
            return null;
        }).when(algorithm).upscale(any());
        try (var scene = new WorldColorTarget()) {
            scene.bind(LOW, GL30.GL_RGBA16F);
            color(2f);
            begin();
            clearDepth(0.375);
            int replacement = world.processShaderFrame(hdr(scene.texture()));
            assertTrue(replacement > 0);
            assertFalse(world.active());
            assertEquals(0, world.processShaderFrame(hdr(scene.texture())));
            assertEquals(3f, red(replacement), EPSILON);
            assertEquals(GL11.GL_LINEAR, GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER));
            WorldFramebuffer.bindNative(main, true);
            color(0.625f);
            assertTrue(world.finish());
            assertEquals(0.625f, red(main.framebufferTexture), EPSILON);
            var depth = BufferUtils.createFloatBuffer(1);
            GL11.glReadPixels(0, 0, 1, 1, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, depth);
            assertEquals(0.375f, depth.get(0), EPSILON);
            var before = ArgumentCaptor.forClass(WorldRenderFrame.class);
            var after = ArgumentCaptor.forClass(WorldRenderFrame.class);
            var order = inOrder(generator, algorithm);
            order.verify(generator).prepare(before.capture(), any(), anySet());
            order.verify(algorithm).upscale(after.capture());
            verify(algorithm, times(1)).upscale(any());
            assertEquals(scene.texture(), before.getValue().openGl().sourceColorTexture());
            assertEquals(main.framebufferTexture, before.getValue().openGl().outputColorTexture());
            assertEquals(replacement, after.getValue().openGl().outputColorTexture());
            assertEquals(ColorSpace.LINEAR, after.getValue().temporalInputs().colorSpace());
            assertEquals(GL30.GL_RGBA16F, after.getValue().output().internalFormat());
            assertEquals(new ProjectionJitter(0.375f, -0.25f), after.getValue().appliedJitter());
            assertEquals(2f, red(scene.texture()), EPSILON);
        }
    }

    @Test
    void failedHdrReconstructionLeavesIrisTheOriginalSceneUntilFinalCompletes() {
        var algorithm = stub(UpscalingSession.class);
        var provider = register(algorithm, FramePlan.process(LOW));
        when(provider.acceptsShaderScene(GL30.GL_RGBA16F, ColorSpace.LINEAR)).thenReturn(true);
        doThrow(new IllegalStateException("Upscaler interrupted")).when(algorithm).upscale(any());
        try (var scene = new WorldColorTarget()) {
            scene.bind(LOW, GL30.GL_RGBA16F);
            begin();
            assertEquals(0, world.processShaderFrame(hdr(scene.texture())));
            assertTrue(world.active());
            verify(algorithm, never()).close(any());
            WorldFramebuffer.bindNative(world.target(), true);
            color(0.625f);
            assertFalse(world.finish());
            generation.skip();
            assertEquals(0.625f, red(main.framebufferTexture), EPSILON);
            verify(algorithm).close(CloseReason.FAILED);
            verify(algorithm, times(1)).upscale(any());
            verify(history, never()).commit();
            assertTrue(generation.active());
        }
    }

    @Test
    void failingGenerationDoesNotPreventTheIndependentUpscalerFromPresenting() {
        var algorithm = stub(UpscalingSession.class);
        register(algorithm, FramePlan.process(LOW));
        doThrow(new IllegalStateException("Generator interrupted")).when(generator).prepare(any(), any(), anySet());
        begin();
        assertTrue(world.finish());
        assertTrue(world.displayed());
        verify(generator).close(CloseReason.FAILED);
        verify(algorithm).upscale(any());
        assertFalse(generation.active());
        begin();
        assertTrue(world.finish());
        assertTrue(world.displayed());
        verify(algorithm, times(2)).upscale(any());
        verify(algorithm, never()).close(any());
    }

    private void begin() {
        generation.beginDisplayFrame();
        generation.begin();
        world.begin(0.5f);
        assertTrue(world.active());
        assertNotEquals(main.framebufferObject, world.target().framebufferObject);
    }

    private WorldRenderProvider register(UpscalingSession algorithm, FramePlan plan) {
        var provider = stub(WorldRenderProvider.class);
        when(provider.requirements()).thenReturn(Set.of(RenderCapability.COLOR));
        when(provider.open()).thenReturn(algorithm);
        when(algorithm.plan(any())).thenReturn(plan);
        providers.register("algorithm", provider);
        providers.activate("algorithm");
        return provider;
    }

    private static ShaderFrame hdr(int texture) {
        return new ShaderFrame(texture, GL30.GL_RGBA16F, LOW.width(), LOW.height(), 0, ShaderFrame.Coverage.CAMERA,
            0, 0, 0, ShaderFrame.ColorSpace.LINEAR, 0.375f, -0.25f, 0, 0, 0);
    }

    private static void color(float red) {
        GLSMBlend.glClearColor(red, 0f, 0f, 1f);
        GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT);
    }

    private static void clearDepth(double value) {
        GLSMDepthStencilAlpha.glClearDepth(value);
        GLSMFramebuffer.glClear(GL11.GL_DEPTH_BUFFER_BIT);
    }

    private static float red(int texture) {
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
        var pixels = BufferUtils.createFloatBuffer(NATIVE.width() * NATIVE.height());
        GL11.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL11.GL_RED, GL11.GL_FLOAT, pixels);
        return pixels.get(0);
    }

    private static <T> T stub(Class<T> type) {
        return mock(type, withSettings().mockMaker(MockMakers.PROXY));
    }
}
