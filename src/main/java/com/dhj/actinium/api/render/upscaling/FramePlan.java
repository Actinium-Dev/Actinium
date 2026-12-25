package com.dhj.actinium.api.render.upscaling;

import com.dhj.actinium.api.render.world.RenderSize;

import java.util.Objects;

/** Selects native drawing or reconstruction from an explicit world size. */
public final class FramePlan {
    private static final FramePlan BYPASS = new FramePlan(null);

    private final RenderSize input;

    private FramePlan(RenderSize input) {
        this.input = input;
    }

    /** Draws this frame directly to the native target. */
    public static FramePlan bypass() {
        return BYPASS;
    }

    /** Draws this frame to an independent world target and runs the algorithm. */
    public static FramePlan process(RenderSize input) {
        return new FramePlan(Objects.requireNonNull(input, "input"));
    }

    /** Reports whether this frame uses an independent world target. */
    public boolean processing() {
        return input != null;
    }

    /** Returns the requested world size, or null for a bypass. */
    public RenderSize input() {
        return input;
    }
}
