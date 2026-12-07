package com.gtnewhorizons.angelica.debugger.gpu;

import com.gtnewhorizons.angelica.glsm.profiling.GpuProfiler;
import com.gtnewhorizons.angelica.glsm.profiling.GpuStage;
import com.gtnewhorizons.angelica.glsm.profiling.GpuTiming;
import com.gtnewhorizons.angelica.glsm.profiling.GpuTiming.Outcome;
import com.gtnewhorizons.angelica.glsm.profiling.RenderViewKind;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

/** Resolves timestamp pairs without waiting and preserves ownership across context switches. */
public final class OpenGlGpuProfilerImpl implements GpuProfiler {
    private final GpuQueryAccess queries;
    private final BooleanSupplier enabled;
    private final LongSupplier clock;
    private final GpuTimingSink sink;
    private final int capacity;
    private final GpuTimeline timeline;
    private final Map<Object, Context> contexts = new IdentityHashMap<>();
    private final Map<Long, Interval> active = new HashMap<>();
    private final Map<SampleKey, GpuTiming> latest = new HashMap<>();
    private final ThreadLocal<ArrayDeque<View>> views = ThreadLocal.withInitial(ArrayDeque::new);
    private long nextToken, nextGeneration, submitted, completed, cancelled, overflow, invalid, pending;
    private Capability capability = Capability.UNCHECKED;

    private OpenGlGpuProfilerImpl(Builder builder) {
        queries = builder.queries;
        enabled = builder.enabled;
        clock = builder.clock;
        sink = builder.sink;
        capacity = builder.capacity;
        timeline = builder.timeline;
    }

    /** Configures driver access and output without coupling the collector to game classes. */
    public static final class Builder {
        private final GpuQueryAccess queries;
        private final BooleanSupplier enabled;
        private final GpuTimingSink sink;
        private LongSupplier clock = System::nanoTime;
        private int capacity = 256;
        private GpuTimeline timeline;

        public Builder(GpuQueryAccess queries, BooleanSupplier enabled, GpuTimingSink sink) {
            this.queries = Objects.requireNonNull(queries);
            this.enabled = Objects.requireNonNull(enabled);
            this.sink = Objects.requireNonNull(sink);
        }

        /** Supplies a monotonic clock, including a deterministic clock for lifecycle tests. */
        public Builder clock(LongSupplier clock) { this.clock = Objects.requireNonNull(clock); return this; }
        /** Publishes the same query results to the selected external profiler. */
        public Builder timeline(GpuTimeline timeline) { this.timeline = Objects.requireNonNull(timeline); return this; }
        /** Bounds outstanding pairs per context; exhaustion is reported as missing evidence. */
        public Builder capacity(int capacity) {
            if (capacity <= 0) throw new IllegalArgumentException("Query capacity must be positive");
            this.capacity = capacity;
            return this;
        }
        public GpuProfiler build() { return new OpenGlGpuProfilerImpl(this); }
    }

    @Override
    public synchronized long begin(long frameId, GpuStage stage, String detail) {
        if (!enabled.getAsBoolean()) return 0;
        Objects.requireNonNull(stage);
        Objects.requireNonNull(detail);
        Object identity = queries.context();
        if (identity == null) {
            capability = Capability.UNSUPPORTED;
            return 0;
        }
        Context context = contexts.get(identity);
        if (context == null) {
            int bits = queries.counterBits();
            if (bits < 0 || bits > 64) throw new IllegalStateException("Invalid timestamp counter precision: " + bits);
            context = new Context(identity, ++nextGeneration, bits);
            contexts.put(identity, context);
        }
        capability = context.bits == 0 ? Capability.UNSUPPORTED : Capability.AVAILABLE;
        if (context.bits == 0) return 0;
        View view = views.get().peek();
        Interval interval = new Interval(context, frameId, view, stage, detail, clock.getAsLong());
        Pair pair = context.free.poll();
        if (pair == null && context.all.size() == capacity) {
            overflow++;
            sink.accept(interval.result(Outcome.OVERFLOW, 0, 0, 0));
            return 0;
        }
        if (pair == null) {
            int start = queries.create();
            try {
                pair = new Pair(start, queries.create());
            } catch (RuntimeException | Error failure) {
                queries.delete(start);
                throw failure;
            }
            context.all.add(pair);
        }
        interval.pair = pair;
        try {
            if (timeline != null) interval.zone = timeline.begin(context.generation, stage, queries::currentTimestamp);
            queries.timestamp(pair.start);
        } catch (RuntimeException | Error failure) {
            if (interval.zone != null) interval.zone.cancel();
            context.free.add(pair);
            throw failure;
        }
        long token = ++nextToken;
        active.put(token, interval);
        submitted++;
        pending++;
        return token;
    }

    @Override
    public synchronized void end(long token) {
        if (token == 0) return;
        Interval interval = active.get(token);
        if (interval == null) throw new IllegalStateException("Unknown GPU interval " + token);
        if (interval.threadId != Thread.currentThread().threadId() || interval.context.identity != queries.context()) {
            throw new IllegalStateException("GPU interval ended outside its issuing thread or context: " + token);
        }
        queries.timestamp(interval.pair.end);
        if (interval.zone != null) interval.zone.end();
        interval.cpuEnd = clock.getAsLong();
        active.remove(token);
        interval.context.pending.add(interval);
    }

    @Override
    public synchronized void poll() {
        if (contexts.isEmpty()) return;
        boolean collecting = enabled.getAsBoolean();
        Object identity = queries.context();
        Context context = contexts.get(identity);
        if (context == null) return;
        var iterator = context.pending.iterator();
        while (iterator.hasNext()) {
            Interval interval = iterator.next();
            if (!queries.available(interval.pair.start) || !queries.available(interval.pair.end)) continue;
            long start = queries.result(interval.pair.start);
            long end = queries.result(interval.pair.end);
            if (interval.zone != null) interval.zone.complete(start, end);
            long elapsed = end - start;
            if (context.bits < 64) elapsed &= -1L >>> (64 - context.bits);
            Outcome outcome = elapsed >= 0 ? Outcome.COMPLETED : Outcome.INVALID;
            GpuTiming timing = interval.result(outcome, start, end, elapsed);
            iterator.remove();
            context.free.add(interval.pair);
            pending--;
            if (outcome == Outcome.COMPLETED) {
                completed++;
                if (timing.viewKind() == RenderViewKind.DISPLAY || timing.viewKind() == RenderViewKind.WORLD) {
                    SampleKey key = new SampleKey(timing.stage(), timing.detail());
                    GpuTiming previous = latest.get(key);
                    if (previous == null || previous.cpuStartNanos() <= timing.cpuStartNanos()) latest.put(key, timing);
                }
            } else invalid++;
            sink.accept(timing);
        }
        if (!collecting && context.free.size() == context.all.size()) releaseQueries(context);
        sink.flush(!collecting);
    }

    @Override
    public synchronized void closeCurrentContext() {
        if (contexts.isEmpty()) return;
        Context context = contexts.get(queries.context());
        if (context == null) return;
        cancelOutstanding(context);
        releaseQueries(context);
        forget(context);
        sink.flush(true);
    }

    @Override
    public synchronized void retireContext(Object identity) {
        Context context = contexts.get(identity);
        if (context == null) return;
        cancelOutstanding(context);
        forget(context);
        sink.flush(true);
    }

    private void cancelOutstanding(Context context) {
        var iterator = active.values().iterator();
        while (iterator.hasNext()) {
            Interval interval = iterator.next();
            if (interval.context != context) continue;
            iterator.remove();
            cancel(interval);
        }
        for (Interval interval : context.pending) cancel(interval);
        context.pending.clear();
    }

    private void cancel(Interval interval) {
        if (interval.zone != null) interval.zone.cancel();
        cancelled++;
        pending--;
        sink.accept(interval.result(Outcome.CANCELLED, 0, 0, 0));
    }

    private void releaseQueries(Context context) {
        for (Pair pair : context.all) {
            queries.delete(pair.start);
            queries.delete(pair.end);
        }
        context.all.clear();
        context.free.clear();
        latest.values().removeIf(timing -> timing.contextGeneration() == context.generation);
    }

    private void forget(Context context) {
        if (timeline != null) timeline.retire(context.generation);
        contexts.remove(context.identity);
        latest.values().removeIf(timing -> timing.contextGeneration() == context.generation);
        capability = Capability.UNCHECKED;
    }

    @Override
    public synchronized long beginView(RenderViewKind kind) {
        if (!enabled.getAsBoolean()) return 0;
        Objects.requireNonNull(kind);
        ArrayDeque<View> stack = views.get();
        if (kind == RenderViewKind.WORLD && !stack.isEmpty()) kind = RenderViewKind.NESTED_WORLD;
        long token = ++nextToken;
        stack.push(new View(token, kind));
        return token;
    }

    @Override
    public synchronized void endView(long token) {
        if (token == 0) return;
        ArrayDeque<View> stack = views.get();
        if (stack.isEmpty() || stack.peek().id != token) throw new IllegalStateException("GPU view closed out of order: " + token);
        stack.pop();
        if (stack.isEmpty()) views.remove();
    }

    @Override
    public synchronized GpuTiming latest(GpuStage stage, String detail) {
        return enabled.getAsBoolean() ? latest.get(new SampleKey(stage, detail)) : null;
    }

    @Override
    public synchronized Status status() {
        return new Status(enabled.getAsBoolean() ? capability : Capability.DISABLED,
            submitted, completed, cancelled, overflow, invalid, pending);
    }

    private record View(long id, RenderViewKind kind) {}
    private record SampleKey(GpuStage stage, String detail) {}
    private record Pair(int start, int end) {}

    private static final class Context {
        final Object identity;
        final long generation;
        final int bits;
        final ArrayList<Pair> all = new ArrayList<>();
        final ArrayDeque<Pair> free = new ArrayDeque<>();
        final ArrayDeque<Interval> pending = new ArrayDeque<>();

        Context(Object identity, long generation, int bits) {
            this.identity = identity;
            this.generation = generation;
            this.bits = bits;
        }
    }

    private static final class Interval {
        final Context context;
        final long frameId, viewId, threadId, cpuStart;
        final RenderViewKind viewKind;
        final GpuStage stage;
        final String detail;
        long cpuEnd;
        Pair pair;
        GpuTimeline.Zone zone;

        Interval(Context context, long frameId, View view, GpuStage stage, String detail, long cpuStart) {
            this.context = context;
            this.frameId = frameId;
            viewId = view == null ? 0 : view.id;
            viewKind = view == null ? RenderViewKind.DISPLAY : view.kind;
            this.stage = stage;
            this.detail = detail;
            threadId = Thread.currentThread().threadId();
            this.cpuStart = cpuStart;
        }

        GpuTiming result(Outcome outcome, long start, long end, long elapsed) {
            return new GpuTiming(frameId, viewId, viewKind, stage, detail, context.generation,
                threadId, cpuStart, cpuEnd, start, end, elapsed, outcome);
        }
    }
}
