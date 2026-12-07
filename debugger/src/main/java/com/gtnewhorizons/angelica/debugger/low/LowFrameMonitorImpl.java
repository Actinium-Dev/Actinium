package com.gtnewhorizons.angelica.debugger.low;

import com.gtnewhorizons.angelica.glsm.profiling.CpuTiming;
import com.gtnewhorizons.angelica.glsm.profiling.GpuTiming;
import com.gtnewhorizons.angelica.glsm.profiling.ProfileSnapshot;
import com.gtnewhorizons.angelica.glsm.profiling.TaskEvent;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.LongSupplier;

/** Retains game-specific evidence and detects spikes and sustained changes against an earlier window. */
public final class LowFrameMonitorImpl implements LowFrameMonitor {
    private final LongSupplier clock;
    private final LowFrameReports reports;
    private final ArrayDeque<FrameEvidence> history = new ArrayDeque<>();
    private LowFrameSettings settings;
    private Map<String, String> environment = Map.of();
    private long nextSession, session, environmentId, bytes, evicted, oversized, rejected;
    private long frameId, frameStart, gameplayStart, lastEvaluation, degradedSince, cooldownUntil;
    private FrameSample.State inputState, frameState;
    private boolean frameOpen;
    private Pending pending;

    public LowFrameMonitorImpl(LongSupplier clock, LowFrameReports reports) {
        this.clock = Objects.requireNonNull(clock);
        this.reports = Objects.requireNonNull(reports);
    }

    @Override
    public synchronized void beginFrame(long id, LowFrameSettings requested, FrameSample.State state,
                                        Map<String, String> currentEnvironment) {
        if (frameOpen) throw new IllegalStateException("Monitoring frame has not ended");
        long now = clock.getAsLong();
        if (!Objects.equals(settings, requested)) {
            finishCapture(true, now);
            history.clear();
            bytes = evicted = oversized = rejected = 0;
            cooldownUntil = degradedSince = lastEvaluation = 0;
            environment = Map.of();
            environmentId = 0;
            inputState = null;
            settings = requested;
            session = requested == null ? 0 : ++nextSession;
        }
        if (settings == null) return;
        if (!environment.equals(currentEnvironment)) {
            environment = Map.copyOf(currentEnvironment);
            environmentId++;
            gameplayStart = now;
            degradedSince = 0;
            append(new FrameEvidence(now, id, new EnvironmentSample(environmentId, environment),
                128 + environment.toString().length() * 2L));
        }
        if (state == FrameSample.State.GAMEPLAY && inputState != state) gameplayStart = now;
        inputState = state;
        frameState = state == FrameSample.State.GAMEPLAY
            && now - gameplayStart < settings.warmupSeconds() * 1_000_000_000L ? FrameSample.State.WARMUP : state;
        frameId = id;
        frameStart = now;
        frameOpen = true;
    }

    @Override
    public synchronized void endFrame(boolean successful) {
        if (!frameOpen) return;
        long now = clock.getAsLong();
        FrameSample frame = new FrameSample(frameId, frameStart, now,
            successful ? frameState : FrameSample.State.FAILED, environmentId);
        frameOpen = false;
        append(new FrameEvidence(now, frameId, frame, 96));
        if (pending != null && now >= pending.end + settings.gpuWaitMillis() * 1_000_000L) {
            finishCapture(false, now);
        }
        if (frame.state() == FrameSample.State.GAMEPLAY) {
            if (frame.durationNanos() >= settings.spikeMillis() * 1_000_000L) {
                trigger("single_frame_spike", now, statistics(now, false), statistics(now, true));
            }
            if (now - lastEvaluation >= 250_000_000L) {
                lastEvaluation = now;
                LowFrameStatistics baseline = statistics(now, false);
                LowFrameStatistics recent = statistics(now, true);
                boolean degraded = recent.onePercentFps() != null && baseline.onePercentFps() != null
                    && 1000.0 / recent.onePercentFps() >= settings.lowMillis()
                    && baseline.onePercentFps() / recent.onePercentFps() * 100 >= settings.relativePercent();
                if (degraded) {
                    if (degradedSince == 0) degradedSince = now;
                    if (now - degradedSince >= settings.sustainedSeconds() * 1_000_000_000L) {
                        trigger("sustained_low_decline", now, baseline, recent);
                    }
                } else {
                    degradedSince = 0;
                }
            }
        } else {
            degradedSince = 0;
        }
        trim(now);
    }

    private LowFrameStatistics statistics(long now, boolean recent) {
        long window = settings.windowSeconds() * 1_000_000_000L;
        long end = recent ? now : now - window;
        long start = end - window;
        List<FrameSample> frames = new ArrayList<>();
        for (FrameEvidence item : history) {
            if (item.value() instanceof FrameSample frame && frame.environmentId() == environmentId
                && frame.endNanos() > start && frame.endNanos() <= end) frames.add(frame);
        }
        return LowFrameStatistics.of(frames);
    }

    private void trigger(String reason, long now, LowFrameStatistics baseline, LowFrameStatistics recent) {
        if (pending != null) {
            pending.triggers.add(reason);
            pending.count++;
            return;
        }
        if (now < cooldownUntil) return;
        pending = new Pending(now, now + settings.afterSeconds() * 1_000_000_000L, baseline, recent);
        pending.triggers.add(reason);
        pending.count = 1;
    }

    private void finishCapture(boolean interrupted, long now) {
        if (pending == null) return;
        long start = pending.trigger - settings.beforeSeconds() * 1_000_000_000L;
        Set<Long> frames = new LinkedHashSet<>();
        for (FrameEvidence item : history) {
            if (item.value() instanceof FrameSample frame && frame.endNanos() >= start
                && frame.startNanos() <= pending.end) frames.add(frame.frameId());
        }
        Set<Long> taskIds = new LinkedHashSet<>();
        for (FrameEvidence item : history) {
            if (item.value() instanceof CpuTiming timing && timing.taskId() > 0
                && overlaps(timing, start, pending.end)) taskIds.add(timing.taskId());
        }
        List<FrameEvidence> capture = history.stream().filter(item -> frames.contains(item.frameId())
            || item.value() instanceof CpuTiming timing && overlaps(timing, start, pending.end)
            || item.value() instanceof TaskEvent task && taskIds.contains(task.task().id())
            || item.frameId() < 0 && item.arrivedNanos() >= start && item.arrivedNanos() <= pending.end
            || item.value() instanceof EnvironmentSample).toList();
        if (!reports.submit(new LowFrameCapture(session, pending.trigger, Math.min(now, pending.end),
            pending.triggers, pending.count, interrupted, pending.baseline, pending.recent, settings,
            environment, capture, evicted, oversized, rejected))) rejected++;
        cooldownUntil = now + settings.cooldownSeconds() * 1_000_000_000L;
        pending = null;
    }

    private static boolean overlaps(CpuTiming timing, long start, long end) {
        return timing.endNanos() >= start && timing.startNanos() - Math.max(0, timing.queueWaitNanos()) <= end;
    }

    private void append(FrameEvidence item) {
        if (settings == null) return;
        if (item.estimatedBytes() > settings.historyBytes()) {
            oversized++;
            return;
        }
        history.addLast(item);
        bytes += item.estimatedBytes();
        trim(item.arrivedNanos());
    }

    private void trim(long now) {
        long start = now - settings.historyNanos();
        if (pending != null) start = Math.min(start, pending.trigger - settings.beforeSeconds() * 1_000_000_000L);
        while (!history.isEmpty() && (bytes > settings.historyBytes() || history.getFirst().arrivedNanos() < start)) {
            FrameEvidence item = history.removeFirst();
            bytes -= item.estimatedBytes();
            if (item.arrivedNanos() >= start) evicted++;
        }
    }

    @Override public synchronized long sessionId() { return session; }

    @Override
    public synchronized void cpu(CpuTiming timing) {
        if (settings != null) append(new FrameEvidence(clock.getAsLong(), timing.frameId(), timing,
            176 + (timing.detail() == null ? 0 : timing.detail().length() * 2L)));
    }

    @Override
    public synchronized void task(TaskEvent event) {
        if (settings != null) append(new FrameEvidence(clock.getAsLong(), event.frameId(), event, 208));
    }

    @Override
    public synchronized void gpu(GpuTiming timing) {
        if (settings != null) append(new FrameEvidence(clock.getAsLong(), timing.frameId(), timing, 160));
    }

    @Override
    public synchronized void metrics(ProfileSnapshot snapshot) {
        if (settings != null) append(new FrameEvidence(clock.getAsLong(), -1, snapshot,
            128 + 64L * (snapshot.counters().size() + snapshot.gauges().size())));
    }

    @Override
    public synchronized void presentation(long originalSession, PresentationSample sample) {
        if (settings != null && session == originalSession) {
            append(new FrameEvidence(clock.getAsLong(), sample.frameId(), sample, 128));
        }
    }

    @Override
    public void close() {
        synchronized (this) {
            if (frameOpen) endFrame(false);
            finishCapture(true, clock.getAsLong());
            settings = null;
            session = 0;
            history.clear();
            bytes = 0;
        }
        reports.close();
    }

    /** Preserves environment changes inside a capture rather than attributing all frames to the final settings. */
    public record EnvironmentSample(long id, Map<String, String> values) {
        public EnvironmentSample { values = Map.copyOf(values); }
    }

    private static final class Pending {
        final long trigger, end;
        final LowFrameStatistics baseline, recent;
        final Set<String> triggers = new LinkedHashSet<>();
        long count;
        Pending(long trigger, long end, LowFrameStatistics baseline, LowFrameStatistics recent) {
            this.trigger = trigger;
            this.end = end;
            this.baseline = baseline;
            this.recent = recent;
        }
    }
}
