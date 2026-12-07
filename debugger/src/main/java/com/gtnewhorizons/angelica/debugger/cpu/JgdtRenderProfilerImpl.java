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
import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLongArray;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import net.morphismmc.jgdt.profiler.ProfileScope;
import net.morphismmc.jgdt.profiler.Profiler;
import com.gtnewhorizons.angelica.debugger.tools.JgdtBootstrap;

/** Associates JGDT scopes with game frames, tasks and evidence consumed by local diagnostics. */
public final class JgdtRenderProfilerImpl implements RenderProfiler {
    static {
        JgdtBootstrap.initialize();
    }
    private final BooleanSupplier enabled;
    private final LongSupplier clock;
    private final CpuProfileOutput output;
    private final AtomicLong sequence = new AtomicLong();
    private final AtomicLong taskSequence = new AtomicLong();
    private final AtomicLongArray counters = new AtomicLongArray(ProfileCounter.values().length);
    private final Map<Object, long[]> gaugeOwners = new IdentityHashMap<>();
    private final ThreadLocal<State> local = new ThreadLocal<>();
    private final AtomicBoolean dirty = new AtomicBoolean();
    private long lastPoll;

    public JgdtRenderProfilerImpl(BooleanSupplier enabled, LongSupplier clock, CpuProfileOutput output) {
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
        Profiler.mark(stage.name());
    }

    @Override
    public long beginCpu(ProfilePoint point, long frameId, long queueWaitNanos, long taskId) {
        if (!isEnabled()) return 0;
        Objects.requireNonNull(point);
        if (queueWaitNanos < -1) throw new IllegalArgumentException("Invalid queue wait duration");
        State state = local.get();
        if (state == null) {
            state = new State(Thread.currentThread());
            local.set(state);
        }
        synchronized (state) {
            if (state.namedRevision != JgdtBootstrap.revision()) {
                Profiler.setThreadName(state.threadName);
                state.namedRevision = JgdtBootstrap.revision();
            }
            dirty.set(true);
            if (point.samplePeriod() > 1) {
                int count = state.samples.getOrDefault(point, 0) + 1;
                state.samples.put(point, count == point.samplePeriod() ? 0 : count);
                if (count != point.samplePeriod()) return 0;
            }
            state.ensureCapacity();
            boolean captureTiming = output.capturesTimings();
            ProfileScope scope = Profiler.zone(point.name());
            int index = state.depth++;
            state.scopes[index] = scope;
            long token = sequence.incrementAndGet();
            state.tokens[index] = token;
            state.frames[index] = frameId;
            state.taskIds[index] = taskId < 0 ? (index == 0 ? 0 : state.taskIds[index - 1]) : taskId;
            state.captureTimings[index] = captureTiming;
            state.starts[index] = captureTiming ? clock.getAsLong() : 0;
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
        CpuTiming timing = null;
        ProfilePoint point;
        ProfileScope scope;
        synchronized (state) {
            int index = state.depth - 1;
            if (index < 0 || state.tokens[index] != token) {
                throw new IllegalStateException("CPU interval ended on a different thread or out of order: " + token);
            }
            point = state.stack[index];
            if (state.captureTimings[index]) {
                timing = new CpuTiming(token, index == 0 ? 0 : state.tokens[index - 1], state.frames[index],
                    state.threadId, point, state.starts[index], clock.getAsLong(), state.queueWaits[index],
                    state.details[index], state.taskIds[index]);
            }
            scope = state.scopes[index];
            state.scopes[index] = null;
            state.stack[index] = null;
            state.details[index] = null;
            state.depth--;
        }
        try {
            scope.close();
        } finally {
            if (timing != null) output.timing(timing);
            dirty.set(true);
        }
        if (point.equals(ProfilePoint.FRAME)) Profiler.frameMark();
    }

    @Override
    public void recordCpu(ProfilePoint point, long frameId, long startNanos, long endNanos, String detail) {
        if (!isEnabled()) return;
        Objects.requireNonNull(point);
        if (endNanos < startNanos) throw new IllegalArgumentException("CPU interval ends before it starts");
        State state = local.get();
        if (state == null) {
            state = new State(Thread.currentThread());
            local.set(state);
            Profiler.setThreadName(state.threadName);
        }
        if (output.capturesTimings()) {
            CpuTiming timing;
            synchronized (state) {
                long parent = state.depth == 0 ? 0 : state.tokens[state.depth - 1];
                long frame = state.depth == 0 ? frameId : state.frames[state.depth - 1];
                timing = new CpuTiming(sequence.incrementAndGet(), parent, frame, state.threadId,
                    point, startNanos, endNanos, -1, detail, state.depth == 0 ? 0 : state.taskIds[state.depth - 1]);
            }
            output.timing(timing);
        }
        Profiler.plot(point.name() + ".measured_ms", (endNanos - startNanos) / 1_000_000.0);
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
            if (state.captureTimings[index]) state.details[index] = detail;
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
        return new ProfileSnapshot(clock.getAsLong(), counterValues, gaugeValues);
    }

    @Override
    public synchronized void poll(boolean force) {
        if (!dirty.get()) return;
        long now = clock.getAsLong();
        if (!force && now - lastPoll < 1_000_000_000L) return;
        lastPoll = now;
        dirty.set(false);
        ProfileSnapshot snapshot = snapshot();
        snapshot.counters().forEach((key, value) -> Profiler.plot(key.name(), value));
        snapshot.gauges().forEach((key, value) -> Profiler.plot(key.name(), value));
        output.snapshot(snapshot);
    }

    private static final class State {
        long namedRevision = -1;
        final long threadId;
        final String threadName;
        final Map<ProfilePoint, Integer> samples = new HashMap<>();
        int depth;
        long[] tokens = new long[16];
        long[] frames = new long[16];
        long[] taskIds = new long[16];
        long[] starts = new long[16];
        boolean[] captureTimings = new boolean[16];
        long[] queueWaits = new long[16];
        ProfilePoint[] stack = new ProfilePoint[16];
        ProfileScope[] scopes = new ProfileScope[16];
        String[] details = new String[16];

        State(Thread thread) {
            threadId = thread.threadId();
            threadName = thread.getName();
        }

        void ensureCapacity() {
            if (depth < tokens.length) return;
            int size = tokens.length * 2;
            tokens = Arrays.copyOf(tokens, size);
            frames = Arrays.copyOf(frames, size);
            taskIds = Arrays.copyOf(taskIds, size);
            starts = Arrays.copyOf(starts, size);
            captureTimings = Arrays.copyOf(captureTimings, size);
            queueWaits = Arrays.copyOf(queueWaits, size);
            stack = Arrays.copyOf(stack, size);
            scopes = Arrays.copyOf(scopes, size);
            details = Arrays.copyOf(details, size);
        }
    }
}
