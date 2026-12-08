package com.gtnewhorizons.angelica.debugger.cpu;

import com.gtnewhorizons.angelica.glsm.profiling.ProfilePoint;
import com.gtnewhorizons.angelica.glsm.profiling.RenderFrames;
import com.gtnewhorizons.angelica.glsm.profiling.RenderProfiler;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.LongSupplier;

/** Records real timestamps without inserting scopes between independently wrapped CPU intervals. */
public final class CpuStageRecorderImpl implements CpuStageRecorder {
    private final RenderProfiler profiler;
    private final LongSupplier clock;
    private final Map<String, ProfilePoint> points = new LinkedHashMap<>();
    private final Map<String, Start> active = new LinkedHashMap<>();

    public CpuStageRecorderImpl(RenderProfiler profiler, LongSupplier clock) {
        this.profiler = Objects.requireNonNull(profiler);
        this.clock = Objects.requireNonNull(clock);
    }

    @Override
    public void begin(String stage) {
        if (profiler.isEnabled()) active.computeIfAbsent(stage, ignored ->
            new Start(RenderFrames.current(), clock.getAsLong(), Thread.currentThread().threadId()));
    }

    @Override
    public void end(String stage) {
        Start start = active.get(stage);
        if (start == null) return;
        checkThread(start);
        active.remove(stage);
        record(stage, start, clock.getAsLong(), null);
    }

    @Override
    public void finish() {
        if (active.isEmpty()) return;
        active.values().forEach(CpuStageRecorderImpl::checkThread);
        Map<String, Start> pending = new LinkedHashMap<>(active);
        active.clear();
        long end = clock.getAsLong();
        pending.forEach((stage, start) -> record(stage, start, end, "interrupted at frame end"));
    }

    private void record(String stage, Start start, long end, String detail) {
        ProfilePoint point = points.computeIfAbsent(stage, name -> new ProfilePoint("frame.stage." + name));
        profiler.recordCpu(point, start.frame, start.nanos, end, detail);
    }

    private static void checkThread(Start start) {
        if (start.thread != Thread.currentThread().threadId()) {
            throw new IllegalStateException("Frame stage ended on a different thread");
        }
    }

    private record Start(long frame, long nanos, long thread) {}
}
