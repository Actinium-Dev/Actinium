package com.gtnewhorizons.angelica.sdlgpu.frame;

import com.gtnewhorizons.angelica.glsm.backend.MainThreadPump;
import com.gtnewhorizons.angelica.glsm.profiling.PresentationOutcome;
import com.gtnewhorizons.angelica.glsm.profiling.PresentationTrace;
import com.gtnewhorizons.angelica.glsm.profiling.Presentations;
import com.gtnewhorizons.angelica.glsm.profiling.RenderFrames;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.RejectedExecutionException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PresentationDiagnosticsTest {
    @AfterEach
    void reset() {
        Presentations.install(null);
        RenderFrames.end();
    }

    @Test
    void queuedFrameIdentitySurvivesLaterFramesAndSkippedRequests() {
        var requests = installRecorder();
        var queue = new ArrayDeque<Runnable>();
        var presenter = new Presenter((t, w, h, f) -> {}, queue::add, pump(), () -> true);
        long firstFrame = RenderFrames.begin();
        presenter.requestPresent(1, 8, 8, 0);
        RenderFrames.end();
        long nextFrame = RenderFrames.begin();
        assertFalse(presenter.tryRequestPresent(2, 8, 8, 0));
        presenter.drain();
        queue.removeFirst().run();

        assertEquals(firstFrame, requests.get(0).frame);
        assertEquals(nextFrame, requests.get(1).frame);
        assertNotEquals(requests.get(0).submission, requests.get(1).submission);
        assertEquals(List.of("begin", "COMPLETED"), requests.get(0).events);
        assertEquals(List.of("SKIPPED"), requests.get(1).events);
    }

    @Test
    void executionFailureAndRejectionEachReleaseTheirDiagnosticContextOnce() {
        var requests = installRecorder();
        var failing = new Presenter((t, w, h, f) -> { throw new IllegalStateException("native failure"); },
            Runnable::run, pump(), () -> true);
        assertThrows(IllegalStateException.class, () -> failing.requestPresent(1, 8, 8, 0));
        var rejected = new Presenter((t, w, h, f) -> {},
            command -> { throw new RejectedExecutionException("executor stopped"); }, pump(), () -> true);
        assertThrows(RejectedExecutionException.class, () -> rejected.requestPresent(1, 8, 8, 0));
        assertEquals(List.of("begin", "FAILED"), requests.get(0).events);
        assertEquals(List.of("CANCELLED"), requests.get(1).events);
    }

    @Test
    void loadingPresentsHaveIndependentIdentitiesOutsideTheGameLoop() {
        var requests = installRecorder();
        var presenter = new Presenter((t, w, h, f) -> {}, Runnable::run, pump(), () -> true);
        presenter.requestPresent(1, 8, 8, 0);
        presenter.requestPresent(2, 8, 8, 0);
        assertTrue(requests.stream().allMatch(r -> r.loading && r.frame < -1));
        assertNotEquals(requests.get(0).frame, requests.get(1).frame);
    }

    private static List<Request> installRecorder() {
        List<Request> requests = new ArrayList<>();
        Presentations.install((frame, submission, requestedNanos, loading) -> {
            Request request = new Request(frame, submission, loading);
            requests.add(request);
            return request;
        });
        return requests;
    }

    private static MainThreadPump pump() {
        return new MainThreadPump(Runnable::run, () -> true, () -> {}, () -> {});
    }

    private static final class Request implements PresentationTrace {
        private final long frame;
        private final long submission;
        private final boolean loading;
        private final List<String> events = new ArrayList<>();

        private Request(long frame, long submission, boolean loading) {
            this.frame = frame;
            this.submission = submission;
            this.loading = loading;
        }

        @Override
        public void begin() {
            events.add("begin");
        }

        @Override
        public void finish(PresentationOutcome outcome) {
            events.add(outcome.name());
        }
    }
}
