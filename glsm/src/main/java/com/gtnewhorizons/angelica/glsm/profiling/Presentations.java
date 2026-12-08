package com.gtnewhorizons.angelica.glsm.profiling;

import java.util.concurrent.atomic.AtomicLong;

/** Provides an allocation-free disabled path for presentation diagnostics. */
public final class Presentations {
    private static final AtomicLong submissions = new AtomicLong();
    private static final AtomicLong loadingFrames = new AtomicLong(-1L);
    private static volatile PresentationDiagnostics diagnostics;

    private Presentations() {}

    /** Installs the build variant's diagnostic receiver. */
    public static void install(PresentationDiagnostics receiver) {
        diagnostics = receiver;
    }

    /** Captures the submitting frame before slot acquisition or execution can change thread state. */
    public static PresentationTrace capture() {
        PresentationDiagnostics receiver = diagnostics;
        if (receiver == null) return null;
        long frame = RenderFrames.current();
        boolean loading = frame == -1L;
        if (loading) frame = loadingFrames.decrementAndGet();
        return receiver.capture(frame, submissions.incrementAndGet(), System.nanoTime(), loading);
    }
}
