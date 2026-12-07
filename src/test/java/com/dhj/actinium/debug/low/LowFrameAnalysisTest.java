package com.dhj.actinium.debug.low;

import com.gtnewhorizons.angelica.debugger.jfr.JvmRecording;
import com.gtnewhorizons.angelica.debugger.low.FrameEvidence;
import com.gtnewhorizons.angelica.debugger.low.FrameSample;
import com.gtnewhorizons.angelica.debugger.low.LowFrameAnalysis;
import com.gtnewhorizons.angelica.debugger.low.LowFrameCapture;
import com.gtnewhorizons.angelica.debugger.low.LowFrameSettings;
import com.gtnewhorizons.angelica.debugger.low.LowFrameStatistics;
import com.gtnewhorizons.angelica.glsm.profiling.CpuTiming;
import com.gtnewhorizons.angelica.glsm.profiling.ProfilePoint;
import com.gtnewhorizons.angelica.glsm.profiling.TaskEvent;
import com.gtnewhorizons.angelica.glsm.profiling.TaskTrace;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LowFrameAnalysisTest {
    @Test void associatesOnlyOverlappingGameplayEvidenceAndRequiresMatchingUploadToken() {
        FrameSample slow = new FrameSample(7, 1_000_000_000L, 1_200_000_000L, FrameSample.State.GAMEPLAY, 1);
        FrameSample paused = new FrameSample(8, 2_000_000_000L, 2_200_000_000L, FrameSample.State.PAUSED, 1);
        var evidence = new ArrayList<FrameEvidence>();
        evidence.add(new FrameEvidence(slow.endNanos(), 7, slow, 96));
        evidence.add(new FrameEvidence(paused.endNanos(), 8, paused, 96));
        evidence.add(cpu(10, 7, 1_050_000_000L, 1_150_000_000L));
        evidence.add(cpu(11, 7, 500_000_000L, 700_000_000L));
        evidence.add(cpu(12, 8, 2_050_000_000L, 2_150_000_000L));
        evidence.add(cpu(13, 1, 1_020_000_000L, 1_100_000_000L));
        var task = new TaskTrace(50, 7, ProfilePoint.CHUNK_UPLOAD, slow.startNanos());
        evidence.add(new FrameEvidence(slow.endNanos(), 7,
            new TaskEvent(task, TaskEvent.Stage.UPLOAD_SUBMITTED, 7, 1, slow.endNanos(), 10, 4096), 208));
        var stats = LowFrameStatistics.of(List.of(slow));
        var capture = new LowFrameCapture(1, slow.endNanos(), paused.endNanos(), Set.of("single_frame_spike"), 1,
            false, stats, stats, new LowFrameSettings(100, 30, 150, 4, 1, 1, 1, 2, 0, 1, 10, 0),
            Map.of(), evidence, 0, 0, 0);
        var analysis = LowFrameAnalysis.analyze(capture, true, List.of(
            new JvmRecording.Event("jdk.GCPhasePause", 1_100_000_000L, 10_000_000L, "GC", List.of()),
            new JvmRecording.Event("jdk.ThreadPark", 2_050_000_000L, 100_000_000L, "worker", List.of())));
        List<?> candidates = (List<?>) analysis.get("candidates");
        assertEquals(3, candidates.size());
        List<String> categories = candidates.stream().map(item -> (String) ((Map<?, ?>) item).get("category")).toList();
        assertEquals(List.of("chunk_upload", "cpu_interval", "gc_pause"), categories);
    }

    @Test void evaluatesQueueWaitAndExecutionOverlapSeparately() {
        FrameSample slow = new FrameSample(7, 1_000_000_000L, 1_200_000_000L, FrameSample.State.GAMEPLAY, 1);
        var stats = LowFrameStatistics.of(List.of(slow));
        CpuTiming queuedBefore = new CpuTiming(10, 0, 7, 1, ProfilePoint.CHUNK_UPLOAD,
            1_000_000_000L, 1_100_000_000L, 100_000_000L, null, 1);
        CpuTiming executedAfter = new CpuTiming(11, 0, 7, 1, ProfilePoint.CHUNK_UPLOAD,
            1_200_000_000L, 1_300_000_000L, 100_000_000L, null, 2);
        var capture = new LowFrameCapture(1, slow.endNanos(), 1_300_000_000L, Set.of("single_frame_spike"), 1,
            false, stats, stats, new LowFrameSettings(100, 30, 150, 4, 1, 1, 1, 2, 0, 1, 10, 0),
            Map.of(), List.of(new FrameEvidence(slow.endNanos(), 7, slow, 96),
                new FrameEvidence(queuedBefore.endNanos(), 7, queuedBefore, 176),
                new FrameEvidence(executedAfter.endNanos(), 7, executedAfter, 176)), 0, 0, 0);
        List<?> candidates = (List<?>) LowFrameAnalysis.analyze(capture, false, List.of()).get("candidates");
        assertEquals(List.of("cpu_interval", "task_queue_wait"), candidates.stream()
            .map(item -> ((Map<?, ?>) item).get("category")).toList());
        assertEquals(Map.of("cpuToken", 10L), ((Map<?, ?>) candidates.get(0)).get("evidence"));
        assertEquals(Map.of("taskId", 2L), ((Map<?, ?>) candidates.get(1)).get("evidence"));
    }

    private static FrameEvidence cpu(long token, long frame, long start, long end) {
        return new FrameEvidence(end, frame, new CpuTiming(token, 0, frame, 1, ProfilePoint.CHUNK_UPLOAD,
            start, end, -1, null, 0), 176);
    }
}
