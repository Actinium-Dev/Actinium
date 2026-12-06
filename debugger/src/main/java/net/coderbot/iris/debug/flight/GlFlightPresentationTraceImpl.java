package net.coderbot.iris.debug.flight;

import com.gtnewhorizons.angelica.glsm.profiling.PresentationOutcome;
import com.gtnewhorizons.angelica.glsm.profiling.PresentationTrace;
import net.coderbot.iris.debug.flight.GlFlightRecordingSession.CommandContext;

/** Keeps queued presentation events attached to the session that accepted their request. */
final class GlFlightPresentationTraceImpl implements PresentationTrace {
    private final GlFlightRecordingImpl owner;
    private final GlFlightRecordingSession session;
    private final long frame;
    private final long submission;
    private final long requestedNanos;
    private final boolean loading;
    private Thread thread;
    private GlFlightRecordingSession previousSession;
    private CommandContext previousContext;
    private boolean finished;

    GlFlightPresentationTraceImpl(GlFlightRecordingImpl owner, GlFlightRecordingSession session,
                                 long frame, long submission, long requestedNanos, boolean loading) {
        this.owner = owner;
        this.session = session;
        this.frame = frame;
        this.submission = submission;
        this.requestedNanos = requestedNanos;
        this.loading = loading;
        record(GlFlightEventPhase.INSTANT, GlFlightPresentationAction.QUEUED);
    }

    @Override
    public void begin() {
        if (thread != null || finished) throw new IllegalStateException("Presentation already started or finished");
        thread = Thread.currentThread();
        previousSession = owner.bindSession(session);
        previousContext = session.bindPresentation(frame);
        record(GlFlightEventPhase.BEGIN, GlFlightPresentationAction.STARTED);
    }

    @Override
    public void finish(PresentationOutcome outcome) {
        if (finished) throw new IllegalStateException("Presentation already finished");
        if (thread != null && thread != Thread.currentThread()) {
            throw new IllegalStateException("Presentation must finish on its execution thread");
        }
        finished = true;
        try {
            GlFlightPresentationAction action = switch (outcome) {
                case COMPLETED -> GlFlightPresentationAction.COMPLETED;
                case SKIPPED -> GlFlightPresentationAction.SKIPPED;
                case CANCELLED -> GlFlightPresentationAction.CANCELLED;
                case FAILED -> GlFlightPresentationAction.FAILED;
            };
            record(GlFlightEventPhase.END, action);
        } finally {
            try {
                if (thread != null) {
                    try {
                        session.closeGpuContext();
                    } finally {
                        session.restoreContext(previousContext);
                        owner.bindSession(previousSession);
                    }
                }
            } finally {
                owner.release(session);
            }
        }
    }

    private void record(GlFlightEventPhase phase, GlFlightPresentationAction action) {
        session.presentation(frame, submission, requestedNanos, loading, phase, action.code());
    }
}
