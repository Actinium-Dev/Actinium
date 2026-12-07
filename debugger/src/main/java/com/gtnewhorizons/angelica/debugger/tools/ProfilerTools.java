package com.gtnewhorizons.angelica.debugger.tools;

import com.gtnewhorizons.angelica.glsm.profiling.ProfileSnapshot;
import java.util.Map;
import java.util.Set;

/** Applies explicit profiler selections at render-frame boundaries. */
public interface ProfilerTools extends AutoCloseable {
    /** Changes future JGDT scopes while existing scopes retain their original backends. */
    void configure(Set<ProfilerTool> selected, boolean jvmMetrics);

    /** Returns the last observed result for every selectable tool. */
    Map<ProfilerTool, ToolStatus> status();

    /** Checks one output without allocating a GUI status snapshot. */
    boolean isActive(ProfilerTool tool);

    /** Publishes business metrics through ITT's typed counters, which its provider does not implement. */
    void metrics(ProfileSnapshot snapshot);

    /** Stops owned monitoring and releases counters after the game's workers have stopped. */
    @Override void close();
}
