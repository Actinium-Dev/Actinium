package com.gtnewhorizons.angelica.debugger.cpu;

import com.gtnewhorizons.angelica.glsm.profiling.CpuTiming;
import com.gtnewhorizons.angelica.glsm.profiling.ProfileCounter;
import com.gtnewhorizons.angelica.glsm.profiling.ProfileGauge;
import com.gtnewhorizons.angelica.glsm.profiling.ProfilePoint;
import com.gtnewhorizons.angelica.glsm.profiling.ProfileSnapshot;
import com.gtnewhorizons.angelica.glsm.profiling.RenderProfiler;
import com.gtnewhorizons.angelica.glsm.profiling.RenderFrames;
import com.gtnewhorizons.angelica.glsm.profiling.TaskTrace;
import com.gtnewhorizons.angelica.glsm.profiling.TaskEvent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLongArray;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/** Uses per-thread reusable stacks and sampling counters, independent of external profiler availability. */
public final class LocalRenderProfilerImpl implements RenderProfiler {
    private static final Logger LOGGER = LogManager.getLogger("Actinium CPU profiling");
    private static final int MAX_DEPTH = 1024;
    private final BooleanSupplier enabled;
    private final LongSupplier clock;
    private final CpuProfileOutput output;
    private final AtomicLong sequence = new AtomicLong();
    private final AtomicLong taskSequence = new AtomicLong();
    private final AtomicLong overflow = new AtomicLong();
    private final AtomicLongArray counters = new AtomicLongArray(ProfileCounter.values().length);
    private final Map<Object, long[]> gaugeOwners = new IdentityHashMap<>();
    private final Map<Long, State> states = new ConcurrentHashMap<>();
    private final ThreadLocal<State> local = new ThreadLocal<>();
    private final State retired = new State(null);
    private final AtomicBoolean dirty = new AtomicBoolean();
    private long lastPoll;

    public LocalRenderProfilerImpl(BooleanSupplier enabled, LongSupplier clock, CpuProfileOutput output) {
        this.enabled = Objects.requireNonNull(enabled);
        this.clock = Objects.requireNonNull(clock);
        this.output = Objects.requireNonNull(output);
        this.lastPoll = clock.getAsLong();
    }

    @Override
    public boolean isEnabled() { return enabled.getAsBoolean(); }

    @Override
    public long beginCpu(ProfilePoint point) {
        if (!isEnabled()) return 0;
        State state = local.get();
        long frame = RenderFrames.current();
        if (state != null) {
            synchronized (state) {
                if (state.depth > 0) frame = state.frames[state.depth - 1];
            }
        }
        return beginCpu(point, frame, -1);
    }

    @Override
    public long beginCpu(ProfilePoint point, long frameId, long queueWaitNanos) {
        return beginCpu(point, frameId, queueWaitNanos, -1);
    }

    @Override
    public TaskTrace submitTask(ProfilePoint point, long frameId) {
        if (!isEnabled()) return null;
        TaskTrace trace = new TaskTrace(taskSequence.incrementAndGet(), frameId,
            Objects.requireNonNull(point), clock.getAsLong());
        taskEvent(trace, TaskEvent.Stage.QUEUED, 0, -1);
        return trace;
    }

    @Override
    public void taskEvent(TaskTrace task, TaskEvent.Stage stage, long cpuToken, long uploadBytes) {
        if (uploadBytes < -1) throw new IllegalArgumentException("Invalid upload byte count");
        output.task(new TaskEvent(Objects.requireNonNull(task), Objects.requireNonNull(stage),
            RenderFrames.current(), Thread.currentThread().threadId(), clock.getAsLong(), cpuToken, uploadBytes));
    }

    @Override
    public long beginCpu(ProfilePoint point, long frameId, long queueWaitNanos, long taskId) {
        if (!isEnabled()) return 0;
        Objects.requireNonNull(point);
        if (queueWaitNanos < -1) throw new IllegalArgumentException("Invalid queue wait duration");
        State state = local.get();
        if (state == null) {
            state = new State(Thread.currentThread());
            states.put(state.threadId, state);
            local.set(state);
        }
        synchronized (state) {
            dirty.set(true);
            Stats stats = state.points.computeIfAbsent(point, ignored -> new Stats());
            if (++stats.observed % point.samplePeriod() != 0) return 0;
            if (state.depth == MAX_DEPTH) {
                overflow.incrementAndGet();
                LOGGER.warn("CPU interval capacity exhausted: thread={} frame={} point={}", state.threadId, frameId, point.name());
                return 0;
            }
            state.ensureCapacity();
            int index = state.depth++;
            long token = sequence.incrementAndGet();
            state.tokens[index] = token;
            state.frames[index] = frameId;
            state.taskIds[index] = taskId < 0 ? (index == 0 ? 0 : state.taskIds[index - 1]) : taskId;
            state.starts[index] = clock.getAsLong();
            state.queueWaits[index] = queueWaitNanos;
            state.stack[index] = point;
            return token;
        }
    }

    @Override
    public void endCpu(long token) {
        if (token == 0) return;
        State state = local.get();
        if (state == null) throw new IllegalStateException("CPU interval ended on a different thread: " + token);
        CpuTiming timing;
        synchronized (state) {
            int index = state.depth - 1;
            if (index < 0 || state.tokens[index] != token) {
                throw new IllegalStateException("CPU interval ended on a different thread or out of order: " + token);
            }
            long end = clock.getAsLong();
            ProfilePoint point = state.stack[index];
            timing = new CpuTiming(token, index == 0 ? 0 : state.tokens[index - 1], state.frames[index],
                state.threadId, point, state.starts[index], end, state.queueWaits[index], state.details[index], state.taskIds[index]);
            Stats stats = state.points.get(point);
            stats.sampled++;
            stats.total += timing.elapsedNanos();
            stats.maximum = Math.max(stats.maximum, timing.elapsedNanos());
            state.stack[index] = null;
            state.details[index] = null;
            state.depth--;
        }
        output.timing(timing);
        dirty.set(true);
    }

    @Override
    public void recordCpu(ProfilePoint point, long frameId, long startNanos, long endNanos, String detail) {
        if (!isEnabled()) return;
        Objects.requireNonNull(point);
        if (endNanos < startNanos) throw new IllegalArgumentException("CPU interval ends before it starts");
        State state = local.get();
        if (state == null) {
            state = new State(Thread.currentThread());
            states.put(state.threadId, state);
            local.set(state);
        }
        CpuTiming timing;
        synchronized (state) {
            Stats stats = state.points.computeIfAbsent(point, ignored -> new Stats());
            stats.observed++;
            stats.sampled++;
            long elapsed = endNanos - startNanos;
            stats.total += elapsed;
            stats.maximum = Math.max(stats.maximum, elapsed);
            long parent = state.depth == 0 ? 0 : state.tokens[state.depth - 1];
            long frame = state.depth == 0 ? frameId : state.frames[state.depth - 1];
            timing = new CpuTiming(sequence.incrementAndGet(), parent, frame, state.threadId,
                point, startNanos, endNanos, -1, detail, state.depth == 0 ? 0 : state.taskIds[state.depth - 1]);
        }
        output.timing(timing);
        dirty.set(true);
    }

    @Override
    public void detail(long token, String detail) {
        if (token == 0) return;
        Objects.requireNonNull(detail);
        State state = local.get();
        if (state == null) throw new IllegalStateException("CPU detail written on a different thread: " + token);
        synchronized (state) {
            int index = state.depth - 1;
            if (index < 0 || state.tokens[index] != token) {
                throw new IllegalStateException("CPU detail requires the current interval: " + token);
            }
            state.details[index] = detail;
        }
    }

    @Override
    public void add(ProfileCounter counter, long amount) {
        if (!isEnabled()) return;
        if (amount < 0) throw new IllegalArgumentException("Counter increments must be nonnegative");
        counters.addAndGet(counter.ordinal(), amount);
        dirty.set(true);
    }

    @Override
    public void set(ProfileGauge gauge, Object owner, long value) {
        if (!isEnabled()) return;
        Objects.requireNonNull(owner);
        Objects.requireNonNull(gauge);
        if (value < 0) throw new IllegalArgumentException("Workload gauges must be nonnegative");
        synchronized (gaugeOwners) {
            gaugeOwners.computeIfAbsent(owner, ignored -> new long[ProfileGauge.values().length])[gauge.ordinal()] = value;
        }
        dirty.set(true);
    }

    @Override
    public void removeGaugeOwner(Object owner) {
        synchronized (gaugeOwners) {
            if (gaugeOwners.remove(owner) != null) dirty.set(true);
        }
    }

    @Override
    public synchronized ProfileSnapshot snapshot() {
        var threads = new ArrayList<ProfileSnapshot.ThreadStats>();
        for (State state : states.values()) {
            synchronized (state) {
                if (!state.thread.isAlive() && state.depth == 0) {
                    state.points.forEach((point, stats) -> {
                        Stats target = retired.points.computeIfAbsent(point, ignored -> new Stats());
                        target.observed += stats.observed;
                        target.sampled += stats.sampled;
                        target.total += stats.total;
                        target.maximum = Math.max(target.maximum, stats.maximum);
                    });
                    states.remove(state.threadId, state);
                } else threads.add(threadSnapshot(state));
            }
        }
        if (!retired.points.isEmpty()) threads.add(threadSnapshot(retired));
        Map<ProfileCounter, Long> counterValues = new EnumMap<>(ProfileCounter.class);
        for (ProfileCounter counter : ProfileCounter.values()) counterValues.put(counter, counters.get(counter.ordinal()));
        Map<ProfileGauge, Long> gaugeValues = new EnumMap<>(ProfileGauge.class);
        synchronized (gaugeOwners) {
            for (ProfileGauge gauge : ProfileGauge.values()) {
                long total = 0;
                for (long[] values : gaugeOwners.values()) total += values[gauge.ordinal()];
                gaugeValues.put(gauge, total);
            }
        }
        return new ProfileSnapshot(clock.getAsLong(), threads, counterValues, gaugeValues, overflow.get());
    }

    @Override
    public synchronized void poll(boolean force) {
        if (!dirty.get()) return;
        long now = clock.getAsLong();
        if (!force && now - lastPoll < 1_000_000_000L) return;
        lastPoll = now;
        dirty.set(false);
        output.snapshot(snapshot());
    }

    private static ProfileSnapshot.ThreadStats threadSnapshot(State state) {
        Map<ProfilePoint, ProfileSnapshot.PointStats> points = new LinkedHashMap<>();
        state.points.forEach((point, stats) -> points.put(point,
            new ProfileSnapshot.PointStats(stats.observed, stats.sampled, stats.total, stats.maximum)));
        return new ProfileSnapshot.ThreadStats(state.threadId, state.threadName, points, state.depth);
    }

    private static final class Stats {
        long observed, sampled, total, maximum;
    }

    private static final class State {
        final Thread thread;
        final long threadId;
        final String threadName;
        final Map<ProfilePoint, Stats> points = new HashMap<>();
        int depth;
        long[] tokens = new long[16];
        long[] frames = new long[16];
        long[] taskIds = new long[16];
        long[] starts = new long[16];
        long[] queueWaits = new long[16];
        ProfilePoint[] stack = new ProfilePoint[16];
        String[] details = new String[16];

        State(Thread thread) {
            this.thread = thread;
            threadId = thread == null ? -1 : thread.threadId();
            threadName = thread == null ? "retired threads" : thread.getName();
        }

        void ensureCapacity() {
            if (depth < tokens.length) return;
            int size = Math.min(MAX_DEPTH, tokens.length * 2);
            tokens = Arrays.copyOf(tokens, size);
            frames = Arrays.copyOf(frames, size);
            taskIds = Arrays.copyOf(taskIds, size);
            starts = Arrays.copyOf(starts, size);
            queueWaits = Arrays.copyOf(queueWaits, size);
            stack = Arrays.copyOf(stack, size);
            details = Arrays.copyOf(details, size);
        }
    }
}
