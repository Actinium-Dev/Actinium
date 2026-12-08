package com.gtnewhorizons.angelica.glsm.debug.capture;

/** Immutable attribution copied at task submission and explicitly bound on the executing thread. */
public record CaptureContext(String sessionId, long frameId, long viewId, long operationId,
                             long graphicsContextId, RenderSubject subject, boolean selected) {}
