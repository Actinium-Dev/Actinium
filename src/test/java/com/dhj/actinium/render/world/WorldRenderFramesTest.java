package com.dhj.actinium.render.world;

import com.dhj.actinium.api.render.interop.OpenGlFrame;
import com.dhj.actinium.api.render.upscaling.CloseReason;
import com.dhj.actinium.api.render.upscaling.FramePlan;
import com.dhj.actinium.api.render.upscaling.HistoryResetReason;
import com.dhj.actinium.api.render.upscaling.ProjectionJitter;
import com.dhj.actinium.api.render.upscaling.Registration;
import com.dhj.actinium.api.render.upscaling.RenderCapability;
import com.dhj.actinium.api.render.upscaling.TemporalSession;
import com.dhj.actinium.api.render.upscaling.UpscalingSession;
import com.dhj.actinium.api.render.upscaling.WorldRenderProvider;
import com.dhj.actinium.api.render.world.FrameTiming;
import com.dhj.actinium.api.render.world.RenderSize;
import com.dhj.actinium.api.render.world.WorldRenderContext;
import com.dhj.actinium.api.render.world.WorldRenderTarget;
import net.minecraft.client.shader.Framebuffer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.MockMakers;

import java.util.Set;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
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

final class WorldRenderFramesTest {
    private static final RenderSize INPUT = new RenderSize(960, 529);
    private static final RenderSize OUTPUT = new RenderSize(1920, 1057);

    private final WorldRenderRegistrations<WorldRenderProvider> registrations = new WorldRenderRegistrations<>();
    private final WorldFrameDispatch.Environment environment = stub(WorldFrameDispatch.Environment.class);
    private final WorldFrameTargets targets = stub(WorldFrameTargets.class);
    private final WorldFrameHistoryAccess history = stub(WorldFrameHistoryAccess.class);
    private final WorldFrameDispatch dispatch = new WorldFrameDispatch(registrations, environment, () -> targets, history,
        new FrameGenerationDispatch(new WorldRenderRegistrations<>(), environment));

    WorldRenderFramesTest() {
        Framebuffer main = new Framebuffer(OUTPUT.width(), OUTPUT.height(), true) {
            @Override
            public void createBindFramebuffer(int width, int height) {
                framebufferWidth = width;
                framebufferHeight = height;
            }
        };
        when(environment.nativeTarget()).thenReturn(main);
        when(environment.contextHandle()).thenReturn(1L);
        when(environment.supports(INPUT)).thenReturn(true);
        when(targets.source()).thenReturn(new WorldRenderTarget(INPUT, INPUT, 0));
        when(targets.output()).thenReturn(new WorldRenderTarget(OUTPUT, OUTPUT, 0));
        doAnswer(invocation -> {
            Consumer<OpenGlFrame> callback = invocation.getArgument(0);
            callback.accept(new OpenGlFrame(1, 2, 3, 4));
            return null;
        }).when(targets).present(any());
    }

    @Test
    void finishReturnsFalseWhenNoWorldFrameWasStarted() {
        assertFalse(dispatch.finish());
    }

    @Test
    void comparisonRejectsASharedSessionAndLeavesTheLiveUpscalerRunning() {
        UpscalingSession live = registerSpatial("spatial");
        registrations.activate("spatial");
        dispatch.begin(0.25f);
        assertTrue(dispatch.finish());
        assertTrue(dispatch.displayed());
        WorldFrameDispatch comparison = dispatch.comparison(registrations.selection());
        comparison.begin(0.5f);
        assertFalse(comparison.active());
        assertNull(comparison.reconstructedInput());
        dispatch.begin(0.5f);
        assertTrue(dispatch.finish());
        verify(live, times(2)).upscale(any());
        verify(live, never()).close(any());
    }

    @Test
    void comparisonUsesAnIndependentSessionAndRequiresTwoReconstructedImages() {
        UpscalingSession live = stub(UpscalingSession.class);
        UpscalingSession comparison = stub(UpscalingSession.class);
        WorldRenderProvider provider = register("spatial", live, Set.of());
        when(provider.open()).thenReturn(live, comparison);
        when(live.plan(any())).thenReturn(FramePlan.process(INPUT), FramePlan.bypass());
        registrations.activate("spatial");
        dispatch.begin(0.25f);
        assertTrue(dispatch.finish());
        WorldComparison.requireMatchingInputs(OUTPUT, INPUT, dispatch.reconstructedInput());
        assertTrue(dispatch.displayed());
        WorldFrameDispatch auxiliary = dispatch.comparison(registrations.selection());
        when(comparison.plan(any())).thenReturn(FramePlan.process(INPUT));
        auxiliary.begin(0.75f);
        assertTrue(auxiliary.finish());
        assertTrue(auxiliary.displayed());
        auxiliary.shutdown(CloseReason.DEACTIVATED);
        verify(comparison).close(CloseReason.DEACTIVATED);
        verify(live, never()).close(any());
        dispatch.begin(0.75f);
        assertNull(dispatch.reconstructedInput());
        assertThrows(IllegalStateException.class,
            () -> WorldComparison.requireMatchingInputs(OUTPUT, INPUT, dispatch.reconstructedInput()));
        assertThrows(IllegalStateException.class, () -> WorldComparison.requireMatchingInputs(OUTPUT, OUTPUT, OUTPUT));
        assertThrows(IllegalStateException.class,
            () -> WorldComparison.requireMatchingInputs(OUTPUT, INPUT, new RenderSize(1280, 720)));
    }

    @Test
    void changingProvidersDuringComparisonInvalidatesThePairEvenAtTheSameResolution() {
        registerSpatial("first");
        registerSpatial("next");
        registrations.activate("first");
        var first = registrations.selection();
        dispatch.begin(0.25f);
        assertTrue(dispatch.finish());
        assertTrue(dispatch.displayed());
        assertTrue(dispatch.matchesSelection(first));

        registrations.activate("next");
        assertFalse(dispatch.matchesSelection(first));
        assertFalse(dispatch.matchesSelection(registrations.selection()));
        assertThrows(IllegalStateException.class, () -> dispatch.comparison(first));
        dispatch.begin(0.5f);
        assertTrue(dispatch.finish());
        assertEquals(INPUT, dispatch.reconstructedInput());
        assertFalse(dispatch.matchesSelection(first));
        assertTrue(dispatch.matchesSelection(registrations.selection()));
    }

    @Test
    void finishReturnsTrueAfterPresentingAWorldFrame() {
        UpscalingSession algorithm = registerSpatial("spatial");
        registrations.activate("spatial");

        dispatch.begin(0.5f);

        assertTrue(dispatch.finish());
        assertFalse(dispatch.finish());
        verify(algorithm).upscale(any());
    }

    @Test
    void unsetOrDisabledProviderNeverQueriesTheGraphicsEnvironment() {
        dispatch.begin(0.25f);
        dispatch.finish();
        dispatch.end();
        dispatch.skip();
        dispatch.worldChanged();

        UpscalingSession algorithm = registerSpatial("unused");
        registrations.activate("unused");
        registrations.deactivate();
        dispatch.begin(0.5f);
        dispatch.shutdown();

        verifyNoInteractions(environment, targets, history, algorithm);
        assertFalse(dispatch.active());
    }

    @Test
    void switchesProvidersAtTheNextWorldBoundaryAndKeepsTheStartedFrame() {
        UpscalingSession first = registerSpatial("first");
        UpscalingSession second = registerSpatial("second");

        long revision = registrations.revision();
        registrations.activate("first");
        assertNotEquals(revision, registrations.revision());
        dispatch.begin(0.25f);
        assertTrue(dispatch.active());
        registrations.activate("second");
        dispatch.finish();
        dispatch.finish();
        dispatch.end();
        verify(first, never()).close(any());
        verifyNoInteractions(second, history);
        assertFalse(dispatch.active());

        dispatch.begin(0.5f);
        dispatch.finish();
        InOrder order = inOrder(first, second);
        order.verify(first).upscale(any());
        order.verify(first).close(CloseReason.REPLACED);
        order.verify(second).plan(any());
        order.verify(second).upscale(any());
        verify(first, times(1)).upscale(any());
        verify(second, times(1)).upscale(any());
    }

    @ParameterizedTest
    @EnumSource(names = {"DEACTIVATED", "UNREGISTERED", "REPLACED"})
    void skippedFrameClosesDeselectedSessionWithoutOpeningAReplacement(CloseReason reason) {
        UpscalingSession algorithm = stub(UpscalingSession.class);
        when(algorithm.plan(any())).thenReturn(FramePlan.process(INPUT));
        WorldRenderProvider provider = stub(WorldRenderProvider.class);
        when(provider.requirements()).thenReturn(Set.of());
        when(provider.open()).thenReturn(algorithm);
        Registration registration = registrations.register("current", provider);
        WorldRenderProvider replacement = stub(WorldRenderProvider.class);
        registrations.register("replacement", replacement);
        registrations.activate("current");

        dispatch.begin(0.25f);
        switch (reason) {
            case DEACTIVATED -> registrations.deactivate();
            case UNREGISTERED -> registration.close();
            case REPLACED -> registrations.activate("replacement");
            default -> throw new AssertionError(reason);
        }
        dispatch.skip();
        assertTrue(dispatch.active());
        verify(targets, never()).close();
        verify(algorithm, never()).close(any());
        dispatch.finish();
        dispatch.end();

        dispatch.skip();
        dispatch.skip();

        verify(algorithm).upscale(any());
        verify(targets).close();
        verify(algorithm).close(reason);
        verifyNoInteractions(replacement);
        assertFalse(dispatch.active());
    }

    @Test
    void rejectsUnsupportedRequirementsBeforeOpeningAProvider() {
        Set<RenderCapability> requirements = Set.of(RenderCapability.COMPUTE_SHADERS);
        WorldRenderProvider provider = stub(WorldRenderProvider.class);
        when(provider.requirements()).thenReturn(requirements);
        when(environment.unsupported(requirements)).thenReturn("Compute is unavailable");
        registrations.register("compute", provider);
        registrations.activate("compute");

        dispatch.begin(0.5f);
        dispatch.begin(0.5f);

        verify(provider).requirements();
        verify(provider, never()).open();
        verifyNoInteractions(targets, history);
        assertFalse(dispatch.active());
    }

    @Test
    void rejectsDeclaredTemporalInputsBeforeOpeningUnlessTheProviderOptsIn() {
        WorldRenderProvider provider = register("temporal", stub(TemporalSession.class),
            Set.of(RenderCapability.CAMERA_MATRICES));
        when(provider.toleratesShaderPackTemporalAA()).thenCallRealMethod();
        when(environment.shaderPackTemporalAAOption()).thenReturn("TAA");
        registrations.activate("temporal");

        dispatch.begin(0.5f);

        verify(provider, never()).open();
        verifyNoInteractions(targets, history);
        assertFalse(dispatch.active());
    }

    @Test
    void closesAnUndeclaredTemporalSessionWhenShaderPackAAIsDetected() {
        TemporalSession algorithm = stub(TemporalSession.class);
        register("temporal", algorithm, Set.of());
        when(environment.shaderPackTemporalAAOption()).thenReturn("TEMPORAL_AA");
        registrations.activate("temporal");

        dispatch.begin(0.5f);

        verify(algorithm).close(CloseReason.UNSUPPORTED);
        verify(algorithm, never()).plan(any());
        verifyNoInteractions(targets);
    }

    @Test
    void rechecksShaderPackAAForAnActiveTemporalSession() {
        TemporalSession algorithm = registerTemporal();
        when(environment.shaderPackTemporalAAOption()).thenReturn(null, "TAA");
        registrations.activate("temporal");

        dispatch.begin(0.25f);
        dispatch.finish();
        dispatch.begin(0.5f);

        verify(algorithm).plan(new WorldRenderContext(OUTPUT, new FrameTiming(0, 0, 0.25f)));
        verify(algorithm).close(CloseReason.UNSUPPORTED);
        verify(targets).close();
        assertFalse(dispatch.active());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void optInReportsEachFramesDetectionAndPreservesProviderJitter(boolean declared) {
        TemporalSession algorithm = stub(TemporalSession.class);
        WorldRenderProvider provider = register("temporal", algorithm,
            declared ? Set.of(RenderCapability.PROJECTION_JITTER) : Set.of());
        when(provider.toleratesShaderPackTemporalAA()).thenReturn(true);
        when(environment.shaderPackTemporalAAOption()).thenReturn("TAA", null, "TEMPORAL_ANTIALIASING");
        ProjectionJitter jitter = new ProjectionJitter(0.25f, -0.25f);
        when(algorithm.jitter(any(), eq(INPUT))).thenReturn(jitter);
        when(history.appliedJitter()).thenReturn(jitter);
        registrations.activate("temporal");

        for (int i = 0; i < 3; i++) {
            dispatch.begin(0.5f);
            dispatch.finish();
            dispatch.displayed();
        }

        ArgumentCaptor<WorldRenderContext> contexts = ArgumentCaptor.forClass(WorldRenderContext.class);
        verify(algorithm, times(3)).plan(contexts.capture());
        assertTrue(contexts.getAllValues().getFirst().shaderPackTemporalAADetected());
        assertFalse(contexts.getAllValues().get(1).shaderPackTemporalAADetected());
        assertTrue(contexts.getAllValues().getLast().shaderPackTemporalAADetected());
        verify(history, times(3)).begin(jitter, INPUT);
        verify(algorithm, times(3)).upscale(any());
        verify(provider).open();
    }

    @Test
    void spatialSessionReceivesDetectionWithoutOptingIn() {
        UpscalingSession algorithm = registerSpatial("spatial");
        when(environment.shaderPackTemporalAAOption()).thenReturn("TAA");
        registrations.activate("spatial");

        dispatch.begin(0.5f);
        dispatch.finish();

        verify(algorithm).plan(new WorldRenderContext(OUTPUT, new FrameTiming(0, 0, 0.5f), true));
        verify(algorithm).upscale(any());
        verifyNoInteractions(history);
    }

    @Test
    void shutsDownTheSessionWhenItsContextIsReplaced() {
        UpscalingSession algorithm = registerSpatial("spatial");
        registrations.activate("spatial");
        dispatch.begin(0.5f);
        dispatch.finish();

        when(environment.contextHandle()).thenReturn(2L);
        dispatch.begin(0.5f);
        dispatch.shutdown();

        verify(algorithm).close(CloseReason.DEVICE_LOST);
        verify(targets, never()).close();
        assertFalse(dispatch.active());
    }

    @Test
    void reportsInterruptedHistoryBeforeJitterAndCommitsOnlyCompletedFrames() {
        TemporalSession algorithm = registerTemporal();
        registrations.activate("temporal");
        when(algorithm.plan(any())).thenReturn(FramePlan.process(INPUT), FramePlan.bypass(),
            FramePlan.process(INPUT), FramePlan.process(INPUT));

        dispatch.begin(0.25f);
        dispatch.finish();
        dispatch.end();
        dispatch.displayed();
        dispatch.begin(0.5f);
        dispatch.finish();
        dispatch.end();
        dispatch.begin(0.75f);
        dispatch.end();
        dispatch.begin(1.0f);
        dispatch.finish();
        dispatch.displayed();

        InOrder order = inOrder(algorithm, history, targets);
        order.verify(history).prepare(INPUT, OUTPUT);
        order.verify(algorithm).invalidateHistory(Set.of(HistoryResetReason.FIRST_FRAME));
        order.verify(algorithm).jitter(any(), eq(INPUT));
        order.verify(history).begin(ProjectionJitter.ZERO, INPUT);
        order.verify(algorithm).upscale(any());
        order.verify(history).finishProjection();
        order.verify(history).commit();
        order.verify(history).reset();
        order.verify(algorithm).invalidateHistory(Set.of(HistoryResetReason.INTERRUPTED));
        order.verify(targets).abort();
        order.verify(history).reset();
        order.verify(algorithm).invalidateHistory(Set.of(HistoryResetReason.INTERRUPTED));
        order.verify(algorithm).upscale(any());
        order.verify(history).commit();

        ArgumentCaptor<WorldRenderContext> contexts = ArgumentCaptor.forClass(WorldRenderContext.class);
        verify(algorithm, times(4)).plan(contexts.capture());
        assertEquals(0, contexts.getAllValues().getFirst().timing().frameIndex());
        assertEquals(contexts.getAllValues().get(1).timing().frameIndex(),
            contexts.getAllValues().getLast().timing().frameIndex());
        assertEquals(1.0f, contexts.getAllValues().getLast().timing().partialTicks());
        verify(history, times(2)).commit();
        verify(algorithm, times(2)).upscale(any());
    }

    @Test
    void onlyAnAcknowledgedWindowSwapPublishesHistoryAndAdvancesTiming() {
        TemporalSession algorithm = registerTemporal();
        registrations.activate("temporal");
        dispatch.begin(0.1f);
        assertTrue(dispatch.finish());
        dispatch.end();
        verify(history, never()).commit();

        dispatch.beginDisplayFrame();
        verify(history).reset();
        dispatch.begin(0.3f);
        assertTrue(dispatch.finish());
        when(environment.presentationSuppressed()).thenReturn(true, false);
        assertFalse(dispatch.displayed());
        verify(history, never()).commit();

        dispatch.begin(0.6f);
        assertTrue(dispatch.finish());
        dispatch.end();
        assertTrue(dispatch.displayed());
        verify(history).commit();
        dispatch.begin(0.8f);
        dispatch.end();

        ArgumentCaptor<WorldRenderContext> frames = ArgumentCaptor.forClass(WorldRenderContext.class);
        verify(algorithm, times(4)).plan(frames.capture());
        var contexts = frames.getAllValues();
        assertEquals(0, contexts.get(0).timing().frameIndex());
        assertEquals(0, contexts.get(1).timing().frameIndex());
        assertEquals(0, contexts.get(2).timing().frameIndex());
        assertEquals(1, contexts.get(3).timing().frameIndex());
        verify(algorithm, times(2)).invalidateHistory(Set.of(HistoryResetReason.FIRST_FRAME, HistoryResetReason.INTERRUPTED));
    }

    @Test
    void contextLossAfterWorldRenderingCannotPublishTheOldCameraOrDeleteOldAttachments() {
        TemporalSession algorithm = registerTemporal();
        registrations.activate("temporal");
        dispatch.begin(0.5f);
        assertTrue(dispatch.finish());
        when(environment.contextHandle()).thenReturn(2L);
        assertFalse(dispatch.displayed());
        verify(history, never()).commit();
        verify(history).reset();
        verify(targets, never()).close();
        verify(algorithm).close(CloseReason.DEVICE_LOST);
    }

    @Test
    void releasesTargetsAndHistoryWhenUpscaleFails() {
        TemporalSession algorithm = registerTemporal();
        doThrow(new IllegalStateException("Algorithm failed")).when(algorithm).upscale(any());
        registrations.activate("temporal");

        dispatch.begin(0.5f);
        assertFalse(dispatch.finish());
        dispatch.end();
        dispatch.begin(0.5f);
        dispatch.shutdown();

        assertFalse(dispatch.active());
        verify(history, never()).commit();
        InOrder order = inOrder(algorithm, targets, history);
        order.verify(algorithm).upscale(any());
        order.verify(history).reset();
        order.verify(targets).close();
        order.verify(algorithm).close(CloseReason.FAILED);
        verify(algorithm, times(1)).plan(any());
        verify(algorithm, times(1)).close(any());
    }

    @Test
    void reopensTheSelectedProviderAfterWorldChangeAndNotifiesBeforeTheFirstProcessedFrame() {
        TemporalSession oldSession = stub(TemporalSession.class);
        TemporalSession newSession = stub(TemporalSession.class);
        WorldRenderProvider provider = register("temporal", oldSession, Set.of(RenderCapability.PROJECTION_JITTER));
        when(provider.open()).thenReturn(oldSession, newSession);
        when(oldSession.jitter(any(), eq(INPUT))).thenReturn(ProjectionJitter.ZERO);
        when(newSession.jitter(any(), eq(INPUT))).thenReturn(ProjectionJitter.ZERO);
        when(history.prepare(INPUT, OUTPUT)).thenReturn(Set.of());
        when(history.appliedJitter()).thenReturn(ProjectionJitter.ZERO);
        when(newSession.plan(any())).thenReturn(FramePlan.bypass(), FramePlan.process(INPUT));
        registrations.activate("temporal");

        dispatch.begin(0.25f);
        dispatch.finish();
        dispatch.end();
        dispatch.displayed();
        dispatch.worldChanged();
        dispatch.worldChanged();

        assertFalse(dispatch.active());
        verify(history).worldChanged();
        verify(targets).close();
        verify(oldSession).close(CloseReason.WORLD_CHANGE);
        verifyNoInteractions(newSession);

        when(history.prepare(INPUT, OUTPUT)).thenReturn(Set.of(HistoryResetReason.WORLD_CHANGE));
        dispatch.begin(0.5f);
        dispatch.end();
        verify(newSession, never()).jitter(any(), any());
        verify(newSession, never()).invalidateHistory(any());

        dispatch.begin(0.75f);
        dispatch.finish();
        dispatch.end();
        dispatch.displayed();

        InOrder order = inOrder(provider, oldSession, newSession, history, targets);
        order.verify(history).worldChanged();
        order.verify(targets).close();
        order.verify(oldSession).close(CloseReason.WORLD_CHANGE);
        order.verify(provider).open();
        order.verify(newSession).invalidateHistory(Set.of(HistoryResetReason.WORLD_CHANGE, HistoryResetReason.INTERRUPTED));
        order.verify(newSession).jitter(eq(new FrameTiming(0, 0, 0.75f)), eq(INPUT));
        order.verify(newSession).upscale(any());
        verify(newSession).jitter(any(), any());
        verify(history, times(2)).commit();
    }

    @Test
    void oldRegistrationCannotRemoveANewerRegistrationWithTheSameProvider() {
        WorldRenderProvider provider = stub(WorldRenderProvider.class);
        Registration oldHandle = registrations.register("addon", provider);
        assertThrows(IllegalArgumentException.class, () -> registrations.register("addon", provider));
        oldHandle.close();
        Registration newHandle = registrations.register("addon", provider);

        oldHandle.close();
        registrations.activate("addon");
        newHandle.close();

        assertThrows(IllegalArgumentException.class, () -> registrations.activate("addon"));
    }

    private UpscalingSession registerSpatial(String id) {
        UpscalingSession algorithm = stub(UpscalingSession.class);
        register(id, algorithm, Set.of());
        return algorithm;
    }

    private TemporalSession registerTemporal() {
        TemporalSession algorithm = stub(TemporalSession.class);
        when(algorithm.jitter(any(), any())).thenReturn(ProjectionJitter.ZERO);
        when(history.prepare(INPUT, OUTPUT)).thenReturn(Set.of());
        when(history.appliedJitter()).thenReturn(ProjectionJitter.ZERO);
        register("temporal", algorithm, Set.of(RenderCapability.PROJECTION_JITTER));
        return algorithm;
    }

    private WorldRenderProvider register(String id, UpscalingSession algorithm, Set<RenderCapability> requirements) {
        when(algorithm.plan(any())).thenReturn(FramePlan.process(INPUT));
        WorldRenderProvider provider = stub(WorldRenderProvider.class);
        when(provider.requirements()).thenReturn(requirements);
        when(provider.open()).thenReturn(algorithm);
        registrations.register(id, provider);
        return provider;
    }

    private static <T> T stub(Class<T> type) {
        return mock(type, withSettings().mockMaker(MockMakers.PROXY));
    }
}
