package com.gtnewhorizons.angelica.glsm.profiling;

import java.util.Objects;

/** A stable instrumentation declaration; callers keep instances in static fields. */
public record ProfilePoint(String name, int samplePeriod) {
    public ProfilePoint {
        Objects.requireNonNull(name);
        if (name.isBlank() || samplePeriod <= 0) throw new IllegalArgumentException("Invalid profiling point");
    }

    /** Declares a coarse interval that must be captured on every invocation. */
    public ProfilePoint(String name) { this(name, 1); }

    public static final ProfilePoint FRAME = new ProfilePoint("frame");
    public static final ProfilePoint FRAME_RENDER = new ProfilePoint("frame.render");
    public static final ProfilePoint FRAME_OUTPUT = new ProfilePoint("frame.output");
    public static final ProfilePoint TICK = new ProfilePoint("client.tick");
    public static final ProfilePoint WORLD = new ProfilePoint("world");
    public static final ProfilePoint SHADOW = new ProfilePoint("shadow");
    public static final ProfilePoint WORLD_FINALIZE = new ProfilePoint("world.finalize");
    public static final ProfilePoint CENTER_DEPTH = new ProfilePoint("world.center-depth");
    public static final ProfilePoint COMPOSITE = new ProfilePoint("composite");
    public static final ProfilePoint FINAL_PASS = new ProfilePoint("final");
    public static final ProfilePoint PRESENT = new ProfilePoint("present");
    public static final ProfilePoint FRAME_LIMIT = new ProfilePoint("frame.limit");
    public static final ProfilePoint CHUNK_BUILD = new ProfilePoint("chunk.build");
    public static final ProfilePoint CHUNK_SORT = new ProfilePoint("chunk.sort");
    public static final ProfilePoint CHUNK_UPLOAD = new ProfilePoint("chunk.upload");
}
