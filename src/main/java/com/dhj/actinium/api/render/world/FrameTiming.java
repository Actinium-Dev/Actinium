package com.dhj.actinium.api.render.world;

/**
 * Candidate frame timing. The zero-based index advances after successful presentation.
 * The interval measures nanoseconds between the starts of this candidate and the previous successful frame,
 * or zero when the session has yet to present a frame.
 */
public record FrameTiming(long frameIndex, long deltaNanos, float partialTicks) {
}
