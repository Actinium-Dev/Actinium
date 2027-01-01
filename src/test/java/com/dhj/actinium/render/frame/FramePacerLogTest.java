package com.dhj.actinium.render.frame;

import com.gtnewhorizons.angelica.glsm.backend.RenderBackend.GateSample;
import com.gtnewhorizons.angelica.glsm.backend.VSyncMode;
import org.apache.logging.log4j.Logger;
import org.junit.jupiter.api.Test;
import org.mockito.MockMakers;

import static com.dhj.actinium.render.frame.PacerTestClock.MS;
import static com.dhj.actinium.render.frame.PacerTestClock.P144;
import static com.dhj.actinium.render.frame.PacerTestClock.P60;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class FramePacerLogTest {
    private final FramePacer.Backend backend = mock(FramePacer.Backend.class, withSettings().mockMaker(MockMakers.PROXY));
    private final Logger logger = mock(Logger.class, withSettings().mockMaker(MockMakers.PROXY));
    private final FramePacer pacer = new FramePacer(backend, logger);
    private long now;
    private long gateDuration;

    @Test
    void describesUnknownRefreshRateWithoutPacingStateNoise() {
        when(backend.effectiveVSyncMode()).thenReturn(VSyncMode.ON);
        pacer.advanceFrame(60, null);
        verify(logger).info("Frame pacing: vsync, refresh rate unknown, cap 60");
    }

    @Test
    void onlyFifoSnapsTheCapToTheRefreshPeriod() {
        when(backend.effectiveVSyncMode()).thenReturn(VSyncMode.ON, VSyncMode.MAILBOX);
        when(backend.refreshPeriodNanos()).thenReturn(P144);
        when(backend.nanoTime()).thenAnswer(call -> now += MS);
        pacer.advanceFrame(50, null);
        pacer.advanceFrame(50, null);
        verify(logger).info("Frame pacing: vsync 144Hz, cap 50 -> 48");
        verify(logger).info("Frame pacing: mailbox 144Hz, cap 50");
        verifyNoMoreInteractions(logger);
    }

    @Test
    void onlyConfigChangesLogAcrossVsyncTransitions() {
        when(backend.effectiveVSyncMode()).thenReturn(VSyncMode.ON);
        when(backend.refreshPeriodNanos()).thenReturn(P60);
        when(backend.vsyncHonored()).thenReturn(true);
        when(backend.nanoTime()).thenAnswer(call -> now += MS);
        doAnswer(call -> {
            GateSample sample = call.getArgument(0);
            sample.durationNanos = gateDuration;
            sample.endNanos = now;
            return null;
        }).when(backend).readGateSample(any());

        gateDuration = MS;
        for (int i = 1; i <= PacerCore.LOCK_PAIRS + 1; i++) {
            now = i * P60;
            pacer.advanceFrame(0, null);
        }
        assertTrue(pacer.core.locked());
        verify(logger).info("Frame pacing: vsync 60Hz");

        gateDuration = 0;
        when(backend.displayGeneration()).thenReturn(1);
        pacer.advanceFrame(0, null);
        assertFalse(pacer.core.locked());
        assertTrue(pacer.core.probing());
        for (int i = 0; i < 60; i++) pacer.advanceFrame(0, null);
        assertFalse(pacer.core.probing());
        verifyNoMoreInteractions(logger);

        pacer.advanceFrame(30, null);
        pacer.advanceFrame(30, null);
        verify(logger).info("Frame pacing: vsync 60Hz, cap 30");
        verifyNoMoreInteractions(logger);
    }
}
