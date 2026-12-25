package com.dhj.actinium.render.world;

import com.dhj.actinium.api.render.framegeneration.FrameGenerationProvider;
import com.dhj.actinium.api.render.framegeneration.FrameGenerationSession;
import com.dhj.actinium.api.render.framegeneration.GeneratedFrame;
import com.dhj.actinium.api.render.framegeneration.PresentationFrame;
import com.dhj.actinium.api.render.interop.OpenGlFrame;
import com.dhj.actinium.api.render.upscaling.CloseReason;
import com.dhj.actinium.api.render.upscaling.HistoryResetReason;
import com.dhj.actinium.api.render.upscaling.ProjectionJitter;
import com.dhj.actinium.api.render.upscaling.Registration;
import com.dhj.actinium.api.render.world.FrameTiming;
import com.dhj.actinium.api.render.world.RenderSize;
import com.dhj.actinium.api.render.world.WorldRenderFrame;
import com.dhj.actinium.api.render.world.WorldRenderTarget;
import net.coderbot.iris.rendertarget.IRenderTargetExt;
import net.minecraft.client.shader.Framebuffer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import org.mockito.MockMakers;

import java.util.List;
import java.util.Set;
import java.util.concurrent.FutureTask;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

final class FrameGenerationDispatchTest {
    private static final RenderSize SIZE = new RenderSize(1280, 720);
    private static final int COMPLETE = 10;
    private static final int HUDLESS = 11;
    private static final int AUTOMATIC_UI = 12;
    private static final int SUBMITTED_UI = 13;
    private static final GeneratedFrame FIRST = new GeneratedFrame(14, SIZE);
    private static final GeneratedFrame SECOND = new GeneratedFrame(15, SIZE);
    private static final WorldRenderTarget OUTPUT = new WorldRenderTarget(SIZE, SIZE, 0);
    private static final WorldRenderFrame WORLD = new WorldRenderFrame(OUTPUT, OUTPUT,
        new OpenGlFrame(7, 8, COMPLETE, 9), null, null, ProjectionJitter.ZERO);
    private static final FrameTiming START = new FrameTiming(1, 0, 0.25f);
    private static final FrameTiming NEXT = new FrameTiming(2, 20_000_000L, 0.5f);

    private final NativeTarget main = new NativeTarget();
    private final WorldRenderRegistrations<FrameGenerationProvider> registry = new WorldRenderRegistrations<>();
    private final WorldFrameDispatch.Environment environment = stub(WorldFrameDispatch.Environment.class);
    private final FramePresentation display = stub(FramePresentation.class);
    private final FramePresentation.State state = stub(FramePresentation.State.class);
    private final FrameGenerationProvider provider = stub(FrameGenerationProvider.class);
    private final FrameGenerationSession algorithm = stub(FrameGenerationSession.class);
    private final FrameGenerationDispatch dispatch = new FrameGenerationDispatch(registry, environment, () -> display);
    private final Registration registration = registry.register("addon", provider);

    FrameGenerationDispatchTest() {
        when(environment.contextHandle()).thenReturn(1L);
        when(environment.nativeTarget()).thenReturn(main);
        when(display.doubleBuffered()).thenReturn(true);
        when(display.saveState()).thenReturn(state);
        when(display.capture(main)).thenReturn(HUDLESS);
        when(display.uiTexture(main)).thenReturn(AUTOMATIC_UI);
        when(provider.open()).thenReturn(algorithm);
        when(algorithm.generate(any())).thenReturn(List.of(FIRST, SECOND));
        registry.activate("addon");
    }

    @Test
    void inactiveFramesNeverTouchDisplayResources() {
        registry.deactivate();
        render(START);
        dispatch.skip();
        dispatch.worldChanged();
        dispatch.shutdown();

        assertFalse(dispatch.active());
        assertFalse(dispatch.acceptsUi());
        verifyNoInteractions(environment, display, provider, algorithm, state);
    }

    @Test
    void collectsHistoryBeforeSwappingGeneratedImagesInOrder() throws Exception {
        render(START);
        verify(display, never()).present(any(), anyInt(), anyInt());

        prepare(NEXT);
        assertFalse(dispatch.acceptsUi());
        assertThrows(IllegalStateException.class, () -> dispatch.submitUi(SUBMITTED_UI));
        dispatch.capture(main);
        dispatch.capture(main);
        assertTrue(dispatch.acceptsUi());
        FutureTask<Boolean> worker = new FutureTask<>(dispatch::acceptsUi);
        Thread.ofVirtual().start(worker);
        assertFalse(worker.get());
        assertThrows(IllegalArgumentException.class, () -> dispatch.submitUi(0));
        assertThrows(IllegalArgumentException.class, () -> dispatch.submitUi(COMPLETE));
        dispatch.submitUi(SUBMITTED_UI);
        assertFalse(dispatch.acceptsUi());
        assertThrows(IllegalStateException.class, () -> dispatch.submitUi(SUBMITTED_UI));
        dispatch.present(main);
        dispatch.present(main);
        dispatch.displayed();
        dispatch.displayed();

        Set<HistoryResetReason> initial = Set.of(HistoryResetReason.FIRST_FRAME);
        InOrder order = inOrder(provider, algorithm, display);
        order.verify(provider).open();
        order.verify(algorithm).prepare(WORLD, START, initial);
        order.verify(display).capture(main);
        order.verify(display).endCapture();
        order.verify(algorithm).generate(new PresentationFrame(HUDLESS, COMPLETE, AUTOMATIC_UI, START, SIZE, initial));
        order.verify(algorithm).displayed(START);
        order.verify(algorithm).prepare(WORLD, NEXT, Set.of());
        order.verify(display).capture(main);
        order.verify(display).endCapture();
        order.verify(display).validateUi(SUBMITTED_UI, SIZE);
        order.verify(algorithm).generate(new PresentationFrame(HUDLESS, COMPLETE, SUBMITTED_UI, NEXT, SIZE, Set.of()));
        order.verify(display).validate(FIRST.texture(), SIZE);
        order.verify(display).validate(SECOND.texture(), SIZE);
        order.verify(display).present(FIRST, 0, 2);
        order.verify(display).present(SECOND, 1, 2);
        order.verify(algorithm).displayed(NEXT);
        verify(algorithm, times(2)).displayed(any());
        verify(display).uiTexture(main);
        verify(display, times(2)).capture(main);
        verify(algorithm, times(2)).generate(any());
    }

    @ParameterizedTest
    @EnumSource(names = {"CAMERA_CHANGE", "SHADER_RELOAD", "TELEPORT", "RESIZE"})
    void resetFramesRebuildBothHistoriesWithoutPresentingInterpolation(HistoryResetReason reason) {
        render(START);
        dispatch.beginDisplayFrame();
        dispatch.begin();
        dispatch.prepare(WORLD, NEXT, Set.of(reason));
        dispatch.capture(main);
        dispatch.present(main);
        dispatch.displayed();

        verify(algorithm).prepare(WORLD, NEXT, Set.of(reason));
        verify(algorithm).generate(new PresentationFrame(HUDLESS, COMPLETE, AUTOMATIC_UI, NEXT, SIZE, Set.of(reason)));
        verify(display, never()).present(any(), anyInt(), anyInt());

        render(NEXT);
        verify(display).present(FIRST, 0, 2);
    }

    @ParameterizedTest
    @ValueSource(strings = {"skipped", "aborted", "no capture", "no world", "hidden"})
    void interruptedDisplayDiscardsPendingImagesAndUi(String interruption) {
        render(START);
        if (interruption.equals("no world")) {
            dispatch.beginDisplayFrame();
        } else {
            prepare(NEXT);
            if (!interruption.equals("no capture")) {
                dispatch.capture(main);
                dispatch.submitUi(SUBMITTED_UI);
            }
            switch (interruption) {
                case "skipped" -> dispatch.skip();
                case "aborted" -> dispatch.beginDisplayFrame();
                case "no capture" -> dispatch.present(main);
                case "hidden" -> {
                    when(display.suppressed()).thenReturn(true);
                    dispatch.present(main);
                    when(display.suppressed()).thenReturn(false);
                }
                default -> throw new AssertionError(interruption);
            }
        }
        render(NEXT);

        Set<HistoryResetReason> reset = Set.of(HistoryResetReason.INTERRUPTED);
        verify(algorithm).generate(new PresentationFrame(HUDLESS, COMPLETE, AUTOMATIC_UI, NEXT, SIZE, reset));
        verify(algorithm, times(2)).generate(any());
        verify(display, never()).present(any(), anyInt(), anyInt());
        assertFalse(dispatch.acceptsUi());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void changedNativeAttachmentCannotBeCombinedWithThePreviousWorld(boolean afterCapture) {
        render(START);
        prepare(NEXT);
        if (afterCapture) dispatch.capture(main);
        main.framebufferTexture++;
        if (!afterCapture) dispatch.capture(main);
        dispatch.present(main);
        main.framebufferTexture = COMPLETE;
        render(NEXT);

        verify(algorithm).prepare(WORLD, NEXT, Set.of(HistoryResetReason.RESIZE));
        verify(algorithm, times(2)).generate(any());
        verify(display, never()).present(any(), anyInt(), anyInt());
        assertTrue(dispatch.active());
    }

    @Test
    void missingRealSwapAcknowledgementInterruptsInterpolation() {
        render(START);
        prepare(NEXT);
        dispatch.capture(main);
        dispatch.present(main);
        dispatch.present(main);
        verify(algorithm, never()).displayed(NEXT);
        render(NEXT);

        verify(algorithm).prepare(WORLD, NEXT, Set.of(HistoryResetReason.INTERRUPTED));
        verify(display).present(FIRST, 0, 2);
        verify(display).present(SECOND, 1, 2);
        verify(algorithm).displayed(NEXT);
        assertTrue(dispatch.active());
    }

    @Test
    void alternateSurfaceReceivesBothGeneratedAndRealImagesWithOneSwapPerImage() {
        FrameOutput output = stub(FrameOutput.class);
        when(display.openOutput(algorithm)).thenReturn(output);
        when(output.present(anyInt(), eq(SIZE))).thenReturn(true);
        prepare(START);
        dispatch.capture(main);
        dispatch.present(main);
        assertTrue(dispatch.hasExternalSwap());
        assertTrue(dispatch.swapReal());
        assertFalse(dispatch.swapReal());
        dispatch.displayed();

        prepare(NEXT);
        dispatch.capture(main);
        dispatch.present(main);
        verify(algorithm, never()).displayed(NEXT);
        assertTrue(dispatch.swapReal());
        dispatch.displayed();
        dispatch.shutdown();

        InOrder order = inOrder(output, algorithm);
        order.verify(output).present(COMPLETE, SIZE);
        order.verify(algorithm).displayed(START);
        order.verify(output).present(FIRST.texture(), SIZE);
        order.verify(output).present(SECOND.texture(), SIZE);
        order.verify(output).present(COMPLETE, SIZE);
        order.verify(algorithm).displayed(NEXT);
        order.verify(output).close();
        order.verify(algorithm).close(CloseReason.SHUTDOWN);
        verify(display, never()).present(any(), anyInt(), anyInt());
        verify(output, times(4)).present(anyInt(), any());
    }

    @Test
    void expiredSurfaceYieldsToTheGlWindowAndRestartsInterpolationAfterResize() {
        FrameOutput output = stub(FrameOutput.class);
        when(display.openOutput(algorithm)).thenReturn(output);
        when(output.present(COMPLETE, SIZE)).thenReturn(false, true);
        prepare(START);
        dispatch.capture(main);
        dispatch.present(main);
        assertFalse(dispatch.swapReal());
        assertFalse(dispatch.hasExternalSwap());
        verify(output).hide();
        dispatch.displayed();
        verify(algorithm, never()).displayed(any());
        prepare(NEXT);
        dispatch.capture(main);
        dispatch.present(main);
        assertTrue(dispatch.swapReal());
        dispatch.displayed();
        verify(algorithm).prepare(WORLD, NEXT, Set.of(HistoryResetReason.FIRST_FRAME, HistoryResetReason.RESIZE));
        verify(output, never()).present(FIRST.texture(), SIZE);
        verify(algorithm).displayed(NEXT);
    }

    @Test
    void failedRealSwapReleasesSurfaceBeforeDeviceAndDoesNotCommitHistory() {
        FrameOutput output = stub(FrameOutput.class);
        when(display.openOutput(algorithm)).thenReturn(output);
        when(output.present(COMPLETE, SIZE)).thenThrow(new IllegalStateException("Device removed"));
        prepare(START);
        dispatch.capture(main);
        dispatch.present(main);
        assertFalse(dispatch.swapReal());
        dispatch.displayed();
        assertFalse(dispatch.active());
        InOrder order = inOrder(output, algorithm);
        order.verify(output).close();
        order.verify(algorithm).close(CloseReason.FAILED);
        verify(algorithm, never()).displayed(any());
    }

    @Test
    void missingHostRedirectRetiresTheSeparateWindowOnTheSameFrame() {
        FrameOutput output = stub(FrameOutput.class);
        when(display.openOutput(algorithm)).thenReturn(output);
        render(START);
        verify(output).close();
        verify(algorithm).close(CloseReason.UNSUPPORTED);
        verify(algorithm, never()).displayed(any());
        assertFalse(dispatch.active());
    }

    @Test
    void failedCaptureRestorationStopsGenerationAndStillClosesTheProvider() {
        prepare(START);
        dispatch.capture(main);
        dispatch.submitUi(SUBMITTED_UI);
        doThrow(new IllegalStateException("Capture restoration failed")).doNothing().when(display).endCapture();
        dispatch.present(main);
        dispatch.displayed();

        verify(algorithm, never()).generate(any());
        verify(algorithm).close(CloseReason.FAILED);
        verify(display).close();
        assertFalse(dispatch.active());
        assertFalse(dispatch.acceptsUi());
    }

    @Test
    void reallocatingAGlNameAtTheSameSizeStillInvalidatesTheCapture() {
        render(START);
        prepare(NEXT);
        dispatch.capture(main);
        main.createBindFramebuffer(SIZE.width(), SIZE.height());
        dispatch.present(main);

        verify(display, times(2)).endCapture();
        verify(algorithm, times(1)).generate(any());
        verify(display, never()).present(any(), anyInt(), anyInt());
        render(NEXT);
        verify(algorithm).prepare(WORLD, NEXT, Set.of(HistoryResetReason.RESIZE));
    }

    @Test
    void abortingAfterTheHudSnapshotRestoresCaptureStateBeforeAcceptingAnotherFrame() {
        prepare(START);
        dispatch.capture(main);
        dispatch.skip();
        dispatch.skip();
        render(NEXT);

        InOrder order = inOrder(display);
        order.verify(display).capture(main);
        order.verify(display).endCapture();
        order.verify(display).capture(main);
        order.verify(display).endCapture();
        verify(display, times(2)).endCapture();
    }

    @Test
    void worldChangeReopensTheProviderAndRebuildsItsHistory() {
        FrameGenerationSession replacement = stub(FrameGenerationSession.class);
        when(provider.open()).thenReturn(algorithm, replacement);
        render(START);
        dispatch.worldChanged();
        dispatch.worldChanged();
        render(NEXT);
        dispatch.shutdown();
        dispatch.shutdown();

        InOrder order = inOrder(algorithm, replacement, display);
        order.verify(algorithm).close(CloseReason.WORLD_CHANGE);
        order.verify(display).close();
        order.verify(replacement).prepare(WORLD, NEXT, Set.of(HistoryResetReason.WORLD_CHANGE));
        order.verify(replacement).close(CloseReason.SHUTDOWN);
        order.verify(display).close();
        verify(display, times(2)).close();
        assertThrows(IllegalStateException.class, () -> registry.activate("addon"));
    }

    @Test
    void changingTheSelectionDuringAFrameDoesNotReplaceItsSessionMidCallback() {
        FrameGenerationSession replacement = stub(FrameGenerationSession.class);
        registry.register("replacement", () -> replacement);
        prepare(START);
        registry.activate("replacement");
        dispatch.capture(main);
        dispatch.present(main);
        dispatch.displayed();
        render(NEXT);

        InOrder order = inOrder(algorithm, replacement);
        order.verify(algorithm).generate(any());
        order.verify(algorithm).close(CloseReason.REPLACED);
        order.verify(replacement).prepare(WORLD, NEXT, Set.of(HistoryResetReason.FIRST_FRAME));
        order.verify(replacement).generate(any());
    }

    @ParameterizedTest
    @EnumSource(names = {"DEACTIVATED", "UNREGISTERED", "REPLACED"})
    void skippedFramesRetireDeselectedProvidersOnly(CloseReason reason) {
        FrameGenerationProvider other = stub(FrameGenerationProvider.class);
        registry.register("other", other);
        render(START);
        switch (reason) {
            case DEACTIVATED -> registry.deactivate();
            case UNREGISTERED -> registration.close();
            case REPLACED -> registry.activate("other");
            default -> throw new AssertionError(reason);
        }

        dispatch.skip();
        dispatch.skip();

        verify(algorithm).close(reason);
        verify(display).close();
        verifyNoInteractions(other);
        assertFalse(dispatch.active());
    }

    @Test
    void unsupportedWorldRendererDoesNotTouchTheWindowOrOpenTheProvider() {
        when(environment.unsupported(anySet())).thenReturn("OpenGL is unavailable");
        render(START);
        render(NEXT);

        verify(environment).unsupported(anySet());
        verifyNoInteractions(display, provider, algorithm);
        assertFalse(dispatch.active());
    }

    @Test
    void singleBufferedWindowRejectsTheProviderBeforeItOpens() {
        when(display.doubleBuffered()).thenReturn(false);
        render(START);
        render(NEXT);

        verify(display).doubleBuffered();
        verify(display).close();
        verifyNoInteractions(provider, algorithm);
        assertFalse(dispatch.active());
    }

    @Test
    void contextLossBetweenCaptureAndPresentDiscardsOldNamesWithoutDeletingThem() {
        prepare(START);
        dispatch.capture(main);
        when(environment.contextHandle()).thenReturn(2L);
        dispatch.present(main);
        render(NEXT);

        verify(algorithm).close(CloseReason.DEVICE_LOST);
        verify(algorithm, never()).generate(any());
        verify(display).abandon();
        verify(display, never()).close();
        verify(display, never()).endCapture();
        verify(display, never()).uiTexture(any());
        verify(provider).open();
        assertFalse(dispatch.active());
    }

    @ParameterizedTest
    @ValueSource(strings = {"size", "borrowed", "incomplete"})
    void invalidLastImageRejectsTheWholeBatchBeforeTheFirstSwap(String error) {
        render(START);
        GeneratedFrame invalid = switch (error) {
            case "size" -> new GeneratedFrame(SECOND.texture(), new RenderSize(SIZE.width() + 1, SIZE.height()));
            case "borrowed" -> new GeneratedFrame(COMPLETE, SIZE);
            case "incomplete" -> {
                doThrow(new IllegalArgumentException("Invalid attachment")).when(display).validate(SECOND.texture(), SIZE);
                yield SECOND;
            }
            default -> throw new AssertionError(error);
        };
        when(algorithm.generate(any())).thenReturn(List.of(FIRST, invalid));
        render(NEXT);

        verify(display, never()).present(any(), anyInt(), anyInt());
        verify(algorithm).close(CloseReason.FAILED);
        verify(display).close();
        assertFalse(dispatch.active());
    }

    @Test
    void preparationFailurePreservesTheNewSelectionAndRestoresDrawState() {
        FrameGenerationSession replacement = stub(FrameGenerationSession.class);
        registry.register("replacement", () -> replacement);
        doAnswer(invocation -> {
            registry.activate("replacement");
            throw new IllegalStateException("Preparation failed");
        }).when(algorithm).prepare(any(), any(), anySet());

        render(START);
        InOrder order = inOrder(algorithm, state, display);
        order.verify(algorithm).prepare(any(), any(), anySet());
        order.verify(state).close();
        order.verify(algorithm).close(CloseReason.FAILED);
        order.verify(state).close();
        order.verify(display).close();
        verify(display, never()).capture(main);

        render(NEXT);
        verify(replacement).generate(any());
        assertTrue(dispatch.active());
    }

    @Test
    void swapFailureStopsTheBatchEvenIfTheProviderAlsoFailsToClose() {
        render(START);
        doThrow(new IllegalStateException("Swap failed")).when(display).present(FIRST, 0, 2);
        doThrow(new IllegalStateException("Close failed")).when(algorithm).close(any());

        render(NEXT);
        render(NEXT);

        verify(display, never()).present(eq(SECOND), anyInt(), anyInt());
        verify(algorithm).close(CloseReason.FAILED);
        verify(display).close();
        verify(provider).open();
        assertFalse(dispatch.active());
    }

    @Test
    void missingUiAndAnEmptyGeneratedBatchKeepTheSessionAlive() {
        long revision = registry.revision();
        when(display.uiTexture(main)).thenReturn(null);
        when(algorithm.generate(any())).thenReturn(List.of());
        render(START);
        render(NEXT);

        verify(algorithm).generate(new PresentationFrame(HUDLESS, COMPLETE, null, NEXT, SIZE, Set.of()));
        verify(display, never()).present(any(), anyInt(), anyInt());
        assertEquals(revision, registry.revision());
        assertTrue(dispatch.active());
    }

    private void render(FrameTiming timing) {
        prepare(timing);
        dispatch.capture(main);
        dispatch.present(main);
        dispatch.displayed();
    }

    private void prepare(FrameTiming timing) {
        dispatch.beginDisplayFrame();
        dispatch.begin();
        dispatch.prepare(WORLD, timing, Set.of());
    }

    private static <T> T stub(Class<T> type) {
        return mock(type, withSettings().mockMaker(MockMakers.PROXY));
    }

    private static final class NativeTarget extends Framebuffer implements IRenderTargetExt {
        private int version;

        NativeTarget() {
            super(SIZE.width(), SIZE.height(), true);
        }

        @Override
        public void createBindFramebuffer(int width, int height) {
            framebufferWidth = framebufferTextureWidth = width;
            framebufferHeight = framebufferTextureHeight = height;
            framebufferObject = 1;
            framebufferTexture = COMPLETE;
            version++;
        }

        @Override
        public int iris$getDepthTextureId() {
            return WORLD.openGl().sourceDepthTexture();
        }

        @Override
        public int iris$getDepthBufferVersion() {
            return version;
        }

        @Override
        public int iris$getColorBufferVersion() {
            return version;
        }
    }
}
