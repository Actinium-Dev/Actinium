package com.gtnewhorizons.angelica.debugger.cpu;

import com.gtnewhorizons.angelica.glsm.debug.RenderStageDiagnostics;
import com.gtnewhorizons.angelica.glsm.profiling.ProfilePoint;
import com.gtnewhorizons.angelica.glsm.profiling.RenderFrames;
import com.gtnewhorizons.angelica.glsm.profiling.RenderProfiler;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/** Keeps world-pass state per thread and separates continuous intervals from accumulated workload. */
public final class RenderStageDiagnosticsImpl implements RenderStageDiagnostics {
    private final RenderProfiler profiler;
    private final LongSupplier clock;
    private final Consumer<Workload> output;
    private final AtomicLong sequence = new AtomicLong();
    private final ThreadLocal<ArrayDeque<WorldScope>> worlds = ThreadLocal.withInitial(ArrayDeque::new);
    private final Map<String, ProfilePoint> points = new ConcurrentHashMap<>();
    private final Map<Key, Accumulator> workloads = new LinkedHashMap<>();
    private long lastReport;

    public RenderStageDiagnosticsImpl(RenderProfiler profiler, LongSupplier clock, Consumer<Workload> output) {
        this.profiler = Objects.requireNonNull(profiler);
        this.clock = Objects.requireNonNull(clock);
        this.output = Objects.requireNonNull(output);
        lastReport = clock.getAsLong();
    }

    @Override
    public boolean isEnabled() { return profiler.isEnabled(); }

    @Override
    public long beginWorld(int pass) {
        ArrayDeque<WorldScope> stack = worlds.get();
        if (!isEnabled() && stack.isEmpty()) return 0;
        long scope = sequence.incrementAndGet();
        stack.push(new WorldScope(scope, pass, RenderFrames.current(), clock.getAsLong(), isEnabled()));
        return scope;
    }

    @Override
    public void nextWorldStage(String stage) {
        WorldScope scope = worlds.get().peek();
        if (scope == null) return;
        long now = clock.getAsLong();
        recordWorld(scope, now);
        scope.stage = Objects.requireNonNull(stage);
        scope.start = now;
    }

    @Override
    public void endWorld(long token) {
        if (token == 0) return;
        ArrayDeque<WorldScope> stack = worlds.get();
        WorldScope scope = stack.peek();
        if (scope == null || scope.token != token) throw new IllegalStateException(
            "World stage scope ended on a different thread or out of order: " + token);
        stack.pop();
        if (stack.isEmpty()) worlds.remove();
        recordWorld(scope, clock.getAsLong());
    }

    private void recordWorld(WorldScope scope, long end) {
        if (scope.enabled) profiler.recordCpu(point("world.stage." + scope.stage), scope.frame,
            scope.start, end, "pass=" + scope.pass);
    }

    @Override
    public void renderGlobal(String stage, int pass, long startNanos) {
        if (!isEnabled() || startNanos == 0) return;
        profiler.recordCpu(point("render-global." + stage), RenderFrames.current(), startNanos,
            clock.getAsLong(), "pass=" + pass);
    }

    private ProfilePoint point(String name) { return points.computeIfAbsent(name, ProfilePoint::new); }

    @Override
    public void entities(String stage, int pass, long nanos, int checked, int visible, int rendered, int outlined, int multipass) {
        if (!isEnabled()) return;
        accumulate("entities", stage, Integer.toString(pass), Map.of(
            "renderNanos", nanos, "checked", (long) checked, "visible", (long) visible,
            "rendered", (long) rendered, "outlined", (long) outlined, "multipass", (long) multipass));
    }

    @Override
    public void terrain(String pass, long total, long fill, long tessellation, long uniforms, long draw,
                        int regions, int batches, int commands) {
        if (!isEnabled()) return;
        accumulate("terrain", "draw", pass, Map.of(
            "totalNanos", total, "fillNanos", fill, "tessellationNanos", tessellation,
            "uniformsNanos", uniforms, "drawNanos", draw, "regions", (long) regions,
            "batches", (long) batches, "commands", (long) commands));
    }

    private synchronized void accumulate(String category, String stage, String pass, Map<String, Long> values) {
        for (long value : values.values()) {
            if (value < 0) throw new IllegalArgumentException("Negative render workload");
        }
        Key key = new Key(Thread.currentThread().threadId(), category, stage, pass);
        Accumulator stats = workloads.computeIfAbsent(key, ignored -> new Accumulator(RenderFrames.current()));
        stats.lastFrame = RenderFrames.current();
        stats.samples++;
        values.forEach((name, value) -> {
            stats.totals.merge(name, value, Long::sum);
            stats.maxima.merge(name, value, Math::max);
        });
    }

    @Override
    public void poll(boolean force) {
        List<Workload> report;
        synchronized (this) {
            long now = clock.getAsLong();
            if (!force && now - lastReport < 1_000_000_000L) return;
            lastReport = now;
            report = new ArrayList<>(workloads.size());
            workloads.forEach((key, stats) -> report.add(new Workload(key.threadId, key.category, key.stage, key.pass,
                stats.firstFrame, stats.lastFrame, stats.samples, stats.totals, stats.maxima)));
            workloads.clear();
        }
        report.forEach(output);
    }

    /** Immutable window totals and maxima; each duration metric is expressed in nanoseconds. */
    public record Workload(long threadId, String category, String stage, String pass, long firstFrame, long lastFrame,
                           long samples, Map<String, Long> totals, Map<String, Long> maxima) {
        public Workload {
            totals = Map.copyOf(totals);
            maxima = Map.copyOf(maxima);
        }
    }

    private record Key(long threadId, String category, String stage, String pass) {}

    private static final class Accumulator {
        final long firstFrame;
        long lastFrame, samples;
        final Map<String, Long> totals = new LinkedHashMap<>();
        final Map<String, Long> maxima = new LinkedHashMap<>();
        Accumulator(long frame) { firstFrame = frame; }
    }

    private static final class WorldScope {
        final long token, frame;
        final int pass;
        final boolean enabled;
        String stage = "start";
        long start;
        WorldScope(long token, int pass, long frame, long start, boolean enabled) {
            this.token = token;
            this.pass = pass;
            this.frame = frame;
            this.start = start;
            this.enabled = enabled;
        }
    }
}
