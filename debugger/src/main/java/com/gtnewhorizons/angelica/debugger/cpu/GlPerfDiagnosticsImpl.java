package com.gtnewhorizons.angelica.debugger.cpu;

import com.gtnewhorizons.angelica.glsm.debug.GlPerfDiagnostics;
import com.gtnewhorizons.angelica.glsm.debug.GLSMPerfDebug.FenceSource;
import com.gtnewhorizons.angelica.glsm.debug.GLSMPerfDebug.Source;
import com.gtnewhorizons.angelica.glsm.debug.GLSMPerfDebug.Stage;
import com.gtnewhorizons.angelica.glsm.profiling.DebugCounters;
import com.gtnewhorizons.angelica.glsm.profiling.ProfilePoint;
import com.gtnewhorizons.angelica.glsm.profiling.RenderFrames;
import com.gtnewhorizons.angelica.glsm.profiling.RenderProfiler;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/** Routes GL timings to the shared CPU collector and merges thread-local supplemental measurements. */
public final class GlPerfDiagnosticsImpl implements GlPerfDiagnostics {
    private final RenderProfiler profiler;
    private final BooleanSupplier available;
    private final LongSupplier clock;
    private final Supplier<String> extraStats;
    private final Consumer<String> output;
    private final Map<Stage, ProfilePoint> points = new EnumMap<>(Stage.class);
    private final Map<Stage, ProfilePoint> measuredPoints = new EnumMap<>(Stage.class);
    private final ThreadLocal<Window> local = new ThreadLocal<>();
    private final Map<Thread, Window> windows = new ConcurrentHashMap<>();
    private volatile boolean configured;
    private volatile long generation;
    private long lastReport;
    private DebugCounters.Snapshot baseline = DebugCounters.snapshot();

    public GlPerfDiagnosticsImpl(RenderProfiler profiler, BooleanSupplier available, LongSupplier clock,
                                 Supplier<String> extraStats, Consumer<String> output) {
        this.profiler = Objects.requireNonNull(profiler);
        this.available = Objects.requireNonNull(available);
        this.clock = Objects.requireNonNull(clock);
        this.extraStats = Objects.requireNonNull(extraStats);
        this.output = Objects.requireNonNull(output);
        for (Stage stage : Stage.values()) {
            points.put(stage, new ProfilePoint(stage.label, stage.alwaysSample ? 1 : 256));
            measuredPoints.put(stage, new ProfilePoint(stage.label + ".measured"));
        }
    }

    @Override
    public boolean isEnabled() { return configured && available.getAsBoolean() && profiler.isEnabled(); }

    @Override
    public synchronized boolean configure(boolean enabled) {
        boolean effective = enabled && available.getAsBoolean();
        if (configured == effective) return false;
        configured = false;
        generation++;
        windows.clear();
        baseline = DebugCounters.snapshot();
        lastReport = clock.getAsLong();
        configured = effective;
        return true;
    }

    @Override
    public long begin(Stage stage) { return isEnabled() ? profiler.beginCpu(points.get(stage)) : 0; }

    @Override
    public void end(Stage stage, long token) { profiler.endCpu(token); }

    @Override
    public void record(Stage stage, long startNanos, long endNanos) {
        if (!isEnabled() || startNanos == 0) return;
        profiler.recordCpu(measuredPoints.get(stage), RenderFrames.current(), startNanos, endNanos, "explicit timing");
    }

    @Override
    public void count(Source source) { add(source.label, 1); }

    @Override
    public void countBufferBuilder(String source, int drawMode, int vertexCount) {
        if (!isEnabled()) return;
        Window window = window();
        synchronized (window) {
            String key = "bufferbuilder.source[" + source + "/mode=" + drawMode + "]";
            window.counts.merge(key, 1L, Long::sum);
            if (++window.builderDraws % 256 == 0) {
                window.counts.merge(key + "/vertices=" + vertexCount, 1L, Long::sum);
            }
        }
    }

    @Override
    public void countClientArrayUpload(String source, int totalBytes) {
        if (!isEnabled()) return;
        Window window = window();
        synchronized (window) {
            window.counts.merge("clientArray.uploadBytes[" + source + "]", (long) totalBytes, Long::sum);
            if (++window.clientUploads % 256 == 0) {
                window.counts.merge("clientArray.sample[" + source + "/bytes=" + totalBytes + "]", 1L, Long::sum);
            }
        }
    }

    @Override
    public void recordFencePoll(FenceSource source, long startNanos, long endNanos) {
        if (source.stage != Stage.STREAM_FENCE_POLL) record(source.stage, startNanos, endNanos);
        record(Stage.STREAM_FENCE_POLL, startNanos, endNanos);
    }

    @Override
    public void recordFenceReclaim(int bytes) {
        if (!isEnabled()) return;
        Window window = window();
        synchronized (window) {
            window.counts.merge("stream.fence.reclaimedRegions", 1L, Long::sum);
            window.counts.merge("stream.fence.reclaimedBytes", (long) bytes, Long::sum);
        }
    }

    @Override
    public void recordFenceQueueDepth(int depth) {
        if (!isEnabled()) return;
        Window window = window();
        synchronized (window) { window.queuePeak = Math.max(window.queuePeak, depth); }
    }

    private void add(String key, long value) {
        if (!isEnabled()) return;
        Window window = window();
        synchronized (window) { window.counts.merge(key, value, Long::sum); }
    }

    private Window window() {
        Window window = local.get();
        if (window == null || window.generation != generation) {
            window = new Window(generation);
            local.set(window);
            windows.put(Thread.currentThread(), window);
        }
        return window;
    }

    @Override
    public synchronized void pollCounters() {
        if (!isEnabled()) return;
        long now = clock.getAsLong();
        if (now - lastReport < 1_000_000_000L) return;
        lastReport = now;
        String report = drainReport();
        if (!report.isEmpty()) output.accept(report);
    }

    /** Drains supplemental report data while the shared CPU collector retains cumulative timing statistics. */
    public synchronized String drainReport() {
        StringBuilder report = new StringBuilder();
        windows.forEach((thread, window) -> {
            synchronized (window) {
                if (window.generation == generation) {
                    window.counts.forEach((key, value) -> report.append(' ').append(key)
                        .append("[thread=").append(thread.threadId()).append(",count=").append(value).append(']'));
                    if (window.queuePeak != 0) report.append(" stream.fence[thread=").append(thread.threadId())
                        .append(",queuePeak=").append(window.queuePeak).append(']');
                }
                window.counts.clear();
                window.queuePeak = 0;
            }
            if (!thread.isAlive() || window.generation != generation) windows.remove(thread, window);
        });
        DebugCounters.Snapshot current = DebugCounters.snapshot();
        String counters = current.since(baseline).describe();
        baseline = current;
        if (!counters.isEmpty()) report.append(' ').append(counters);
        String extra = extraStats.get();
        if (extra != null && !extra.isEmpty()) report.append(' ').append(extra);
        return report.isEmpty() ? "" : "GLSM perf:" + report;
    }

    private static final class Window {
        final long generation;
        final Map<String, Long> counts = new LinkedHashMap<>();
        long builderDraws, clientUploads;
        int queuePeak;
        Window(long generation) { this.generation = generation; }
    }
}
