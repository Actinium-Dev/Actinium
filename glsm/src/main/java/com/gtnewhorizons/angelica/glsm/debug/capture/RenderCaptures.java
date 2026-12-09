package com.gtnewhorizons.angelica.glsm.debug.capture;

import java.util.Map;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/** Keeps capture hooks inactive in ordinary artifacts and when no manual session is running. */
public final class RenderCaptures {
    private static volatile RenderCapture capture;

    private RenderCaptures() {}

    /** Installs the DEBUG receiver before rendering begins. */
    public static synchronized void install(RenderCapture receiver) {
        if (capture != null) throw new IllegalStateException("Render capture already installed");
        capture = Objects.requireNonNull(receiver);
    }

    /** Gates game-object extraction before entering the optional DEBUG receiver. */
    public static boolean isActive() { return capture != null && capture.isActive(); }
    /** Reports evidence collection failure through the recording's normal error status and log. */
    public static void failed(RuntimeException failure) {
        if (capture != null) capture.failed(failure);
    }
    /** Gates resource observations that establish a subject independently of a render operation. */
    public static boolean accepts(CaptureEvidence evidence) { return isActive() && capture.accepts(evidence); }
    /** Opens an operation whose close restores its enclosing context, including on exceptions. */
    public static CaptureScope open(RenderSubject subject, String stage, long contextId, boolean view) {
        return capture == null ? CaptureScope.INACTIVE : capture.open(subject, stage, contextId, view);
    }
    /** Preserves shared batch attribution when selection was triggered by a member section. */
    public static CaptureScope openRelated(RenderSubject subject, String stage, long contextId, List<RenderSubject> members) {
        return capture == null ? CaptureScope.INACTIVE : capture.openRelated(subject, stage, contextId, members);
    }
    /** Gates driver queries and copied resource data using the current object selection. */
    public static boolean wants(CaptureEvidence evidence) { return capture != null && capture.isActive() && capture.wants(evidence); }
    /** Supplies primitive evidence and the provenance of any stack captured at this call. */
    public static void event(CaptureEvidence evidence, String type, Map<String, ?> values, CaptureStackSite site) {
        if (capture != null) capture.event(evidence, type, values, site);
    }
    /** Extracts selected evidence and ends failed recordings without interrupting rendering. */
    public static void event(CaptureEvidence evidence, String type, Supplier<Map<String, ?>> values, CaptureStackSite site) {
        if (!wants(evidence)) return;
        try {
            event(evidence, type, values.get(), site);
        } catch (RuntimeException failure) {
            failed(failure);
        }
    }
    /** Preserves callback provenance, including messages outside any attributable render operation. */
    public static void driverMessage(int id, String source, String type, String severity, String message) {
        if (isActive()) capture.driverMessage(id, source, type, severity, message);
    }
    /** Copies attribution when work is submitted to another thread. */
    public static CaptureContext context() { return capture == null ? null : capture.context(); }
    /** Applies submission attribution during execution; expired contexts suppress collection. */
    public static CaptureScope bind(CaptureContext context) {
        return capture == null ? CaptureScope.INACTIVE : capture.bind(context);
    }
    /** Assigns a session-local context identity without depending on reused native handles. */
    public static long graphicsContext(Object identity) { return capture == null ? 0 : capture.graphicsContext(identity); }
    /** Removes a destroyed context from subsequent evidence association. */
    public static void retireGraphicsContext(Object identity) {
        if (capture != null) capture.retireGraphicsContext(identity);
    }
    /** Retains native identity changes even when the current object is outside the evidence filter. */
    public static long resource(long contextId, String type, int name, CaptureResourceAction action, Map<String, ?> metadata) {
        return isActive() ? capture.resource(contextId, type, name, action, metadata) : 0;
    }
}
