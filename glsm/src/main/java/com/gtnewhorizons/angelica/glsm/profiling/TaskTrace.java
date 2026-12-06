package com.gtnewhorizons.angelica.glsm.profiling;

/** Retains submission identity across executor threads and the upload result queue. */
public record TaskTrace(long id, long frameId, ProfilePoint point, long submittedNanos) {}
