package com.gtnewhorizons.angelica.debugger.low;

import com.gtnewhorizons.angelica.debugger.jfr.JvmRecording;
import com.gtnewhorizons.angelica.glsm.profiling.CpuTiming;
import com.gtnewhorizons.angelica.glsm.profiling.GpuTiming;
import com.gtnewhorizons.angelica.glsm.profiling.ProfilePoint;
import com.gtnewhorizons.angelica.glsm.profiling.TaskEvent;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** Explains measured intervals and correlations without asserting an unobserved root cause. */
public final class LowFrameAnalysis {
    private LowFrameAnalysis() {}

    public static Map<String, Object> analyze(LowFrameCapture capture, boolean jfrIncluded,
                                            List<JvmRecording.Event> jvmEvents) {
        List<FrameSample> frames = new ArrayList<>();
        List<CpuTiming> cpu = new ArrayList<>();
        List<GpuTiming> gpu = new ArrayList<>();
        List<TaskEvent> tasks = new ArrayList<>();
        List<PresentationSample> presentations = new ArrayList<>();
        for (FrameEvidence item : capture.evidence()) {
            if (item.value() instanceof FrameSample value) frames.add(value);
            else if (item.value() instanceof CpuTiming value) cpu.add(value);
            else if (item.value() instanceof GpuTiming value) gpu.add(value);
            else if (item.value() instanceof TaskEvent value) tasks.add(value);
            else if (item.value() instanceof PresentationSample value) presentations.add(value);
        }
        List<Map<String, Object>> candidates = new ArrayList<>();
        long threshold = capture.settings().lowMillis() * 1_000_000L;
        List<FrameSample> slowFrames = frames.stream().filter(frame -> frame.state() == FrameSample.State.GAMEPLAY
            && frame.durationNanos() >= threshold).toList();
        Set<Long> slowIds = slowFrames.stream().map(FrameSample::frameId).collect(Collectors.toSet());
        for (CpuTiming timing : cpu) {
            if (timing.point().equals(ProfilePoint.FRAME)) continue;
            if (timing.queueWaitNanos() >= threshold
                && overlaps(slowFrames, timing.startNanos() - timing.queueWaitNanos(), timing.startNanos())) {
                candidates.add(candidate("measurement", "task_queue_wait", timing.frameId(),
                    timing.startNanos() - timing.queueWaitNanos(), timing.startNanos(), timing.point().name(),
                    "taskId", timing.taskId(), timing.queueWaitNanos()));
            }
            if (timing.elapsedNanos() < threshold
                || !overlaps(slowFrames, timing.startNanos(), timing.endNanos())) continue;
            String category = "cpu_interval";
            if (timing.point().equals(ProfilePoint.FRAME_LIMIT)) category = "frame_limit_wait";
            if (timing.point().equals(ProfilePoint.CHUNK_UPLOAD) && tasks.stream().anyMatch(task ->
                task.cpuToken() == timing.token() && task.stage() == TaskEvent.Stage.UPLOAD_SUBMITTED && task.uploadBytes() > 0)) {
                category = "chunk_upload";
            }
            candidates.add(candidate("inference", category, timing.frameId(), timing.startNanos(), timing.endNanos(),
                timing.point().name(), "cpuToken", timing.token(), timing.elapsedNanos()));
        }
        for (GpuTiming timing : gpu) {
            if (slowIds.contains(timing.frameId()) && timing.outcome() == GpuTiming.Outcome.COMPLETED
                && timing.gpuNanos() >= threshold) {
                candidates.add(candidate("measurement", "gpu_interval", timing.frameId(),
                    timing.cpuStartNanos(), timing.cpuEndNanos(), timing.stage().name(),
                    "contextGeneration", timing.contextGeneration(), timing.gpuNanos()));
            }
        }
        for (PresentationSample sample : presentations) {
            if (!slowIds.contains(sample.frameId())) continue;
            if (sample.startedNanos() != null) {
                if (sample.startedNanos() - sample.requestedNanos() >= threshold) {
                    candidates.add(candidate("measurement", "presentation_queue_wait", sample.frameId(),
                        sample.requestedNanos(), sample.startedNanos(), sample.outcome().name(),
                        "submissionId", sample.submissionId(), sample.startedNanos() - sample.requestedNanos()));
                }
                if (sample.finishedNanos() - sample.startedNanos() >= threshold) {
                    candidates.add(candidate("measurement", "presentation_call", sample.frameId(),
                        sample.startedNanos(), sample.finishedNanos(), sample.outcome().name(),
                        "submissionId", sample.submissionId(), sample.finishedNanos() - sample.startedNanos()));
                }
            }
        }
        for (JvmRecording.Event event : jvmEvents) {
            if (!overlaps(slowFrames, event.startNanos(), event.startNanos() + event.durationNanos())) continue;
            if (event.type().equals("jdk.GCPhasePause")) {
                candidates.add(candidate("measurement", "gc_pause", -1,
                    event.startNanos(), event.startNanos() + event.durationNanos(), event.type(),
                    "thread", event.thread(), event.durationNanos()));
            } else if (event.durationNanos() >= threshold && (event.type().equals("jdk.JavaMonitorEnter")
                || event.type().equals("jdk.ThreadPark"))) {
                candidates.add(candidate("measurement", "thread_blocking", -1,
                    event.startNanos(), event.startNanos() + event.durationNanos(), event.type(),
                    "thread", event.thread(), event.durationNanos()));
            }
        }
        List<String> missing = new ArrayList<>();
        if (cpu.isEmpty()) missing.add("cpu_intervals");
        if (gpu.stream().noneMatch(timing -> timing.outcome() == GpuTiming.Outcome.COMPLETED)) {
            missing.add("completed_gpu_timestamps");
        }
        if (presentations.isEmpty()) missing.add("presentation_outcomes");
        if (!jfrIncluded) missing.add("jfr_recording");
        if (capture.evictedEvents() > 0 || capture.oversizedEvents() > 0) missing.add("history_budget_discarded_events");
        Map<String, Object> states = new LinkedHashMap<>();
        for (FrameSample.State state : FrameSample.State.values()) {
            states.put(state.name(), frames.stream().filter(frame -> frame.state() == state).count());
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("sessionId", capture.sessionId());
        result.put("triggerNanos", capture.triggerNanos());
        result.put("endNanos", capture.endNanos());
        result.put("triggers", capture.triggers());
        result.put("triggerCount", capture.triggerCount());
        result.put("interrupted", capture.interrupted());
        result.put("lowFpsFormula", Map.of("expression", "1e9 / mean(slowest ceil(N * fraction) durationsNs)",
            "frameState", "GAMEPLAY", "minimumSamples", Map.of("0.01", 100, "0.001", 1000)));
        result.put("baseline", capture.baseline());
        result.put("recent", capture.recent());
        result.put("captureStatistics", LowFrameStatistics.of(frames));
        result.put("frameStates", states);
        result.put("candidates", candidates);
        result.put("missingEvidence", missing);
        result.put("evictedEvents", capture.evictedEvents());
        result.put("oversizedEvents", capture.oversizedEvents());
        result.put("previousRejectedReports", capture.rejectedReports());
        result.put("jfrIncluded", jfrIncluded);
        result.put("settings", capture.settings());
        return result;
    }

    private static boolean overlaps(List<FrameSample> frames, long start, long end) {
        return frames.stream().anyMatch(frame -> start < frame.endNanos() && end > frame.startNanos());
    }

    private static Map<String, Object> candidate(String kind, String category, long frame, long start, long end,
                                               String source, String evidenceKey, Object evidenceValue, long duration) {
        return Map.of("kind", kind, "category", category, "frameId", frame, "startNanos", start,
            "endNanos", end, "source", source, "evidence", Map.of(evidenceKey, evidenceValue), "durationNanos", duration);
    }
}
