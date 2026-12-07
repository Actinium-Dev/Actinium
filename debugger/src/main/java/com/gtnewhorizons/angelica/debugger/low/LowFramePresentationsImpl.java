package com.gtnewhorizons.angelica.debugger.low;

import com.gtnewhorizons.angelica.glsm.profiling.PresentationDiagnostics;
import com.gtnewhorizons.angelica.glsm.profiling.PresentationOutcome;
import com.gtnewhorizons.angelica.glsm.profiling.PresentationTrace;
import java.util.function.LongSupplier;

/** Shares presentation requests with crash recording while retaining the original monitoring session. */
public final class LowFramePresentationsImpl implements PresentationDiagnostics {
    private final LowFrameMonitor monitor;
    private final PresentationDiagnostics recording;
    private final LongSupplier clock;

    public LowFramePresentationsImpl(LowFrameMonitor monitor, PresentationDiagnostics recording, LongSupplier clock) {
        this.monitor = monitor;
        this.recording = recording;
        this.clock = clock;
    }

    @Override
    public PresentationTrace capture(long frameId, long submissionId, long requestedNanos, boolean loading) {
        PresentationTrace flight = recording.capture(frameId, submissionId, requestedNanos, loading);
        long session = monitor.sessionId();
        if (session == 0) return flight;
        return new PresentationTrace() {
            private Long started;
            private boolean finished;

            @Override
            public synchronized void begin() {
                if (finished || started != null) throw new IllegalStateException("Presentation already started or finished");
                started = clock.getAsLong();
                if (flight != null) flight.begin();
            }

            @Override
            public synchronized void finish(PresentationOutcome outcome) {
                if (finished) throw new IllegalStateException("Presentation already finished");
                finished = true;
                long ended = clock.getAsLong();
                try {
                    if (flight != null) flight.finish(outcome);
                } finally {
                    monitor.presentation(session, new PresentationSample(frameId, submissionId, requestedNanos,
                        started, ended, loading, outcome));
                }
            }
        };
    }
}
