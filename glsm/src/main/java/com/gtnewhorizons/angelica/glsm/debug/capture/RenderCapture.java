package com.gtnewhorizons.angelica.glsm.debug.capture;

import java.util.Map;
import java.util.List;

/** Receives rendering operations and evidence without exposing recording files or game classes. */
public interface RenderCapture {
    /** Ends a recording whose optional evidence collector failed while allowing rendering to continue. */
    void failed(RuntimeException failure);
    /** Gates subject extraction before the caller reads game objects. */
    boolean isActive();
    /** Tests session evidence flags before an event establishes its own subject scope. */
    boolean accepts(CaptureEvidence evidence);
    /** Opens a nested operation; a view assigns a distinct camera/pass identity. */
    CaptureScope open(RenderSubject subject, String stage, long graphicsContextId, boolean view);
    /** Selects shared work when any actual member matches, while retaining the batch as the operation subject. */
    CaptureScope openRelated(RenderSubject subject, String stage, long graphicsContextId, List<RenderSubject> members);
    /** Tests the active selection and evidence flags before the caller performs expensive work. */
    boolean wants(CaptureEvidence evidence);
    /** Writes copied primitive data; stack provenance is supplied at the actual observation site. */
    void event(CaptureEvidence evidence, String type, Map<String, ?> values, CaptureStackSite stackSite);
    /** Keeps driver messages even when an asynchronous callback has no attributable render operation. */
    void driverMessage(int id, String source, String type, String severity, String message);
    /** Copies current attribution at asynchronous task submission, or returns null when inactive. */
    CaptureContext context();
    /** Binds copied attribution; null or expired attribution suppresses capture within this task. */
    CaptureScope bind(CaptureContext context);
    /** Assigns a session-local identity to a live graphics context object; null means unavailable. */
    long graphicsContext(Object identity);
    /** Retires that identity so a subsequently reused native context receives a new number. */
    void retireGraphicsContext(Object identity);
    /** Identifies a native name within a context lifetime and records allocation or storage changes. */
    long resource(long contextId, String type, int name, CaptureResourceAction action, Map<String, ?> metadata);
}
